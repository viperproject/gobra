// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import fastparse._
import viper.silver.ast.{NoPosition, Program}
import viper.silver.ast.utility.rewriter.StrategyBuilder
import viper.silver.parser._
import viper.silver.plugin.sif.{PLowEventExp, PLowEventKeyword, PLowExp, PLowKeyword, PRelKeyword}
import viper.silver.plugin.{ParserPluginTemplate, SilverPlugin}
import viper.silver.verifier.ConsistencyError

import scala.annotation.unused
import scala.collection.mutable

/**
  * Hyperfunctions for Viper, on top of Viper's information-flow (SIF) plugin.
  * Use it instead of the SIF plugin: `--plugin viper.hyperfuncs.HyperfuncsPlugin`.
  * {{{
  * hyperfunction H(x: T, i: Exec, ...): R   // a function over the executions
  *   requires P
  *   ensures  Q
  * { E }
  *
  * low(e)          // e has the same value in all active executions
  * rel(e, i)       // e in execution i; defined only if active(i)
  * active(i)       // execution i is active here
  * lowEvent        // all executions reach this point, or none does
  * forall i: Exec :: E, exists i: Exec :: E
  * }}}
  * See README.md for the semantics and the static rules.
  */
class HyperfuncsPlugin(@unused reporter: viper.silver.reporter.Reporter,
                       @unused logger: ch.qos.logback.classic.Logger,
                       @unused config: viper.silver.frontend.SilFrontendConfig,
                       fp: FastParser) extends SilverPlugin with ParserPluginTemplate {

  import fp.{ParserExtension, _file, exp, lineCol}
  import viper.silver.parser.FastParserCompanion.{PositionParsing, reservedKw, whitespace}

  def low[$: P]: P[PLowExp] = P(P(PLowKeyword) ~ "(" ~ exp ~ ")").map { case (_, e) => PLowExp(e)(_) }.pos
  def lowEvent[$: P]: P[PLowEventExp] = P(P(PLowEventKeyword)).map { _ => PLowEventExp()(_) }.pos
  def rel[$: P]: P[PHFRelExp] = P(P(PRelKeyword) ~ "(" ~ exp ~ "," ~ exp ~ ")").map { case (_, e, i) => PHFRelExp(e, i)(_) }.pos
  def active[$: P]: P[PHFActiveExp] = P(P(PActiveKeyword) ~ "(" ~ exp ~ ")").map { case (_, i) => PHFActiveExp(i)(_) }.pos

  override def beforeParse(input: String, isImported: Boolean): String = {
    if (HyperfuncsPlugin.registered.add(fp)) {
      ParserExtension.addNewKeywords(Set(PLowKeyword, PLowEventKeyword, PRelKeyword, PActiveKeyword))
      ParserExtension.addNewExpAtEnd(low(_))
      ParserExtension.addNewExpAtEnd(rel(_))
      ParserExtension.addNewExpAtEnd(active(_))
      ParserExtension.addNewExpAtEnd(lowEvent(_))
    }
    // `hyperfunction` becomes `@hf()function`, so Viper checks hyperfunctions like other functions.
    // Both have the same length, so source positions do not change.
    val declarations = HyperfuncsPlugin.declaration.replaceAllIn(input, m => m.group(1) + HyperfuncsPlugin.annotatedFunction)
    // the type Exec, declared once, in the verified file
    if (isImported) declarations else declarations + s"\n\ndomain ${HyperfuncsAst.ExecTypeName} {}\n"
  }

  /** Literals passed for Exec parameters become execution identifiers. */
  override def beforeResolve(input: PProgram): PProgram = {
    val hyper = input.functions.filter(_.annotations.exists(_.key.str == HyperfuncsAnnotations.surfaceHyperfunctionKey))
    val execPositions: Map[String, Set[Int]] = hyper.map(f => f.idndef.name -> f.formalArgs.zipWithIndex.collect {
      case (a, i) if PExecIndexHelper.isExec(a.typ) => i
    }.toSet).filter(_._2.nonEmpty).toMap

    val literals = StrategyBuilder.Slim[PNode]({
      case c: PCall if execPositions.contains(c.idnref.name) =>
        val positions = execPositions(c.idnref.name)
        val args = c.args.zipWithIndex.map {
          case (l: PIntLit, k) if positions(k) =>
            PHFExecLit(l, PDomainType(PIdnRef[PTypeDeclaration](HyperfuncsAst.ExecTypeName)(l.pos), None)(l.pos))(l.pos)
          case (a, _) => a
        }
        PCall(c.idnref, c.callArgs.update(args), c.typeAnnotated)(c.pos)
    })

    def rewrite(p: PProgram): PProgram = {
      val members = p.members.map(m => if (execPositions.isEmpty) m else literals.execute[PMember](m))
      PProgram(p.imported.map(rewrite), members)(p.pos, p.localErrors, p.offsets, p.rawProgram)
    }
    rewrite(input)
  }

  private var config: HyperfuncsConfig = HyperfuncsConfig()
  private var execParams: Map[String, Set[Int]] = Map.empty

  /**
    * Checks the static rules, then prepares the program for the termination plugin and the product.
    * Runs for parsed programs and for ASTs from front ends, so hyperfunctions are found by their annotations.
    */
  override def beforeMethodFilter(input: Program): Program = {
    config = HyperfuncsConfig.of(input)
    val normalized = HyperfuncsAnnotations.normalize(input)
    val hyperNames = normalized.functions.filter(f => HyperfuncsAnnotations.isHyperfunction(f.info)).map(_.name).toSet
    new HyperfuncsChecks(normalized, hyperNames, reportError).check()
    if (errors.nonEmpty) input
    else {
      val (prepared, params) = HyperfuncsPreprocessing(normalized, hyperNames, config.executions)
      execParams = params
      prepared
    }
  }

  /** Builds the product. Runs after Viper's default plugins, in particular the termination plugin. */
  override def beforeVerify(input: Program): Program = {
    val transformer = new ExtendedProduct
    if (config.executions != transformer.executions)
      reportError(ConsistencyError(s"This product construction relates ${transformer.executions} executions, but " +
        s"${config.executions} were requested.", NoPosition))
    transformer.Config.reportError = this.reportError
    // The SIF plugin assumes by default that execution 0 is active at the start of each method. That is sound only
    // if both executions are treated alike. `active(i)` and `rel(e, i)` single out one, so every activation is verified.
    transformer.Config.optimizeRestrictActVars = false
    transformer.Config.enableExperimentalFeatures = config.sifExperimental
    transformer.Config.enableGotoLowEventEncoding = config.sifGotoLowEvent
    transformer.Config.transformedProgramCallback = config.productCallback
    transformer.transformProgram(HyperfuncsPreprocessing.unmark(input), execParams, config)
  }
}

object HyperfuncsPlugin {
  /** The keyword `hyperfunction` at the start of a line, i.e., of a declaration. */
  private val declaration = "(?m)^([ \\t]*)hyperfunction(?=[ \\t\\n])".r
  /** `@hf()function` has the length of `hyperfunction`. */
  private val annotatedFunction = s"@${HyperfuncsAnnotations.surfaceHyperfunctionKey}()function"
  assert(annotatedFunction.length == "hyperfunction".length)

  /** Parsers whose parser extension already contains this plugin's syntax. */
  private val registered: mutable.Set[FastParser] =
    java.util.Collections.newSetFromMap(new java.util.WeakHashMap[FastParser, java.lang.Boolean]()).asInstanceOf[java.util.Set[FastParser]] match {
      case s => scala.jdk.CollectionConverters.SetHasAsScala(s).asScala
    }
}

private object PExecIndexHelper {
  def isExec(t: PType): Boolean = t match {
    case d: PDomainType => d.domain.name == HyperfuncsAst.ExecTypeName && d.typeArgs.isEmpty
    case _ => false
  }
}
