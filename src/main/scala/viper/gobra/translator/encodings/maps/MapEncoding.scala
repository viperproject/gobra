// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2021 ETH Zurich.

package viper.gobra.translator.encodings.maps

import org.bitbucket.inkytonik.kiama.==>
import viper.gobra.ast.{internal => in}
import viper.gobra.reporting.BackTranslator.RichErrorMessage
import viper.gobra.reporting._
import viper.gobra.theory.Addressability
import viper.gobra.theory.Addressability.{Exclusive, Shared}
import viper.gobra.translator.Names
import viper.gobra.translator.encodings.combinators.LeafTypeEncoding
import viper.gobra.translator.encodings.maps.MapEncoding.{checkKeyComparability, comparabilityErrorT, repeatedKeyErrorT}
import viper.gobra.translator.context.Context
import viper.gobra.translator.util.ViperUtil.synthesized
import viper.gobra.translator.util.PrimitiveGenerator
import viper.gobra.translator.util.ViperWriter.CodeLevel._
import viper.gobra.translator.util.ViperWriter.CodeWriter
import viper.gobra.util.Violation
import viper.silver.plugin.standard.termination
import viper.silver.verifier.reasons.AssertionFalse
import viper.silver.verifier.{ErrorReason, errors => err}
import viper.silver.{ast => vpr}

/**
  * Encoding for Go maps. Unlike slices, maps are not thread-safe;
  * thus, all concurrent accesses to maps must be synchronized. In particular,
  * assigning to different indices of a slice cannot occur in parallel. Besides,
  * obtaining the length of a map requires read permissions because maps may
  * change in size unlike slices, e.g.
  *    m := make(map[int]int)
  *    go f(m) // f(m) sets m[10] to 10
  *    go g(m) // where g(m) computes len(m)
  * This encoding prevents Gobra from verifying this example, which is correct
  * because it contains a race condition.
  *
  * A Go map is encoded as a [[vpr.Ref]] (because `nil` is an admissible value for maps) with a
  * field holding its contents, a mathematical map of Viper type `Map[K, V]`. For every pair of a
  * key type K and a value type V, all operations are encoded in terms of the following members
  * (the suffix `$K$V` is omitted):
  *
  *    field underlyingMapField: Map[K, V]
  *
  *    function mapContents(m: Ref): Map[K, V]
  *      requires m != null ==> acc(m.underlyingMapField, wildcard)
  *      decreases _
  *    { m == null ? Map() : m.underlyingMapField }
  *
  *    method allocMap() returns (res: Ref)
  *      ensures acc(res.underlyingMapField)
  *      ensures mapContents(res) == Map()
  *      decreases _
  *
  *    method allocMapLit(contents: Map[K, V]) returns (res: Ref)
  *      ensures acc(res.underlyingMapField)
  *      ensures mapContents(res) == contents
  *      decreases _
  *
  *    method updateMap(m: Ref, k: K, v: V)
  *      requires acc(m.underlyingMapField)
  *      ensures  acc(m.underlyingMapField)
  *      ensures  mapContents(m) == old(mapContents(m))[k := v]
  *      decreases _
  *
  *    // The methods are specified in terms of `mapContents` because that is the function that assertions
  *    // about a map mention. Specifying them in terms of the field instead would prevent quantified
  *    // assertions about a map from being instantiated after an update.
  *
  *    domain MapLookup {
  *      // in contrast to Viper's d[k], total: absent keys are mapped to the zero value of V
  *      function mapLookup(d: Map[K, V], k: K): V
  *
  *      axiom { forall d, k :: { mapLookup(d, k) } { d[k] }
  *        mapLookup(d, k) == (k in domain(d) ? d[k] : [ dflt(V) ]) }
  *
  *      axiom { forall d, k, v, j :: { mapLookup(d[k := v], j) }
  *        mapLookup(d[k := v], j) == (j == k ? v : mapLookup(d, j)) }
  *    }
  *
  * Every read of a map is an operation on the mathematical map `mapContents(m)`. As neither the case
  * distinction on `nil` nor the one on the presence of a key occurs in the encoding of an
  * expression, map operations are valid Viper triggers.
  */
class MapEncoding extends LeafTypeEncoding {
  import viper.gobra.translator.util.TypePatterns._

  /**
    * Translates a type into a Viper type.
    * Both Exclusive and Shared maps are encoded as vpr.Ref because nil is an admissible value for maps
    */
  override def typ(ctx: Context): in.Type ==> vpr.Type = {
    case ctx.Map(_, _) / Exclusive => mapType
    case ctx.Map(_, _) / Shared => vpr.Ref
  }

  private val mapType: vpr.Type = vpr.Ref

  /**
    * Encodes expressions as values that do not occupy some identifiable location in memory.
    * R[ nil(map[K]V°) ] -> null
    * R[ dflt(map[K]V°) ] -> null
    * R[ len(e: map[K]V) ] -> |mapContents([ e ])|
    * R[ (e: map[K]V)[idx] ] -> assert(isComparable([ idx ])); mapLookup(mapContents([ e ]), [ idx ])
    * R[ k in (e: map[K]V) ] -> assert(isComparable([ k ])); [ k ] in domain(mapContents([ e ]))
    * R[ keySet(e: map[K]V) ] -> domain(mapContents([ e ]))
    * R[ valueSet(e: map[K]V) ] -> range(mapContents([ e ]))
    * R[ dict(e: map[K]V) ] -> mapContents([ e ])
    */
  override def expression(ctx: Context): in.Expr ==> CodeWriter[vpr.Exp] = {
    default(super.expression(ctx)) {
      case (exp: in.DfltVal) :: ctx.Map(_, _) / Exclusive => unit(withSrc(vpr.NullLit(), exp))

      case (exp: in.NilLit) :: ctx.Map(_, _) / Exclusive => unit(withSrc(vpr.NullLit(), exp))

      case l@in.Length(m :: ctx.Map(keys, values)) =>
        for { contents <- mapContents(m, keys, values)(l)(ctx) } yield withSrc(vpr.MapCardinality(contents), l)

      case l@in.IndexedExp(_ :: ctx.Map(_, _), idx, _) =>
        for {
          isComp <- checkKeyComparability(idx)(ctx)
          lookup <- mapLookup(l)(ctx)
          res <- assert(isComp, lookup, comparabilityErrorT)(ctx)
        } yield res

      case l@in.Contains(key, _ :: ctx.Map(_, _)) =>
        for {
          isComp <- checkKeyComparability(key)(ctx)
          contains <- mapContains(l)(ctx)
          res <- assert(isComp, contains, comparabilityErrorT)(ctx)
        } yield res

      case k@in.MapKeys(m :: ctx.Map(keys, values), _) =>
        for { contents <- mapContents(m, keys, values)(k)(ctx) } yield withSrc(vpr.MapDomain(contents), k)

      case v@in.MapValues(m :: ctx.Map(keys, values), _) =>
        for { contents <- mapContents(m, keys, values)(v)(ctx) } yield withSrc(vpr.MapRange(contents), v)

      case c@in.MapConversion(m :: ctx.Map(keys, values)) =>
        mapContents(m, keys, values)(c)(ctx)
    }
  }

  /**
    * Encodes expressions when they occur as the top-level expression in a trigger. The resulting
    * terms are the same as the ones generated by [[expression]], but without the check that keys are
    * comparable, which is not admissible in a trigger. All other map operations are encoded as usual.
    *   { m[i] } -> { mapLookup(mapContents([ m ]), [ i ]) }
    *   { k in m } -> { [ k ] in domain(mapContents([ m ])) }
    */
  override def triggerExpr(ctx: Context): in.TriggerExpr ==> CodeWriter[vpr.Exp] = {
    default(super.triggerExpr(ctx)) {
      case l@in.IndexedExp(_ :: ctx.Map(_, _), _, _) => mapLookup(l)(ctx)
      case l@in.Contains(_, _ :: ctx.Map(_, _)) => mapContains(l)(ctx)
    }
  }

  /**
    * Encodes statements.
    *  [r := make(map[K]V, n)] ->
    *     exhale 0 <= [n]
    *     var a Ref
    *     a := allocMap()
    *     [r] := a
    *
    *  [v, ok := m[idx]] ->
    *     assert isComparable([ idx ])
    *     var res [V]
    *     var ok' Bool
    *     ok' := [ idx ] in domain(mapContents([ m ]))
    *     res := mapLookup(mapContents([ m ]), [ idx ])
    *     [v] := res
    *     [ok] := ok'
    *
    *  [r := map[K]V { k1: v1, ..., kn: vn }] ->
    *     assert isComparable([ ki ]), for all i
    *     assert |Set([ k1 ], ..., [ kn ])| == |Seq([ k1 ], ..., [ kn ])| // keys are distinct
    *     var a Ref
    *     a := allocMapLit(Map([ k1 ] := [ v1 ], ..., [ kn ] := [ vn ]))
    *     [r] := a
    */
  override def statement(ctx: Context): in.Stmt ==> CodeWriter[vpr.Stmt] = {
    def goE(x: in.Expr): CodeWriter[vpr.Exp] = ctx.expression(x)

    default(super.statement(ctx)) {
      case makeStmt@in.MakeMap(target, t@in.MapT(keys, values, _), makeArg) =>
        val (pos, info, errT) = makeStmt.vprMeta

        // Runtime check asserting 0 <= [n]
        val runtimeCheck = makeArg.toVector map { n =>
          for {
            nVpr <- goE(n)
            runtimeCheckExp = vpr.LeCmp(vpr.IntLit(0)(pos, info, errT), nVpr)(pos, info, errT)
          } yield vpr.Exhale(runtimeCheckExp)(pos, info, errT)
        }

        seqn(
          for {
            checks <- sequence(runtimeCheck)
            _ <- write(checks: _*)
            _ <- if (checks.nonEmpty) errorT {
              case e@err.ExhaleFailed(Source(info), _, _) if e.causedBy(checks(0)) =>
                MapMakePreconditionError(info)
            } else unit(())

            mapVar = in.LocalVar(ctx.freshNames.next(), t.withAddressability(Exclusive))(makeStmt.info)
            vMapVar = ctx.variable(mapVar)
            _ <- local(vMapVar)
            _ <- write(vpr.MethodCall(members(keys, values)(ctx).alloc, Seq.empty, Seq(vMapVar.localVar))(pos, info, errT))
            ass <- ctx.assignment(in.Assignee.Var(target), mapVar)(makeStmt)
          } yield ass
        )

      case l@in.SafeMapLookup(resTarget, successTarget, indexedExp@in.IndexedExp(m :: ctx.Map(_, _), idx, _)) =>
        val (pos, info, errT) = l.vprMeta
        val res = in.LocalVar(ctx.freshNames.next(), indexedExp.typ.withAddressability(Addressability.Exclusive))(l.info)
        val vprRes = ctx.variable(res)
        val ok = in.LocalVar(ctx.freshNames.next(), in.BoolT(Addressability.Exclusive))(l.info)
        val vprOk = ctx.variable(ok)

        seqn(
          for {
            _ <- local(vprRes)
            _ <- local(vprOk)

            isComp <- checkKeyComparability(idx)(ctx)
            _ <- assert(isComp, comparabilityErrorT) // key must be comparable
            contains <- mapContains(in.Contains(idx, m)(indexedExp.info))(ctx)
            _ <- write(vpr.LocalVarAssign(vprOk.localVar, contains)(pos, info, errT))
            lookup <- mapLookup(indexedExp)(ctx)
            _ <- write(vpr.LocalVarAssign(vprRes.localVar, lookup)(pos, info, errT))

            resAss <- ctx.assignment(in.Assignee.Var(resTarget), res)(l)
            _ <- write(resAss)

            okAss <- ctx.assignment(in.Assignee.Var(successTarget), ok)(l)
          } yield okAss
        )

      case lit: in.NewMapLit =>
        val (pos, info, errT) = lit.vprMeta
        val res = in.LocalVar(ctx.freshNames.next(), lit.typ.withAddressability(Exclusive))(lit.info)
        val vRes = ctx.variable(res)
        val mapMembers = members(lit.keys, lit.values)(ctx)

        seqn(
          for {
            maplets <- sequence(lit.entries.toVector.map {
              case (key, value) => for {
                k <- goE(key)
                isCompKey <- checkKeyComparability(key)(ctx)
                _ <- assert(isCompKey, comparabilityErrorT) // key must be comparable
                v <- goE(value)
              } yield vpr.Maplet(k, v)(pos, info, errT)
            })

            _ <- local(vRes)
            _ <- if (maplets.isEmpty) {
              // silver assumes that the argument of ExplicitMap is not empty
              write(vpr.MethodCall(mapMembers.alloc, Seq.empty, Seq(vRes.localVar))(pos, info, errT))
            } else {
              val keySeq = maplets map (_.key)
              // checks whether all keys are distinct
              val checkAllDiffKeys = vpr.EqCmp(
                vpr.AnySetCardinality(vpr.ExplicitSet(keySeq)(pos, info, errT))(pos, info, errT),
                vpr.SeqLength(vpr.ExplicitSeq(keySeq)(pos, info, errT))(pos, info, errT)
              )(pos, info, errT)
              val contents = vpr.ExplicitMap(maplets)(pos, info, errT)
              for {
                _ <- assert(checkAllDiffKeys, repeatedKeyErrorT)
                _ <- write(vpr.MethodCall(mapMembers.allocLit, Seq(contents), Seq(vRes.localVar))(pos, info, errT))
              } yield ()
            }
            ass <- ctx.assignment(in.Assignee.Var(lit.target), res)(lit)
          } yield ass
        )
    }
  }

  /**
    * Encodes whether a value is comparable or not.
    */
  override def isComparable(ctx: Context): in.Expr ==> Either[Boolean, CodeWriter[vpr.Exp]] = {
    case _ :: ctx.Map(_, _) => Left[Boolean, CodeWriter[vpr.Exp]](false)
  }

  /**
    * Encodes an assignment.
    * [ mapExp[idx] = newVal ] ->
    *     assert isComparable([ idx ])
    *     updateMap([ mapExp ], [ idx ], [ newVal ])
    */
  override def assignment(ctx: Context): (in.Assignee, in.Expr, in.Node) ==> CodeWriter[vpr.Stmt] = {

    default(super.assignment(ctx)) {
      case (in.Assignee(in.IndexedExp(m :: ctx.Map(keys, values), idx, _)), rhs, src) =>
        val (pos, info, errT) = src.vprMeta
        seqn(
          for {
            isCompKey <- checkKeyComparability(idx)(ctx)
            _ <- assert(isCompKey, comparabilityErrorT) // key must be comparable
            vRhs <- ctx.expression(rhs)
            vIdx <- ctx.expression(idx)
            vMap <- ctx.expression(m)
            call = vpr.MethodCall(members(keys, values)(ctx).update, Seq(vMap, vIdx, vRhs), Seq.empty)(pos, info, errT)
            _ <- errorT {
              case e@err.PreconditionInCallFalse(Source(info), _, _) if e causedBy call =>
                InsufficientPermissionToMapError(info)
            }
          } yield call
        )
    }
  }

  /**
    * Encodes assertions.
    * [acc(m: map[K]V, perm)] -> acc([m].underlyingMapField, [perm])
    */
  override def assertion(ctx: Context): in.Assertion ==> CodeWriter[vpr.Exp] = {
    def goE(x: in.Expr): CodeWriter[vpr.Exp] = ctx.expression(x)

    default(super.assertion(ctx)) {
      case n@in.Access(in.Accessible.ExprAccess(exp :: ctx.Map(keys, values)), perm) =>
        val (pos, info, errT) = n.vprMeta
        for {
          vE <- goE(exp)
          vP <- goE(perm)
        } yield vpr.FieldAccessPredicate(
          vpr.FieldAccess(vE, members(keys, values)(ctx).field)(pos, info, errT),
          Some(vP)
        )(pos, info, errT)
    }
  }

  override def finalize(addMemberFn: vpr.Member => Unit): Unit = {
    membersGenerator.finalize(addMemberFn)
  }

  /** Builds the expression `mapContents([ m ])`. */
  private def mapContents(m: in.Expr, keys: in.Type, values: in.Type)(src: in.Node)(ctx: Context): CodeWriter[vpr.Exp] = {
    val (pos, info, errT) = src.vprMeta
    for {
      vMap <- ctx.expression(m)
      app = vpr.FuncApp(members(keys, values)(ctx).contents, Seq(vMap))(pos, info, errT)
      // the precondition can only fail due to insufficient permission to the map
      _ <- errorT {
        case e@err.PreconditionInAppFalse(Source(info), _, _) if e causedBy app =>
          InsufficientPermissionToMapError(info)
      }
    } yield app
  }

  /** Builds the expression `mapLookup(mapContents([ m ]), [ idx ])` for a lookup `m[idx]`. */
  private def mapLookup(l: in.IndexedExp)(ctx: Context): CodeWriter[vpr.Exp] = l match {
    case in.IndexedExp(m :: ctx.Map(keys, values), idx, _) =>
      val (pos, info, errT) = l.vprMeta
      for {
        contents <- mapContents(m, keys, values)(l)(ctx)
        vIdx <- ctx.expression(idx)
      } yield vpr.DomainFuncApp(members(keys, values)(ctx).lookup, Seq(contents, vIdx), Map.empty)(pos, info, errT)
    case _ => Violation.violation(s"expected a map lookup, but got $l")
  }

  /** Builds the expression `[ key ] in domain(mapContents([ m ]))` for a membership test `key in m`. */
  private def mapContains(c: in.Contains)(ctx: Context): CodeWriter[vpr.Exp] = c match {
    case in.Contains(key, m :: ctx.Map(keys, values)) =>
      for {
        contents <- mapContents(m, keys, values)(c)(ctx)
        vKey <- ctx.expression(key)
      } yield withSrc(vpr.AnySetContains(vKey, withSrc(vpr.MapDomain(contents), c)), c)
    case _ => Violation.violation(s"expected a map membership test, but got $c")
  }

  /** The members generated for a pair of a key and a value type. See the documentation of this class. */
  private case class MapMembers(
                                 field: vpr.Field,
                                 contents: vpr.Function,
                                 alloc: vpr.Method,
                                 allocLit: vpr.Method,
                                 update: vpr.Method,
                                 lookup: vpr.DomainFunc,
                               )

  private def members(keys: in.Type, values: in.Type)(ctx: Context): MapMembers = {
    val suffix = s"${Names.serializeType(keys)}$$${Names.serializeType(values)}"
    val dflt = pure(ctx.expression(in.DfltVal(values)(Source.Parser.Internal)))(ctx).res
    membersGenerator((suffix, ctx.typ(keys), ctx.typ(values), dflt))
  }

  private val membersGenerator: PrimitiveGenerator.PrimitiveGenerator[(String, vpr.Type, vpr.Type, vpr.Exp), MapMembers] =
    PrimitiveGenerator.simpleGenerator { case (suffix, keyT, valueT, dflt) =>
      // `$` does not occur in Go identifiers. Thus, the names cannot clash with user-defined ones.
      def name(prefix: String): String = s"$prefix$$$suffix"

      val contentsT = vpr.MapType(keyT, valueT)
      val emptyMap = vpr.EmptyMap(keyT, valueT)()
      val field = vpr.Field(name("underlyingMapField"), contentsT)()
      val m = vpr.LocalVarDecl("m", mapType)()
      val res = vpr.LocalVarDecl("res", mapType)()
      val d = vpr.LocalVarDecl("d", contentsT)()
      val k = vpr.LocalVarDecl("k", keyT)()
      val j = vpr.LocalVarDecl("j", keyT)()
      val v = vpr.LocalVarDecl("v", valueT)()

      def fieldOf(x: vpr.LocalVarDecl): vpr.FieldAccess = vpr.FieldAccess(x.localVar, field)()
      def access(x: vpr.LocalVarDecl, perm: vpr.Exp): vpr.Exp = vpr.FieldAccessPredicate(fieldOf(x), Some(perm))()
      def terminates: vpr.Exp =
        synthesized(termination.DecreasesWildcard(None))("This member is assumed to terminate")

      val contents = vpr.Function(
        name = name("mapContents"),
        formalArgs = Seq(m),
        typ = contentsT,
        pres = Seq(
          vpr.Implies(vpr.NeCmp(m.localVar, vpr.NullLit()())(), access(m, vpr.WildcardPerm()()))(),
          terminates
        ),
        posts = Seq.empty,
        body = Some(vpr.CondExp(vpr.EqCmp(m.localVar, vpr.NullLit()())(), emptyMap, fieldOf(m))())
      )()
      def contentsOf(x: vpr.LocalVarDecl): vpr.Exp = vpr.FuncApp(contents, Seq(x.localVar))()

      def allocMethod(prefix: String, args: Seq[vpr.LocalVarDecl], initial: vpr.Exp): vpr.Method = vpr.Method(
        name = name(prefix),
        formalArgs = args,
        formalReturns = Seq(res),
        pres = Seq(terminates),
        posts = Seq(access(res, vpr.FullPerm()()), vpr.EqCmp(contentsOf(res), initial)()),
        body = None
      )()
      val alloc = allocMethod("allocMap", Seq.empty, emptyMap)
      val allocLit = allocMethod("allocMapLit", Seq(d), d.localVar)

      val update = vpr.Method(
        name = name("updateMap"),
        formalArgs = Seq(m, k, v),
        formalReturns = Seq.empty,
        pres = Seq(access(m, vpr.FullPerm()()), terminates),
        posts = Seq(
          access(m, vpr.FullPerm()()),
          vpr.EqCmp(contentsOf(m), vpr.MapUpdate(vpr.Old(contentsOf(m))(), k.localVar, v.localVar)())()
        ),
        body = None
      )()

      val domainName = name("MapLookup")
      val lookup = vpr.DomainFunc(name("mapLookup"), Seq(d, k), valueT)(domainName = domainName)
      def lookupApp(contents: vpr.Exp, key: vpr.Exp): vpr.Exp =
        vpr.DomainFuncApp(lookup, Seq(contents, key), Map.empty)()
      val rawLookup = vpr.MapLookup(d.localVar, k.localVar)()
      val updated = vpr.MapUpdate(d.localVar, k.localVar, v.localVar)()

      val lookupDefinition = vpr.NamedDomainAxiom(
        name = name("mapLookupDefinition"),
        exp = vpr.Forall(
          Seq(d, k),
          // The second trigger introduces `mapLookup` terms for the lookups performed by Viper's own
          // axioms, e.g., for the key that is the witness of a value being in the range of a map.
          Seq(vpr.Trigger(Seq(lookupApp(d.localVar, k.localVar)))(), vpr.Trigger(Seq(rawLookup))()),
          vpr.EqCmp(
            lookupApp(d.localVar, k.localVar),
            vpr.CondExp(vpr.AnySetContains(k.localVar, vpr.MapDomain(d.localVar)())(), rawLookup, dflt)()
          )()
        )()
      )(domainName = domainName)

      // This axiom follows from the definition but is necessary to relate the lookups performed
      // after an update to the ones performed before.
      val lookupUpdate = vpr.NamedDomainAxiom(
        name = name("mapLookupUpdate"),
        exp = vpr.Forall(
          Seq(d, k, v, j),
          Seq(vpr.Trigger(Seq(lookupApp(updated, j.localVar)))()),
          vpr.EqCmp(
            lookupApp(updated, j.localVar),
            vpr.CondExp(vpr.EqCmp(j.localVar, k.localVar)(), v.localVar, lookupApp(d.localVar, j.localVar))()
          )()
        )()
      )(domainName = domainName)

      val domain = vpr.Domain(domainName, Seq(lookup), Seq(lookupDefinition, lookupUpdate))()

      (
        MapMembers(field, contents, alloc, allocLit, update, lookup),
        Vector(field, contents, alloc, allocLit, update, domain)
      )
    }
}

object MapEncoding {
  protected[maps] def checkKeyComparability(key: in.Expr)(ctx: Context): CodeWriter[vpr.Exp] = {
    val isComp = ctx.isComparable(key)
    val (pos, info, errT) = key.vprMeta

    isComp match {
      case Left(false) => unit[vpr.Exp](vpr.FalseLit()(pos, info, errT))
      case Left(true) => unit[vpr.Exp](vpr.TrueLit()(pos, info, errT))
      case Right(compExp) => compExp
    }
  }

  protected[maps] val comparabilityErrorT: (Source.Verifier.Info, ErrorReason) => VerificationError = {
    case (info, AssertionFalse(_)) => AssertError(info) dueTo KeyNotComparableReason(info)
    case _ => Violation.violation("unexpected case reached")
  }

  protected[maps] val repeatedKeyErrorT: (Source.Verifier.Info, ErrorReason) => VerificationError = {
    case (info, AssertionFalse(_)) => AssertError(info) dueTo RepeatedMapKeyReason(info)
    case _ => Violation.violation("unexpected case reached")
  }
}
