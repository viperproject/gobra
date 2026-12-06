// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.gobra.translator.transformers.hyper

import viper.gobra.backend.BackendVerifier
import viper.gobra.translator.transformers.ViperTransformer
import viper.silver.ast._
import viper.silver.plugin.sif._
import viper.silver.verifier.{AbstractError, ConsistencyError}

/**
  * Used when hyper mode is disabled: replaces low expressions and low event expressions by `true`.
  * Since this changes the proof obligations of members with a body, a consistency error is reported for such members.
  * `rel` expressions cannot be removed and, thus, always result in a consistency error.
  */
class RemoveLowTransformer extends ViperTransformer {

  override def transform(task: BackendVerifier.Task): Either[Seq[AbstractError], BackendVerifier.Task] =
    removeLow(task.program).map(BackendVerifier.Task(_, task.backtrack))

  def removeLow[N <: Node](n: N): Either[Seq[AbstractError], N] = {
    def memberHasProofObligations(m: Member): Boolean = m match {
      case m: Method => m.body.nonEmpty
      case m: Function => m.body.nonEmpty
      case _ => true // conservative choice
    }

    var errs: Seq[AbstractError] = Seq.empty

    def removeNodeAndReportErrorIfProofObligationsChange(n: ExtensionExp, optMember: Option[Member], message: String): (Node, Option[Member]) = {
      if (optMember.forall(memberHasProofObligations)) {
        errs = errs :+ ConsistencyError(message, n.pos)
      }
      (TrueLit()(n.pos, n.info, n.errT), optMember)
    }
    val transformedN = n.transformWithContext[Option[Member]]({
      case (m: Member, _) => (m, Some(m)) // keep node unchanged and propagate `m` as context
      case (n: SIFLowExp, optMember) =>
        removeNodeAndReportErrorIfProofObligationsChange(n, optMember, s"Low expression found: ${n.exp}")
      case (n: SIFLowEventExp, optMember) =>
        removeNodeAndReportErrorIfProofObligationsChange(n, optMember, s"Low context expression found")
      case (n: SIFRelExp, optMember) =>
        // it's unclear how to remove a `rel(_, _)` expressions while preserving well-typedness. Thus,
        // we always report an error:
        errs = errs :+ ConsistencyError(s"Rel expression found: $n", n.pos)
        (n, optMember)
    }, None)
    if (errs.isEmpty) Right(transformedN)
    else Left(errs)
  }
}
