// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast._
import viper.silver.ast.pretty.FastPrettyPrinter.{ContOps, parens, show, text}
import viper.silver.ast.pretty.PrettyPrintPrimitives
import viper.silver.verifier.{Failure, VerificationResult}
import viper.silver.verifier.errors.Internal
import viper.silver.verifier.reasons.FeatureUnsupported

/** AST nodes of the plugin. `low`, `lowEvent` and `rel` with a literal reuse the SIF plugin's nodes. */
object HyperfuncsAst {
  /** The two executions that relational assertions relate. */
  val Executions: Seq[Int] = Seq(0, 1)

  /** The name of the type of execution identifiers. */
  val ExecTypeName: String = "Exec"
  val ExecType: DomainType = DomainType(ExecTypeName, Map.empty[TypeVar, Type])(Seq.empty)

  def isExecType(t: Type): Boolean = t match {
    case DomainType(ExecTypeName, _) => true
    case _ => false
  }

  /** These nodes are translated before verification; reaching it is a bug in the plugin. */
  def unsupported(n: Exp, what: String): VerificationResult =
    Failure(Seq(Internal(n, FeatureUnsupported(n, s"$what reached verification; the hyperfunctions plugin did not translate it."))))
}

/** `active(i)`: execution `i` is active at the current program point. `idx` is an integer literal or has type Exec. */
case class HFActiveExp(idx: Exp)(val pos: Position = NoPosition, val info: Info = NoInfo, val errT: ErrorTrafo = NoTrafos)
  extends ExtensionExp {
  override def extensionSubnodes: Seq[Node] = Seq(idx)
  override def typ: Type = Bool
  override def extensionIsPure: Boolean = true
  override def verifyExtExp(): VerificationResult = HyperfuncsAst.unsupported(this, "active")
  override def prettyPrint: PrettyPrintPrimitives#Cont = text("active") <> parens(show(idx))
}

/** `rel(e, i)` where `i` has type Exec. With a literal `i`, the SIF plugin's `SIFRelExp` is used. */
case class HFRelExp(exp: Exp, idx: Exp)(val pos: Position = NoPosition, val info: Info = NoInfo, val errT: ErrorTrafo = NoTrafos)
  extends ExtensionExp {
  override def extensionSubnodes: Seq[Node] = Seq(exp, idx)
  override def typ: Type = exp.typ
  override def extensionIsPure: Boolean = exp.isPure
  override def verifyExtExp(): VerificationResult = HyperfuncsAst.unsupported(this, "rel")
  override def prettyPrint: PrettyPrintPrimitives#Cont = text("rel") <> parens(show(exp) <> text(",") <+> show(idx))
}

/** A literal passed for an Exec parameter of a hyperfunction. */
case class HFExecLit(n: BigInt)(val pos: Position = NoPosition, val info: Info = NoInfo, val errT: ErrorTrafo = NoTrafos)
  extends ExtensionExp {
  override def extensionSubnodes: Seq[Node] = Seq.empty
  override def typ: Type = HyperfuncsAst.ExecType
  override def extensionIsPure: Boolean = true
  override def verifyExtExp(): VerificationResult = HyperfuncsAst.unsupported(this, "An execution identifier")
  override def prettyPrint: PrettyPrintPrimitives#Cont = text(n.toString)
}

/**
  * Used by [[ExtendedProduct]]: stands for an expression that is already translated. The SIF plugin's translation
  * would otherwise translate it again, e.g., rename execution 1's fields a second time.
  */
case class HFHole(id: Int, holeTyp: Type)(val pos: Position = NoPosition, val info: Info = NoInfo, val errT: ErrorTrafo = NoTrafos)
  extends ExtensionExp {
  override def extensionSubnodes: Seq[Node] = Seq.empty
  override def typ: Type = holeTyp
  override def extensionIsPure: Boolean = true
  override def verifyExtExp(): VerificationResult = HyperfuncsAst.unsupported(this, "A hole")
  override def prettyPrint: PrettyPrintPrimitives#Cont = text(s"hole$id")
}
