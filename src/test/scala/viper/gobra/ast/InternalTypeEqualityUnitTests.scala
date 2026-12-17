// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.gobra.ast

import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers
import viper.gobra.ast.internal._
import viper.gobra.theory.Addressability

class InternalTypeEqualityUnitTests extends AnyFunSuite with Matchers {

  private val sh = Addressability.Shared
  private val ex = Addressability.Exclusive

  private def int(a: Addressability): Type = IntT(a)
  private def bool(a: Addressability): Type = BoolT(a)
  private def defined(name: String, a: Addressability): Type = DefinedT(name, a)

  /** Pairs of type constructors, each applied to an element type and an addressability. */
  private val unaryConstructors: Seq[(String, (Type, Addressability) => Type)] = Seq(
    // the base type of a pointer is always shared
    "PointerT" -> ((t, a) => PointerT(t.withAddressability(Addressability.pointerBase), a)),
    "SliceT" -> ((t, a) => SliceT(t, a)),
    "SequenceT" -> ((t, a) => SequenceT(t, a)),
    "SetT" -> ((t, a) => SetT(t, a)),
    "MultisetT" -> ((t, a) => MultisetT(t, a)),
    "OptionT" -> ((t, a) => OptionT(t, a)),
    "ChannelT" -> ((t, a) => ChannelT(t, a)),
  )

  unaryConstructors.foreach { case (name, mk) =>
    test(s"$name: equal element types are equal without modifiers") {
      mk(defined("T", sh), ex).equalsWithoutMod(mk(defined("T", sh), sh)) shouldBe true
      mk(defined("T", sh), ex).equalsWithoutMod(mk(defined("T", ex), ex)) shouldBe true
      mk(int(ex), ex).equalsWithoutMod(mk(int(sh), sh)) shouldBe true
    }

    test(s"$name: different element types are not equal") {
      mk(defined("T", sh), ex).equalsWithoutMod(mk(defined("U", sh), ex)) shouldBe false
      mk(int(ex), ex).equalsWithoutMod(mk(bool(ex), ex)) shouldBe false
    }
  }

  test("TupleT: tuples of different lengths are not equal") {
    TupleT(Vector(int(ex)), ex).equalsWithoutMod(TupleT(Vector(int(ex), int(ex)), ex)) shouldBe false
    TupleT(Vector(int(ex), int(ex)), ex).equalsWithoutMod(TupleT(Vector(int(ex)), ex)) shouldBe false
    TupleT(Vector(int(ex), bool(ex)), ex).equalsWithoutMod(TupleT(Vector(int(sh), bool(sh)), sh)) shouldBe true
  }

  test("PredT: predicate types of different arities are not equal") {
    PredT(Vector(int(ex)), ex).equalsWithoutMod(PredT(Vector(int(ex), int(ex)), ex)) shouldBe false
    PredT(Vector(int(ex)), ex).equalsWithoutMod(PredT(Vector(int(sh)), sh)) shouldBe true
  }

  test("FunctionT: function types with different numbers of results are not equal") {
    FunctionT(Vector(int(ex)), Vector(int(ex)), ex).equalsWithoutMod(FunctionT(Vector(int(ex)), Vector(int(ex), int(ex)), ex)) shouldBe false
    FunctionT(Vector(int(ex)), Vector(int(ex)), ex).equalsWithoutMod(FunctionT(Vector(int(sh)), Vector(int(sh)), sh)) shouldBe true
  }
}
