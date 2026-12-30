// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2020 ETH Zurich.

package viper.gobra.frontend.info.implementation.typing

import org.bitbucket.inkytonik.kiama.util.Message
import org.bitbucket.inkytonik.kiama.util.Messaging.{Messages, check, error, noMessages}
import viper.gobra.ast.frontend.{AstPattern => ap, _}
import viper.gobra.frontend.info.base.SymbolTable.{AdtDestructor, AdtDiscriminator, GlobalVariable, SingleConstant}
import viper.gobra.frontend.info.base.Type.{StringT, _}
import viper.gobra.frontend.info.base.{SymbolTable => st}
import viper.gobra.frontend.info.implementation.TypeInfoImpl
import viper.gobra.util.TypeBounds.UnboundedInteger
import viper.gobra.util.{Constants, TypeBounds, Violation}

import scala.annotation.nowarn

trait ExprTyping extends BaseTyping { this: TypeInfoImpl =>

  import viper.gobra.util.Violation._

  val INT_TYPE: Type = IntT(config.typeBounds.Int)
  val UNTYPED_INT_CONST: Type = IntT(config.typeBounds.UntypedConst)
  // default type of unbounded integer constant expressions when they must have a type
  val DEFAULT_INTEGER_TYPE: Type = INT_TYPE
  // Maximum value allowed by the Go compiler for the right operand of `<<` when both operands
  // are constant (obtained empirically)
  val MAX_SHIFT: Int = 512

  lazy val wellDefExprAndType: WellDefinedness[PExpressionAndType] = createWellDef {
    case n: PNamedOperand =>
      resolve(n) match {
        /* A closure name can only be used as a spec, if we are not directly within the closure itself
           (the same limitation applies within closures nested inside the closure itself) */
        case Some(ap.Closure(id, _)) => error(n, s"expected valid operand, got closure declaration name $n",
          !tree.parent(n).head.isInstanceOf[PClosureSpecInstance] &&
            tryEnclosingFunctionLit(n).fold(true)(lit => lit.id.fold(true)(encId => encId.name != id.name)))
        // An untyped integer constant used where the context imposes a type must be representable in
        // that type, exactly like a literal (see the PIntLit case of wellDefActualExpr): with
        // `const c = 300`, `var x uint8 = c`, `return c`, `g(c)`, and `x == c` for `x uint8` are all
        // invalid Go. As for literals, an inner node of a larger untyped constant expression is not
        // checked, only the outermost node is. Note that the operand's own type must not be computed
        // here, since typing an expression presupposes its well-definedness; the check only needs
        // the structural predicate and the constant's value.
        case Some(_: ap.Constant) if isUntypedIntConst(n) && !isInnerNodeOfUntypedIntConst(n) =>
          intExprWithinTypeBounds(n, UNTYPED_INT_CONST)
        case Some(_: ap.ClosureSpec) => closureSpecOnlyUsedInSpecInstance(n)
        case _ => noMessages
      } // no more checks to avoid cycles

    case n: PDeref =>
      resolve(n) match {
        case Some(p: ap.Deref) =>
          exprType(p.base) match {
            case Single(PointerT(_)) => noMessages
            case t => error(n, s"expected pointer type but got $t")
          }

        case Some(_: ap.PointerType) => noMessages

        case _ => violation("Deref should always resolve to either the deref or pointer type pattern")
      }

    case n: PDot =>
      resolve(n) match {
        case Some(_: ap.FieldSelection) => noMessages
        case Some(_: ap.ReceivedMethod) => noMessages
        case Some(_: ap.ReceivedPredicate) => noMessages
        case Some(_: ap.MethodExpr) => noMessages
        case Some(_: ap.PredicateExpr) => noMessages
        // imported members, we simply assume that they are wellformed (and were checked in the other package's context)
        case Some(_: ap.Constant) => noMessages
        case Some(_: ap.GlobalVariable) => noMessages
        case Some(_: ap.Function) => noMessages
        case Some(_: ap.Closure) => violation(s"the name of a function literal should not be accessible from a different package")
        case Some(_: ap.ClosureSpec) => closureSpecOnlyUsedInSpecInstance(n)
        case Some(_: ap.NamedType) => noMessages
        case Some(_: ap.BuiltInType) => noMessages
        case Some(_: ap.Predicate) => noMessages
        case Some(_: ap.DomainFunction) => noMessages
        case Some(_: ap.AdtClause) => noMessages
        case Some(_: ap.AdtField) => noMessages

        // TODO: fully supporting packages results in further options: global variable
        // built-in members
        case Some(p: ap.BuiltInReceivedMethod) => memberType(p.symb) match {
          case t: AbstractType => t.messages(n, Vector(exprType(p.recv)))
          case t => error(n, s"expected an AbstractType for built-in method but got $t")
        }
        case Some(p: ap.BuiltInReceivedPredicate) => memberType(p.symb) match {
          case t: AbstractType => t.messages(n, Vector(exprType(p.recv)))
          case t => error(n, s"expected an AbstractType for built-in mpredicate but got $t")
        }
        case Some(p: ap.BuiltInMethodExpr) => memberType(p.symb) match {
          case t: AbstractType => t.messages(n, Vector(symbType(p.typ)))
          case t => error(n, s"expected an AbstractType for built-in method but got $t")
        }
        case Some(p: ap.BuiltInPredicateExpr) => memberType(p.symb) match {
          case t: AbstractType => t.messages(n, Vector(symbType(p.typ)))
          case t => error(n, s"expected an AbstractType for built-in mpredicate but got $t")
        }

        case _ => error(n, s"expected field selection, method or predicate with a receiver, method expression, predicate expression, adt constructor or discriminator or destructor, an imported member or a built-in member, but got $n")
      }
  }

  lazy val exprAndTypeType: Typing[PExpressionAndType] = createTyping[PExpressionAndType] {
    case n: PNamedOperand => exprOrType(n).fold(x => idType(x.asInstanceOf[PNamedOperand].id), _ => SortT)

    case n: PDeref =>
      resolve(n) match {
        case Some(p: ap.Deref) =>
          exprType(p.base) match {
            case Single(PointerT(t)) => t
            case t => violation(s"expected pointer but got $t")
          }
        case Some(_: ap.PointerType) => SortT
        case _ => violation("Deref should always resolve to either the deref or pointer type pattern")
      }

    case n: PDot =>
      resolve(n) match {
        case Some(p: ap.FieldSelection) => memberType(p.symb)
        case Some(p: ap.ReceivedMethod) => memberType(p.symb)
        case Some(p: ap.ReceivedPredicate) => memberType(p.symb)

        case Some(p: ap.MethodExpr) => memberType(p.symb) match {
          case f: FunctionT => extendFunctionType(f, typeSymbType(p.typ))
          case t => violation(s"a method should be typed to a function type, but got $t")
        }

        case Some(p: ap.PredicateExpr) => memberType(p.symb) match {
          case f: FunctionT => extendFunctionType(f, typeSymbType(p.typ))
          case t => violation(s"a predicate should be typed to a function type, but got $t")
        }

        // imported members, we simply assume that they are wellformed (and were checked in the other package's context)
        case Some(p: ap.Constant) => p.symb match {
          case sc: SingleConstant => sc.context.typ(sc.idDef)
          case _ => ???
        }
        case Some(p: ap.GlobalVariable) => p.symb match {
          case sv: GlobalVariable if sv.isSingleModeDecl =>
            sv.typOpt.map(sv.context.symbType).getOrElse(sv.context.typ(sv.expOpt.get))
          case mv: GlobalVariable =>
            // in this case, mv must occur in a declaration in AssignMode.Multi
            mv.expOpt.map(mv.context.typ) match {
              case Some(t: InternalTupleT) => t.ts(mv.idx)
              case t => violation(s"Expected a tuple, but got $t instead")
            }
        }
        case Some(p: ap.Function) => FunctionT(p.symb.args map p.symb.context.typ, p.symb.context.typ(p.symb.result))
        case Some(p: ap.ClosureSpec) => FunctionT(p.symb.args map p.symb.context.typ, p.symb.context.typ(p.symb.result))
        case Some(_: ap.NamedType) => SortT
        case Some(_: ap.BuiltInType) => SortT
        case Some(p: ap.Predicate) => FunctionT(p.symb.args map p.symb.context.typ, AssertionT)
        case Some(p: ap.DomainFunction) => FunctionT(p.symb.args map p.symb.context.typ, p.symb.context.typ(p.symb.result))

        case Some(p: ap.AdtClause) => p.symb.context.adtClauseSymbType(p.symb.decl)

        case Some(p: ap.AdtField) =>
          p.symb match {
            case dest: AdtDestructor => dest.context.symbType(dest.decl.typ)
            case _: AdtDiscriminator => BooleanT
          }

        // TODO: fully supporting packages results in further options: global variable

        // built-in members
        case Some(p: ap.BuiltInReceivedMethod) => memberType(p.symb) match {
          case t: AbstractType =>
            val recvType = exprType(p.recv)
            if (t.typing.isDefinedAt(Vector(recvType))) t.typing(Vector(recvType))
            else violation(s"expected AbstractType to be defined for $recvType")
          case t => violation(s"a built-in method should be typed to a AbstractType, but got $t")
        }
        case Some(p: ap.BuiltInReceivedPredicate) => memberType(p.symb) match {
          case t: AbstractType =>
            val recvType = exprType(p.recv)
            if (t.typing.isDefinedAt(Vector(recvType))) t.typing(Vector(recvType))
            else violation(s"expected AbstractType to be defined for $recvType")
          case t => violation(s"a built-in mpredicate should be typed to a AbstractType, but got $t")
        }
        case Some(p: ap.BuiltInMethodExpr) => memberType(p.symb) match {
          case t: AbstractType =>
            val recvType = typeSymbType(p.typ)
            if (t.typing.isDefinedAt(Vector(recvType))) extendFunctionType(t.typing(Vector(recvType)), recvType)
            else violation(s"expected AbstractType to be defined for $recvType")
          case t => violation(s"a built-in method should be typed to a AbstractType, but got $t")
        }
        case Some(p: ap.BuiltInPredicateExpr) => memberType(p.symb) match {
          case t: AbstractType =>
            val recvType = typeSymbType(p.typ)
            if (t.typing.isDefinedAt(Vector(recvType))) extendFunctionType(t.typing(Vector(recvType)), recvType)
            else violation(s"expected AbstractType to be defined for $recvType")
          case t => violation(s"a built-in mpredicate should be typed to a AbstractType, but got $t")
        }

        case p => violation(s"expected field selection, method or predicate with a receiver, method expression, or predicate expression pattern, but got $p")
      }

  }(wellDefExprAndType)

  def exprOrTypeType(n: PExpressionOrType): Type = n match {
    case n: PExpression => exprType(n)
    case _: PType => SortT
  }


  /** checks that argument is not a type. The argument might still be an assertion. */
  lazy val isExpr: WellDefinedness[PExpressionOrType] = createWellDef[PExpressionOrType] { n: PExpressionOrType =>
    val isExprCondition = exprOrType(n).isLeft
    error(n, s"expected expression, but got $n", !isExprCondition)
  }

  lazy val wellDefAndExpr: WellDefinedness[PExpression] = createWellDef { n =>
    wellDefExpr(n).out ++ isExpr(n).out
  }

  implicit lazy val wellDefExpr: WellDefinedness[PExpression] = createWellDef {
    case expr: PActualExpression => wellDefActualExpr(expr)
    case expr: PGhostExpression  => wellDefGhostExpr(expr)
  }

  private def wellDefActualExpr(expr: PActualExpression): Messages = expr match {

    case _: PBoolLit | _: PNilLit | _: PStringLit => noMessages

    // A literal that is an intermediate node of an untyped constant expression is evaluated with
    // arbitrary precision and is not required to be representable in the type the expression as a
    // whole assumes; only the outermost node is checked (see isInnerNodeOfUntypedIntConst).
    case n: PIntLit =>
      if (isInnerNodeOfUntypedIntConst(n)) noMessages else numExprWithinTypeBounds(n)

    case n: PIota =>
      error(n, s"cannot use iota outside of constant declaration", enclosingPConstDecl(n).isEmpty)

    case n: PFloatLit => error(n, s"floating point literals are not yet supported.")

    case n@PCompositeLit(t, lit) =>
      val mayInit = isEnclosingMayInit(n)
      val simplifiedT = t match {
        case PImplicitSizeArrayType(elem) => ArrayT(lit.elems.size, typeSymbType(elem))
        case t: PType => typeSymbType(t)
      }
      literalAssignableTo.errors(lit, simplifiedT, mayInit)(n)

    // A `PCompositeLitOrPredConstructor` is resolved into a `PCompositeLit` or a `PPredConstructor`
    // before type-checking (see `PredicateConstructorRewriter`), so reaching this point means the
    // resolution was skipped or incomplete -- a Gobra bug. Fail loudly rather than mis-interpret it.
    case n: PCompositeLitOrPredConstructor =>
      error(n, s"internal error: unresolved composite-literal/predicate-constructor ambiguity at $n")

    case f: PFunctionLit =>
      capturedLocalVariables(f.decl).flatMap(v => addressable.errors(enclosingExpr(v).get)(v)) ++
        wellDefVariadicArgs(f.args) ++
        f.id.fold(noMessages)(id => wellDefID(id).out) ++
        error(f, "Opaque function literals are not yet supported.", f.spec.isOpaque) ++
        wellDefIfPureClosure(f)

    case n: PInvoke =>
      val mayInit = isEnclosingMayInit(n)
      val inCriticalRegion = isEnclosingCritical(n)
      val inEnclosingGhostFunc = enclosingFunctionOrMethod(n).exists(isEnclosingGhost)
      val enclosingFuncOpensInvs = enclosingFunctionOrMethod(n).exists {
        case f: PFunctionDecl => f.spec.opensInvs
        case m: PMethodDecl => m.spec.opensInvs
      }

      val (l, r) = (exprOrType(n.base), resolve(n))
      (l,r) match {
        case (Right(_), Some(p: ap.Conversion)) =>
          val typ = typeSymbType(p.typ)
          val argWithinBounds: Messages = underlyingTypeP(p.typ) match {
            case Some(_: PIntegerType) => intExprWithinTypeBounds(p.arg, typ)
            case _ => noMessages
          }
          error(n, "Only calls to pure functions and pure methods can be revealed: Cannot reveal a conversion.", n.reveal) ++
            convertibleTo.errors(exprType(p.arg), typ, mayInit)(n) ++
            isExpr(p.arg).out ++
            argWithinBounds

        case (Right(_), Some(fc: ap.FractionalPermConstructor)) =>
          // perm(num, den) denotes the permission amount num/den. Conceptually, its signature is
          // `perm(integer, integer) perm`: both arguments must be assignable to `integer`, which
          // holds for an untyped constant and for every integer kind, since a bounded kind is
          // implicitly promoted to the mathematical `integer` (see Assignability). Alternatively,
          // `num` may itself be a permission amount, which is then divided by `den`.
          val integerT = IntT(UnboundedInteger)
          val numT = exprType(fc.num)
          val numOk =
            if (numT == PermissionT) noMessages
            else assignableTo.errors(numT, integerT, mayInit)(fc.num)
          val denOk = assignableTo.errors(exprType(fc.den), integerT, mayInit)(fc.den)
          isExpr(fc.num).out ++ isExpr(fc.den).out ++ numOk ++ denOk

        case (Left(callee), Some(c: ap.FunctionCall)) =>
          val (isOpaque, isMayInit, isImported, isPure, isGhost, opensInvs) = c.callee match {
            case base: ap.Symbolic => base.symb match {
              case f: st.Function =>
                (f.isOpaque, f.decl.spec.mayBeUsedInInit, f.context != this, f.isPure, f.ghost, f.decl.spec.opensInvs)
              case m: st.MethodImpl =>
                (m.isOpaque, m.decl.spec.mayBeUsedInInit, m.context != this, m.isPure, m.ghost, m.decl.spec.opensInvs)
              case _ => (false, true, false, false, false, true)
            }
          }
          // Ghost methods from a critical region must not be annotated with `opensInvariants` to avoid re-entrance.
          val callToGhostInCriticalRegionIsValid =
            error(n, "Call to ghost method annotated with 'opensInvariants' in critical region is not allowed",
              isGhost && inCriticalRegion && opensInvs)
          val ghostCallsOpensInvOutsideOpen =
            error(n, "Ghost function not annotated with `opensInvariants` calls ghost function annotated with `opensInvariants`.",
              inEnclosingGhostFunc && !enclosingFuncOpensInvs && isGhost && !inCriticalRegion && opensInvs)
          // We disallow calling interface methods whose receiver type is an interface declared in the current package
          // in initialization code, as it may be dispatched to a method that assumes the current package's invariant.
          val cannotCallItfIfInit = c.callee match {
            case base: ap.ReceivedMethod =>
              val typeRecv = typ(base.recv)
              val isLocallyDefinedItfType = isLocallyDefinedContextualType(typeRecv) && isInterfaceType(typeRecv)
              if (isLocallyDefinedItfType && mayInit)
                error(n, "Call to interface method whose receiver is of an interface type defined in this package is disallowed within code that may run during the initialization of this package.")
              else
                noMessages
            case _ =>
              noMessages
          }
          val onlyRevealOpaqueFunc =
            error(n, "Cannot reveal call to non-opaque function.", n.reveal && !isOpaque)
          val isCallToInit =
            error(n, s"${Constants.INIT_FUNC_NAME} function is not callable",
              c.callee.isInstanceOf[ap.Function] && c.callee.id.name == Constants.INIT_FUNC_NAME)
          // arguments have to be assignable to function
          val wellTypedArgs = exprType(callee) match {
            case FunctionT(args, _) => // TODO: add special assignment
              if (n.spec.nonEmpty) wellDefCallWithSpec(n)
              else if (n.args.isEmpty && args.isEmpty) noMessages
              else multiAssignableTo.errors(n.args map exprType, args, mayInit)(n) ++ n.args.flatMap(isExpr(_).out)
            case t: AbstractType => t.messages(n, n.args map exprType)
            case t => error(n.base, s"type error: got $t but expected function type or AbstractType")
          }
          // Pure functions may always be called from 'mayInit' methods, as they are not allowed to assume the
          // package invariants.
          val mayInitSeparation = error(n, "Function called from 'mayInit' context is not 'mayInit'.",
            !isImported && isEnclosingMayInit(n) && !(isMayInit || isPure))
          ghostCallsOpensInvOutsideOpen ++ callToGhostInCriticalRegionIsValid ++ cannotCallItfIfInit ++ onlyRevealOpaqueFunc ++ isCallToInit ++ wellTypedArgs ++ mayInitSeparation

        case (Left(_), Some(_: ap.ClosureCall)) =>
          error(n, "Only calls to pure functions and pure methods can be revealed: Cannot reveal a closure call.", n.reveal) ++
            wellDefCallWithSpec(n) ++
            error(n, "Closures may not be called from code that may be executed during initialization", mayInit)

        case (Left(callee), Some(p: ap.PredicateCall)) => // TODO: Maybe move case to other file
          val pureReceiverMsgs = p.predicate match {
            case _: ap.Predicate => noMessages
            case _: ap.PredicateExpr => noMessages
            case pei: ap.PredExprInstance => pei.args flatMap isPureExpr
            case _: ap.BuiltInPredicate => noMessages
            case _: ap.BuiltInPredicateExpr => noMessages
            case rp: ap.ReceivedPredicate => isPureExpr(rp.recv)
            case brp: ap.BuiltInReceivedPredicate => isPureExpr(brp.recv)
            case _: ap.ImplicitlyReceivedInterfacePredicate => noMessages
          }
          val pureArgsMsgs = p.args.flatMap(isPureExpr)
          val argAssignMsgs = exprType(callee) match {
            case FunctionT(args, _) => // TODO: add special assignment
              if (n.args.isEmpty && args.isEmpty) noMessages
              else multiAssignableTo.errors(n.args map exprType, args, mayInit)(n) ++ n.args.flatMap(isExpr(_).out)
            case t: AbstractType => t.messages(n, n.args map exprType)
            case t => error(n.base, s"type error: got $t but expected function type or AbstractType")
          }
          error(n, "Only calls to pure functions and pure methods can be revealed: Cannot reveal a predicate instance.", n.reveal) ++ pureReceiverMsgs ++ pureArgsMsgs ++ argAssignMsgs

        case (Left(callee), Some(_: ap.PredExprInstance)) =>
          val wellTypedArguments = exprType(callee) match {
            case PredT(args) =>
              if (n.args.isEmpty && args.isEmpty) noMessages
              else multiAssignableTo.errors(n.args map exprType, args, mayInit)(n) ++ n.args.flatMap(isExpr(_).out)
            case c => Violation.violation(s"This case should be unreachable, but got $c")
          }
          error(n, "Only calls to pure functions and pure methods can be revealed: Cannot reveal a predicate expression instance.", n.reveal) ++ wellTypedArguments

        case (Left(callee), _) if n.spec.isEmpty && !resolve(callee).exists(_.isInstanceOf[ap.ClosureSpec]) &&
          underlyingType(exprType(callee)).isInstanceOf[FunctionT] =>
          error(n, s"closures can only be called with a closure spec, e.g., '$n as spec', where 'spec' is a closure spec declaration or a named function literal")

        case _ => error(n, s"expected a call to a conversion, function, or predicate, but got $n")
      }

    case n@PBitNegation(op) =>
      val mayInit = isEnclosingMayInit(n)
      val opType = typ(op)
      val notUnbounded = error(n, "bitwise operations are not defined for the `integer` type",
        !isUntypedIntConst(op) && opType == IntT(UnboundedInteger))
      // Like any other constant expression, a constant bit negation must be representable in the
      // type it assumes, and only the outermost node of an untyped constant expression is checked
      // (see isInnerNodeOfUntypedIntConst). For an untyped operand, `^x` is the exact value
      // -(x+1), so `var x uint8 = ^0` is rejected (-1 overflows uint8), as by gc.
      val withinBounds = if (isInnerNodeOfUntypedIntConst(n)) noMessages else numExprWithinTypeBounds(n)
      isExpr(op).out ++ assignableTo.errors(opType, UNTYPED_INT_CONST, mayInit)(op) ++ notUnbounded ++ withinBounds

    case n@PIndexedExp(base, index) =>
      val mayInit = isEnclosingMayInit(n)
      isExpr(base).out ++ isExpr(index).out ++ {
        val baseType = exprType(base)
        val idxType  = exprType(index)
        (underlyingType(baseType), underlyingType(idxType)) match {
          case (Single(base), Single(idx)) => (base, idx) match {
            case (ArrayT(l, _), IntT(_)) =>
              val idxOpt = intConstantEval(index)
              error(index, s"index $index is out of bounds", !idxOpt.forall(i => i >= 0 && i < l))

            case (PointerT(ArrayT(l, _)), IntT(_)) =>
              val idxOpt = intConstantEval(index)
              error(index, s"index $index is out of bounds", !idxOpt.forall(i => i >= 0 && i < l))

            case (SequenceT(_), IntT(_)) =>
              noMessages

            case (_: SliceT | _: GhostSliceT, IntT(_)) =>
              noMessages

            case (VariadicT(_), IntT(_)) =>
              noMessages

            case (StringT, IntT(_)) =>
              for {
                cBase <- stringConstantEvaluation(n.base)
                cIdx <- intConstantEvaluation(n.index)
                if cIdx < 0 || cBase.length <= cIdx
              } yield Message(n, s"$cIdx is not a valid index of string $cBase.")

            case (MapT(key, _), underlyingIdxType) =>
              // Assignability in Go is a property between a value and and a type. In Gobra, we model this as a relation
              // between two types, which is less precise. Because of this limitation, and with the goal of handling
              // untyped literals, we introduce an extra condition here. This makes the type checker of Gobra accept Go
              // expressions that are not accepted by the compiler.
              val assignableToIdxType = error(index, s"$idxType is not assignable to map key of $key", !assignableTo(idxType, key, mayInit))
              if (assignableToIdxType.nonEmpty) {
                error(index, s"$underlyingIdxType is not assignable to map key of $key", !assignableTo(underlyingIdxType, key, mayInit))
              } else {
                assignableToIdxType
              }

            case (MathMapT(key, _), underlyingIdxType) =>
              // Assignability in Go is a property between a value and and a type. In Gobra, we model this as a relation
              // between two types, which is less precise. Because of this limitation, and with the goal of handling
              // untyped literals, we introduce an extra condition here. This makes the type checker of Gobra accept Go
              // expressions that are not accepted by the compiler.
              val assignableToIdxType = error(index, s"$idxType is not assignable to map key of $key", !assignableTo(idxType, key, mayInit))
              if (assignableToIdxType.nonEmpty) {
                error(index, s"$underlyingIdxType is not assignable to map key of $key", !assignableTo(underlyingIdxType, key, mayInit))
              } else {
                assignableToIdxType
              }

            case (bt, it) => error(index, s"$it index is not a proper index of $bt")
          }

          case (bt, it) => error(index, s"$it index is not a proper index of $bt")
        }
      }


    case n@PSliceExp(base, low, high, cap) => isExpr(base).out ++
      low.fold(noMessages)(isExpr(_).out) ++
      high.fold(noMessages)(isExpr(_).out) ++
      cap.fold(noMessages)(isExpr(_).out) ++
      ((underlyingType(exprType(base)), low map exprType, high map exprType, cap map exprType) match {
        case (ArrayT(l, _), None | Some(IntT(_)), None | Some(IntT(_)), None | Some(IntT(_))) =>
          arraySliceBounds(n, low, high, cap, length = Some(l)) ++
            error(base, s"array $base is not addressable", !addressable(base))

        case (SequenceT(_), lowT, highT, capT) => {
          lowT.fold(noMessages)(t => error(low, s"expected an integer but found $t", !t.isInstanceOf[IntT])) ++
            highT.fold(noMessages)(t => error(high, s"expected an integer but found $t", !t.isInstanceOf[IntT])) ++
            error(cap, "sequence slice expressions do not allow specifying a capacity", capT.isDefined)
        }

        case (ActualPointerT(ArrayT(l, _)), None | Some(IntT(_)), None | Some(IntT(_)), None | Some(IntT(_))) =>  // without ghost slices, slicing a ghost pointer is not allowed.
          arraySliceBounds(n, low, high, cap, length = Some(l))

        case (_: SliceT | _: GhostSliceT, None | Some(IntT(_)), None | Some(IntT(_)), None | Some(IntT(_))) => //noMessages
          arraySliceBounds(n, low, high, cap, length = None)

        case (StringT, None | Some(IntT(_)), None | Some(IntT(_)), None) =>
          // slice expressions of string type cannot have a third argument
          arraySliceBounds(n, low, high, cap, length = stringConstantEval(base) map (_.length))

        case (bt, lt, ht, ct) => error(n, s"invalid slice with base $bt and indexes $lt, $ht, and $ct")
      })

    case PTypeAssertion(base, typ) =>
      isExpr(base).out ++ isType(typ).out ++ {
        val baseT = exprType(base)
        underlyingType(baseT) match {
          case t: InterfaceT =>
            val at = typeSymbType(typ)
            implements(at, t).asReason(typ, s"type error: type $at does not implement the interface $baseT")
          case t => error(base, s"type error: got $t expected interface")
        }
      }

    case PReceive(e) => isExpr(e).out ++ (exprType(e) match {
      case ChannelT(_, ChannelModus.Bi | ChannelModus.Recv) => noMessages
      case t => error(e, s"expected receive-permitting channel but got $t")
    })

    case PReference(e) => isExpr(e).out ++ effAddressable.errors(e)(e)

    case n@PNegation(e) =>
      val mayInit = isEnclosingMayInit(n)
      isExpr(e).out ++ assignableTo.errors(exprType(e), BooleanT, mayInit)(e)

    case n: PBinaryExp[_,_] =>
        val mayInit = isEnclosingMayInit(n)
        (n, exprOrTypeType(n.left), exprOrTypeType(n.right)) match {
          case (_: PEquals | _: PUnequals | _: PLess | _: PAtMost | _: PGreater | _: PAtLeast | _: PAnd | _: POr, l, r) =>
            // from the spec: "first operand must be assignable to the type of the second operand, or vice versa"
            val fstAssignable = assignableTo.errors(l, r, mayInit)(n)
            val sndAssignable = assignableTo.errors(r, l, mayInit)(n)
            val assignable = if (fstAssignable.isEmpty || sndAssignable.isEmpty) noMessages
              else error(n, s"neither operand is assignable to the type of the other operand")
            @nowarn("msg=not.*?exhaustive")
            val applicable = if (assignable.isEmpty) {
              n match {
                case _: PEquals | _: PUnequals =>
                  // from the spec: "The equality operators == and != apply to operands of comparable types"
                  comparableTypes.errors(l, r)(n)
                case _: PLess | _: PAtMost | _: PGreater | _: PAtLeast =>
                  // from the spec: "The ordering operators <, <=, >, and >= apply to operands of ordered types"
                  orderedType.errors(l)(n.left) ++ orderedType.errors(r)(n.right)
                case _: PAnd | _: POr =>
                  // from the spec: "Logical operators apply to boolean values", which we extend from boolean to assertion values:
                  assignableTo.errors(l, AssertionT, mayInit)(n.left) ++
                    assignableTo.errors(r, AssertionT, mayInit)(n.right)
              }
            } else noMessages
            assignable ++ applicable
          case (_: PAdd, StringT, StringT) => noMessages
          case (_: PAdd | _: PSub | _: PMul | _: PDiv, l, r) if Set(l, r).intersect(Set(UnboundedFloatT, Float32T, Float64T)).nonEmpty =>
            mergeableTypes.errors(l, r)(n)
          case (_: PAdd | _: PSub | _: PMul | _: PMod, l, r)
            if l == PermissionT || r == PermissionT || getTypeFromCtxt(n).contains(PermissionT) =>
              assignableTo.errors(l, PermissionT, mayInit)(n.left) ++ assignableTo.errors(r, PermissionT, mayInit)(n.right)
          case (_: PDiv, l, r) if l == PermissionT =>
              // perm / n: divisor must be an integer (PermDiv); do not require it to be perm
              assignableTo.errors(r, UNTYPED_INT_CONST, mayInit)(n.right)
          case (op @ (_: PAdd | _: PSub | _: PMul | _: PMod | _: PDiv | _: PBitAnd | _: PBitOr | _: PBitXor | _: PBitClear), l, r) =>
            val lIsInteger = assignableTo.errors(l, UNTYPED_INT_CONST, mayInit)(n.left)
            val rIsInteger = assignableTo.errors(r, UNTYPED_INT_CONST, mayInit)(n.right)
            val typesAreMergeable = mergeableTypes.errors(l, r)(n)
            val exprWithinBounds = {
              if(typesAreMergeable.isEmpty) {
                // Only makes sense to check that a binary expression is within bounds if the types of its
                // subexpressions can be combined

                // mergedType must exist because, otherwise typesAreMergeable.isEmpty would not hold
                val mergedType = typeMerge(l, r).get

                // Go evaluates constant expressions with arbitrary precision: intermediate values are
                // not required to fit in the declared type, only the final result is. For example,
                // `const MaxISD uint16 = (1 << 16) - 1` is valid because the final value 65535 fits
                // in uint16, even though the intermediate value 65536 does not.
                // When the whole expression is a pure untyped integer constant (no explicit type
                // conversions anywhere in the tree, as determined by isUntypedIntConst), the result is
                // checked only at the outermost node of that constant expression; the intermediate
                // nodes are skipped, because they too may exceed the declared type. The per-operand
                // checks are kept for expressions that carry explicit types (e.g. `uint8(1) * (-1)`
                // or `300 + y` where y : uint8), where Go converts the untyped operand to the typed
                // operand's type and so does require each operand to be representable.
                if (isUntypedIntConst(n)) {
                  if (isInnerNodeOfUntypedIntConst(n)) noMessages
                  else intExprWithinTypeBounds(n, mergedType)
                } else {
                  // The first two checks ensure that, if an operand is constant, then it must be assignable to the type
                  // of the result. This makes the type system capable of rejecting expressions like `uint8(1) * (-1)`,
                  // which are also rejected by the go compiler
                  intExprWithinTypeBounds(n.left.asInstanceOf[PExpression], mergedType) ++
                    intExprWithinTypeBounds(n.right.asInstanceOf[PExpression], mergedType) ++
                    intExprWithinTypeBounds(n, mergedType)
                }
              } else noMessages
            }
            // From the spec: "the divisor of a constant division or remainder operation must not be
            // zero".
            val divisionByZero = op match {
              case _: PDiv | _: PMod =>
                error(n.right, "invalid operation: division by zero",
                  intConstantEval(n.right.asInstanceOf[PExpression]).contains(BigInt(0)))
              case _ => noMessages
            }
            // Bitwise operations are not defined for the ghost `integer` type (unbounded precision)
            val bitwiseOnUnbounded = op match {
              case _: PBitAnd | _: PBitOr | _: PBitXor | _: PBitClear =>
                error(n, "bitwise operations are not defined for the `integer` type",
                  !isUntypedIntConst(n.left) && l == IntT(UnboundedInteger)) ++
                error(n, "bitwise operations are not defined for the `integer` type",
                  !isUntypedIntConst(n.right) && r == IntT(UnboundedInteger))
              case _ => noMessages
            }
            lIsInteger ++ rIsInteger ++ typesAreMergeable ++ exprWithinBounds ++ bitwiseOnUnbounded ++ divisionByZero
          case (_: PShiftLeft, l, r) =>
            val integerOperands = assignableTo.errors(l, UNTYPED_INT_CONST, mayInit)(n.left) ++
              assignableTo.errors(r, UNTYPED_INT_CONST, mayInit)(n.right)
            val shiftOnUnbounded = error(n, "shift operations are not defined for the `integer` type",
              !isUntypedIntConst(n.left) && l == IntT(UnboundedInteger))
            if (integerOperands.isEmpty) {
              val shiftCount = intConstantEval(n.right.asInstanceOf[PExpression]).map { v =>
                  // From the spec: "The right operand in a shift expression must have integer type
                  // or be an untyped constant representable by a value of type uint" and "there is
                  // no upper limit on the shift count". In particular, the shift count is not bounded
                  // by the width of the left operand's type: `x << 10` for `x uint8` is valid Go and
                  // yields 0, and `var c uint8 = (1 << 10) >> 3` is valid because constant
                  // expressions are evaluated exactly and only the result, 128, must fit uint8.
                  // What makes e.g. `int8(1) << 10` invalid is that the *value* 1024 is not
                  // representable in int8, which shiftResultWithinBounds checks below.
                  // MAX_SHIFT is retained as an implementation limit, so that evaluating a constant
                  // shift cannot blow up.
                  error(n.right, s"constant ${n.right} overflows uint", v < 0) ++
                    error(n.right, s"shift count ${n.right} too large", v > MAX_SHIFT)
              }.getOrElse(noMessages)
              shiftOnUnbounded ++ shiftCount ++ shiftResultWithinBounds(n, l)
            } else integerOperands ++ shiftOnUnbounded
          case (_: PShiftRight, l, r) =>
            val integerOperands = assignableTo.errors(l, UNTYPED_INT_CONST, mayInit)(n.left) ++
              assignableTo.errors(r, UNTYPED_INT_CONST, mayInit)(n.right)
            val shiftOnUnbounded = error(n, "shift operations are not defined for the `integer` type",
              !isUntypedIntConst(n.left) && l == IntT(UnboundedInteger))
            if (integerOperands.isEmpty) {
              shiftOnUnbounded ++ shiftResultWithinBounds(n, l) ++
                (intConstantEval(n.right.asInstanceOf[PExpression]) match {
                  case Some(v) =>
                    // As for (<<), the shift count is only required to be non-negative and within
                    // Gobra's own MAX_SHIFT limit; the width of the left operand's type is not a bound.
                    error(n.right, s"constant ${n.right} overflows uint", v < 0) ++
                      error(n.right, s"shift count ${n.right} too large", v > MAX_SHIFT)
                  case None => noMessages
                })
            } else integerOperands ++ shiftOnUnbounded
          case (_, l, r) => error(n, s"$l and $r are invalid type arguments for $n")
        }

    case n: PUnfolding => isExpr(n.op).out ++ isPureExpr(n.op) ++
      wellDefFoldable(n.pred) ++
      error(
        n.pred,
        s"unfolding predicate expression instance ${n.pred} not supported",
        resolve(n.pred.pred).exists(_.isInstanceOf[ap.PredExprInstance]))

    case n: PAsserting => assignableToSpec(n.ass) ++ isExpr(n.op).out ++ isPureExpr(n.op)

    case PLength(op) => isExpr(op).out ++ {
      underlyingType(exprType(op)) match {
        case _: ArrayT | _: SliceT | _: GhostSliceT | StringT | _: VariadicT | _: MapT | _: MathMapT => noMessages
        case ActualPointerT(_: ArrayT)  =>
          // Go allows getting the length of a pointer to an array, but it does not allow obtaining the
          // length of a pointer to type T whose underlying type is an array.
          noMessages
        case _: SequenceT | _: SetT | _: MultisetT | _: AdtT => isPureExpr(op)
        case typ => error(op, s"expected an array, string, sequence or slice type, but got $typ")
      }
    }

    case PCapacity(op) => isExpr(op).out ++ {
      underlyingType(exprType(op)) match {
        case _: ArrayT | _: SliceT | _: GhostSliceT => noMessages
        case ActualPointerT(_: ArrayT)  =>
          // Go allows getting the length of a pointer to an array, but it does not allow obtaining the
          // length of a pointer to type T whose underlying type is an array.
          noMessages
        case typ => error(op, s"expected an array or slice type, but got $typ")
      }
    }

    case _: PNew => noMessages

    case m@PMake(typ, args) =>
      val mayInit = isEnclosingMayInit(m)
      args.flatMap { arg =>
        assignableTo.errors(exprType(arg), INT_TYPE, mayInit)(arg) ++
          error(arg, s"arguments to make must be non-negative", intConstantEval(arg).exists(_ < 0))
      } ++ (underlyingTypeP(typ) match {
        case None => violation(s"unexpected case reached: underlyingTypeP($typ) returned None")
        case Some(t) => t match {
          case _: PSliceType | _: PGhostSliceType =>
            error(m, s"too many arguments to make($typ)", args.length > 2) ++
              error(m, s"missing len argument to make($typ)", args.isEmpty) ++
              check(args) {
                case args if args.length == 2 =>
                  val maybeLen = intConstantEval(args(0))
                  val maybeCap = intConstantEval(args(1))
                  error(m, s"len larger than cap in make($typ)", maybeLen.isDefined && maybeCap.isDefined && maybeLen.get > maybeCap.get)
              }

          case _: PChannelType =>
            error(m, s"too many arguments passed to make($typ)", args.length > 1)

          case PMapType(k, _) =>
            error(m, s"too many arguments passed to make($typ)", args.length > 1) ++
              error(m, s"key type $k is not comparable", !comparableType(symbType(k))) // TODO: add check that type does not contain ghost

          case _ => error(typ, s"cannot make type $typ")
        }
      })

    case b@PBlankIdentifier() => b match {
      case tree.parent(p) => p match {
        case PAssignment(_, _) => noMessages
        case PAssForRange(_, _, _,  _) => noMessages
        case PSelectAssRecv(_, _, _) => noMessages
        case x => error(b, s"blank identifier is not allowed in $x")
      }
      case _ => violation("blank identifier always has a parent")
    }



    case PUnpackSlice(elem) => underlyingType(exprType(elem)) match {
      case _: SliceT => noMessages
      case t => error(expr, s"Tried to unpack value of type $t, which is not a slice type")
    }

    case p@PPredConstructor(base, _) => {
      val mayInit = isEnclosingMayInit(p)
      def wellTypedApp(base: PPredConstructorBase): Messages = miscType(base) match {
        case FunctionT(args, AssertionT) =>
          val unappliedPositions = p.args.zipWithIndex.filter(_._1.isEmpty).map(_._2)
          val givenArgs = p.args.zipWithIndex.filterNot(x => unappliedPositions.contains(x._2)).map(_._1.get)
          val expectedArgs = args.zipWithIndex.filterNot(x => unappliedPositions.contains(x._2)).map(_._1)
          if (givenArgs.isEmpty && expectedArgs.isEmpty) {
            noMessages
          } else {
            multiAssignableTo.errors(givenArgs map exprType, expectedArgs, mayInit)(p) ++
              p.args.flatMap(x => x.map(isExpr(_).out).getOrElse(noMessages))
          }

        case abstractT: AbstractType =>
          // contextual information would be necessary to predict the constructor's return type (i.e. to find type of unapplied arguments)
          // right now we only support fully applied arguments for built-in predicates
          val givenArgs = p.args.flatten
          if (givenArgs.length != p.args.length) {
            error(p, s"partial application is not supported for built-in predicates")
          } else {
            val givenArgTypes = givenArgs map exprType
            val msgs = abstractT.messages(p, givenArgTypes)
            if (msgs.nonEmpty) {
              msgs
            } else {
              // the typing function should be defined for these arguments as `msgs` is empty
              abstractT.typing(givenArgTypes) match {
                case FunctionT(args, AssertionT) =>
                  if (givenArgs.isEmpty && args.isEmpty) {
                    noMessages
                  } else {
                    multiAssignableTo.errors(givenArgs map exprType, args, mayInit)(p) ++
                      p.args.flatMap(x => x.map(isExpr(_).out).getOrElse(noMessages))
                  }
                case t => error(p, s"expected function type for resolved AbstractType but got $t")
              }
            }
          }

        case t => error(p, s"expected base of function type, got ${base.id} of type $t")
      }

      wellDefMisc(base).out ++ wellTypedApp(base)
    }

    case n: PExpressionAndType => wellDefExprAndType(n).out
  }

  private def arraySliceBounds(
                                slice: PSliceExp,
                                low: Option[PExpression],
                                high: Option[PExpression],
                                cap: Option[PExpression],
                                length: Option[BigInt] // length (if known) of array or slice that is sliced
                              ): Messages = {
    // fill in omitted low and high values by their defaults and try to
    // evaluate them to constants:
    val lowConstant = low.fold(Option(BigInt(0)))(intConstantEval)
    val highConstant = high.fold(length)(intConstantEval)
    val capConstant = cap.flatMap(intConstantEval)
    def withinBounds(i: BigInt): Boolean = 0 <= i && length.forall(i <= _)

    error(low, s"index $low is out of bounds", lowConstant.exists(i => !withinBounds(i))) ++
      error(high, s"index $high is out of bounds", highConstant.exists(i => !withinBounds(i))) ++
      error(cap, s"index $cap is out of bounds", capConstant.exists(i => !withinBounds(i))) ++
      // in the following, we report an error only if the components are within bounds to avoid
      // reporting a lot of errors (like the Go compiler)
      error(slice, "invalid slice indices: low > high",
        lowConstant.zip(highConstant).exists { case (l, h) => withinBounds(l) && withinBounds(h) && l > h }) ++
      error(slice, "invalid slice indices: high > cap",
        highConstant.zip(capConstant).exists { case (h, c) => withinBounds(h) && withinBounds(c) && h > c })
  }

  private def numExprWithinTypeBounds(num: PNumExpression): Messages =
    intExprWithinTypeBounds(num, numExprType(num))

  /**
    * A constant shift expression must have a value representable in the type it assumes, exactly
    * like any other constant expression: `int8(1) << 10` is invalid because the value 1024 is not
    * representable in int8, not because the shift count exceeds int8's width. The type of a shift
    * expression is the type of its left operand. As for every constant expression, only the
    * outermost node is checked (see isInnerNodeOfUntypedIntConst).
    */
  private def shiftResultWithinBounds(shift: PExpression, leftTyp: Type): Messages =
    if (isInnerNodeOfUntypedIntConst(shift)) noMessages
    else intExprWithinTypeBounds(shift, leftTyp)

  private def intExprWithinTypeBounds(exp: PExpression, typ: Type): Messages = {
    if (typ == UNTYPED_INT_CONST) {
      val typCtx = getNonInterfaceTypeFromCtxt(exp)
      typCtx.map(underlyingType) match {
        case Some(intTypeCtx: IntT) => assignableWithinBounds.errors(intTypeCtx, exp)(exp)
        case Some(t) => error(exp, s"$exp is not assignable to type $t")
        case None => noMessages // no type inferred from context
      }
    } else {
      assignableWithinBounds.errors(typ, exp)(exp)
    }
  }

  lazy val exprType: Typing[PExpression] = {
    def handleTypeAlias(t: Type): Type = t match {
      case DeclaredT(PTypeAlias(right, _), context) => context.symbType(right)
      case _ => t
    }
    createTyping {
      case expr: PActualExpression => handleTypeAlias(actualExprType(expr))
      case expr: PGhostExpression => handleTypeAlias(ghostExprType(expr))
    }
  }

  private def actualExprType(expr: PActualExpression): Type = expr match {

    case _: PBoolLit => BooleanT
    case _: PNilLit => NilType
    case _: PStringLit => StringT
    case _: PFloatLit => UnboundedFloatT

    case cl: PCompositeLit => expectedCompositeLitType(cl)

    // Unresolved ambiguity node (see `wellDefActualExpr`); ill-typed, so report `UnknownType`.
    case _: PCompositeLitOrPredConstructor => UnknownType

    case PFunctionLit(_, PClosureDecl(args, result, _, _)) =>
      FunctionT(args map miscType, miscType(result))

    case n: PInvoke => (exprOrType(n.base), resolve(n)) match {
      case (Right(_), Some(p: ap.Conversion)) => typeSymbType(p.typ)
      case (Right(_), Some(_: ap.FractionalPermConstructor)) => PermissionT
      case (Left(_), Some(_: ap.PredExprInstance)) =>
        // a PInvoke on a predicate expression instance must fully apply the predicate arguments
        AssertionT
      case (Left(callee), Some(_: ap.FunctionCall | _: ap.PredicateCall | _: ap.ClosureCall)) =>
        exprType(callee) match {
          case FunctionT(_, res) => res
          case t: AbstractType =>
            val argTypes = n.args map exprType
            if (t.typing.isDefinedAt(argTypes)) t.typing(argTypes).result
            else violation(s"expected typing function in AbstractType to be defined for $argTypes")
          case t => violation(s"expected function type or AbstractType but got $t")
        }
      case p => violation(s"expected conversion, function call, predicate call, or predicate expression instance, but got $p")
    }

    case i@PIndexedExp(base, index) =>
      val mayInit = isEnclosingMayInit(i)
      val baseType = exprType(base)
      val idxType  = exprType(index)
      (underlyingType(baseType), underlyingType(idxType)) match {
        case (Single(base), Single(idx)) => (base, idx) match {
          case (ArrayT(_, elem), IntT(_)) => elem
          case (PointerT(ArrayT(_, elem)), IntT(_)) => elem
          case (SequenceT(elem), IntT(_)) => elem
          case (SliceT(elem), IntT(_)) => elem
          case (GhostSliceT(elem), IntT(_)) => elem
          case (VariadicT(elem), IntT(_)) => elem
          case (StringT, IntT(_)) => IntT(TypeBounds.Byte)
          case (MapT(key, elem), underlyingIdxType) if assignableTo(idxType, key, mayInit) || assignableTo(underlyingIdxType, key, mayInit) =>
            InternalSingleMulti(elem, InternalTupleT(Vector(elem, BooleanT)))
          case (MathMapT(key, elem), underlyingIdxType) if assignableTo(idxType, key, mayInit) || assignableTo(underlyingIdxType, key, mayInit) =>
            InternalSingleMulti(elem, InternalTupleT(Vector(elem, BooleanT)))
          case (bt, it) => violation(s"$it is not a valid index for the the base $bt")
        }
        case (bt, it) => violation(s"$it is not a valid index for the the base $bt")
      }

    case PSliceExp(base, low, high, cap) =>
      val baseType = exprType(base)
      (underlyingType(baseType), low map exprType, high map exprType, cap map exprType) match {
        case (ArrayT(_, elem), None | Some(IntT(_)), None | Some(IntT(_)), None | Some(IntT(_))) if addressable(base) => SliceT(elem)
        case (ActualPointerT(ArrayT(_, elem)), None | Some(IntT(_)), None | Some(IntT(_)), None | Some(IntT(_))) => SliceT(elem)
        case (SequenceT(_), None | Some(IntT(_)), None | Some(IntT(_)), None) => baseType
        case (SliceT(_), None | Some(IntT(_)), None | Some(IntT(_)), None | Some(IntT(_))) => baseType
        case (GhostSliceT(_), None | Some(IntT(_)), None | Some(IntT(_)), None | Some(IntT(_))) => baseType
        case (StringT, None | Some(IntT(_)), None | Some(IntT(_)), None) => baseType
        case (bt, lt, ht, ct) => violation(s"invalid slice with base $bt and indexes $lt, $ht, and $ct")
      }

    case PTypeAssertion(_, typ) =>
      val resT = typeSymbType(typ)
      InternalSingleMulti(resT, InternalTupleT(Vector(resT, BooleanT)))

    case PReceive(e) => exprType(e) match {
      case ChannelT(elem, ChannelModus.Bi | ChannelModus.Recv) =>
        InternalSingleMulti(elem, InternalTupleT(Vector(elem, BooleanT)))
      case t => violation(s"expected receive-permitting channel but got $t")
    }

    case PReference(exp) if effAddressable(exp) =>
      // we do not care whether the reference itself is in a ghost context or not but whether `exp` is ghost
      if (isGhostLocation(exp)) GhostPointerT(exprType(exp)) else ActualPointerT(exprType(exp))

    case n: PAnd => // is boolean if left and right argument are boolean, otherwise is an assertion
      val mayInit = isEnclosingMayInit(n)
      val lt = exprType(n.left)
      val rt = exprType(n.right)
      if (assignableTo(lt, BooleanT, mayInit) && assignableTo(rt, BooleanT, mayInit)) BooleanT else AssertionT

    case _: PNegation | _: PEquals | _: PUnequals | _: POr |
         _: PLess | _: PAtMost | _: PGreater | _: PAtLeast =>
      BooleanT

    case e: PLength => typeOfPLength(e)

    case _: PCapacity => INT_TYPE

    case exprNum: PNumExpression =>
      val typ = numExprType(exprNum)
      if (typ == UNTYPED_INT_CONST) getNonInterfaceTypeFromCtxt(exprNum).getOrElse(typ) else typ

    case n: PUnfolding => exprType(n.op)
    case n: PAsserting => exprType(n.op)

    case n: PExpressionAndType => exprAndTypeType(n)

    case b: PBlankIdentifier => getBlankIdType(b)

    case n: PNew => if (isEnclosingGhost(n)) GhostPointerT(typeSymbType(n.typ)) else ActualPointerT(typeSymbType(n.typ))

    case PMake(typ, _) => typeSymbType(typ)

    case PPredConstructor(base, args) =>
      val errorMessage: Any => String =
        t => s"expected function or AbstractType for base of a predicate constructor but got $t"

      base match {
        case PFPredBase(id) =>
          idType(id) match {
            case FunctionT(fnArgs, AssertionT) =>
              PredT(fnArgs.zip(args).collect{ case (typ, None) => typ })
            case _: AbstractType =>
              PredT(Vector()) // because partial application is not supported yet for built-in predicates
            case t => violation(errorMessage(t))
          }

        case p: PDottedBase => resolve(p.recvWithId) match {
          case Some(_: ap.Predicate | _: ap.ReceivedPredicate | _: ap.ImplicitlyReceivedInterfacePredicate) =>
            val recvWithIdT = exprOrTypeType(p.recvWithId)
            recvWithIdT match {
              case FunctionT(fnArgs, AssertionT) =>
                PredT(fnArgs.zip(args).collect{ case (typ, None) => typ })
              case _: AbstractType =>
                PredT(Vector()) // because partial application is not supported yet for built-in predicates
              case t => violation(errorMessage(t))
            }

          case Some(_: ap.PredicateExpr) =>
            val recvWithIdT = exprOrTypeType(p.recvWithId)
            recvWithIdT match {
              case FunctionT(fnArgs, AssertionT) =>
                PredT(fnArgs.zip(args).collect{ case (typ, None) => typ })
              case _: AbstractType =>
                PredT(Vector()) // because partial application is not supported yet for built-in predicates
              case t => violation(errorMessage(t))
            }

          case _ => violation(s"unexpected base $base for predicate constructor")
        }
      }

    case PUnpackSlice(exp) =>
      underlyingType(exprType(exp)) match {
        case SliceT(elem) => VariadicT(elem)
        case e => violation(s"expression $e cannot be unpacked")
      }

    case PIota() => UNTYPED_INT_CONST

    case e => violation(s"unexpected expression $e")
  }

  /** Returns a non-interface type that is implied by the context if the integer expression is an untyped
    * constant expression. It ignores interface types. This is useful for checking the bounds of constant expressions when
    * they are assigned to a variable of an interface type. For those cases, we need to obtain the numeric type of the
    * expression.
    */
  private def getNonInterfaceTypeFromCtxt(expr: PExpression): Option[Type] = {
    // if an unbounded integer constant expression is assigned to an interface type,
    // then it has the default type
    def defaultTypeIfInterface(t: Type) : Type = {
      if (t.isInstanceOf[InterfaceT]) DEFAULT_INTEGER_TYPE else t
    }
    // handle cases where it returns a SingleMultiTuple and we only care about a single type
    getTypeFromCtxt(expr).map(defaultTypeIfInterface) match {
      case Some(t) => t match {
        case Single(t) => Some(t)
        case UnknownType => Some(UnknownType)
        case _ => violation(s"unexpected case reached $t")
      }
      case None => None
    }
  }

  /** Returns the type that is implied by the context of an integer expression. */
  private def getTypeFromCtxt(expr: PExpression): Option[Type] = {
    expr match {
      case tree.parent(p) => p match {
        case PShortVarDecl(rights, lefts, _) =>
          val index = rights.indexWhere(_ eq expr)
          val iden = lefts(index)
          val isDeclaration = iden == PWildcard() || isDef(lefts(index).asInstanceOf[PIdnUnk])
          // if the var is already defined and has a non-interface type T, expr must be of type T. Otherwise,
          // expr must have the default type (Int)
          if (isDeclaration) {
            Some(DEFAULT_INTEGER_TYPE)
          } else {
            val idenType = idType(iden)
            Some(idenType)
          }

        case PAssignmentWithOp(_, _, pAssignee) => Some(exprType(pAssignee))

        case PAssignment(rights, lefts) =>
          val index = rights.indexWhere(_ eq expr)
          lefts(index) match {
            case PBlankIdentifier() =>
              // if no type is specified, integer constants have the default type
              Some(DEFAULT_INTEGER_TYPE)
            case x => Some(exprType(x))
          }

        // if no type is specified, integer expressions default to unbounded integer in const declarations;
        // there is no need to handle interface types because they are not allowed in constant declarations
        case PConstSpec(typ, _, _) => typ map typeSymbType orElse Some(UNTYPED_INT_CONST)

        // if no type is specified, integer expressions have default type in var declarations
        case PVarDecl(typ, _, _, _) => typ map (x => typeSymbType(x))

        case _: PMake => Some(INT_TYPE)

        case r: PReturn =>
          val index = r.exps.indexWhere(_ eq expr)
          val returns = returnParamsAndTypes(r)
          if (returns.size <= index) None else Some(returns(index)._1)

        case n: PInvoke =>
          // if the parent of `expr` (i.e. the numeric expression whose type we want to find out) is an invoke expression `inv`,
          // then p can either occur as the base or as an argument of `inv`. However, a numeric expression is not a valid base of a
          // PInvoke and thus, `expr` can onlu appear in `n` as an argument
          lazy val errorMessage = s"violation of assumption: a numeric expression $expr does not occur as an argument of its parent $n"
          resolve(n) match {
            case Some(ap.FunctionCall(_, args)) =>
              val index = args.indexWhere(_.eq(expr))
              violation(index >= 0, errorMessage)
              typOfExprOrType(n.base) match {
                case FunctionT(fArgs, _) =>
                  if (index >= fArgs.length-1 && fArgs.lastOption.exists(_.isInstanceOf[VariadicT])) {
                    fArgs.lastOption.map(_.asInstanceOf[VariadicT].elem)
                  } else {
                    fArgs.lift(index)
                  }
                case _: AbstractType =>
                  /* the abstract type cannot be resolved without creating a loop in kiama because we need to know the
                     types of all arguments in order to resolve it and we need to resolve it in order to find the type
                     of one of its arguments.
                  val messages = t.messages(n.base, args map typ)
                  if(messages.isEmpty) {
                    t.typing(args map typ) match {
                      case FunctionT(fArgs, _) => Some(fArgs(index))
                    }
                  } else {
                    violation(messages.toString())
                  }
                  */
                  None
                case UnknownType => None
                case c => Violation.violation(s"This case should be unreachable, but got $c")
              }

            case Some(ap.PredicateCall(_, args)) =>
              val index = args.indexWhere(_.eq(expr))
              violation(index >= 0, errorMessage)
              typOfExprOrType(n.base) match {
                case FunctionT(fArgs, AssertionT) => fArgs.lift(index)
                case _: AbstractType =>
                  /* the abstract type cannot be resolved without creating a loop in kiama for the same reason as above
                  val messages = t.messages(n.base, args map typ)
                  if(messages.isEmpty) {
                    t.typing(args map typ) match {
                      case FunctionT(fArgs, _) => Some(fArgs(index))
                    }
                  } else {
                    violation(messages.toString())
                  }
                  */
                  None
                case UnknownType => None
                case c => Violation.violation(s"This case should be unreachable, but got $c")
              }

            case Some(ap.PredExprInstance(base, args, _)) =>
              val index = args.indexWhere(_.eq(expr))
              violation(index >= 0, errorMessage)
              typ(base) match {
                case PredT(fArgs) => fArgs.lift(index)
                case t => violation(s"predicate expression instance has base $base with unsupported type $t")
              }

            case _ => None
          }

      case const: PPredConstructor =>
        // `expr` cannot be `const.id` and thus, it must be one of the arguments
        val index = const.args.indexWhere { _.exists(y => y.eq(expr)) }
        violation(index >= 0, s"violation of assumption: a numeric expression $expr does not occur as an argument of its parent $const")
        typ(const.id) match {
          case FunctionT(args, AssertionT) => Some(args(index))
          case _: AbstractType =>
            // here too, resolving the abstract type would cause a cycle in kiama
            None
          case UnknownType =>
            // TODO: this is a bit of a hack. at some points, the type of const.id may be unknown. This happens, for example,
            //  when a PDottedBase refers to a non existing field. For some reason, that fails to be detected in the well
            //  definedness checker of the PPredConstructorBase (e.g. the last fold of the function `error4` in
            //  https://github.com/viperproject/gobra/blob/master/src/test/resources/regressions/features/defunc/defunc-fail1.gobra
            //  crashes Gobra without this case).
            None
          case c => Violation.violation(s"This case should be unreachable, but got $c")
        }

        // expr has the default type if it appears in any other kind of statement
        case x if x.isInstanceOf[PStatement] => Some(DEFAULT_INTEGER_TYPE)

        // For unary bit negation: the operand takes the same type as the negation expression,
        // so propagate the negation's own context upward.
        case bNeg: PBitNegation => getTypeFromCtxt(bNeg) match {
          case Some(_: InterfaceT) => None
          case result => result
        }

        // For shift expressions: the left operand (value being shifted) follows the context type
        // of the shift expression itself. The right operand (shift count) gets no type from context.
        case bExpr: PShiftLeft  =>
          if ((bExpr.left : PExpressionOrType).eq(expr)) getTypeFromCtxt(bExpr) match {
            case Some(_: InterfaceT) => None
            case result => result
          } else None
        case bExpr: PShiftRight =>
          if ((bExpr.left : PExpressionOrType).eq(expr)) getTypeFromCtxt(bExpr) match {
            case Some(_: InterfaceT) => None
            case result => result
          } else None

        // For comparison binary expressions (== != < <= > >=):
        // Comparisons return bool, so there is no outer context type to propagate.
        // However, Go requires that an untyped constant operand be representable in the
        // type of the other operand (e.g. `x < 1000` where x: uint8 must reject 1000).
        // Propagate the sibling's concrete integer type to this operand.
        case bExpr: PBinaryExp[_, _]
          if bExpr.isInstanceOf[PEquals] || bExpr.isInstanceOf[PUnequals] ||
             bExpr.isInstanceOf[PLess]   || bExpr.isInstanceOf[PAtMost]   ||
             bExpr.isInstanceOf[PGreater]|| bExpr.isInstanceOf[PAtLeast] =>
          val sibling: PExpressionOrType =
            if ((bExpr.left : PExpressionOrType).eq(expr)) bExpr.right else bExpr.left
          // When the sibling is itself an untyped constant expression, both operands are untyped:
          // Go compares them exactly and imposes no representability requirement, so no type is
          // propagated. Deciding this structurally, without computing the sibling's type, is also
          // what keeps this case free of attribute cycles - otherwise `1 + 2 == 3 + 4` (valid Go)
          // ping-pongs between the two operands through getTypeFromCtxt and re-enters exprType
          // while it is still being computed.
          if (isUntypedIntConst(sibling)) None
          else sibling match {
            case e: PNumExpression =>
              tryNumExprType(e) match {
                case Some(it: IntT) if it != UNTYPED_INT_CONST => Some(it)
                case _ => None
              }
            case e: PExpression =>
              exprType(e) match {
                case it: IntT if it != UNTYPED_INT_CONST => Some(it)
                case _ => None
              }
            case _ => None
          }

        // For other numeric binary expressions (+ - * / % & | ^ &^):
        // If the sibling operand is itself a pure untyped integer constant expression, propagate
        // the outer context type down to this subexpression.
        // If the sibling is a named operand with a declared integer type T (e.g. `1 + y` where
        // y: int8), return Some(T) so that this literal also gets type T — the same rule Go uses
        // for untyped constants in mixed expressions.
        // Otherwise, return None and let typeMerge at the binary expression level handle it.
        case bExpr: PBinaryExp[_, _] if bExpr.isInstanceOf[PNumExpression] =>
          val sibling: PExpressionOrType =
            if ((bExpr.left : PExpressionOrType).eq(expr)) bExpr.right else bExpr.left
          if (isUntypedIntConst(sibling)) {
            // Propagate the outer context only if it is a concrete integer type (not an interface
            // and not perm). If the context is interface{}, return None so that bounds checking
            // happens only once at the binary expression level (not additionally at each literal
            // subexpression). If the context is perm, return None so that integer literal
            // subexpressions of x/y are not given type PermissionT (which would break Desugar).
            //
            // Special case: PSub(PIntLit(0), expr) is Gobra's AST representation of unary
            // negation (parsed from "-expr" in source). Do NOT propagate the parent context type
            // to `expr` in that case. The constant-value bounds check is performed at the PSub
            // level (value = 0 - lit = -lit), which is correct. Propagating would check `lit`
            // itself, producing a false positive for the minimum signed value — e.g.
            // PSub(0, 128) = -128 fits in int8, but 128 > 127 would trigger a spurious error.
            val isUnaryNegOperand = bExpr.isInstanceOf[PSub] && {
              val sub = bExpr.asInstanceOf[PSub]
              (sub.left: PExpressionOrType).eq(sibling) &&   // expr is the right operand
              (sibling match { case PIntLit(v, _) => v == BigInt(0); case _ => false })
            }
            if (isUnaryNegOperand) None
            else getTypeFromCtxt(bExpr) match {
              case Some(_: InterfaceT) => None
              case Some(PermissionT)            => None
              case result => result
            }
          } else {
            // sibling is not a pure literal integer constant (isUntypedIntConst = false),
            // but it may still be an untyped expression (e.g. x*x where x is an untyped
            // named constant). We must not call exprType(sibling) when sibling is a
            // PNumExpression: exprType on a PNumExpression calls getNonInterfaceTypeFromCtxt
            // → getTypeFromCtxt(sibling) → exprType(expr) → cycle.
            // Instead, use numExprType for PNumExpression siblings: it calls exprType only on
            // sub-nodes of the sibling (not on the sibling itself) and never calls
            // getTypeFromCtxt on the sibling, so it is cycle-safe.
            // For non-PNumExpression siblings (variables, method calls, field accesses, …)
            // exprType is safe because those branches in actualExprType do not call
            // getTypeFromCtxt on the expression itself.
            sibling match {
              case e: PNumExpression =>
                tryNumExprType(e) match {
                  case Some(it: IntT) if it != UNTYPED_INT_CONST => Some(it)
                  case _ => None
                }
              case e: PExpression =>
                exprType(e) match {
                  case it: IntT if it != UNTYPED_INT_CONST => Some(it)
                  case _ => None
                }
              case _ => None
            }
          }

        case e: PMisc => e match {
          // The following case infers the type of an literal expression when it occurs inside a composite literal.
          // For example, it infers that the expression `1/2` in `seq[perm]{ 1/2 }` has type perm. Notice that the whole
          // expression would be parsed as
          //   PCompositeLit(
          //     PSequenceType(PPermissionType()),
          //     PLiteralValue(Vector(
          //       PKeyedElement(
          //         None,
          //         PExpCompositeVal(PDiv(PIntLit(BigInt(1)), PIntLit(BigInt(2))))))))
          case comp: PCompositeVal => comp match {
            // comp must be the exp of a [[PKeyedElement]], not its key
            case tree.parent(keyedElem: PKeyedElement) if keyedElem.exp == comp =>
              keyedElem match {
                case tree.parent(litValue: PLiteralValue) => litValue match {
                  case tree.parent(PCompositeLit(typ, _)) => typ match {
                    case PSequenceType(elem) => Some(typeSymbType(elem))
                    case PSetType(elem) => Some(typeSymbType(elem))
                    case PMultisetType(elem) => Some(typeSymbType(elem))
                    case PSliceType(elem) => Some(typeSymbType(elem))
                    case PGhostSliceType(elem) => Some(typeSymbType(elem))
                    case PArrayType(_, elem) => Some(typeSymbType(elem))
                    case _ => None // conservative choice
                  }
                  case _ => None
                }
                case _ => None
              }
            case _ => None
          }
          case _ => None
        }
        case _ => None
      }
      case c => Violation.violation(s"Only the root has no parent, but got $c")
    }
  }

  def getBlankIdType(b: PBlankIdentifier): Type = b match {
    case tree.parent(p) => p match {
      case PAssignment(right, left) => getBlankAssigneeType(b, left, right)
      case PAssForRange(range, ass, _, _) => getBlankAssigneeTypeRange(b, ass, range)
      case PSelectAssRecv(_, _, _) => ??? // TODO: implement when select statements are supported
      case x => violation("blank identifier not supported in node " + x)
    }
    case _ => violation("blank identifier always has a parent")
  }

  /**
    * Returns whether `expr` is a proper subexpression of a larger untyped integer constant
    * expression.
    *
    * Per the Go spec (Constant expressions), "constant expressions are always evaluated exactly;
    * intermediate values and the constants themselves may require precision significantly larger
    * than supported by any predeclared type in the language". Representability is required only
    * where the constant is given a type, i.e. at the outermost node of the constant expression.
    * Checking it at the intermediate nodes as well rejects valid Go, e.g.
    *   var x uint16 = (1 << 16) - 1      // 65535 fits uint16; the intermediate 65536 need not
    *   var x uint16 = (1 * 70000) - 69999 // 1 fits uint16; neither operand of `*` does
    */
  private def isInnerNodeOfUntypedIntConst(expr: PExpression): Boolean =
    isUntypedIntConst(expr) && (expr match {
      case tree.parent(p: PExpression) => isUntypedIntConst(p)
      case _ => false
    })

  /**
    * Structurally determines whether an expression is a pure untyped integer constant expression,
    * i.e. one composed solely of integer literals, iota, bit-negation, shifts, arithmetic on such
    * expressions, and references to untyped integer constants. Unlike [[numExprType]], this
    * predicate never calls [[exprType]] - it resolves names through [[entity]] only - and is
    * therefore cycle-free. It is used by [[getTypeFromCtxt]] to decide whether the outer context
    * type should be propagated to a literal that appears as a subexpression of a binary expression,
    * and by [[isInnerNodeOfUntypedIntConst]] to locate the node at which representability is
    * checked.
    */
  def isUntypedIntConst(expr: PExpressionOrType): Boolean = isUntypedIntConst(expr, Set.empty)

  /**
    * @param visited the definitions of the named constants already followed, so that a cyclic
    *                constant declaration (`const a = b; const b = a`) cannot recurse forever. Such
    *                a program is rejected elsewhere, but this predicate runs before that.
    */
  private def isUntypedIntConst(expr: PExpressionOrType, visited: Set[PIdnDef]): Boolean = expr match {
    case _: PIntLit | _: PIota                                                  => true
    case PBitNegation(op)                                                        => isUntypedIntConst(op, visited)
    case bExpr: PShiftLeft                                                       => isUntypedIntConst(bExpr.left, visited)
    case bExpr: PShiftRight                                                      => isUntypedIntConst(bExpr.left, visited)
    case bExpr: PBinaryExp[_, _] if bExpr.isInstanceOf[PNumExpression]          =>
      isUntypedIntConst(bExpr.left, visited) && isUntypedIntConst(bExpr.right, visited)
    // A reference to an untyped integer constant is itself an untyped constant expression, so
    // `const c = 300; var x uint8 = c - 100` is valid Go. A constant is untyped only if its
    // declaration gives no type *and* its defining expression is itself untyped - `const c =
    // int8(5)` has type int8. Constants imported from another package are treated conservatively
    // as typed, since their defining expression belongs to a different type-checker instance.
    case PNamedOperand(id) => entity(id) match {
      case st.SingleConstant(_, idDef, exp, None, _, context)
        if context == this && !visited.contains(idDef) => isUntypedIntConst(exp, visited + idDef)
      case _ => false
    }
    case _                                                                       => false
  }

  private def numExprType(expr: PNumExpression): Type = {
    val typ = expr match {
      case _: PIntLit => UNTYPED_INT_CONST

      case _: PFloatLit => UnboundedFloatT

      case e: PLength => typeOfPLength(e)

      case _: PCapacity => INT_TYPE

      case PBitNegation(op) => exprOrTypeType(op)

      case PShiftLeft(left, _) => exprOrTypeType(left)
      case PShiftRight(left, _) => exprOrTypeType(left)

      // a permission amount divided by an integer is a permission amount (PermDiv)
      case PDiv(left, _) if exprOrTypeType(left) == PermissionT => PermissionT

      case bExpr: PBinaryExp[_, _] =>
        typeMerge(exprOrTypeType(bExpr.left), exprOrTypeType(bExpr.right)).getOrElse(UnknownType)

      case e => violation(s"unexpected expression $e while type-checking integer expressions.")
    }

    // handle cases where it returns a SingleMultiTuple and we only care about a single type
    typ match {
      case Single(t) => t
      case UnknownType => UnknownType
      case _ => violation(s"unexpected type $typ")
    }
  }

  /**
   * Like [[numExprType]], but returns None instead of throwing a [[Violation.LogicException]]
   * when the expression is ill-typed (e.g. `len` applied to a non-collection argument).
   * Used in [[getTypeFromCtxt]] to safely peek at a sibling's type without crashing on
   * programs that already have other type errors.
   */
  private def tryNumExprType(e: PNumExpression): Option[Type] =
    try Some(numExprType(e))
    catch { case _: Violation.LogicException => None }

  def expectedCompositeLitType(lit: PCompositeLit): Type = lit.typ match {
    case i: PImplicitSizeArrayType => ArrayT(lit.lit.elems.size, typeSymbType(i.elem))
    case t: PType =>
      typeSymbType(t) match {
        case t: AdtClauseT => t.declaredType // adt constructors return the defined type
        case t => t
      }
  }

  private[typing] def wellDefIfConstExpr(expr: PExpression): Messages = underlyingType(typ(expr)) match {
    case BooleanT =>
      error(expr, s"expected constant boolean expression, but got $expr instead", boolConstantEval(expr).isEmpty)
    case typ if underlyingType(typ).isInstanceOf[IntT] =>
      error(expr, s"expected constant int expression, but got $expr instead", intConstantEval(expr).isEmpty)
    case StringT =>
      error(expr, s"expected constant string expression, but got $expr instead", stringConstantEval(expr).isEmpty)
    case PermissionT =>
      val constExprOpt = permConstantEval(expr)
      error(expr, s"expected constant perm expression, but got $expr instead", constExprOpt.isEmpty) ++
        error(expr, s"the divisor of the perm expression $expr evaluates to 0", constExprOpt.exists(_._2 == 0))
    case _ => error(expr, s"expected a constant expression, but got $expr instead")
  }

  /** a closure spec declaration can only be referred to as part of a closure spec instance (e.g., in `c(args) as spec` or `c implements spec`). */
  private def closureSpecOnlyUsedInSpecInstance(n: PNameOrDot): Messages =
    error(n, s"closure spec $n can only be used to specify closures, e.g., in '... as $n' or '... implements $n', but not as an expression",
      !tree.parent(n).headOption.exists(_.isInstanceOf[PClosureSpecInstance]))

  private[typing] def wellDefCallWithSpec(n: PInvoke): Messages = {
    val mayInit = isEnclosingMayInit(n)
    val base = n.base.asInstanceOf[PExpression]
    val closureMatchesSpec = wellDefIfClosureMatchesSpec(base, n.spec.get)
    val assignableArgs = (exprType(base), miscType(n.spec.get)) match {
      case (tC: FunctionT, _: FunctionT) => n.args.flatMap(isExpr(_).out) ++ (
        if (n.args.isEmpty && tC.args.isEmpty) noMessages
        else multiAssignableTo.errors(n.args map exprType, tC.args, mayInit)(base))
      case (tC, _) => error(base, s"expected function type, but got $tC")
    }

    closureMatchesSpec ++ assignableArgs
  }

  private[typing] def wellDefIfClosureMatchesSpec(closure: PExpression, spec: PClosureSpecInstance): Messages =
    isExpr(closure).out ++ ((exprType(closure), miscType(spec)) match {
      case (tC: FunctionT, tS: FunctionT) => error(spec, s"expected type $tC, got ${spec} of type $tS", cond = !identicalTypes(tC, tS))
      case (tC, _) => error(closure, s"expected function type, but got $tC")
    })

  private[typing] def typeOfPLength(expr: PLength): Type =
    underlyingType(exprType(expr.exp)) match {
      case _: ArrayT | _: SliceT | _: GhostSliceT | StringT | _: VariadicT | _: MapT => INT_TYPE
      case ActualPointerT(_: ArrayT) => INT_TYPE
      // Ghost collection sizes are mathematical integers (ghost values, not constants).
      case _: SequenceT | _: SetT | _: MultisetT | _: MathMapT | _: AdtT => IntT(UnboundedInteger)
      case t => violation(s"unexpected argument ${expr.exp} of type $t passed to len")
    }

  /**
    * True iff a conversion may produce side-effects, such as allocating a slice.
    * May need to be extended when we introduce support for generics and when we allow
    * a cast from a `[]T` to a `*[n]T` (described in https://go.dev/ref/spec#Conversions).
    */
  override def isEffectfulConversion(c: ap.Conversion): Boolean = {
    val fromType = underlyingType(exprType(c.arg))
    val toType = underlyingType(typeSymbType(c.typ))
    (fromType, toType) match {
      case (StringT, SliceT(IntT(TypeBounds.Byte))) => true
      case _ => false
    }
  }
}
