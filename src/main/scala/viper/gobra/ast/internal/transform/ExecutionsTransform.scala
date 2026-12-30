// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.gobra.ast.internal.transform

import viper.gobra.ast.{internal => in}

/**
  * Lowers execution identifiers (type `exec`, see [[in.ExecT]]) for the two executions 0 and 1:
  *  - quantifiers over executions are unrolled: `forall i exec :: e` becomes `e[0/i] && e[1/i]`, and `exists` a
  *    disjunction;
  *  - `rel(e, i)` with an index other than a literal becomes `i == 0 ? rel(e, 0) : rel(e, 1)`.
  *
  * Execution parameters of hyperfuncs remain; the encoding passes them once.
  */
object ExecutionsTransform extends InternalTransform {
  override def name(): String = "executions"

  private val executions: Seq[Int] = Seq(0, 1)

  override def transform(p: in.Program): in.Program = {
    def lower[T <: in.Node](n: T): T = n.transform {
      case q: in.PureForall if q.vars.exists(isExec) =>
        instances(q.vars).map { case (others, subst) =>
          if (others.isEmpty) subst(q.body) else in.PureForall(others, q.triggers.map(subst(_)), subst(q.body))(q.info): in.Expr
        }.reduceLeft[in.Expr](in.And(_, _)(q.info))
      case q: in.Exists if q.vars.exists(isExec) =>
        instances(q.vars).map { case (others, subst) =>
          if (others.isEmpty) subst(q.body) else in.Exists(others, q.triggers.map(subst(_)), subst(q.body))(q.info): in.Expr
        }.reduceLeft[in.Expr](in.Or(_, _)(q.info))
      case q: in.SepForall if q.vars.exists(isExec) =>
        instances(q.vars).map { case (others, subst) =>
          if (others.isEmpty) subst(q.body) else in.SepForall(others, q.triggers.map(subst(_)), subst(q.body))(q.info): in.Assertion
        }.reduceLeft[in.Assertion](in.SepAnd(_, _)(q.info))
      case r@in.Rel(e, index) if !index.isInstanceOf[in.IntLit] =>
        in.Conditional(in.EqCmp(index, in.IntLit(0)(r.info))(r.info),
          in.Rel(e, in.IntLit(0)(r.info))(r.info), in.Rel(e, in.IntLit(1)(r.info))(r.info), r.typ)(r.info)
    }

    val newTable = new in.LookupTable(
      definedTypes = p.table.definedTypes,
      definedMethods = p.table.definedMethods.view.mapValues(lower).toMap,
      definedFunctions = p.table.definedFunctions.view.mapValues(lower).toMap,
      definedMPredicates = p.table.definedMPredicates.view.mapValues(lower).toMap,
      definedFPredicates = p.table.definedFPredicates.view.mapValues(lower).toMap,
      definedFuncLiterals = p.table.definedFuncLiterals.view.mapValues(lower).toMap,
      directMemberProxies = p.table.directMemberProxies,
      directInterfaceImplementations = p.table.directInterfaceImplementations,
      implementationProofPredicateAliases = p.table.implementationProofPredicateAliases,
    )
    in.Program(types = p.types, members = p.members.map(lower), table = newTable)(p.info)
  }

  private def isExec(v: in.BoundVar): Boolean = v.typ match {
    case in.ExecT() => true
    case _ => false
  }

  /** A substitution of variables by nodes, which preserves the type of the node it is applied to. */
  private trait Substitution { def apply[N <: in.Node](n: N): N }

  /** For each assignment of executions to the variables of type `exec`: the other variables, and the substitution. */
  private def instances(vars: Vector[in.BoundVar]): Vector[(Vector[in.BoundVar], Substitution)] = {
    val (execVars, others) = vars.partition(isExec)
    val assignments = execVars.foldLeft(Vector(Map.empty[String, Int])) { (acc, v) =>
      for (a <- acc; i <- executions) yield a + (v.id -> i)
    }
    assignments.map { a =>
      others -> new Substitution {
        def apply[N <: in.Node](n: N): N = n.transform { case v: in.BoundVar if a.contains(v.id) => in.IntLit(a(v.id))(v.info) }
      }
    }
  }
}
