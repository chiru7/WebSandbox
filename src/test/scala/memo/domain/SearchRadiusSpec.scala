package com.sandbox.chiru
package memo.domain

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class SearchRadiusSpec extends AnyWordSpec with Matchers {

  "SearchRadius.from" should {
    "省略されたときは 1,000 m になる" in {
      SearchRadius.from(None).map(_.meters) shouldBe Right(1000.0)
    }

    "上限以下の正の値はそのまま使う" in {
      SearchRadius.from(Some("500")).map(_.meters) shouldBe Right(500.0)
      SearchRadius.from(Some("50000")).map(_.meters) shouldBe Right(50000.0)
    }

    "50,000 m を超える値はエラーにせず 50,000 m に切り詰める" in {
      SearchRadius.from(Some("80000")).map(_.meters) shouldBe Right(50000.0)
    }

    "0 を拒否する" in {
      SearchRadius.from(Some("0")).isLeft shouldBe true
    }

    "負の値を拒否する" in {
      SearchRadius.from(Some("-5")).isLeft shouldBe true
    }

    "数値でない文字列を拒否する" in {
      SearchRadius.from(Some("abc")).isLeft shouldBe true
      SearchRadius.from(Some("")).isLeft shouldBe true
    }

    "有限でない値を拒否する" in {
      SearchRadius.from(Some("NaN")).isLeft shouldBe true
      SearchRadius.from(Some("Infinity")).isLeft shouldBe true
    }
  }
}
