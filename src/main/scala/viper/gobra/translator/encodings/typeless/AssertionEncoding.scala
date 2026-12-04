// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2020 ETH Zurich.

package viper.gobra.translator.encodings.typeless

import org.bitbucket.inkytonik.kiama.==>
import viper.gobra.ast.{internal => in}
import viper.gobra.frontend.Config
import viper.gobra.reporting.{AssertByContraBodyError, AssertByError, AssertByProofBodyError, AssignSuchThatError, AssignSuchThatNoWitnessError}
import viper.gobra.theory.Addressability
import viper.gobra.reporting.Source
import viper.gobra.translator.util.TypePatterns._
import viper.gobra.translator.encodings.combinators.Encoding
import viper.gobra.translator.context.Context
import viper.gobra.translator.util.ViperWriter.CodeWriter
import viper.gobra.util.Violation
import viper.gobra.translator.util.{ViperUtil => vu}
import viper.silver.{ast => vpr}
import viper.silver.plugin.standard.{refute => vprrefute}
import viper.silver.plugin.sif._

class AssertionEncoding(config: Config) extends Encoding {

  import viper.gobra.translator.util.ViperWriter.{CodeLevel => cl}
  import cl._

  override def expression(ctx: Context): in.Expr ==> CodeWriter[vpr.Exp] = {
    case n@ in.Old(op) => for { o <- ctx.expression(op)} yield withSrc(vpr.Old(o), n)
    case n@ in.LabeledOld(l, op) => for {o <- ctx.expression(op)} yield withSrc(vpr.LabelledOld(o, l.name), n)

    case n@ in.Negation(op) => for{o <- ctx.expression(op)} yield withSrc(vpr.Not(o), n)

    case n@ in.And(l, r) => for {vl <- ctx.expression(l); vr <- ctx.expression(r)} yield withSrc(vpr.And(vl, vr), n)
    case n@ in.Or(l, r) => for {vl <- ctx.expression(l); vr <- ctx.expression(r)} yield withSrc(vpr.Or(vl, vr), n)

    case n@ in.Conditional(cond, thn, els, _) =>
      for {
        vcond <- ctx.expression(cond)
        vthn <- ctx.expression(thn)
        vels <- ctx.expression(els)
      } yield withSrc(vpr.CondExp(vcond, vthn, vels), n)

    case n@ in.PureForall(vars, triggers, body) =>
      val (pos, info, errT) = n.vprMeta
      for {
        (newVars, newTriggers, newBody) <- quantifier(vars, triggers, body)(ctx)
        newForall = vpr.Forall(newVars, newTriggers, newBody)(pos, info, errT).autoTrigger
      } yield newForall.check match {
        case Seq() => newForall
        case errors => Violation.violation(s"invalid trigger pattern (${errors.head.readableMessage})")
      }

    case n@ in.Exists(vars, triggers, body) =>
      val (pos, info, errT) = n.vprMeta
      for {
        (newVars, newTriggers, newBody) <- quantifier(vars, triggers, body)(ctx)
        newExists =  vpr.Exists(newVars, newTriggers, newBody)(pos, info, errT).autoTrigger
      } yield newExists.check match {
        case Seq() => newExists
        case errors => Violation.violation(s"invalid trigger pattern (${errors.head.readableMessage})")
      }

    case let: in.PureLet =>
      for {
        exp <- ctx.expression(let.in)
        l = ctx.variable(let.left)
        r <- ctx.expression(let.right)
      } yield withSrc(vpr.Let(l, r, exp), let)

    case as: in.Asserting =>
      for {
        a <- ctx.assertion(as.assertion)
        // `pure` folds any auxiliary (pure) code emitted while encoding the body
        // into the body expression itself, keeping it inside the `vpr.Asserting`
        // node so that `e2` is sequenced *after* `e1`. In practice, this is
        // a defensive strategy (mirroring `unfolding`'s encoding) that is
        // not strictly necessary at the moment.
        e <- pure(ctx.expression(as.in))(ctx)
      } yield withSrc(vpr.Asserting(a, e), as)

    // When hyperMode is disabled, the definitions of relational operators become trivial for a single execution
    case n: in.Low if !config.hyperMode =>
      // in a single execution, every expression is trivially low
      unit(withSrc(vpr.TrueLit(), n))
    case n: in.LowContext if !config.hyperMode => unit(withSrc(vpr.TrueLit(), n))
    case n: in.Rel if !config.hyperMode =>
      // TODO: in the future, allow reading values in execution 0
      Violation.violation(s"rel expressions are only supported in hyper mode, but got $n")
    case n@ in.Low(e) =>
      lowByComponents(e, n.info)(ctx) match {
        case Some(split) => ctx.expression(split)
        case None => for {arg <- ctx.expression(e) } yield withSrc(SIFLowExp(arg), n)
      }
    case n: in.LowContext => unit(withSrc(SIFLowEventExp(), n))
    case n@ in.Rel(e, i) => for {
      ve <- ctx.expression(e)
      vi <- ctx.expression(i)
    } yield withSrc(SIFRelExp(ve, vi.asInstanceOf[vpr.IntLit]), n)
  }

  /**
    * `low(e)` states that `e` has the same value in all executions, i.e., that the values are equal in the sense of Go's
    * `==`. For structs and arrays, this is component-wise equality, which does not follow from the equality of their
    * Viper encodings (e.g., the encoding of arrays lacks extensionality). Hence, `low(e)` is split into the lowness
    * of the fields of a struct and of the elements of an array. Returns `None` if `e` has no such type.
    */
  private def lowByComponents(e: in.Expr, info: Source.Parser.Info)(ctx: Context): Option[in.Expr] = {
    def go(e: in.Expr): in.Expr = lowByComponents(e, info)(ctx).getOrElse(in.Low(e)(info))
    underlyingType(e.typ)(ctx) match {
      case in.StructT(fields, _, _) =>
        Some(fields.map(f => go(in.FieldRef(e, f)(info))).reduceOption[in.Expr](in.And(_, _)(info)).getOrElse(in.BoolLit(b = true)(info)))
      case t: in.ArrayT =>
        val idx = in.BoundVar(ctx.freshNames.next(), in.IntT(Addressability.Exclusive))(info)
        val elem = in.IndexedExp(e, idx, t)(info)
        val inRange = in.And(in.AtMostCmp(in.IntLit(0)(info), idx)(info), in.LessCmp(idx, in.IntLit(t.length)(info))(info))(info)
        Some(in.PureForall(Vector(idx), Vector(in.Trigger(Vector(elem))(info)), in.Or(in.Negation(inRange)(info), go(elem))(info))(info))
      case _ => None
    }
  }

  override def assertion(ctx: Context): in.Assertion ==> CodeWriter[vpr.Exp] = {
    case n@ in.SepAnd(l, r) => for {vl <- ctx.assertion(l); vr <- ctx.assertion(r)} yield withSrc(vpr.And(vl, vr), n)
    case in.ExprAssertion(e) => ctx.expression(e)
    case n@ in.Let(left, right, op) =>
      for {
        exp <- ctx.assertion(op)
        r <- ctx.expression(right)
        l = ctx.variable(left)
      } yield withSrc(vpr.Let(l, r, exp), n)
    case n@ in.MagicWand(l, r) => for {vl <- ctx.assertion(l); vr <- ctx.assertion(r)} yield withSrc(vpr.MagicWand(vl, vr), n)
    case n@ in.Implication(l, r) => for {vl <- ctx.expression(l); vr <- ctx.assertion(r)} yield withSrc(vpr.Implies(vl, vr), n)

    case n@ in.SepForall(vars, triggers, body) =>
      val newVars = vars map ctx.variable
      val (pos, info, errT) = n.vprMeta
      for {
        newTriggers <- sequence(triggers map (trigger(_)(ctx)))
        newBody <- pure(ctx.assertion(body))(ctx)
        newForall = vpr.Forall(newVars, newTriggers, newBody)(pos, info, errT)
        desugaredForall = vpr.utility.QuantifiedPermissions.desugarSourceQuantifiedPermissionSyntax(newForall)
        triggeredForall = desugaredForall map autoTriggerDesugared
        reducedForall = triggeredForall.reduce[vpr.Exp] { (a, b) => vpr.And(a, b)(pos, info, errT) }
      } yield reducedForall
  }

  /** Adds triggers to the quantifiers produced by desugaring the quantified permission syntax.
    * Desugaring a quantified inhale-exhale assertion desugars the inhaling and the exhaling view
    * separately and wraps the resulting quantifiers in inhale-exhale assertions, which is why we
    * have to look through these wrappers.
    */
  private def autoTriggerDesugared(desugared: vpr.Exp): vpr.Exp = desugared match {
    case forall: vpr.Forall => forall.autoTrigger
    case n: vpr.InhaleExhaleExp =>
      vpr.InhaleExhaleExp(autoTriggerDesugared(n.in), autoTriggerDesugared(n.ex))(n.pos, n.info, n.errT)
    case other => other
  }

  override def statement(ctx: Context): in.Stmt ==> CodeWriter[vpr.Stmt] = {
    case n@ in.Assert(ass) => for {v <- ctx.assertion(ass)} yield withSrc(vpr.Assert(v), n)
    case n@ in.Refute(ass) => for {v <- ctx.assertion(ass)} yield withSrc(vprrefute.Refute(v), n)
    case n@ in.Assume(ass) => for {v <- ctx.assertion(ass)} yield withSrc(vpr.Assume(v), n) // Assumes are later rewritten
    case n@ in.Inhale(ass) => for {v <- ctx.assertion(ass)} yield withSrc(vpr.Inhale(v), n)
    case n@ in.Exhale(ass) => for {v <- ctx.assertion(ass)} yield withSrc(vpr.Exhale(v), n)

    case n@ in.AssignSuchThat(v, cond) =>
      // `var x T :| P` is encoded as
      //   assert exists x' : T :: P[x -> x']
      //   inhale P
      // The local variable `x` is already registered as a block-level Viper decl by the
      // desugarer (via `declare`), so it is in scope after the statement.
      // The existential carries `cond`'s source info so error messages show
      // just `P` rather than the whole `var x T :| P` statement.
      val (condPos, condInfo, condErrT) = cond.vprMeta
      val boundVar = in.BoundVar(v.id + "_B", v.typ.withAddressability(Addressability.boundVariable))(v.info)
      val renaming: Map[in.LocalVar, in.Node] = Map(v -> boundVar)
      val renamedCond = cond.replace(renaming)
      val condAss = in.ExprAssertion(cond)(n.info)
      val vprBoundVar = ctx.variable(boundVar)
      seqnUnits(Vector(for {
        vprBody <- ctx.expression(renamedCond)
        existsExpr = vpr.Exists(Seq(vprBoundVar), Seq.empty, vprBody)(condPos, condInfo, condErrT).autoTrigger
        condEnc <- ctx.assertion(condAss)
        _ <- assert(existsExpr,
          (info, _) => AssignSuchThatError(info) dueTo AssignSuchThatNoWitnessError(info)
        )
        _ <- write(withSrc(vpr.Inhale(condEnc), n))
      } yield ()))

    case n: in.AssertByProof =>
      // Dafny-style
      // assert P by { L }
      //    ~~>
      // if(*) { L; assert P; assume false }; assume P
      val nonDetChoice = in.LocalVar(ctx.freshNames.next(), in.BoolT(Addressability.exclusiveVariable))(n.info)
      for {
        _ <- cl.local(withSrc(vpr.LocalVarDecl(nonDetChoice.id, ctx.typ(nonDetChoice.typ)), n))
        cond <- ctx.assertion(in.ExprAssertion(nonDetChoice)(n.info))

        p <- ctx.assertion(n.ass)

        thenBranch <- seqnUnits(Vector(for {
          // L
          proof <- ctx.statement(n.proof)
          _ <- write(proof)

          // assert P
          _ <- assert(p,
            (info, _) => AssertByError(info) dueTo AssertByProofBodyError(info)
          )

          // assume false
          ass <- assume(withSrc(vpr.FalseLit(), n))
        } yield ass))

        ifStmt = withSrc(vpr.If(cond, thenBranch, withSrc(vu.nop, n)), n)
        assumeP = withSrc(vpr.Assume(p), n)
      } yield withSrc(vu.seqn(Vector(ifStmt, assumeP)), n)

    case n: in.AssertByContra =>
      // assert P by contra { L }
      //    ~~>
      // if (!P) { L; assert false }
      for {
        p <- ctx.assertion(n.ass)
        cond = withSrc(vpr.Not(p), n)

        thenBranch <- seqnUnits(Vector(for {
          // L
          proof <- ctx.statement(n.proof)
          _ <- write(proof)

          // assert false
          ass <- assert(withSrc(vpr.FalseLit(), n),
            (info, _) => AssertByError(info) dueTo AssertByContraBodyError(info)
          )
        } yield ass))
      } yield withSrc(vpr.If(cond, thenBranch, withSrc(vu.nop, n)), n)

    case n@ in.PackageWand(wand, blockOpt) =>
      val (pos, info, errT) = n.vprMeta
      for {
        v <- ctx.assertion(wand)
        w = v.asInstanceOf[vpr.MagicWand]
        s <- sequence(blockOpt.toVector.map(ctx.statement))
      } yield vpr.Package(w, vu.seqn(s)(pos, info, errT))(pos, info, errT)

    case n@ in.ApplyWand(wand) =>
      val (pos, info, errT) = n.vprMeta
      for {
        v <- ctx.assertion(wand)
        w = v.asInstanceOf[vpr.MagicWand]
      } yield vpr.Apply(w)(pos, info, errT)
  }

  def trigger(trigger: in.Trigger)(ctx: Context) : CodeWriter[vpr.Trigger] = {
    val (pos, info, errT) = trigger.vprMeta
    for { expr <- sequence(trigger.exprs map ctx.triggerExpr)}
      yield vpr.Trigger(expr)(pos, info, errT)
  }

  def quantifier(vars: Vector[in.BoundVar], triggers: Vector[in.Trigger], body: in.Expr)(ctx: Context) : CodeWriter[(Seq[vpr.LocalVarDecl], Seq[vpr.Trigger], vpr.Exp)] = {
    val newVars = vars map ctx.variable

    for {
      newTriggers <- sequence(triggers map (trigger(_)(ctx)))
      newBody <- ctx.expression(body)
    } yield (newVars, newTriggers, newBody)
  }
}
