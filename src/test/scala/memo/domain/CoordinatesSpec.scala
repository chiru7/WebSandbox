package com.sandbox.chiru
package memo.domain

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class CoordinatesSpec extends AnyWordSpec with Matchers {

  "Coordinates.from" should {
    "範囲内の緯度・経度を受け付け、値をそのまま保持する" in {
      Coordinates.from(35.681, 139.767).map(c => (c.latitude, c.longitude)) shouldBe Right((35.681, 139.767))
    }

    "緯度・経度の両端（±90、±180）を受け付ける" in {
      Coordinates.from(90.0, 180.0).isRight shouldBe true
      Coordinates.from(-90.0, -180.0).isRight shouldBe true
    }

    "緯度 91.0 を拒否する" in {
      Coordinates.from(91.0, 139.0).isLeft shouldBe true
    }

    "経度 181.0 を拒否する" in {
      Coordinates.from(35.0, 181.0).isLeft shouldBe true
    }

    "両端のすぐ外側の緯度を拒否する" in {
      Coordinates.from(Math.nextUp(90.0), 0.0).isLeft shouldBe true
      Coordinates.from(Math.nextDown(-90.0), 0.0).isLeft shouldBe true
    }

    "両端のすぐ外側の経度を拒否する" in {
      Coordinates.from(0.0, Math.nextUp(180.0)).isLeft shouldBe true
      Coordinates.from(0.0, Math.nextDown(-180.0)).isLeft shouldBe true
    }

    "NaN と無限大を拒否する" in {
      Coordinates.from(Double.NaN, 0.0).isLeft shouldBe true
      Coordinates.from(0.0, Double.NaN).isLeft shouldBe true
      Coordinates.from(Double.PositiveInfinity, 0.0).isLeft shouldBe true
      Coordinates.from(0.0, Double.NegativeInfinity).isLeft shouldBe true
    }
  }
}
