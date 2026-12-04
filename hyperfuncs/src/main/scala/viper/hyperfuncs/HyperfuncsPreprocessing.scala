// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.hyperfuncs.HyperfuncsAst.isExecType
import viper.silver.ast._
import viper.silver.ast.utility.Simplifier
import viper.silver.ast.utility.rewriter.Traverse
import viper.silver.plugin.sif.{SIFLowExp, SIFRelExp}
import viper.silver.plugin.standard.termination.DecreasesTuple

import scala.collection.mutable

/**
  * Prepares the checked program for [[ExtendedProduct]]. Runs before Viper's termination plugin.
  *  0. Inlines let-expressions with relational bodies ([[inlineRelationalLets]]).
  *  1. Unrolls quantifiers over executions `0 … k-1`.
  *  2. Lowers execution identifiers to integers:
  *     - an Exec parameter `i` becomes an Int with the precondition `0 <= i && i < k`;
  *     - `rel(e, i)` with a parameter `i` becomes `i == 0 ? rel(e, 0) : … : rel(e, k-1)`.
  *  3. Replaces `low`, `rel` and `active` in hyperfunctions by calls of marker functions, since the termination plugin
  *     does not support them. [[unmark]] restores them afterwards.
  */
object HyperfuncsPreprocessing {
  val lowMarkerKey: String = "hyperfunctionLowMarker"
  val relMarkerKey: String = "hyperfunctionRelMarker"
  val activeMarkerKey: String = "hyperfunctionActiveMarker"

  private def hasKey(info: Info, key: String): Boolean = info.getAllInfos[AnnotationInfo].exists(_.values.contains(key))
  private def isMarker(f: Function): Boolean =
    hasKey(f.info, lowMarkerKey) || hasKey(f.info, relMarkerKey) || hasKey(f.info, activeMarkerKey)

  /** Unrolls quantifiers over the `k` executions, innermost first. */
  def unrollExecutionQuantifiers[N <: Node](n: N, k: Int): N = n.transform({
    case q: QuantifiedExp if q.variables.exists(v => isExecType(v.typ)) => unroll(q, k)
  }, Traverse.BottomUp)

  private def unroll(q: QuantifiedExp, k: Int): Exp = {
    val (execVars, others) = q.variables.partition(v => isExecType(v.typ))
    val assignments: Seq[Map[Node, Node]] = execVars.foldLeft(Seq(Map.empty[Node, Node])) { (acc, v) =>
      for (m <- acc; i <- 0 until k) yield m + (v.localVar -> HFExecLit(i)(q.pos))
    }
    // comparisons of execution literals are decided, such that instances like `0 != 0 && ...` disappear
    def decide(e: Exp): Exp = Simplifier.simplify(e.transform {
      case c@EqCmp(HFExecLit(a), HFExecLit(b)) => BoolLit(a == b)(c.pos, c.info, c.errT)
      case c@NeCmp(HFExecLit(a), HFExecLit(b)) => BoolLit(a != b)(c.pos, c.info, c.errT)
    })
    val instances = assignments.map { m =>
      val body = decide(q.exp.replace(m))
      if (others.isEmpty) body
      else q match {
        case f: Forall =>
          val ts = f.triggers.map(t => t.replace(m))
          val res = Forall(others, ts, body)(f.pos, f.info, f.errT)
          if (ts.isEmpty) res.autoTrigger else res
        case e: Exists =>
          val ts = e.triggers.map(t => t.replace(m))
          Exists(others, ts, body)(e.pos, e.info, e.errT)
        case other => throw new IllegalArgumentException(s"Unexpected quantifier over executions: $other")
      }
    }
    q match {
      case _: Exists => instances.reduceLeft((a, b) => Or(a, b)(q.pos, q.info, q.errT))
      case _ => instances.reduceLeft((a, b) => And(a, b)(q.pos, q.info, q.errT))
    }
  }

  /**
    * Inlines `let x == e in b` if `b` is relational.
    *  - `x` may have a value per execution, so `rel(x, 1)` must be `e` in execution 1.
    *  - The product binds `x` only once, in the execution that evaluates the let. `rel(x, 1)` would read that value.
    */
  def inlineRelationalLets[N <: Node](n: N, isRelational: Node => Boolean): N = n.transform({
    case Let(v, e, body) if body.exists(isRelational) => body.replace(v.localVar, e)
  }, Traverse.BottomUp)

  /** Replaces execution identifiers by integers in `n`. */
  def lowerExecutions[N <: Node](n: N, k: Int): N = n.transform({
    case d: LocalVarDecl if isExecType(d.typ) => LocalVarDecl(d.name, Int)(d.pos, d.info, d.errT)
    case v: LocalVar if isExecType(v.typ) => LocalVar(v.name, Int)(v.pos, v.info, v.errT)
    case l: HFExecLit => IntLit(l.n)(l.pos, l.info, l.errT)
    case r@HFRelExp(e, idx) =>
      val e2 = lowerExecutions(e, k)
      lowerExecutions(idx, k) match {
        case i: IntLit => SIFRelExp(e2, i)(r.pos, r.info, r.errT)
        case i =>
          def relIn(j: Int): Exp = SIFRelExp(e2, IntLit(j)(r.pos))(r.pos, r.info, r.errT)
          (k - 2 to 0 by -1).foldLeft(relIn(k - 1)) { (els, j) =>
            CondExp(EqCmp(i, IntLit(j)(r.pos))(r.pos), relIn(j), els)(r.pos, r.info, r.errT)
          }
      }
    case a@HFActiveExp(idx) => HFActiveExp(lowerExecutions(idx, k))(a.pos, a.info, a.errT)
  })

  /**
    * Applies steps 0-3. Parameters of type Exec become integers, listed in the annotation of execution parameters
    * ([[HyperfuncsAnnotations]]), as front ends list them.
    */
  def apply(p: Program, hyper: Set[String], k: Int): Program = {
    val multiplicity = new Multiplicity(p, hyper)
    val unrolled = unrollExecutionQuantifiers(inlineRelationalLets(p, multiplicity.isRelationalNode), k)

    val functions = unrolled.functions.map { f =>
      if (!hyper(f.name)) lowerExecutions(f, k)
      else {
        // implicit range of the execution parameters
        val ranges = f.formalArgs.filter(a => isExecType(a.typ)).map { a =>
          val v = LocalVar(a.name, Int)(a.pos)
          And(LeCmp(IntLit(0)(a.pos), v)(a.pos), LtCmp(v, IntLit(k)(a.pos))(a.pos))(a.pos)
        }
        val execs = f.formalArgs.zipWithIndex.collect { case (a, i) if isExecType(a.typ) => i }.toSet
        val lowered = lowerExecutions(f, k)
        lowered.copy(pres = ranges ++ lowered.pres)(lowered.pos,
          HyperfuncsAnnotations.withExecutionParameters(lowered.info, execs), lowered.errT)
      }
    }
    val lowered = unrolled.copy(
      domains = unrolled.domains.filterNot(_.name == HyperfuncsAst.ExecTypeName).map(lowerExecutions(_, k)),
      functions = functions,
      predicates = unrolled.predicates.map(lowerExecutions(_, k)),
      methods = unrolled.methods.map(lowerExecutions(_, k)))(p.pos, p.info, p.errT)
    mark(lowered, hyper)
  }

  /**
    * Step 3: markers for `low`, `rel` and `active` in hyperfunctions.
    *  - Viper's termination plugin runs between this plugin's two hooks and generates the termination proofs from
    *    the hyperfunctions' bodies.
    *  - It does not support `low`, `rel` and `active`, so it sees calls of abstract functions instead.
    */
  def mark(p: Program, hyper: Set[String]): Program = {
    val used = mutable.Set.empty[String] ++ p.collect { case d: Declaration => d.name }
    def fresh(base: String): String = {
      var i = 0
      while (used(s"$base$i")) i += 1
      used += s"$base$i"
      s"$base$i"
    }
    val markers = mutable.LinkedHashMap.empty[(String, Type), Function]
    def marker(key: String, base: String, args: Seq[LocalVarDecl], typ: Type, forType: Type): Function =
      markers.getOrElseUpdate((key, forType), {
        // the marker terminates, which the termination plugin checks for calls from functions with decreases clauses
        Function(fresh(base), args, typ, Seq(DecreasesTuple(Seq.empty, None)()), Seq.empty, None)(info = AnnotationInfo(Map(key -> Seq.empty)))
      })
    def markExp(e: Exp): Exp = e.transform {
      case l@SIFLowExp(x, None, _) =>
        val m = marker(lowMarkerKey, "hf_low_marker", Seq(LocalVarDecl("e", x.typ)()), Bool, x.typ)
        FuncApp(m, Seq(markExp(x)))(l.pos, l.info, l.errT)
      case r@SIFRelExp(x, i) =>
        val m = marker(relMarkerKey, "hf_rel_marker", Seq(LocalVarDecl("e", x.typ)(), LocalVarDecl("i", Int)()), x.typ, x.typ)
        FuncApp(m, Seq(markExp(x), i))(r.pos, r.info, r.errT)
      case a@HFActiveExp(i) =>
        val m = marker(activeMarkerKey, "hf_active_marker", Seq(LocalVarDecl("i", Int)()), Bool, Bool)
        FuncApp(m, Seq(i))(a.pos, a.info, a.errT)
    }
    val functions = p.functions.map { f =>
      if (!hyper(f.name)) f
      else f.copy(pres = f.pres.map(markExp), posts = f.posts.map(markExp), body = f.body.map(markExp))(f.pos, f.info, f.errT)
    }
    p.copy(functions = functions ++ markers.values)(p.pos, p.info, p.errT)
  }

  /** Restores `low`, `rel` and `active` from their markers and removes the marker functions. */
  def unmark(p: Program): Program = {
    val markers = p.functions.filter(isMarker).map(f => f.name -> f).toMap
    if (markers.isEmpty) return p
    val unmarked = p.copy(functions = p.functions.filterNot(isMarker))(p.pos, p.info, p.errT)
    unmarked.transform({
      case f: FuncApp if markers.contains(f.funcname) =>
        val m = markers(f.funcname)
        if (hasKey(m.info, lowMarkerKey)) SIFLowExp(f.args.head)(f.pos, f.info, f.errT)
        else if (hasKey(m.info, relMarkerKey)) SIFRelExp(f.args.head, f.args(1).asInstanceOf[IntLit])(f.pos, f.info, f.errT)
        else HFActiveExp(f.args.head)(f.pos, f.info, f.errT)
    }, Traverse.BottomUp)
  }
}
