// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast._

/**
  * Marks a hyperfunction, and the termination proofs that Viper's termination plugin generates from it.
  *  - Parsed hyperfunctions are marked by their translation ([[PHyperfunction]]); front ends that build Viper ASTs mark
  *    them themselves.
  *  - `low`, `rel` and `lowEvent` are the SIF plugin's nodes, `active(i)` is [[HFActiveExp]].
  *  - Options are attached to the program ([[HyperfuncsConfig]]).
  *
  * @param execParams the positions of the execution parameters. They are integers; parsed programs give them the type
  *                   Exec. `rel(e, i)` with such a parameter is a case distinction over the executions.
  */
case class HyperfunctionInfo(execParams: Set[Int]) extends Info {
  override def comment: Seq[String] = Seq.empty
  override def isCached: Boolean = false
}

object HyperfunctionInfo {
  def of(info: Info): Option[HyperfunctionInfo] = info.getUniqueInfo[HyperfunctionInfo]

  def isHyperfunction(info: Info): Boolean = of(info).nonEmpty

  /** `info` marked as a hyperfunction with the execution parameters `execParams`. */
  def attachTo(info: Info, execParams: Set[Int]): Info = MakeInfoPair(HyperfunctionInfo(execParams), info.removeUniqueInfo[HyperfunctionInfo])

  /** `info` without the mark. It means nothing in the product. */
  def remove(info: Info): Info = info.removeUniqueInfo[HyperfunctionInfo]

  /** For each hyperfunction of `p`, the positions of its execution parameters. */
  def executionParameters(p: Program): Map[String, Set[Int]] =
    p.functions.flatMap(f => of(f.info).map(f.name -> _.execParams)).toMap
}
