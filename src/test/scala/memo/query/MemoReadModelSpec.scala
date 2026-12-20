package com.sandbox.chiru
package memo.query

import com.sandbox.chiru.memo.command.{MemoCreated, MemoDeleted, MemoUpdated}
import com.sandbox.chiru.memo.domain.{Coordinates, Haversine, SearchRadius}
import com.sandbox.chiru.memo.support.GeoFixtures.{boundaryCase, coords, northOf}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant

class MemoReadModelSpec extends AnyWordSpec with Matchers {

  private val createdAt = Instant.parse("2026-12-20T00:00:00Z")

  private def radius(raw: String): SearchRadius =
    SearchRadius.from(Some(raw)).getOrElse(throw new IllegalArgumentException(s"invalid test radius: $raw"))

  private def created(id: String, content: String, at: Coordinates): MemoCreated =
    MemoCreated(id, content, at.latitude, at.longitude, createdAt)

  "MemoReadModel.get" should {
    "MemoCreated を反映すると、全項目を持つメモを返す" in {
      val model = new MemoReadModel()
      model.apply(created("m1", "a", coords(35.0, 139.0)))
      model.get("m1") shouldBe Some(MemoView("m1", "a", 35.0, 139.0, createdAt))
    }

    "反映していない id には何も返さない" in {
      val model = new MemoReadModel()
      model.get("unknown") shouldBe None
    }

    "MemoUpdated は本文だけを置き換え、位置と作成日時を保つ" in {
      val model = new MemoReadModel()
      model.apply(created("m1", "a", coords(35.0, 139.0)))
      model.apply(MemoUpdated("m1", "b"))
      model.get("m1") shouldBe Some(MemoView("m1", "b", 35.0, 139.0, createdAt))
    }

    "MemoDeleted を反映すると、そのメモを返さない" in {
      val model = new MemoReadModel()
      model.apply(created("m1", "a", coords(35.0, 139.0)))
      model.apply(MemoDeleted("m1"))
      model.get("m1") shouldBe None
    }
  }

  "MemoReadModel.nearby" should {
    "半径内のメモだけを近い順に返し、それぞれに中心からの距離（m）を付ける" in {
      val model = new MemoReadModel()
      val p = coords(10.0, 20.0)
      val a = northOf(p, 300)
      val b = northOf(p, 100)
      val c = northOf(p, 2000)
      model.apply(created("A", "a", a))
      model.apply(created("B", "b", b))
      model.apply(created("C", "c", c))

      val result = model.nearby(p, radius("1000"))

      result.map(_._1.id) shouldBe Seq("B", "A")
      result.map(_._2) shouldBe Seq(Haversine.distanceMeters(p, b), Haversine.distanceMeters(p, a))
      result.map(_._2) match {
        case Seq(db, da) =>
          db shouldBe (100.0 +- 1e-6)
          da shouldBe (300.0 +- 1e-6)
        case other => fail(s"unexpected distances: $other")
      }
    }

    "半径とちょうど同じ距離（約 500 m）のメモを含める" in {
      val model = new MemoReadModel()
      val p = coords(10.0, 30.0)
      val (d, boundary) = boundaryCase(p, 500.0)
      model.apply(created("D", "d", d))

      model.nearby(p, radius(boundary.toString)).map(_._1.id) shouldBe Seq("D")
    }

    "削除済みのメモを含めない" in {
      val model = new MemoReadModel()
      val p = coords(10.0, 40.0)
      model.apply(created("M", "m", northOf(p, 10)))
      model.apply(MemoDeleted("M"))

      model.nearby(p, radius("1000")) shouldBe empty
    }

    "更新後も作成時の位置で検索する" in {
      val model = new MemoReadModel()
      val p = coords(10.0, 50.0)
      model.apply(created("M", "a", northOf(p, 100)))
      model.apply(MemoUpdated("M", "b"))

      model.nearby(p, radius("1000")).map(r => (r._1.id, r._1.content)) shouldBe Seq(("M", "b"))
    }
  }
}
