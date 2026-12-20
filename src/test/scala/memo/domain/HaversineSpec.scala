package com.sandbox.chiru
package memo.domain

import com.sandbox.chiru.memo.support.GeoFixtures.coords
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class HaversineSpec extends AnyWordSpec with Matchers {

  // 期待値は地球半径 6,371,000 m の球での大円距離を、別の式（球面余弦定理・解析解）で求めた値
  "Haversine.distanceMeters" should {
    "同じ地点の距離は 0 m" in {
      Haversine.distanceMeters(coords(35.0, 139.0), coords(35.0, 139.0)) shouldBe 0.0
    }

    "赤道上の経度 1 度の距離をメートルで返す" in {
      Haversine.distanceMeters(coords(0.0, 0.0), coords(0.0, 1.0)) shouldBe (111194.92664 +- 0.001)
    }

    "北緯 60 度での経度 1 度の距離は、緯度による縮みを反映する" in {
      Haversine.distanceMeters(coords(60.0, 0.0), coords(60.0, 1.0)) shouldBe (55596.93407 +- 0.001)
    }

    "赤道から北極までの距離は半径 6,371 km の球の 4 分の 1 周" in {
      Haversine.distanceMeters(coords(0.0, 0.0), coords(90.0, 0.0)) shouldBe (10007543.39801 +- 0.001)
    }

    "引数の順序によらず同じ距離を返す" in {
      val a = coords(35.681, 139.767)
      val b = coords(34.702, 135.495)
      Haversine.distanceMeters(a, b) shouldBe Haversine.distanceMeters(b, a)
      Haversine.distanceMeters(a, b) shouldBe (403138.909 +- 0.01)
    }
  }
}
