// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast._
import viper.silver.ast.utility.Simplifier
import viper.silver.plugin.sif.{SIFExtendedTransformer, SIFLowEventExp, SIFLowExp}

import viper.silver.verifier.errors.Internal
import viper.silver.verifier.reasons.FeatureUnsupported

import scala.collection.mutable

/**
  * The product of Viper's information-flow (SIF) plugin, which supports branches on secrets, as a
  * [[ProductConstruction]]. It relates two executions. It overrides the SIF plugin only where hyperfunctions need it:
  *  - The activation is the SIF plugin's activation condition (`p1`, `p2`).
  *  - Relational atoms are evaluated in each active execution, like unary ones. (The SIF plugin evaluates them only
  *    where both executions are active, so there `!low(x)` holds vacuously where one execution is inactive.)
  *
  * @param p the program, prepared by [[HyperfuncsPreprocessing]]
  */
class ExtendedProduct(p: Program, config: HyperfuncsConfig) extends SIFExtendedTransformer with ProductConstruction {

  private val hyperFunctions: Map[String, Function] =
    p.functions.filter(f => HyperfuncsAnnotations.isHyperfunction(f.info)).map(f => f.name -> f).toMap

  private val encoding: HyperfuncEncoding = new HyperfuncEncoding(this, new Multiplicity(p, hyperFunctions.keySet),
    HyperfuncsAnnotations.executionParameters(p), config, NameTransformer.getUnusedName)

  private def isOwnRelational(e: Node): Boolean = encoding.isOwnRelational(e)

  /** The product of `p`. */
  def product(): Program = transform(p, enableTiming = false)

  //////////////////////////////// ProductConstruction ////////////////////////////////

  override def executions: Int = 2

  override def inExecution(e: Exp, i: Int, act: Seq[Exp]): Exp =
    if (i == 0) translateNormal(e, act(0), act(1)) else translatePrime(e, act(0), act(1))

  override def lowComparison(l: SIFLowExp, i: Int, j: Int, act: Seq[Exp]): Exp = {
    // two executions, so (0, 1) is the only pair
    require(i == 0 && j == 1, s"Expected executions 0 and 1, but got $i and $j")
    translateSIFLowExpComparison(l, act(0), act(1))
  }

  // variables other than the copied parameters are not renamed, so `oneValue` needs no handling
  override def inDefinition[T](params: Seq[LocalVarDecl], oneValue: Seq[String])
                              (body: Seq[Seq[LocalVarDecl]] => T): T = {
    val primedBefore = primedNames.clone()
    val primed = params.map { a =>
      val newName = NameTransformer.getUnusedName(a.name)
      primedNames.update(a.name, newName)
      a.copy(name = newName)(a.pos, a.info, a.errT)
    }
    try body(Seq(params, primed))
    finally {
      primedNames.clear()
      primedNames ++= primedBefore
    }
  }

  //////////////////////////////// Integration with the SIF plugin ////////////////////////////////

  /**
    * The SIF plugin's translation, with hyperfunctions translated afterwards:
    *  - the SIF plugin rejects relational assertions in functions, so it sees abstract stubs;
    *  - a hyperfunction needs the names of execution 1's fields and predicates, which the SIF plugin creates.
    */
  override def transform(p: Program, enableTiming: Boolean): Program = {
    require(p eq this.p, "ExtendedProduct translates only the program it was created for")
    val stubs = p.functions.map(f =>
      if (hyperFunctions.contains(f.name)) f.copy(pres = Seq.empty, posts = Seq.empty, body = None)(f.pos, f.info, f.errT) else f)
    val withNames = p.copy(functions = stubs)(p.pos, p.info, p.errT)
    val product = super.transform(withNames, enableTiming)
    NameTransformer.markUsed(p.collect { case d: Declaration => d.name })
    val functions = product.functions.map(f =>
      hyperFunctions.get(f.name).map(encoding.translateDefinition).getOrElse(f))
    val res = product.copy(functions = functions ++ encoding.auxiliaryFunctions)(product.pos, product.info, product.errT)
    Config.transformedProgramCallback.foreach(fn => fn(res))
    res
  }

  override def translateMethod(m: Method): Method =
    if (HyperfuncsAnnotations.isHyperfunction(m.info)) encoding.translateTerminationProof(m, translateToUnary)
    else super.translateMethod(m)

  override def isDirectlyUnary(e: Exp): Boolean = super.isDirectlyUnary(e) && !e.exists(isOwnRelational)

  // relational atoms are evaluated in each active execution, like unary ones
  override def translateSIFExp1(e: Exp, p1: Exp, p2: Exp): Exp = translateNormal(e, p1, p2)
  override def translateSIFExp2(e: Exp, p1: Exp, p2: Exp): Exp = translatePrime(e, p1, p2)

  /**
    * Translates the hyperfunction constructs in `e` with the encoding, and the rest with `base`.
    * The translated parts are hidden from `base` as [[HFHole]]s, so that `base` does not translate them again.
    */
  private def withOwn[T <: Exp](e: T, p1: Exp, p2: Exp)(base: T => T): T = {
    // the SIF plugin passes no activation (`null`) where relational expressions are not supported
    val act = for (a <- Option(p1); b <- Option(p2)) yield Seq(a, b)
    val table = mutable.ArrayBuffer.empty[Exp]
    val holed = e.transform {
      case x: Exp if isOwnRelational(x) =>
        table += (act match {
          case Some(a) => encoding.translateOwn(x, a)
          case None =>
            reportError(Internal(x, FeatureUnsupported(x, "Relational expressions are not supported in this position.")))
            x
        })
        HFHole(table.size - 1, x.typ)(x.pos)
    }
    val res = base(holed)
    if (table.isEmpty) res else res.transform { case h: HFHole if h.id < table.size => table(h.id) }
  }

  override def translateNormal[T <: Exp](e: T, p1: Exp, p2: Exp): T = withOwn(e, p1, p2)(super.translateNormal(_, p1, p2))

  override def translatePrime[T <: Exp](e: T, p1: Exp, p2: Exp): T = withOwn(e, p1, p2)(super.translatePrime(_, p1, p2))

  /**
    * A unary weakening of `e`: relational atoms become `true` in positive positions and `false` in negative ones.
    * (The SIF plugin replaces `low` by `true` everywhere, so `!low(x)` would become `false`.)
    */
  override def translateToUnary(e: Exp): Exp = Simplifier.simplify(weaken(e, positive = true))

  private def weaken(e: Exp, positive: Boolean): Exp = e match {
    case a@And(l, r) => And(weaken(l, positive), weaken(r, positive))(a.pos, a.info, a.errT)
    case o@Or(l, r) => Or(weaken(l, positive), weaken(r, positive))(o.pos, o.info, o.errT)
    case i@Implies(l, r) => Implies(weaken(l, !positive), weaken(r, positive))(i.pos, i.info, i.errT)
    case n@Not(x) => Not(weaken(x, !positive))(n.pos, n.info, n.errT)
    case c@CondExp(cond, t, f) if c.typ == Bool =>
      if (isRelationalAtom(cond)) {
        // either branch may be taken
        if (positive) Or(weaken(t, positive), weaken(f, positive))(c.pos, c.info, c.errT)
        else And(weaken(t, positive), weaken(f, positive))(c.pos, c.info, c.errT)
      } else CondExp(cond, weaken(t, positive), weaken(f, positive))(c.pos, c.info, c.errT)
    case u@Unfolding(acc, body) => Unfolding(acc, weaken(body, positive))(u.pos, u.info, u.errT)
    case q@Forall(vars, triggers, body) => Forall(vars, triggers, weaken(body, positive))(q.pos, q.info, q.errT)
    case q@Exists(vars, triggers, body) => Exists(vars, triggers, weaken(body, positive))(q.pos, q.info, q.errT)
    case a if a.typ == Bool && isRelationalAtom(a) => BoolLit(positive)(a.pos, a.info, a.errT)
    case _ => e
  }

  private def isRelationalAtom(e: Exp): Boolean = e.exists {
    case _: SIFLowExp | _: SIFLowEventExp => true
    case n => isOwnRelational(n)
  }

  override def translatePredLowFuncBody(e: Exp): Exp = e match {
    // a predicate's low function is used only where both executions are active
    case a if a.typ == Bool && !isConnective(a) && a.exists(isOwnRelational) =>
      val t = TrueLit()(a.pos)
      And(translateNormal(a, t, t), translatePrime(a, t, t))(a.pos, a.info, a.errT)
    case _ => super.translatePredLowFuncBody(e)
  }

  private def isConnective(e: Exp): Boolean = e match {
    case _: And | _: Or | _: Implies | _: Not => true
    case _ => false
  }
}
