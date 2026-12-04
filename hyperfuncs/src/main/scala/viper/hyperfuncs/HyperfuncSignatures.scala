// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast._
import viper.silver.verifier.reasons.AssertionFalse

/**
  * The part of the hyperfunction encoding that every product construction shares: signatures and calls.
  *
  * A hyperfunction `H(ē, x̄)` over k executions becomes `H(a₀ … aₖ₋₁, ē, x̄₀ … x̄ₖ₋₁)`:
  *  - activation flags `aᵢ`, if executions may be inactive;
  *  - the execution parameters `ē`, once;
  *  - one copy `x̄ᵢ` of the other parameters per execution.
  *
  * Each product construction translates the contracts and bodies of hyperfunctions itself.
  *
  * @param execParams for each hyperfunction, the positions of its execution parameters
  */
class HyperfuncSignatures(execParams: Map[String, Set[Int]]) {

  private def execs(name: String): Set[Int] = execParams.getOrElse(name, Set.empty)

  /**
    * The parameters of the translation of `f`.
    *
    * @param flags the activation flags, or none
    * @param copy  `copy(x, i)` is the copy of parameter `x` for execution `i`
    */
  def parameters(f: Function, flags: Seq[LocalVarDecl], executions: Int,
                 copy: (LocalVarDecl, Int) => LocalVarDecl): HyperfuncParameters = {
    val (execArgs, valueArgs) = f.formalArgs.zipWithIndex.partition { case (_, i) => execs(f.name)(i) }
    HyperfuncParameters(flags, execArgs.map(_._1), (0 until executions).map(i => valueArgs.map(a => copy(a._1, i))))
  }

  /**
    * The translation of the call `f`.
    *
    * @param flags   the caller's activation, or none
    * @param execArg the argument for an execution parameter, which has one value for all executions
    * @param arg     `arg(e, i)` is the argument `e` in execution `i`
    */
  def call(f: FuncApp, flags: Seq[Exp], executions: Int, execArg: Exp => Exp, arg: (Exp, Int) => Exp): FuncApp = {
    val indexed = f.args.zipWithIndex
    val execArgs = indexed.collect { case (a, k) if execs(f.funcname)(k) => execArg(a) }
    val valueArgs = (0 until executions).flatMap(i => indexed.collect { case (a, k) if !execs(f.funcname)(k) => arg(a, i) })
    // errors show the call as written, not its translation over the executions
    val shown = ReTrafo({ case AssertionFalse(_) => AssertionFalse(f) })
    FuncApp(f.funcname, flags ++ execArgs ++ valueArgs)(f.pos, f.info, f.typ, MakeTrafoPair(shown, f.errT))
  }
}

/** The parameters of a translated hyperfunction. */
case class HyperfuncParameters(flags: Seq[LocalVarDecl], execs: Seq[LocalVarDecl], copies: Seq[Seq[LocalVarDecl]]) {
  def all: Seq[LocalVarDecl] = flags ++ execs ++ copies.flatten

  /** The variables with one value for all executions. */
  def oneValue: Set[String] = execs.map(_.name).toSet
}
