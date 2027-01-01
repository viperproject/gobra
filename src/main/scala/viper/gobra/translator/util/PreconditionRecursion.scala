// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.gobra.translator.util

import org.jgrapht.alg.connectivity.GabowStrongConnectivityInspector
import org.jgrapht.alg.shortestpath.BFSShortestPath
import viper.gobra.ast.frontend.{PFunctionDecl, PMethodDecl, PMethodSig}
import viper.gobra.reporting.Source
import viper.silver.ast.utility.Functions
import viper.silver.plugin.standard.termination.DecreasesClause
import viper.silver.{ast => vpr}

import scala.jdk.CollectionConverters._

/**
  * Detects functions whose precondition (transitively) depends on the function itself. Viper forbids such functions, but
  * enforces this rule only as part of its consistency check. The verification backends do not terminate for them.
  *
  * This computes the same as [[Functions.findFunctionCyclesViaPreconditions]] (except that termination measures are
  * ignored, since they are not part of the precondition in Gobra), but does not build a call graph per function.
  */
object PreconditionRecursion {

  /**
    * @param call the call in the precondition of a function that leads back to that function.
    * @param cycle names of the functions on the cycle, starting and ending with that function.
    */
  case class Cycle(call: vpr.FuncApp, cycle: Vector[String]) {
    def message: String =
      s"The precondition of ${cycle.head} must not depend on ${cycle.head} itself (${cycle.mkString(" -> ")})"
  }

  /** Returns at most one cycle per function in `program`. */
  def findCycles(program: vpr.Program): Vector[Cycle] = {
    val graph = Functions.getFunctionCallgraph(program, f => preconditions(f) ++ f.posts ++ f.body)
    val componentOf: Map[String, Int] = new GabowStrongConnectivityInspector(graph).stronglyConnectedSets().asScala
      .zipWithIndex.flatMap { case (names, idx) => names.asScala.map(_ -> idx) }.toMap

    for {
      f <- program.functions.toVector
      calls = preconditions(f).flatMap(_.deepCollect { case call: vpr.FuncApp => call })
      // `f` calls `call.funcname`. Hence, `call.funcname` leads back to `f` iff they are in the same component.
      call <- calls.find(call => componentOf(call.funcname) == componentOf(f.name))
    } yield {
      val pathBack = BFSShortestPath.findPathBetween(graph, call.funcname, f.name).getVertexList.asScala.toVector
      Cycle(call, (f.name +: pathBack).map(name => sourceName(program.findFunction(name))))
    }
  }

  private def preconditions(f: vpr.Function): Seq[vpr.Exp] = f.pres.filterNot(_.isInstanceOf[DecreasesClause])

  /** Returns the name used in the source program, if there is one. */
  private def sourceName(f: vpr.Function): String = Source.unapply(f).map(_.pnode) match {
    case Some(d: PFunctionDecl) => d.id.name
    case Some(d: PMethodDecl) => d.id.name
    case Some(d: PMethodSig) => d.id.name
    case _ => f.name
  }
}
