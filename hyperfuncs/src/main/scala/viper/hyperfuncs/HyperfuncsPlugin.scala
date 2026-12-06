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

  import fp.{ParserExtension, _file, exp, functionDecl, lineCol}
  import viper.silver.parser.FastParserCompanion.{PositionParsing, reservedKw, whitespace}

  def low[$: P]: P[PLowExp] = P(P(PLowKeyword) ~ "(" ~ exp ~ ")").map { case (_, e) => PLowExp(e)(_) }.pos
  def lowEvent[$: P]: P[PLowEventExp] = P(P(PLowEventKeyword)).map { _ => PLowEventExp()(_) }.pos
  def rel[$: P]: P[PHFRelExp] = P(P(PRelKeyword) ~ "(" ~ exp ~ "," ~ exp ~ ")").map { case (_, e, i) => PHFRelExp(e, i)(_) }.pos
  def active[$: P]: P[PHFActiveExp] = P(P(PActiveKeyword) ~ "(" ~ exp ~ ")").map { case (_, i) => PHFActiveExp(i)(_) }.pos
  def hyperfunction[$: P]: P[PAnnotationsPosition => PHyperfunction] = P(P(PHyperfunctionKeyword) ~ functionDecl).map {
    case (k, f) => ap: PAnnotationsPosition => PHyperfunction(k, f(PReserved.implied(PKw.Function))(ap))(ap.pos)
  }

  override def beforeParse(input: String, @unused isImported: Boolean): String = {
    if (HyperfuncsPlugin.registered.add(fp)) {
      ParserExtension.addNewKeywords(Set(PLowKeyword, PLowEventKeyword, PRelKeyword, PActiveKeyword, PHyperfunctionKeyword))
      ParserExtension.addNewDeclAtStart(hyperfunction(_))
      ParserExtension.addNewExpAtEnd(low(_))
      ParserExtension.addNewExpAtEnd(rel(_))
      ParserExtension.addNewExpAtEnd(active(_))
      ParserExtension.addNewExpAtEnd(lowEvent(_))
    }
    input
  }

  /** Declares the type Exec. Literals passed for Exec parameters become execution identifiers. */
  override def beforeResolve(input: PProgram): PProgram = {
    val hyper = input.deepCollect { case h: PHyperfunction => h.function }
    val execPositions: Map[String, Set[Int]] = hyper.map(f => f.idndef.name -> f.formalArgs.zipWithIndex.collect {
      case (a, i) if PExecIndex.isExecType(a.typ) => i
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

    def rewrite(p: PProgram, extra: Seq[PMember]): PProgram = {
      val members = p.members.map(m => if (execPositions.isEmpty) m else literals.execute[PMember](m))
      PProgram(p.imported.map(rewrite(_, Nil)), members ++ extra)(p.pos, p.localErrors, p.offsets, p.rawProgram)
    }
    rewrite(input, Seq(HyperfuncsPlugin.execDomain))
  }

  private var config: HyperfuncsConfig = HyperfuncsConfig()

  /**
    * Checks the static rules, then prepares the program for the termination plugin and the product.
    * Runs for parsed programs and for ASTs from front ends, so hyperfunctions are found by their [[HyperfunctionInfo]].
    */
  override def beforeMethodFilter(input: Program): Program = {
    config = HyperfuncsConfig.of(input)
    val hyperNames = input.functions.filter(f => HyperfunctionInfo.isHyperfunction(f.info)).map(_.name).toSet
    new HyperfuncsChecks(input, hyperNames, reportError).check()
    if (errors.nonEmpty) input
    else HyperfuncsPreprocessing(input, hyperNames)
  }

  /** Builds the product. Runs after Viper's default plugins, in particular the termination plugin. */
  override def beforeVerify(input: Program): Program = {
    val transformer = new ExtendedProduct(HyperfuncsPreprocessing.unmark(input), config)
    transformer.Config.reportError = this.reportError
    // The SIF plugin assumes by default that execution 0 is active at the start of each method. That is sound only
    // if both executions are treated alike. `active(i)` and `rel(e, i)` single out one, so every activation is verified.
    transformer.Config.optimizeRestrictActVars = false
    transformer.Config.enableExperimentalFeatures = config.sifExperimental
    transformer.Config.enableGotoLowEventEncoding = config.sifGotoLowEvent
    transformer.Config.transformedProgramCallback = config.productCallback
    transformer.product()
  }
}

object HyperfuncsPlugin {
  /** `domain Exec {}` */
  private def execDomain: PDomain = PDomain(Nil, PReserved.implied(PKw.Domain),
    PIdnDef(HyperfuncsAst.ExecTypeName)(NoPosition, NoPosition), None, None, PDelimited.impliedBlock(Nil))(NoPosition, NoPosition)

  /** Parsers whose parser extension already contains this plugin's syntax. */
  private val registered: mutable.Set[FastParser] =
    scala.jdk.CollectionConverters.SetHasAsScala(
      java.util.Collections.newSetFromMap(new java.util.WeakHashMap[FastParser, java.lang.Boolean]())).asScala
}
