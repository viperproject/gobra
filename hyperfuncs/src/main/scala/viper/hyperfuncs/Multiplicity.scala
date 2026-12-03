// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.hyperfuncs.HyperfuncsAst.isExecType
import viper.silver.ast._
import viper.silver.plugin.sif.{SIFLowEventExp, SIFLowExp, SIFRelExp}

/**
  * The multiplicity rules of the assertion language: an expression is *rigid* if it has one value for the tuple of
  * executions, and *unary* if it has one value per execution. Used by the static rules ([[HyperfuncsChecks]]: the body
  * of a non-boolean hyperfunction must be rigid) and by the encoding ([[HyperfuncEncoding]]: rigid atoms are evaluated
  * once, unary atoms in each execution).
  *
  * @param hyper the names of the hyperfunctions of `p`
  */
class Multiplicity(p: Program, hyper: Set[String]) {

  private def isHeapDependentFunction(name: String): Boolean =
    p.findFunctionOptionally(name).exists(f => f.pres.exists(_.isHeapDependent(p)))

  /** Is `e` rigid, where `rigid` are the names of the rigid variables in scope? */
  def isRigid(e: Exp, rigid: Set[String]): Boolean = e match {
    case _: Literal | _: Result => true
    case _: SIFRelExp | _: HFRelExp | _: SIFLowExp | _: HFActiveExp | _: HFExecLit => true
    case f: FuncApp if hyper(f.funcname) => true
    case v: LocalVar => rigid(v.name)
    case f: FuncApp => !isHeapDependentFunction(f.funcname) && f.args.forall(isRigid(_, rigid))
    case _: FieldAccess | _: LocationAccess | _: AccessPredicate | _: Old | _: LabelledOld | _: CurrentPerm => false
    case q: QuantifiedExp => isRigid(q.exp, rigid ++ q.variables.map(_.name))
    case Let(v, e1, body) => isRigid(body, if (isRigid(e1, rigid)) rigid + v.name else rigid - v.name)
    case u: Unfolding => isRigid(u.body, rigid)
    case e => e.subExps.forall(isRigid(_, rigid))
  }

  /**
    * The maximal subexpressions of the body `e` of a relational quantifier that may have a different value in each
    * execution: variables that are not rigid, reads of the heap, permissions, and calls of heap-dependent functions
    * (see [[HyperfuncsChecks]]). The arguments of `low`, `rel`, and calls of hyperfunctions are evaluated per execution
    * by definition. Variables of type Exec are rigid; `rigid` are the names of the other rigid variables in scope.
    * Used before execution identifiers are lowered to integers.
    */
  def perExecutionParts(e: Exp, rigid: Set[String]): Seq[Exp] = e match {
    case _: Literal | _: Result | _: HFExecLit => Seq.empty
    case _: SIFRelExp | _: HFRelExp | _: SIFLowExp | _: SIFLowEventExp | _: HFActiveExp => Seq.empty
    case f: FuncApp if hyper(f.funcname) => Seq.empty
    case v: LocalVar => if (rigid(v.name) || isExecType(v.typ)) Seq.empty else Seq(v)
    case f: FuncApp if isHeapDependentFunction(f.funcname) => Seq(f)
    case _: LocationAccess | _: AccessPredicate | _: Old | _: LabelledOld | _: CurrentPerm | _: ForPerm => Seq(e)
    case q: QuantifiedExp => perExecutionParts(q.exp, rigid ++ q.variables.map(_.name))
    case Let(v, e1, body) => perExecutionParts(e1, rigid) ++ perExecutionParts(body, rigid + v.name)
    case e => e.subExps.flatMap(perExecutionParts(_, rigid))
  }
}
