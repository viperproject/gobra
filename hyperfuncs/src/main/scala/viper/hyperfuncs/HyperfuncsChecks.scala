// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.hyperfuncs.HyperfuncsAst.isExecType
import viper.silver.ast._
import viper.silver.plugin.sif.{SIFLowEventExp, SIFLowExp, SIFRelExp}
import viper.silver.verifier.{AbstractError, ConsistencyError}

/**
  * The static rules, checked after type checking. Relational constructs are `low`, `rel`, `active`, `lowEvent`,
  * quantifiers over executions, and calls of hyperfunctions.
  *  - They appear only in hyperfunctions, method contracts, loop invariants, `assert`, `assume`, `inhale`, `exhale`,
  *    predicate bodies, and conditions of `if`. Not in ordinary functions, domains, other statements, or conditions of
  *    `while`.
  *  - The argument of `low` and `rel` contains none of them.
  *  - Exec is allowed only for hyperfunction parameters and quantified variables. Executions passed to `rel`,
  *    `active` and Exec parameters are literals or Exec variables.
  *  - A non-boolean hyperfunction body has one value for all executions ([[Multiplicity]]).
  *  - `lowEvent` is not allowed in hyperfunctions.
  *  - Triggers contain no relational construct other than `rel`.
  *  - In a quantifier with a relational body, everything outside `low`, `rel`, `active` and hyperfunction calls has one
  *    value for all executions. Quantifiers over executions only are exempt: they are unrolled.
  */
class HyperfuncsChecks(p: Program, hyper: Set[String], report: AbstractError => Unit) {

  private def error(msg: String, pos: Position): Unit = report(ConsistencyError(msg, pos))

  private val multiplicity = new Multiplicity(p, hyper)

  def describe(n: Node): String = n match {
    case _: SIFLowExp => "low"
    case _: SIFLowEventExp => "lowEvent"
    case _: SIFRelExp | _: HFRelExp => "rel"
    case _: HFActiveExp => "active"
    case f: FuncApp => s"a call of the hyperfunction ${f.funcname}"
    case _: QuantifiedExp => s"a quantifier over executions"
    case _ => n.toString
  }

  private def firstRelational(n: Node): Option[Node] =
    n.deepCollect { case x if multiplicity.isRelationalNode(x) => x }.headOption

  private def positioned(n: Node, default: Position): Position = n match {
    case p: Positioned if p.pos != NoPosition => p.pos
    case _ => default
  }

  /** Triggers may contain `rel(e, i)`, a term in one execution, but no other relational construct. */
  private def checkTrigger(t: Trigger, default: Position): Unit =
    t.deepCollect { case x if multiplicity.isRelationalNode(x) && !isRel(x) => x }.headOption.foreach(r =>
      error(s"${describe(r).capitalize} is not allowed in triggers.", positioned(r, default)))

  private def isRel(n: Node): Boolean = n.isInstanceOf[SIFRelExp] || n.isInstanceOf[HFRelExp]

  /** Reports the first relational construct in `n`, if any. */
  private def noRelational(n: Node, where: String, default: Position): Unit =
    firstRelational(n).foreach(r =>
      error(s"${describe(r).capitalize} is not allowed $where. Relational constructs are allowed only in hyperfunctions, " +
        "method specifications, loop invariants, assert, assume, inhale and exhale statements, predicate bodies, and conditions of if statements.",
        positioned(r, default)))

  private def mentionsExec(t: Type): Boolean = t match {
    case _ if isExecType(t) => true
    case c: CollectionType => mentionsExec(c.elementType)
    case m: MapType => mentionsExec(m.keyType) || mentionsExec(m.valueType)
    case d: DomainType => d.typVarsMap.values.exists(mentionsExec)
    case _ => false
  }

  private def checkNoExecType(t: Type, what: String, pos: Position): Unit =
    if (mentionsExec(t))
      error(s"The type ${HyperfuncsAst.ExecTypeName} is allowed only for parameters of hyperfunctions and variables of " +
        s"quantifiers over executions, not for $what.", pos)

  def check(): Unit = {
    // Exec is a type of execution identifiers, introduced by the plugin
    p.domains.find(_.name == HyperfuncsAst.ExecTypeName).foreach { d =>
      if (d.functions.nonEmpty || d.axioms.nonEmpty || d.typVars.nonEmpty)
        error(s"The domain ${HyperfuncsAst.ExecTypeName} is reserved for execution identifiers.", d.pos)
    }

    for (f <- p.fields) checkNoExecType(f.typ, s"the field ${f.name}", f.pos)
    for (d <- p.domains; f <- d.functions) {
      (f.formalArgs.map(_.typ) :+ f.typ).foreach(t => checkNoExecType(t, s"the domain function ${f.name}", f.pos))
      noRelational(f, s"in the domain function ${f.name}", f.pos)
    }
    for (d <- p.domains; a <- d.axioms) noRelational(a.exp, "in domain axioms", a.pos)

    for (f <- p.functions) {
      if (hyper(f.name)) checkHyperfunction(f)
      else {
        (f.formalArgs.map(_.typ) :+ f.typ).foreach(t => checkNoExecType(t, s"the function ${f.name}", f.pos))
        (f.pres ++ f.posts ++ f.body.toSeq).foreach(e => noRelational(e, s"in the function ${f.name} (functions cannot use relational assertions or call hyperfunctions; declare it as a hyperfunction)", f.pos))
      }
    }

    for (pr <- p.predicates) {
      pr.formalArgs.foreach(a => checkNoExecType(a.typ, s"the predicate ${pr.name}", a.pos))
      pr.body.foreach(b => checkLowEvent(b, s"in the predicate ${pr.name}"))
    }

    for (m <- p.methods) {
      (m.formalArgs ++ m.formalReturns).foreach(a => checkNoExecType(a.typ, s"parameters of the method ${m.name}", a.pos))
      m.body.foreach(checkStmt)
    }

    // everywhere: relational quantifiers, the arguments of low and rel, executions, triggers, and variables of type Exec
    for (m <- p.members) {
      val execs = m match {
        case f: Function if hyper(f.name) => executionParameters(f)
        case _ => Set.empty[String]
      }
      checkRelationalQuantifiers(m, execs)
      checkMember(m, execs)
    }
  }

  /** `execs` are the execution parameters in scope. */
  private def checkMember(m: Member, execs: Set[String]): Unit =
    m.visit {
      case l@SIFLowExp(e, _, _) => unaryArgument(e, "low", l.pos)
      case r@SIFRelExp(e, _) => unaryArgument(e, "rel", r.pos)
      case r@HFRelExp(e, idx) => unaryArgument(e, "rel", r.pos); executionIdentifier(idx, "rel", execs)
      case HFActiveExp(idx) => executionIdentifier(idx, "active", execs); ()
      case f: FuncApp if hyper(f.funcname) =>
        p.findFunctionOptionally(f.funcname).foreach { h =>
          val params = executionParameters(h)
          h.formalArgs.zip(f.args).foreach {
            case (param, arg) if params(param.name) => executionIdentifier(arg, s"the argument for ${param.name}", execs)
            case _ =>
          }
        }
      case q: ForPerm => q.variables.foreach(v => checkNoExecType(v.typ, s"the variable ${v.name} of forperm", v.pos))
      case q: QuantifiedExp =>
        q.variables.filterNot(v => isExecType(v.typ)).foreach(v => checkNoExecType(v.typ, s"the variable ${v.name}", v.pos))
        q match {
          case Forall(_, triggers, _) => triggers.foreach(checkTrigger(_, q.pos))
          case Exists(_, triggers, _) => triggers.foreach(checkTrigger(_, q.pos))
          case _ =>
        }
      case l: Let => checkNoExecType(l.variable.typ, s"the variable ${l.variable.name}", l.pos)
    }

  /**
    * A relational quantifier has one value for all executions only outside of `low`, `rel` and hyperfunction calls.
    * Example: in `forall i: Int :: 0 <= i && i < |s| ==> low(s[i])`, the executions may disagree on `|s|`.
    * Nested quantifiers are checked with the outermost one.
    */
  private def checkRelationalQuantifiers(n: Node, execs: Set[String]): Unit = n match {
    case q: QuantifiedExp if !q.isInstanceOf[ForPerm] && !q.variables.forall(v => isExecType(v.typ)) &&
      q.exp.exists(multiplicity.isRelationalConstruct) =>
      multiplicity.perExecutionParts(q.exp, execs ++ q.variables.map(_.name)).foreach(part =>
        error(s"In a quantifier over a relational assertion, every expression outside of low, rel, and calls of " +
          s"hyperfunctions must have one value for all executions, but $part may differ between executions; use " +
          "rel(e, i) to refer to its value in execution i.", positioned(part, q.pos)))
    case _ => n.subnodes.foreach(checkRelationalQuantifiers(_, execs))
  }

  private def unaryArgument(e: Exp, what: String, pos: Position): Unit =
    firstRelational(e).foreach(r =>
      error(s"The argument of $what must be a unary expression, but contains ${describe(r)}.", positioned(r, pos)))

  /** An execution: a literal, a variable of type Exec, or one of the execution parameters `execs`. */
  private def executionIdentifier(e: Exp, what: String, execs: Set[String]): Unit = e match {
    case _: HFExecLit | _: IntLit => // range checked by the type checker
    case v: LocalVar if isExecType(v.typ) || execs(v.name) =>
    case _ => error(s"The execution of $what must be a literal or a variable of type ${HyperfuncsAst.ExecTypeName}.", e.pos)
  }

  private def checkLowEvent(e: Node, where: String): Unit =
    e.deepCollect { case l: SIFLowEventExp => l }.headOption.foreach(l =>
      error(s"lowEvent is a statement-level assertion and is not allowed $where.", l.pos))

  private def checkStmt(s: Stmt): Unit = s match {
    case Seqn(ss, decls) =>
      decls.foreach {
        case d: LocalVarDecl => checkNoExecType(d.typ, s"the local variable ${d.name}", d.pos)
        case _ =>
      }
      ss.foreach(checkStmt)
    case _: Assert | _: Assume | _: Inhale | _: Exhale => // relational assertions are allowed
    case _: Label => // invariants of labels are assertions
    case w: While =>
      noRelational(w.cond, "in loop conditions", w.pos)
      checkStmt(w.body)
    case i: If =>
      // a relational condition has one value, so all executions take the same branch
      checkStmt(i.thn)
      checkStmt(i.els)
    case d: LocalVarDeclStmt => checkNoExecType(d.decl.typ, s"the local variable ${d.decl.name}", d.pos)
    case other => noRelational(other, "in this statement", other.pos)
  }

  private def checkHyperfunction(f: Function): Unit = {
    if (mentionsExec(f.typ))
      error(s"The result of the hyperfunction ${f.name} cannot have type ${HyperfuncsAst.ExecTypeName}.", f.pos)
    f.formalArgs.filterNot(a => isExecType(a.typ)).foreach(a => checkNoExecType(a.typ, s"the parameter ${a.name}", a.pos))
    (f.pres ++ f.posts ++ f.body.toSeq).foreach(e => checkLowEvent(e, s"in the hyperfunction ${f.name}"))
    f.body.foreach { b =>
      if (b.typ != Bool && !multiplicity.hasOneValue(b, executionParameters(f)))
        error(s"The body of the hyperfunction ${f.name} has type ${b.typ} and must have one value for all executions; " +
          "use rel(e, i) for the value of a unary expression e in execution i.", b.pos)
    }
  }

  /**
    * The execution parameters: the only parameters with one value for all executions.
    * Of type Exec in Viper's syntax; listed in an annotation by front ends ([[HyperfuncsAnnotations]]).
    */
  def executionParameters(f: Function): Set[String] = {
    val annotated = HyperfuncsAnnotations.executionParameters(f.info)
    f.formalArgs.zipWithIndex.collect { case (a, i) if isExecType(a.typ) || annotated(i) => a.name }.toSet
  }
}
