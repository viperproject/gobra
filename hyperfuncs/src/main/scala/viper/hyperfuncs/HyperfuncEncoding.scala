// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast._
import viper.silver.plugin.sif.{SIFLowExp, SIFRelExp}
import viper.silver.verifier.AbstractError
import viper.silver.verifier.errors.Internal
import viper.silver.verifier.reasons.{AssertionFalse, FeatureUnsupported}

import scala.collection.mutable

/**
  * The encoding of hyperfunctions, for any product construction. With `act` the activation:
  *  - `active(i)` is `act(i)`.
  *  - `rel(e, i)` is `asserting act(i) in e_i`, i.e., defined only if execution i is active.
  *  - `low(e)`: `e` has the same value in all active executions.
  *  - A hyperfunction `H(ē, x̄)` becomes `H(a₀ … aₖ₋₁, ē, x̄₀ … x̄ₖ₋₁)`: activation flags, execution parameters (once),
  *    and one copy of each other parameter per execution. A call passes the caller's activation.
  *  - In contracts and boolean bodies, an atom with one value is evaluated once; any other atom is lifted, i.e., must
  *    hold in each active execution.
  *  - Termination proofs stay unary; relational values become unconstrained values.
  *
  * @param execParams  for each hyperfunction, the positions of its execution parameters
  * @param freshName   returns a name that is not used in the program
  */
class HyperfuncEncoding(product: ProductConstruction, multiplicity: Multiplicity, execParams: Map[String, Set[Int]],
                        config: HyperfuncsConfig, freshName: String => String, reportError: AbstractError => Unit) {

  private def hyperFuncNames: Set[String] = multiplicity.hyper

  private def executions: Range = 0 until product.executions

  // constructors that drop trivially true activation conditions
  private def isTrue(e: Exp): Boolean = e.isInstanceOf[TrueLit]
  private def implies(c: Exp, e: Exp)(at: Exp): Exp = if (isTrue(c)) e else Implies(c, e)(at.pos, at.info, at.errT)
  private def cond(c: Exp, t: Exp, f: Exp)(at: Exp): Exp = if (isTrue(c)) t else CondExp(c, t, f)(at.pos, at.info, at.errT)

  /** The constructs this encoding translates. The product translates `low` and `lowEvent` in methods. */
  def isOwnRelational(e: Node): Boolean = e match {
    case _: SIFRelExp | _: HFActiveExp => true
    case f: FuncApp => hyperFuncNames(f.funcname)
    case _ => false
  }

  /** Translates a construct of [[isOwnRelational]]. */
  def translateOwn(e: Exp, act: Seq[Exp]): Exp = e match {
    case r: SIFRelExp => translateRel(r, act)
    case a: HFActiveExp => translateActive(a, act)
    case f: FuncApp if hyperFuncNames(f.funcname) => translateCall(f, act)
    case _ => e
  }

  private def requireActivation(n: Exp, act: Seq[Exp]): Unit =
    if (act == null || act.contains(null))
      reportError(Internal(n, FeatureUnsupported(n, "Relational expressions are not supported in this position.")))

  //////////////////////////////// `active`, `rel`, `low` ////////////////////////////////

  /** Is execution `i` (an integer expression) active? */
  private def activeOf(i: Exp, act: Seq[Exp]): Exp = i match {
    case IntLit(n) if n >= 0 && n < act.size => act(n.toInt)
    case _ =>
      executions.init.foldRight(act.last) { (j, rest) =>
        CondExp(EqCmp(i, IntLit(j)(i.pos))(i.pos), act(j), rest)(i.pos, i.info, i.errT)
      }
  }

  def translateActive(a: HFActiveExp, act: Seq[Exp]): Exp = {
    requireActivation(a, act)
    activeOf(a.idx, act)
  }

  def translateRel(r: SIFRelExp, act: Seq[Exp]): Exp = {
    requireActivation(r, act)
    if (!config.enableRel)
      reportError(Internal(r, FeatureUnsupported(r, "rel-expressions are an experimental feature and must be explicitly enabled.")))
    val i = r.i.i.toInt
    val value = product.inExecution(r.exp, i, act)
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

  /** `low(e)`: pairwise over the active executions. If all are active, comparing with execution 0 suffices. */
  def translateLow(l: SIFLowExp, act: Seq[Exp]): Exp = {
    val pairs =
      if (act.forall(isTrue)) executions.tail.map(j => product.lowComparison(l, 0, j, act))
      else for (i <- executions; j <- executions if i < j) yield
        Implies(And(act(i), act(j))(), product.lowComparison(l, i, j, act))(l.pos, l.info, l.errT): Exp
    pairs.reduceLeft((a, b) => And(a, b)(l.pos, l.info, l.errT))
  }

  //////////////////////////////// Calls ////////////////////////////////

  /** Arguments for inactive executions: a literal, or an abstract function per type. */
  private val placeholderFuncs: mutable.LinkedHashMap[Type, Function] = mutable.LinkedHashMap.empty

  private def placeholder(t: Type): Exp = t match {
    case Int => IntLit(0)()
    case Bool => FalseLit()()
    case Ref => NullLit()()
    case Perm => NoPerm()()
    case SeqType(e) => EmptySeq(e)()
    case SetType(e) => EmptySet(e)()
    case MultisetType(e) => EmptyMultiset(e)()
    case MapType(k, v) => EmptyMap(k, v)()
    case _ =>
      val f = placeholderFuncs.getOrElseUpdate(t,
        Function(freshName("hf_placeholder"), Seq.empty, t, Seq.empty, Seq.empty, None)())
      FuncApp(f, Seq.empty)()
  }

  def translateCall(f: FuncApp, act: Seq[Exp]): Exp = {
    requireActivation(f, act)
    val execs = execParams.getOrElse(f.funcname, Set.empty)
    val indexed = f.args.zipWithIndex
    // arguments for execution parameters have one value for all executions
    val execArgs = indexed.collect { case (a, k) if execs(k) => product.inExecution(a, 0, act) }
    val valueArgs = executions.flatMap { i =>
      indexed.collect { case (a, k) if !execs(k) =>
        if (isTrue(act(i))) product.inExecution(a, i, act)
        else CondExp(act(i), product.inExecution(a, i, act), placeholder(a.typ))(a.pos, a.info, a.errT)
      }
    }
    val flags = if (product.activationIsTrivial) Seq.empty else act
    // errors show the call as written, not its translation over the executions
    val shown = ReTrafo({ case AssertionFalse(_) => AssertionFalse(f) })
    FuncApp(f.funcname, flags ++ execArgs ++ valueArgs)(f.pos, f.info, f.typ, MakeTrafoPair(shown, f.errT))
  }

  //////////////////////////////// Definitions ////////////////////////////////

  /** Translates the definition of a hyperfunction `H(x̄)` into `H(a₀ … aₖ₋₁, ē, x̄₀ … x̄ₖ₋₁)`. */
  def translateDefinition(f: Function): Function = {
    // with a trivial activation, there are no flags, and every execution is active
    val flagDecls =
      if (product.activationIsTrivial) Seq.empty
      else executions.map(i => LocalVarDecl(freshName(s"act$i"), Bool)())
    val flags = if (product.activationIsTrivial) executions.map(_ => TrueLit()(): Exp) else flagDecls.map(_.localVar)
    val execs = execParams.getOrElse(f.name, Set.empty)
    val (execArgs, valueArgs) = f.formalArgs.zipWithIndex.partition { case (_, i) => execs(i) }
    // only the execution parameters have one value for all executions
    val oneValue = execArgs.map(_._1.name).toSet
    product.inDefinition(valueArgs.map(_._1), oneValue.toSeq) { copies =>
      def assertion(e: Exp): Exp = product.definitionAssertion(e).getOrElse(hyperAssertion(e, flags, oneValue))
      def value(e: Exp): Exp = product.definitionValue(e).getOrElse(hyperValue(e, flags, oneValue))
      // No implicit preconditions: reading an inactive execution fails Viper's well-definedness check.
      val newPres = f.pres.map(assertion)
      val newPosts = f.posts.map(assertion)
      val newBody = f.body.map(b => if (b.typ == Bool) assertion(b) else value(b))
      f.copy(formalArgs = flagDecls ++ execArgs.map(_._1) ++ copies.flatten, pres = newPres, posts = newPosts,
        body = newBody)(f.pos, HyperfuncsAnnotations.withoutHyperfunctionAnnotations(f.info), f.errT)
    }
  }

  /**
    * A hyperfunction's contract or boolean body. `oneValue` are the variables with one value for all executions.
    *  - An atom with one value is evaluated once.
    *  - Any other atom is lifted: it must hold in each active execution.
    */
  def hyperAssertion(e: Exp, act: Seq[Exp], oneValue: Set[String]): Exp = {
    def rec(x: Exp): Exp = hyperAssertion(x, act, oneValue)
    def relational(x: Exp): Boolean = multiplicity.isRelational(x)
    e match {
      case a@And(l, r) => And(rec(l), rec(r))(a.pos, a.info, a.errT)
      case o@Or(l, r) if relational(o) => Or(rec(l), rec(r))(o.pos, o.info, o.errT)
      case i@Implies(l, r) if relational(i) => Implies(rec(l), rec(r))(i.pos, i.info, i.errT)
      case n@Not(x) if relational(n) => Not(rec(x))(n.pos, n.info, n.errT)
      case c@CondExp(cond, t, f) if relational(c) => CondExp(rec(cond), rec(t), rec(f))(c.pos, c.info, c.errT)
      case l: SIFLowExp => translateLow(l, act)
      case q@Forall(vars, triggers, body) if relational(q) =>
        val newTriggers = triggers.flatMap(t => executions.map(i =>
          Trigger(t.exps.map(x => product.inExecution(x, i, act)))(t.pos, t.info, t.errT))).distinct
        Forall(vars, newTriggers, hyperAssertion(body, act, oneValue ++ vars.map(_.name)))(q.pos, q.info, q.errT)
      case q@Exists(vars, triggers, body) if relational(q) =>
        Exists(vars, triggers, hyperAssertion(body, act, oneValue ++ vars.map(_.name)))(q.pos, q.info, q.errT)
      case u@Unfolding(pap: PredicateAccessPredicate, body) if relational(body) =>
        unfoldInEach(u, pap, rec(body), act)
      case e if relational(e) && multiplicity.hasOneValue(e, oneValue) =>
        product.inExecution(e, 0, act)
      case e =>
        executions.map(i => implies(act(i), product.inExecution(e, i, act))(e))
          .reduceLeft((a, b) => And(a, b)(e.pos, e.info, e.errT))
    }
  }

  /** A non-boolean hyperfunction body. It has one value for all executions. */
  def hyperValue(e: Exp, act: Seq[Exp], oneValue: Set[String]): Exp = e match {
    case u@Unfolding(pap: PredicateAccessPredicate, body) if multiplicity.isRelational(body) =>
      unfoldInEach(u, pap, hyperValue(body, act, oneValue), act)
    case c@CondExp(cond, t, f) if multiplicity.isRelational(c) =>
      val newCond =
        if (multiplicity.isRelational(cond)) hyperAssertion(cond, act, oneValue) else product.inExecution(cond, 0, act)
      CondExp(newCond, hyperValue(t, act, oneValue), hyperValue(f, act, oneValue))(c.pos, c.info, c.errT)
    case e => product.inExecution(e, 0, act)
  }

  /** Unfolds the predicate instance in each active execution around `body`. */
  private def unfoldInEach(u: Unfolding, pap: PredicateAccessPredicate, body: Exp, act: Seq[Exp]): Exp =
    executions.foldRight(body) { (i, inner) =>
      val papI = product.inExecution(pap, i, act).asInstanceOf[PredicateAccessPredicate]
      cond(act(i), Unfolding(papI, inner)(u.pos, u.info, u.errT), inner)(u)
    }

  //////////////////////////////// Termination ////////////////////////////////

  /** Unconstrained values: one abstract function per type, applied to a distinct literal at each use. */
  private val unconstrainedFuncs: mutable.LinkedHashMap[Type, Function] = mutable.LinkedHashMap.empty
  private var unconstrainedCounter: Int = 0

  private def unconstrained(t: Type, at: Positioned): Exp = {
    val f = unconstrainedFuncs.getOrElseUpdate(t,
      Function(freshName("hf_unconstrained"), Seq(LocalVarDecl("k", Int)()), t, Seq.empty, Seq.empty, None)())
    unconstrainedCounter += 1
    FuncApp(f, Seq(IntLit(unconstrainedCounter)(at.pos)))(at.pos)
  }

  /**
    * The termination proof of a hyperfunction, generated by Viper's termination plugin.
    *  - Termination holds per execution, so the proof stays unary.
    *  - Each relational value becomes a distinct unconstrained value, so every path through the body is checked.
    *  - `toUnary` makes the precondition unary; it may only weaken it.
    */
  def translateTerminationProof(m: Method, toUnary: Exp => Exp): Method = {
    def isRelationalValue(e: Node): Boolean = e match {
      case _: SIFLowExp => true
      case other => isOwnRelational(other)
    }
    val pres = m.pres.map(toUnary)
    val body = m.body.map(b => b.transform { case e: Exp if isRelationalValue(e) => unconstrained(e.typ, e) })
    m.copy(pres = pres, body = body)(m.pos, HyperfuncsAnnotations.withoutHyperfunctionAnnotations(m.info), m.errT)
  }

  /** The functions this encoding introduced. */
  def auxiliaryFunctions: Seq[Function] = placeholderFuncs.values.toSeq ++ unconstrainedFuncs.values.toSeq


}
