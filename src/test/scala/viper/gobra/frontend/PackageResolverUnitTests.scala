// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2011-2026 ETH Zurich.

package viper.gobra.frontend

import org.bitbucket.inkytonik.kiama.util.StringSource
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

class PackageResolverUnitTests extends AnyFunSuite with Matchers {
  for ((name, newline) <- Seq("LF" -> "\n", "CRLF" -> "\r\n")) {
    test(s"getPackageClause ignores package names in comments with $name line endings") {
      val content = Seq(
        "// package example",
        "/*",
        "See the package benchmarks for reference.",
        "*/",
        "package slayers",
        "/* More documentation */"
      ).mkString(newline)

      PackageResolver.getPackageClause(StringSource(content)) should be (Some("slayers"))
    }
  }
}
