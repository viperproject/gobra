// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast._

/**
  * How front ends that build Viper ASTs mark hyperfunctions:
  *  - A hyperfunction is a function with the annotation [[hyperfunctionKey]].
  *  - Its execution parameters are integers, listed by position in the annotation [[executionParametersKey]].
  *    `rel(e, i)` with such a parameter is already a case distinction over the executions.
  *  - `active(i)` is a call of an abstract function with the annotation [[activeExecutionKey]].
  *  - `low`, `rel` and `lowEvent` are the SIF plugin's nodes.
  *  - Options are attached to the program ([[HyperfuncsConfig]]).
  * Parsed programs have the same form, except that execution identifiers have type Exec.
  */
object HyperfuncsAnnotations {
  val hyperfunctionKey: String = "hyperFunc"
  /** The spelling of [[hyperfunctionKey]] in Viper's surface syntax, `@hf()`, see [[HyperfuncsPlugin.beforeParse]]. */
  val surfaceHyperfunctionKey: String = "hf"
  val executionParametersKey: String = "hyperFuncExecParams"
  val activeExecutionKey: String = "activeExecution"

  private def annotations(info: Info): Seq[AnnotationInfo] = info.getAllInfos[AnnotationInfo]
  private def hasKey(info: Info, key: String): Boolean = annotations(info).exists(_.values.contains(key))

  def isHyperfunction(info: Info): Boolean = hasKey(info, hyperfunctionKey) || hasKey(info, surfaceHyperfunctionKey)

  /** The positions of the execution parameters listed in the annotation [[executionParametersKey]]. */
  def executionParameters(info: Info): Set[Int] =
    annotations(info).flatMap(_.values.getOrElse(executionParametersKey, Seq.empty)).map(_.toInt).toSet

  /** For each hyperfunction of `p`, the positions of its execution parameters. */
  def executionParameters(p: Program): Map[String, Set[Int]] =
    p.functions.filter(f => isHyperfunction(f.info)).map(f => f.name -> executionParameters(f.info)).toMap

  /** `info` with the annotation listing the execution parameters `positions`. */
  def withExecutionParameters(info: Info, positions: Set[Int]): Info =
    if (positions.isEmpty) info
    else MakeInfoPair(AnnotationInfo(Map(executionParametersKey -> positions.toSeq.sorted.map(_.toString))), info)

  def isActiveExecution(info: Info): Boolean = hasKey(info, activeExecutionKey)

  /** Removes the annotations of this convention. They mean nothing in the product. */
  def withoutHyperfunctionAnnotations(info: Info): Info = info match {
    case a: AnnotationInfo =>
      val remaining = a.values - hyperfunctionKey - surfaceHyperfunctionKey - executionParametersKey
      if (remaining.isEmpty) NoInfo else AnnotationInfo(remaining)
    case ConsInfo(a, b) => MakeInfoPair(withoutHyperfunctionAnnotations(a), withoutHyperfunctionAnnotations(b))
    case i => i
  }

  /** Replaces the calls of [[activeExecutionKey]] functions by [[HFActiveExp]] and removes these functions. */
  def normalize(p: Program): Program = {
    val active = p.functions.filter(f => isActiveExecution(f.info)).map(_.name).toSet
    if (active.isEmpty) p
    else {
      val withoutActive = p.copy(functions = p.functions.filterNot(f => active(f.name)))(p.pos, p.info, p.errT)
      withoutActive.transform {
        case f: FuncApp if active(f.funcname) => HFActiveExp(f.args.head)(f.pos, f.info, f.errT)
      }
    }
  }
}
