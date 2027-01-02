// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2020 ETH Zurich.

package viper.gobra.frontend.info

import org.bitbucket.inkytonik.kiama.relation.Tree
import viper.gobra.ast.frontend._
import viper.gobra.frontend.info.base.SymbolTable.{Method, MethodSpec, Regular, TypeMember}
import viper.gobra.frontend.info.base.Type.{InterfaceT, Type}
import viper.gobra.frontend.info.implementation.resolution.{AdvancedMemberSet, MemberPath}
import viper.gobra.theory.Addressability
import viper.gobra.util.GoString

trait TypeInfo extends ExternalTypeInfo {

  def typOfExprOrType(expr: PExpressionOrType): Type
  def addressability(expr: PExpression): Addressability
  def addressableVar(id: PIdnNode): Addressability

  def tree: Tree[PNode, PPackage]

  def regular(n: PIdnNode): Regular

  def isDef(n: PIdnUnk): Boolean
  def isEffectfulConversion(c: AstPattern.Conversion): Boolean

  def resolve(n: PExpressionOrType): Option[AstPattern.Pattern]
  def exprOrType(n: PExpressionOrType): Either[PExpression, PType]

  def memberSet(t: Type): AdvancedMemberSet[TypeMember]
  def getMember(t: Type, name: String): Option[(TypeMember, Vector[MemberPath])] = memberSet(t).lookupWithPath(name)

  def nilType(n: PNilLit): Option[Type]

  def interfaceImplementations: Map[InterfaceT, Set[Type]]
  /** maps interface types to the interface types that they embed directly */
  def embeddedInterfaces: Map[InterfaceT, Set[InterfaceT]]
  /** returns a description for error messages, which is the name of the type if `t` is the type of an interface declaration */
  def describeType(t: Type): String
  def missingImplProofs: Vector[(Type, InterfaceT, Method, MethodSpec)]

  def freeVariables(n: PNode): Vector[PIdnNode]
  def freeModified(n: PNode): Vector[PIdnNode]
  def freeDeclared(n: PNode): Vector[PIdnNode]

  def capturedLocalVariables(decl: PClosureDecl): Vector[PIdnNode]

  def evalBoolOrFail(exp: PExpression): Boolean
  def evalIntOrFail(exp: PExpression): BigInt
  def evalStringOrFail(exp: PExpression): GoString
  def evalPermOrFail(exp: PExpression): (BigInt, BigInt)

  val globalVarDeclsSortedByDeps: PProgram => Vector[PVarDecl]
}
