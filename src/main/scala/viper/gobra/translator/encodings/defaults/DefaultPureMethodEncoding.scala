// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2020 ETH Zurich.

package viper.gobra.translator.encodings.defaults

import org.bitbucket.inkytonik.kiama.==>
import viper.gobra.ast.{internal => in}
import viper.gobra.translator.encodings.combinators.Encoding
import viper.gobra.translator.context.Context
import viper.gobra.translator.util.VprInfo
import viper.hyperfuncs.HyperfuncsAnnotations
import viper.silver.{ast => vpr}

class DefaultPureMethodEncoding extends Encoding {

  import viper.gobra.translator.util.ViperWriter._
  import MemberLevel._

  override def function(ctx: Context): in.Member ==> MemberWriter[vpr.Function] = {
    case x: in.PureMethod => pureMethodDefault(x)(ctx)
    case x: in.PureFunction => pureFunctionDefault(x)(ctx)
  }

  /**
    * The execution parameters of a hyperfunc (type `exec`): their positions among the parameters of the Viper function
    * (after the receiver, for methods), which the products pass once, and their range 0 ≤ i < 2.
    */
  private def executionParameters(args: Vector[in.Parameter.In], isHyper: Boolean, offset: Int)
                                 (ctx: Context): (Set[Int], Vector[vpr.Exp]) =
    if (!isHyper) (Set.empty, Vector.empty)
    else args.zipWithIndex.collect { case (a @ in.Parameter.In(_, in.ExecT()), i) =>
      val (pos, info, errT) = a.vprMeta
      val v = ctx.variable(a).localVar
      (i + offset, vpr.And(vpr.LeCmp(vpr.IntLit(0)(pos, info, errT), v)(pos, info, errT),
        vpr.LtCmp(v, vpr.IntLit(2)(pos, info, errT))(pos, info, errT))(pos, info, errT): vpr.Exp)
    }.unzip match { case (ps, rs) => (ps.toSet, rs) }

  def pureMethodDefault(meth: in.PureMethod)(ctx: Context): MemberWriter[vpr.Function] = {
    require(meth.results.size == 1)

    val (pos, info, errT) = meth.vprMeta
    val (execPositions, execRanges) = executionParameters(meth.args, meth.isHyper, offset = 1)(ctx)
    val infoWithOpaque = HyperfuncsAnnotations.withExecutionParameters(
      VprInfo.maybeAttachHyperFunc(VprInfo.maybeAttachOpaque(info, meth.isOpaque), meth.isHyper), execPositions)

    val vRecv = ctx.variable(meth.receiver)
    val vRecvPres = ctx.varPrecondition(meth.receiver).toVector

    val vArgs = meth.args.map(ctx.variable)
    val vArgPres = meth.args.flatMap(ctx.varPrecondition)

    val vResults = meth.results.map(ctx.variable)
    val vResultPosts = meth.results.flatMap(ctx.varPostcondition)
    assert(vResults.size == 1)
    val resultType = if (vResults.size == 1) vResults.head.typ else ctx.tuple.typ(vResults map (_.typ))

    val fixResultvar = (x: vpr.Exp) => {
      val (pos, info, errT) = (x.pos, x.info, x.errT)
      x.transform { case v: vpr.LocalVar if v.name == meth.results.head.id => vpr.Result(resultType)(pos, info, errT) }
    }

    for {
      pres <- sequence((vRecvPres ++ vArgPres) ++ execRanges.map(unit(_)) ++ meth.pres.map(ctx.precondition))
      posts <- sequence(vResultPosts ++ meth.posts.map(ctx.postcondition(_).map(fixResultvar(_))))
      measures <- sequence(meth.terminationMeasures.map(e => pure(ctx.assertion(e))(ctx)))

      body <- option(meth.body map { b =>
        pure(
          for {
            results <- ctx.expression(b)
          } yield results
        )(ctx)
      })

      annotatedInfo = VprInfo.attachAnnotations(meth.backendAnnotations, infoWithOpaque)

      function = vpr.Function(
        name = meth.name.uniqueName,
        formalArgs = vRecv +: vArgs,
        typ = resultType,
        pres = pres ++ measures,
        posts = posts,
        body = body
      )(pos, annotatedInfo, errT)

    } yield function
  }

  def pureFunctionDefault(func: in.PureFunction)(ctx: Context): MemberWriter[vpr.Function] = {
    require(func.results.size == 1)

    val (pos, info, errT) = func.vprMeta
    val (execPositions, execRanges) = executionParameters(func.args, func.isHyper, offset = 0)(ctx)
    val infoWithOpaque = HyperfuncsAnnotations.withExecutionParameters(
      VprInfo.maybeAttachHyperFunc(VprInfo.maybeAttachOpaque(info, func.isOpaque), func.isHyper), execPositions)

    val vArgs = func.args.map(ctx.variable)
    val vArgPres = func.args.flatMap(ctx.varPrecondition)

    val vResults = func.results.map(ctx.variable)
    val vResultPosts = func.results.flatMap(ctx.varPostcondition)
    assert(vResults.size == 1)
    val resultType = if (vResults.size == 1) vResults.head.typ else ctx.tuple.typ(vResults map (_.typ))

    val fixResultvar = (x: vpr.Exp) => {
      val (pos, info, errT) = (x.pos, x.info, x.errT)
      x.transform { case v: vpr.LocalVar if v.name == func.results.head.id => vpr.Result(resultType)(pos, info, errT) }
    }

    for {
      pres <- sequence(vArgPres ++ execRanges.map(unit(_)) ++ func.pres.map(ctx.precondition))
      posts <- sequence(vResultPosts ++ func.posts.map(ctx.postcondition(_).map(fixResultvar(_))))
      measures <- sequence(func.terminationMeasures.map(e => pure(ctx.assertion(e))(ctx)))

      body <- option(func.body map { b =>
        pure(
          for {
            results <- ctx.expression(b)
          } yield results
        )(ctx)
      })

      annotatedInfo = VprInfo.attachAnnotations(func.backendAnnotations, infoWithOpaque)

      function = vpr.Function(
        name = func.name.name,
        formalArgs = vArgs,
        typ = resultType,
        pres = pres ++ measures,
        posts = posts,
        body = body
      )(pos, annotatedInfo, errT)

    } yield function
  }
}
