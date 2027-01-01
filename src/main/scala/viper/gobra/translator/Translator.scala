// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2020 ETH Zurich.

package viper.gobra.translator


import viper.gobra.ast.internal.Program
import viper.gobra.backend.BackendVerifier
import viper.gobra.frontend.{Config, PackageInfo}
import viper.gobra.reporting.{ConsistencyError, GeneratedViperMessage, TransformerFailureMessage, VerifierError}
import viper.gobra.translator.context.DfltTranslatorConfig
import viper.gobra.translator.encodings.programs.ProgramsImpl
import viper.gobra.translator.transformers.{AssumeTransformer, TerminationDomainTransformer, ViperTransformer}
import viper.gobra.translator.util.PreconditionRecursion
import viper.gobra.util.Violation
import viper.silver.ast.{AbstractSourcePosition, SourcePosition}
import viper.silver.ast.pretty.FastPrettyPrinter
import viper.silver.ast.utility.Consistency
import viper.silver.ast.utility.rewriter.Traverse
import viper.silver.verifier.{AbstractError, ConsistencyError => SilverConsistencyError}
import viper.silver.{ast => vpr}

object Translator {

  private def createConsistencyErrors(errs: Seq[AbstractError]): Vector[ConsistencyError] =
    errs.map(err => ConsistencyError(err.readableMessage, sourcePosition(err.pos))).toVector

  private def sourcePosition(pos: vpr.Position): Option[SourcePosition] = pos match {
    case sp: AbstractSourcePosition => Some(new SourcePosition(sp.file, sp.start, sp.end))
    case _ => None
  }

  /**
    * Checks that no precondition of a pure function depends on the function itself. This is checked independently of
    * `config.checkConsistency` because it is caused by the input program and not by Gobra's encoding.
    */
  private def checkPreconditionRecursion(task: BackendVerifier.Task): Either[Vector[VerifierError], BackendVerifier.Task] = {
    val cycles = PreconditionRecursion.findCycles(task.program)
    if (cycles.isEmpty) Right(task)
    else Left(cycles.map(c => ConsistencyError(c.message, sourcePosition(c.call.pos))))
  }

  /**
    * Checks that all triggers in `program` are valid.
    *
    * Silver enforces this rule only when it translates a parsed program. Hence, `checkTransitively` does not report
    * invalid triggers for programs that are directly constructed as an AST.
    *
    * Integer arithmetic is tolerated in triggers, even though Viper forbids it, because the encoding of bounded integers
    * is going to translate arithmetic operations to function applications, which are allowed in triggers.
    * TODO: remove this exception once PR #1015 is merged.
    */
  private[translator] def checkTriggers(program: vpr.Program): Seq[SilverConsistencyError] =
    program.deepCollect { case trigger: vpr.Trigger => trigger }.flatMap { trigger =>
      trigger.exps
        .filterNot(exp => Consistency.validTrigger(abstractArithmetic(exp), program))
        .map(exp => SilverConsistencyError(s"$exp is not a valid trigger", trigger.pos))
    }.distinct

  /** Replaces integer arithmetic in `exp` by applications of a dummy function. */
  private def abstractArithmetic(exp: vpr.Exp): vpr.Exp = exp.transform({
    case e@(_: vpr.Add | _: vpr.Sub | _: vpr.Mul | _: vpr.Div | _: vpr.Mod | _: vpr.Minus) =>
      val arith = e.asInstanceOf[vpr.Exp]
      vpr.FuncApp("arithmetic", arith.subExps)(arith.pos, arith.info, arith.typ, arith.errT)
  }, Traverse.BottomUp)

  def translate(program: Program, pkgInfo: PackageInfo)(config: Config): Either[Vector[VerifierError], BackendVerifier.Task] = {
    val translationConfig = new DfltTranslatorConfig()(config)
    val programTranslator = new ProgramsImpl()
    val task = programTranslator.translate(program)(translationConfig)

    val transformers: Seq[ViperTransformer] = Seq(
      new AssumeTransformer,
      new TerminationDomainTransformer,
    )

    val transformedTask = transformers.foldLeft[Either[Vector[VerifierError], BackendVerifier.Task]](Right(task)) {
      case (Right(t), transformer) => transformer.transform(t).left.map(createConsistencyErrors)
      case (errs, _) => errs
    }.flatMap(checkPreconditionRecursion)

    if (config.checkConsistency) {
      // errors in `transformedTask` are reported to the user and do not indicate a bug in the encoding
      transformedTask.foreach(task => {
        val consistencyErrs = task.program.checkTransitively ++ checkTriggers(task.program)
        if (consistencyErrs.nonEmpty) Violation.violation(createConsistencyErrors(consistencyErrs).toString)
      })
    }

    val inputs = config.packageInfoInputMap(pkgInfo).map(_.name)
    transformedTask.fold(
      errs => config.reporter report TransformerFailureMessage(inputs, errs),
      task => config.reporter report GeneratedViperMessage(config.taskName, inputs, () => sortAst(task.program), () => task.backtrack))
    transformedTask
  }

  /**
    * sorts AST members alphabetically to ease the comparison of (similar) Viper ASTs
    */
  def sortAst(program: vpr.Program): vpr.Program = {
    lazy val memberOrdering: Ordering[vpr.Member] = Ordering.by(_.name)
    implicit lazy val domainFnOrdering: Ordering[vpr.DomainFunc] = Ordering.by(_.name)
    implicit lazy val domainAxOrdering: Ordering[vpr.DomainAxiom] = Ordering.by(FastPrettyPrinter.pretty(_))

    def sortDomain(domain: vpr.Domain): vpr.Domain = {
      vpr.Domain(
        domain.name,
        domain.functions.sorted,
        domain.axioms.sorted,
        domain.typVars
      )(domain.pos, domain.info, domain.errT)
    }

    vpr.Program(
      program.domains.map(sortDomain).sorted(memberOrdering),
      program.fields.sorted(memberOrdering),
      program.functions.sorted(memberOrdering),
      program.predicates.sorted(memberOrdering),
      program.methods.sorted(memberOrdering),
      program.extensions.sorted(memberOrdering),
    )(program.pos, program.info, program.errT)
  }
}
