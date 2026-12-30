// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.gobra.translator

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import viper.silver.{ast => vpr}

class TriggerCheckUnitTests extends AnyFunSuite with Matchers {

  private val xDecl = vpr.LocalVarDecl("x", vpr.Int)()
  private val x = xDecl.localVar
  private val f = vpr.Function("f", Seq(xDecl), vpr.Int, Seq.empty, Seq.empty, None)()
  private val xPlusOne = vpr.Add(x, vpr.IntLit(1)())()

  private def app(arg: vpr.Exp): vpr.Exp = vpr.FuncApp(f, Seq(arg))()

  /** Returns the number of errors for a method with precondition `forall x: Int :: { trigger } f(x) == 0`. */
  private def errorCount(trigger: vpr.Exp): Int = {
    val forall = vpr.Forall(Seq(xDecl), Seq(vpr.Trigger(Seq(trigger))()), vpr.EqCmp(app(x), vpr.IntLit(0)())())()
    val method = vpr.Method("m", Seq.empty, Seq.empty, Seq(forall), Seq.empty, None)()
    Translator.checkTriggers(vpr.Program(Seq.empty, Seq.empty, Seq(f), Seq.empty, Seq(method), Seq.empty)()).size
  }

  test("function applications are valid triggers") {
    errorCount(app(x)) shouldBe 0
    errorCount(vpr.Old(app(x))()) shouldBe 0
  }

  test("variables are invalid triggers") {
    errorCount(x) shouldBe 1
  }

  // TODO: arithmetic is only tolerated until PR #1015 is merged
  test("arithmetic is tolerated in triggers") {
    errorCount(xPlusOne) shouldBe 0
    errorCount(app(xPlusOne)) shouldBe 0
    errorCount(app(vpr.Minus(x)())) shouldBe 0
  }

  test("triggers must not contain conditionals, not even inside of arithmetic") {
    val cond = vpr.CondExp(vpr.TrueLit()(), x, x)()
    errorCount(app(cond)) shouldBe 1
    errorCount(app(vpr.Add(cond, x)())) shouldBe 1
  }

  test("triggers must not contain let expressions at the top") {
    errorCount(vpr.Let(vpr.LocalVarDecl("y", vpr.Int)(), x, app(x))()) shouldBe 1
  }
}
