package com.sandbox.chiru
package memo.domain

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class ContentSpec extends AnyWordSpec with Matchers {

  "Content.from" should {
    "空文字列を拒否する" in {
      Content.from("").isLeft shouldBe true
    }

    "1文字以上の本文を受け付け、値をそのまま保持する" in {
      Content.from("駅前のパン屋").map(_.value) shouldBe Right("駅前のパン屋")
    }

    "空白だけの本文は空文字列ではないので受け付け、空白を除去しない" in {
      Content.from(" ").map(_.value) shouldBe Right(" ")
    }
  }
}
