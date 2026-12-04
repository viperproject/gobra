// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.hyperfuncs

import viper.silver.ast.{Info, Infoed, NoInfo, Node, Positioned, Program}

/**
  * The options of the plugin.
  *
  * Viper creates the plugin itself, so a front end cannot pass options to its constructor. Instead, the front end
  * attaches the options to the program's `info` ([[HyperfuncsConfig.attachTo]]). Programs without options use the
  * defaults.
  *
  * @param executions          the number k of executions, numbered `0 … k-1`. [[ExtendedProduct]] supports only 2.
  * @param enableRel           whether `rel` may be used.
  * @param sifExperimental     the SIF plugin's `enableExperimentalFeatures`.
  * @param sifGotoLowEvent     the SIF plugin's `enableGotoLowEventEncoding`.
  * @param productCallback     receives the product program, e.g., to print it.
  * @param activeConditionInfo the info of the check `active(i)` before a read `rel(e, i)`, so that the front end can
  *                            map a failure back to its source. The default reports "Assertion active(i) might not
  *                            hold" at the `rel`.
  */
case class HyperfuncsConfig(executions: Int = 2,
                            enableRel: Boolean = true,
                            sifExperimental: Boolean = false,
                            sifGotoLowEvent: Boolean = false,
                            productCallback: Option[Program => Unit] = None,
                            activeConditionInfo: (Node with Infoed with Positioned, Int) => Info = (_, _) => NoInfo)
  extends Info {
  override def comment: Seq[String] = Seq.empty
  override def isCached: Boolean = false
}

object HyperfuncsConfig {
  /** The options attached to `p`, or the defaults. */
  def of(p: Program): HyperfuncsConfig = p.info.getUniqueInfo[HyperfuncsConfig].getOrElse(HyperfuncsConfig())

  /** `p` with the options `config`. */
  def attachTo(p: Program, config: HyperfuncsConfig): Program =
    p.copy()(p.pos, viper.silver.ast.MakeInfoPair(config, p.info), p.errT)
}
