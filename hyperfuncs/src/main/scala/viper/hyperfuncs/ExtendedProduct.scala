// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast._
import viper.silver.ast.utility.Simplifier
import viper.silver.plugin.sif.{SIFExtendedTransformer, SIFLowEventExp, SIFLowExp, SIFRelExp}
import viper.silver.verifier.errors.Internal
import viper.silver.verifier.reasons.{AssertionFalse, FeatureUnsupported}

import scala.collection.mutable

/**
  * The product of Viper's information-flow (SIF) plugin, which supports branches on secrets, with hyperfunctions.
  * It relates two executions and overrides the SIF plugin only where hyperfunctions need it.
  *
  * With `act` the activation (`p1`, `p2`, the SIF plugin's activation conditions):
  *  - `active(i)` is `act(i)`.
  *  - `rel(e, i)` is `asserting act(i) in e_i`, i.e., defined only if execution i is active.
  *  - `low(e)` relates the active executions. (The SIF plugin evaluates relational atoms only where both executions
  *    are active, so there `!low(x)` holds vacuously where one execution is inactive.)
  *  - A call passes the caller's activation. Arguments of inactive executions are placeholders.
  *  - In hyperfunction contracts and boolean bodies, an atom with one value is evaluated once; any other atom is
  *    lifted, i.e., must hold in each active execution.
  *  - Termination proofs stay unary; relational values become unconstrained values.
  *
  * @param p the program, prepared by [[HyperfuncsPreprocessing]]
  */
class ExtendedProduct(p: Program, config: HyperfuncsConfig) extends SIFExtendedTransformer {

  /** The number of executions. */
  val executions: Int = 2

  private val hyperFunctions: Map[String, Function] =
    p.functions.filter(f => HyperfuncsAnnotations.isHyperfunction(f.info)).map(f => f.name -> f).toMap

  private val multiplicity = new Multiplicity(p, hyperFunctions.keySet)

  private val signatures = new HyperfuncSignatures(HyperfuncsAnnotations.executionParameters(p))

  /** The product of `p`. */
  def product(): Program = transform(p, enableTiming = false)

  private def isOwnRelational(e: Node): Boolean = e match {
    case _: SIFRelExp | _: HFActiveExp => true
    case f: FuncApp => hyperFunctions.contains(f.funcname)
    case _ => false
  }

  /** `e` in execution `i`. */
  private def inExecution(e: Exp, i: Int, act: Seq[Exp]): Exp =
    if (i == 0) translateNormal(e, act(0), act(1)) else translatePrime(e, act(0), act(1))

  // constructors that drop trivially true activation conditions
  private def isTrue(e: Exp): Boolean = e.isInstanceOf[TrueLit]
  private def implies(c: Exp, e: Exp)(at: Exp): Exp = if (isTrue(c)) e else Implies(c, e)(at.pos, at.info, at.errT)
  private def cond(c: Exp, t: Exp, f: Exp)(at: Exp): Exp = if (isTrue(c)) t else CondExp(c, t, f)(at.pos, at.info, at.errT)

  //////////////////////////////// active, rel, low, calls ////////////////////////////////

  private def translateOwn(e: Exp, act: Seq[Exp]): Exp = e match {
    case r: SIFRelExp => translateRel(r, act)
    case a: HFActiveExp => activeOf(a.idx, act)
    case f: FuncApp => translateCall(f, act)
    case other => throw new IllegalArgumentException(s"Not a construct of hyperfunctions: $other")
  }

  /** Is execution `i` (an integer expression) active? */
  private def activeOf(i: Exp, act: Seq[Exp]): Exp = i match {
    case IntLit(n) if n >= 0 && n < act.size => act(n.toInt)
    case _ => CondExp(EqCmp(i, IntLit(0)(i.pos))(i.pos), act(0), act(1))(i.pos, i.info, i.errT)
  }

  private def translateRel(r: SIFRelExp, act: Seq[Exp]): Exp = {
    val i = r.i.i.toInt
    val value = inExecution(r.exp, i, act)
    if (isTrue(act(i))) value else Asserting(activeCondition(act(i), i, r), value)(r.pos, r.info, r.errT)
  }

  /** The check that execution `i` is active. Its failure reads "Assertion active(i) might not hold" by default. */
  private def activeCondition(cond: Exp, i: Int, at: Node with Infoed with Positioned): Exp =
    config.activeConditionInfo(at, i) match {
      case NoInfo =>
        val shown = HFActiveExp(IntLit(i)(at.pos))(at.pos)
        EqCmp(cond, TrueLit()(at.pos))(at.pos, NoInfo, ReTrafo({ case AssertionFalse(_) => AssertionFalse(shown) }))
      case info => EqCmp(cond, TrueLit()(at.pos))(at.pos, info, NoTrafos)
    }

  /** `low(e)` over the active executions. */
  private def translateLow(l: SIFLowExp, act: Seq[Exp]): Exp = {
    val comparison = translateSIFLowExpComparison(l, act(0), act(1))
    if (act.forall(isTrue)) comparison else Implies(And(act(0), act(1))(), comparison)(l.pos, l.info, l.errT)
  }

  /** Placeholder functions for the parameter types of hyperfunctions that have no literal. Created up front. */
  private val placeholderFunctions: Map[Type, Function] =
    hyperFunctions.values.flatMap(_.formalArgs.map(_.typ)).toSeq.distinct.filter(literal(_).isEmpty)
      .map(t => t -> Function(NameTransformer.getUnusedName("hf_placeholder"), Seq.empty, t, Seq.empty, Seq.empty, None)())
      .toMap

  private def literal(t: Type): Option[Exp] = t match {
    case Int => Some(IntLit(0)())
    case Bool => Some(FalseLit()())
    case Ref => Some(NullLit()())
    case Perm => Some(NoPerm()())
    case SeqType(e) => Some(EmptySeq(e)())
    case SetType(e) => Some(EmptySet(e)())
    case MultisetType(e) => Some(EmptyMultiset(e)())
    case MapType(k, v) => Some(EmptyMap(k, v)())
    case _ => None
  }

  private def placeholder(t: Type): Exp = literal(t).getOrElse(FuncApp(placeholderFunctions(t), Seq.empty)())

  /** A call passes the caller's activation; the arguments of inactive executions are placeholders. */
  private def translateCall(f: FuncApp, act: Seq[Exp]): Exp =
    signatures.call(f, act, executions, inExecution(_, 0, act), (a, i) =>
      if (isTrue(act(i))) inExecution(a, i, act)
      else CondExp(act(i), inExecution(a, i, act), placeholder(a.typ))(a.pos, a.info, a.errT))

  //////////////////////////////// Hyperfunction definitions ////////////////////////////////

  /** `H(x̄)` becomes `H(a₀, a₁, ē, x̄₀, x̄₁)`; execution 1 reads the copies of the parameters. */
  private def translateDefinition(f: Function): Function = {
    val flags = (0 until executions).map(i => LocalVarDecl(NameTransformer.getUnusedName(s"act$i"), Bool)())
    val params = signatures.parameters(f, flags, executions, (x, i) =>
      if (i == 0) x else x.copy(name = NameTransformer.getUnusedName(x.name))(x.pos, x.info, x.errT))
    val act = flags.map(_.localVar)
    val primedBefore = primedNames.clone()
    params.copies(0).zip(params.copies(1)).foreach { case (x, x1) => primedNames.update(x.name, x1.name) }
    try {
      def assertion(e: Exp): Exp = hyperAssertion(e, act, params.oneValue)
      // No implicit preconditions: reading an inactive execution fails Viper's well-definedness check.
      f.copy(formalArgs = params.all, pres = f.pres.map(assertion), posts = f.posts.map(assertion),
        body = f.body.map(b => if (b.typ == Bool) assertion(b) else hyperValue(b, act, params.oneValue)))(
        f.pos, HyperfuncsAnnotations.withoutHyperfunctionAnnotations(f.info), f.errT)
    } finally {
      primedNames.clear()
      primedNames ++= primedBefore
    }
  }

  /**
    * A hyperfunction's contract or boolean body. `oneValue` are the variables with one value for all executions.
    *  - An atom with one value is evaluated once.
    *  - Any other atom is lifted: it must hold in each active execution.
    */
  private def hyperAssertion(e: Exp, act: Seq[Exp], oneValue: Set[String]): Exp = {
    def rec(x: Exp): Exp = hyperAssertion(x, act, oneValue)
    def relational(x: Exp): Boolean = multiplicity.isRelational(x)
    e match {
      case a@And(l, r) => And(rec(l), rec(r))(a.pos, a.info, a.errT)
      case o@Or(l, r) if relational(o) => Or(rec(l), rec(r))(o.pos, o.info, o.errT)
      case i@Implies(l, r) if relational(i) => Implies(rec(l), rec(r))(i.pos, i.info, i.errT)
      case n@Not(x) if relational(n) => Not(rec(x))(n.pos, n.info, n.errT)
      case c@CondExp(cnd, t, f) if relational(c) => CondExp(rec(cnd), rec(t), rec(f))(c.pos, c.info, c.errT)
      case l: SIFLowExp => translateLow(l, act)
      case q@Forall(vars, triggers, body) if relational(q) =>
        val newTriggers = triggers.flatMap(t => (0 until executions).map(i =>
          Trigger(t.exps.map(x => inExecution(x, i, act)))(t.pos, t.info, t.errT))).distinct
        Forall(vars, newTriggers, hyperAssertion(body, act, oneValue ++ vars.map(_.name)))(q.pos, q.info, q.errT)
      case q@Exists(vars, triggers, body) if relational(q) =>
        Exists(vars, triggers, hyperAssertion(body, act, oneValue ++ vars.map(_.name)))(q.pos, q.info, q.errT)
      case u@Unfolding(pap: PredicateAccessPredicate, body) if relational(body) =>
        unfoldInEach(u, pap, rec(body), act)
      case e if relational(e) && multiplicity.hasOneValue(e, oneValue) =>
        inExecution(e, 0, act)
      case e =>
        (0 until executions).map(i => implies(act(i), inExecution(e, i, act))(e))
          .reduceLeft((a, b) => And(a, b)(e.pos, e.info, e.errT))
    }
  }

  /** A non-boolean hyperfunction body. It has one value for all executions. */
  private def hyperValue(e: Exp, act: Seq[Exp], oneValue: Set[String]): Exp = e match {
    case u@Unfolding(pap: PredicateAccessPredicate, body) if multiplicity.isRelational(body) =>
      unfoldInEach(u, pap, hyperValue(body, act, oneValue), act)
    case c@CondExp(cnd, t, f) if multiplicity.isRelational(c) =>
      val newCond = if (multiplicity.isRelational(cnd)) hyperAssertion(cnd, act, oneValue) else inExecution(cnd, 0, act)
      CondExp(newCond, hyperValue(t, act, oneValue), hyperValue(f, act, oneValue))(c.pos, c.info, c.errT)
    case e =>
      // the static checks reject other bodies
      if (!multiplicity.hasOneValue(e, oneValue))
        throw new IllegalStateException(s"The body of a hyperfunction has a value per execution: $e")
      inExecution(e, 0, act)
  }

  /** Unfolds the predicate instance in each active execution around `body`. */
  private def unfoldInEach(u: Unfolding, pap: PredicateAccessPredicate, body: Exp, act: Seq[Exp]): Exp =
    (0 until executions).foldRight(body) { (i, inner) =>
      val papI = inExecution(pap, i, act).asInstanceOf[PredicateAccessPredicate]
      cond(act(i), Unfolding(papI, inner)(u.pos, u.info, u.errT), inner)(u)
    }

  //////////////////////////////// Termination proofs ////////////////////////////////

  /**
    * The termination proof of a hyperfunction, generated by Viper's termination plugin.
    *  - Termination holds per execution, so the proof stays unary.
    *  - Each relational value becomes a fresh local variable, i.e., an unconstrained value, so every path through the
    *    body is checked.
    *  - The precondition is weakened to a unary one ([[translateToUnary]]).
    */
  private def translateTerminationProof(m: Method): Method = {
    val fresh = mutable.ArrayBuffer.empty[LocalVarDecl]
    val body = m.body.map { b =>
      val replaced = b.transform {
        case e: Exp if isOwnRelational(e) || e.isInstanceOf[SIFLowExp] =>
          val v = LocalVarDecl(NameTransformer.getUnusedName("hf_unconstrained"), e.typ)(e.pos)
          fresh += v
          v.localVar
      }
      Seqn(Seq(replaced), fresh.toSeq)(b.pos, b.info, b.errT)
    }
    m.copy(pres = m.pres.map(translateToUnary), body = body)(m.pos,
      HyperfuncsAnnotations.withoutHyperfunctionAnnotations(m.info), m.errT)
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
    val functions = product.functions.map(f => hyperFunctions.get(f.name).map(translateDefinition).getOrElse(f))
    val res = product.copy(functions = functions ++ placeholderFunctions.values)(product.pos, product.info, product.errT)
    Config.transformedProgramCallback.foreach(fn => fn(res))
    res
  }

  override def translateMethod(m: Method): Method =
    if (HyperfuncsAnnotations.isHyperfunction(m.info)) translateTerminationProof(m)
    else super.translateMethod(m)

  override def isDirectlyUnary(e: Exp): Boolean = super.isDirectlyUnary(e) && !e.exists(isOwnRelational)

  // relational atoms are evaluated in each active execution, like unary ones
  override def translateSIFExp1(e: Exp, p1: Exp, p2: Exp): Exp = translateNormal(e, p1, p2)
  override def translateSIFExp2(e: Exp, p1: Exp, p2: Exp): Exp = translatePrime(e, p1, p2)

  /**
    * Translates the hyperfunction constructs in `e` here, and the rest with `base`.
    * The translated parts are hidden from `base` as [[HFHole]]s, so that `base` does not translate them again.
    */
  private def withOwn[T <: Exp](e: T, p1: Exp, p2: Exp)(base: T => T): T = {
    // the SIF plugin passes no activation (`null`) where relational expressions are not supported
    val act = for (a <- Option(p1); b <- Option(p2)) yield Seq(a, b)
    val table = mutable.ArrayBuffer.empty[Exp]
    val holed = e.transform {
      case x: Exp if isOwnRelational(x) =>
        table += (act match {
          case Some(a) => translateOwn(x, a)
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
    case c@CondExp(cnd, t, f) if c.typ == Bool =>
      if (isRelationalAtom(cnd)) {
        // either branch may be taken
        if (positive) Or(weaken(t, positive), weaken(f, positive))(c.pos, c.info, c.errT)
        else And(weaken(t, positive), weaken(f, positive))(c.pos, c.info, c.errT)
      } else CondExp(cnd, weaken(t, positive), weaken(f, positive))(c.pos, c.info, c.errT)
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
