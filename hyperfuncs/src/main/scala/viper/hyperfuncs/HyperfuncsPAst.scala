// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast.{Exp, Function, IntLit, Member, NoPosition, Position}
import viper.silver.parser._
import viper.silver.plugin.sif.SIFRelExp

case object PActiveKeyword extends PKw("active") with PKeywordLang
case object PHyperfunctionKeyword extends PKw("hyperfunction") with PKeywordLang

/**
  * `hyperfunction H(...): T requires P ensures Q { E }`: an ordinary function declaration after the keyword.
  * Viper checks and translates it like a function. The translation is marked with [[HyperfunctionInfo]].
  */
case class PHyperfunction(keyword: PReserved[PHyperfunctionKeyword.type], function: PFunction)(val pos: (Position, Position))
  extends PExtender with PMember {
  override def annotations: Seq[PAnnotation] = function.annotations
  override def declares: Seq[PGlobalDeclaration] = Seq(function)

  private var declarationChecked = false

  /**
    * Viper checks the signatures of extensions together with their bodies, after the signatures of functions.
    * Hyperfunctions call each other, so the first one checks the signatures of all.
    */
  override def typecheck(t: TypeChecker, n: NameAnalyser): Option[Seq[String]] = {
    val all = getAncestor[PProgram].toSeq.flatMap(_.deepCollect { case h: PHyperfunction => h })
    (all :+ this).filterNot(_.declarationChecked).foreach { h => t.checkDeclaration(h.function); h.declarationChecked = true }
    t.checkBody(function)
    None
  }

  override def translateMemberSignature(t: Translator): Function =
    Function(function.idndef.name, function.formalArgs map t.liftArgDecl, t.ttyp(function.resultType), null, null, null)(
      t.liftPos(function), HyperfunctionInfo.attachTo(Translator.toInfo(function.annotations, function),
        function.formalArgs.zipWithIndex.collect { case (a, i) if PExecIndex.isExecType(a.typ) => i }.toSet))

  override def translateMember(t: Translator): Member = {
    val f = t.getMembers()(function.idndef.name).asInstanceOf[Function]
    val translated = f.copy(pres = function.pres.toSeq.map(p => t.exp(p.e)), posts = function.posts.toSeq.map(p => t.exp(p.e)),
      body = function.body.map(b => t.exp(b.e.inner)))(f.pos, f.info, f.errT)
    t.getMembers()(f.name) = translated
    translated
  }
}

private[hyperfuncs] object PExecIndex {
  /** The executions are 0 and 1. */
  def checkLiteral(i: BigInt): Option[String] =
    if (HyperfuncsAst.Executions.contains(i.toInt) && i.isValidInt) None
    else Some(s"executions are numbered 0 and 1, but $i was given.")

  def isExecType(t: PType): Boolean = t match {
    case d: PDomainType => d.domain.name == HyperfuncsAst.ExecTypeName && d.typeArgs.isEmpty
    case _ => false
  }

  /** Checks an execution index: a literal 0 or 1, or an expression of type Exec. */
  def check(idx: PExp, t: TypeChecker, what: String): Option[String] = idx match {
    case PIntLit(i) => checkLiteral(i).map(m => s"The execution of $what is out of range: $m")
    case _ =>
      t.checkTopTyped(idx, None)
      if (isExecType(idx.typ)) None
      else Some(s"The execution of $what must be an integer literal or an expression of type ${HyperfuncsAst.ExecTypeName}, " +
        s"but has type ${idx.typ.pretty}.")
  }

  def translate(idx: PExp, t: Translator): Exp = idx match {
    case l@PIntLit(i) => HFExecLit(i)(t.liftPos(l))
    case _ => t.exp(idx)
  }
}

/** `rel(e, i)`, where `i` is an integer literal or an expression of type Exec. */
case class PHFRelExp(e: PExp, idx: PExp)(val pos: (Position, Position) = (NoPosition, NoPosition)) extends PExtender with PExp {
  override def typeSubstitutions: collection.Seq[PTypeSubstitution] = e.typeSubstitutions
  override def forceSubstitution(ts: PTypeSubstitution): Unit = e.forceSubstitution(ts)

  override def typecheck(t: TypeChecker, n: NameAnalyser): Option[Seq[String]] = {
    t.checkTopTyped(e, None)
    typ = e.typ
    PExecIndex.check(idx, t, "rel").map(Seq(_))
  }

  override def typecheck(t: TypeChecker, n: NameAnalyser, expected: PType): Option[Seq[String]] = {
    typecheck(t, n) match {
      case None if expected != e.typ && expected != TypeHelper.Impure && e.typ.isValidOrUndeclared =>
        t.checkTopTyped(e, Some(expected))
        None
      case res => res
    }
  }

  override def translateExp(t: Translator): Exp = idx match {
    case l@PIntLit(i) => SIFRelExp(t.exp(e), IntLit(i)(t.liftPos(l)))(t.liftPos(this))
    case _ => HFRelExp(t.exp(e), t.exp(idx))(t.liftPos(this))
  }
}

/** `active(i)`: execution `i` is active at the current program point. */
case class PHFActiveExp(idx: PExp)(val pos: (Position, Position) = (NoPosition, NoPosition)) extends PExtender with PExp {
  typ = TypeHelper.Bool

  override def typeSubstitutions: collection.Seq[PTypeSubstitution] = Seq(PTypeSubstitution.id)
  override def forceSubstitution(ts: PTypeSubstitution): Unit = {}

  override def typecheck(t: TypeChecker, n: NameAnalyser): Option[Seq[String]] =
    PExecIndex.check(idx, t, "active").map(Seq(_))

  override def typecheck(t: TypeChecker, n: NameAnalyser, expected: PType): Option[Seq[String]] =
    typecheck(t, n).orElse(
      if (expected == TypeHelper.Bool || expected == TypeHelper.Impure) None
      else Some(Seq(s"Expected type ${expected.pretty}, but got Bool.")))

  override def translateExp(t: Translator): Exp = HFActiveExp(PExecIndex.translate(idx, t))(t.liftPos(this))
}

/** A literal passed for an Exec parameter. Created by [[HyperfuncsPlugin.beforeResolve]]. */
case class PHFExecLit(lit: PIntLit, execType: PDomainType)(val pos: (Position, Position) = (NoPosition, NoPosition))
  extends PExtender with PExp {
  override def typeSubstitutions: collection.Seq[PTypeSubstitution] = Seq(PTypeSubstitution.id)
  override def forceSubstitution(ts: PTypeSubstitution): Unit = {}

  override def typecheck(t: TypeChecker, n: NameAnalyser): Option[Seq[String]] = {
    t.check(execType)
    typ = execType
    PExecIndex.checkLiteral(lit.i).map(Seq(_))
  }

  override def typecheck(t: TypeChecker, n: NameAnalyser, expected: PType): Option[Seq[String]] =
    typecheck(t, n).orElse(
      if (PExecIndex.isExecType(expected) || expected == TypeHelper.Impure) None
      else Some(Seq(s"Expected type ${expected.pretty}, but got ${HyperfuncsAst.ExecTypeName}.")))

  override def translateExp(t: Translator): Exp = HFExecLit(lit.i)(t.liftPos(this))
}
