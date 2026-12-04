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
  * Which expressions are relational, and which have one value for all executions.
  *
  * One rule, used by the static checks and by the encoding:
  *  - relational constructs (`low`, `rel`, `active`, `lowEvent`, calls of hyperfunctions) have one value;
  *  - variables have one value per execution, except bound variables and execution identifiers;
  *  - heap reads, permissions, `old`, and calls of ordinary functions have one value per execution;
  *  - any other expression (literals, operators, quantifiers) has one value if its subexpressions have. A let-bound
  *    variable has one value if its bound value has.
  *
  * The value of a hyperfunction has one value for all executions. A boolean body may still contain per-execution
  * atoms: they are lifted, i.e., must hold in each execution. A non-boolean body is not lifted, so it must have one
  * value.
  *
  * @param hyper the names of the hyperfunctions of `p`
  */
class Multiplicity(p: Program, val hyper: Set[String]) {

  /** `low`, `rel`, `active`, `lowEvent`, or a call of a hyperfunction. */
  def isRelationalConstruct(n: Node): Boolean = n match {
    case _: SIFLowExp | _: SIFLowEventExp | _: SIFRelExp | _: HFRelExp | _: HFActiveExp => true
    case f: FuncApp => hyper(f.funcname)
    case _ => false
  }

  /** A relational construct, or a quantifier over executions. */
  def isRelationalNode(n: Node): Boolean = isRelationalConstruct(n) || (n match {
    case q: QuantifiedExp => q.variables.exists(v => isExecType(v.typ))
    case _ => false
  })

  /** Predicates whose bodies contain relational constructs. */
  private val relationalPredicates: Set[String] =
    p.predicates.filter(_.body.exists(_.exists(isRelationalConstruct))).map(_.name).toSet

  /** Does `n` contain a relational construct or an instance of a relational predicate? */
  def isRelational(n: Node): Boolean = n.exists {
    case a: PredicateAccess => relationalPredicates(a.predicateName)
    case x => isRelationalConstruct(x)
  }

  /**
    * The maximal subexpressions of `e` that may have a different value in each execution.
    * `oneValue` are the variables with one value for all executions (besides those of type Exec).
    */
  def perExecutionParts(e: Exp, oneValue: Set[String]): Seq[Exp] = e match {
    case _ if isRelationalConstruct(e) => Seq.empty
    case v: LocalVar => if (oneValue(v.name) || isExecType(v.typ)) Seq.empty else Seq(v)
    case _: FuncApp | _: LocationAccess | _: AccessPredicate | _: Old | _: LabelledOld | _: CurrentPerm |
         _: ForPerm => Seq(e)
    case u: Unfolding => perExecutionParts(u.body, oneValue)
    case Let(v, bound, body) =>
      perExecutionParts(body, if (hasOneValue(bound, oneValue)) oneValue + v.name else oneValue - v.name)
    case q: QuantifiedExp => perExecutionParts(q.exp, oneValue ++ q.variables.map(_.name))
    case _ => e.subExps.flatMap(perExecutionParts(_, oneValue))
  }

  /** Does `e` have one value for all executions? */
  def hasOneValue(e: Exp, oneValue: Set[String]): Boolean = perExecutionParts(e, oneValue).isEmpty
}
