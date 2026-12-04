// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast._
import viper.silver.plugin.sif.SIFLowExp

import scala.annotation.unused

/**
  * What [[HyperfuncEncoding]] needs from a product construction.
  *
  * Executions are numbered `0 … executions-1`. An *activation* `act` has one boolean per execution: is that execution
  * active here?
  */
trait ProductConstruction {

  /** The number of executions. */
  def executions: Int

  /** Are all executions always active? Then hyperfunctions take no activation parameters. */
  def activationIsTrivial: Boolean = false

  /** The unary expression `e` in execution `i`. */
  def inExecution(e: Exp, i: Int, act: Seq[Exp]): Exp

  /** The expression of `l` has the same value in executions `i` and `j`. */
  def lowComparison(l: SIFLowExp, i: Int, j: Int, act: Seq[Exp]): Exp

  /**
    * Runs `body` for the definition of a hyperfunction:
    *  - each of `params` has one copy per execution; `body` receives their declarations;
    *  - [[inExecution]] maps each parameter to its copy, and leaves the variables `oneValue` unchanged.
    */
  def inDefinition[T](params: Seq[LocalVarDecl], oneValue: Seq[String])(body: Seq[Seq[LocalVarDecl]] => T): T

  /** Optional: the product's own translation of an assertion in a hyperfunction's contract or boolean body. */
  def definitionAssertion(@unused e: Exp): Option[Exp] = None

  /** Optional: the product's own translation of a non-boolean hyperfunction body. */
  def definitionValue(@unused e: Exp): Option[Exp] = None
}
