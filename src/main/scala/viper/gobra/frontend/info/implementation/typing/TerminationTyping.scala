// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.gobra.frontend.info.implementation.typing

import org.bitbucket.inkytonik.kiama.util.Messaging.{Messages, error}
import viper.gobra.ast.frontend.{PClosureSpecDecl, PCodeRootWithSpec, PMethodSig, PNode, PTerminationMeasure, PTupleTerminationMeasure, PWildcardMeasure}
import viper.gobra.frontend.info.implementation.TypeInfoImpl

/**
  * Collects the functionality to reason about termination measures. Checks about termination
  * measures that are shared by multiple well-definedness checks should live here, such that
  * all of them reason about termination in a consistent way.
  */
trait TerminationTyping extends BaseTyping { this: TypeInfoImpl =>

  /**
    * Returns whether termination of `n` (a member, closure, loop, or outline statement) is checked independently of
    * the config. This is the case for pure members and ghost code because soundness relies on their termination.
    * For all other nodes, termination is only checked if `enableExperimentalImpureTermination` is set. Otherwise,
    * their termination measures are type-checked but not encoded.
    *
    * Note that this must not depend on the config because the type information of imported packages might be cached
    * and, thus, have been computed for a different config.
    */
  override def isTerminationAlwaysChecked(n: PNode): Boolean = n match {
    case m: PCodeRootWithSpec if m.spec.isPure => true
    // The ghostness of these nodes is given by a flag. In particular, `isEnclosingGhost` does not apply to
    // closure spec declarations because they are ghost members even if they specify actual closures.
    case d: PClosureSpecDecl => d.isGhost
    case s: PMethodSig => s.isGhost
    case _ => isEnclosingGhost(n)
  }

  private[typing] def isConditional(measure: PTerminationMeasure): Boolean = measure match {
    case PTupleTerminationMeasure(_, cond) => cond.nonEmpty
    case PWildcardMeasure(cond) => cond.nonEmpty
  }

  /**
    * Returns errors unless `measures` guarantee that `n` (a member or a loop) terminates on every call.
    * This is the case if the specification contains a non-conditional termination measure:
    * conditional measures only guarantee termination when one of their conditions holds.
    * A non-conditional wildcard measure also guarantees termination (albeit without proof).
    * Note that, unlike Viper, Gobra currently does not support marking a member as possibly
    * non-terminating by means of a termination measure.
    *
    * `mustTerminateMsg` states why `n` has to terminate, and is used as the prefix of all
    * reported errors.
    */
  private[typing] def guaranteedTerminationErrors(n: PNode, measures: Vector[PTerminationMeasure], mustTerminateMsg: String): Messages =
    error(n, s"$mustTerminateMsg, but no termination measure was found.", measures.isEmpty) ++
      measures.flatMap { m =>
        error(m,
          s"$mustTerminateMsg, but Gobra does currently not support conditional termination measures to establish termination.",
          isConditional(m))
      }

  private[typing] def hasSameMeasureType(measures: Vector[PTerminationMeasure]): Boolean = {
    val tupleMeasureTypes = measures
      .collect { case ttm: PTupleTerminationMeasure => ttm }
      .map(_.tuple.map(typ))
    tupleMeasureTypes forall (_.equals(tupleMeasureTypes.head))
  }

  private[typing] def wellDefTerminationMeasure(measure: PTerminationMeasure): Messages = measure match {
    case PTupleTerminationMeasure(tuple, cond) =>
      tuple.flatMap(p => comparableType.errors(exprType(p))(p) ++ isWeaklyPureExpr(p)) ++
        cond.toVector.flatMap(p => assignableToSpec(p) ++ isPureExpr(p))
    case PWildcardMeasure(cond) =>
      cond.toVector.flatMap(p => assignableToSpec(p) ++ isPureExpr(p))
  }
}
