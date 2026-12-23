package com.sandbox.chiru
package memo.domain

import com.sandbox.chiru.memo.support.GeoFixtures.{coords, destination}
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

  "Haversine.boundingBox" should {
    def contains(box: BoundingBox, p: Coordinates): Boolean =
      box.minLatitude <= p.latitude && p.latitude <= box.maxLatitude &&
        box.longitudeRanges.exists(range => range.min <= p.longitude && p.longitude <= range.max)

    "中心から半径以内のすべての方位の点を含む（中緯度・赤道・南半球・極の付近・日付変更線の付近）" in {
      val centers = Seq(
        coords(35.0, 139.0),
        coords(0.0, 0.0),
        coords(-45.0, -70.0),
        coords(89.99, 10.0),
        coords(89.9999, 0.0),
        coords(-89.99, -10.0),
        coords(10.0, 179.999),
        coords(10.0, -179.999)
      )
      for {
        center <- centers
        radius <- Seq(1_000.0, 50_000.0)
        box = Haversine.boundingBox(center, radius)
        bearing <- 0 until 360 by 5
        fraction <- Seq(0.5, 1.0)
        point = destination(center, bearing.toDouble, radius * fraction)
        if Haversine.distanceMeters(center, point) <= radius
      } withClue(s"center=$center radius=$radius bearing=$bearing point=$point box=$box") {
        contains(box, point) shouldBe true
      }
    }

    // 半径に、その点までの距離（distanceMeters の値）そのものを使う。範囲の端を計算するときの丸めで、この点が外に出ないこと
    "半径ちょうどの距離にある点を、計算の丸めがあっても含む" in {
      val cases = Seq(
        (coords(-0.6097242676181907, -22.84705671081747), coords(-0.3073829192851493, -22.84705671081747)),
        (coords(0.3067604372363064, 4.958569189573211), coords(0.008298621667863874, 4.958569189573154))
      )
      for ((center, point) <- cases) withClue(s"center=$center point=$point") {
        contains(Haversine.boundingBox(center, Haversine.distanceMeters(center, point)), point) shouldBe true
      }
    }

    "半径より十分遠い点を含まない" in {
      contains(Haversine.boundingBox(coords(35.0, 139.0), 1_000.0), coords(0.0, 0.0)) shouldBe false
      contains(Haversine.boundingBox(coords(35.0, 139.0), 1_000.0), coords(35.0, 140.0)) shouldBe false
      contains(Haversine.boundingBox(coords(10.0, 179.999), 1_000.0), coords(10.0, 0.0)) shouldBe false
      contains(Haversine.boundingBox(coords(10.0, 179.999), 1_000.0), coords(11.0, -179.999)) shouldBe false
    }
  }
}
