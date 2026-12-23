package com.sandbox.chiru
package memo.query

import com.sandbox.chiru.memo.command.{MemoCreated, MemoDeleted, MemoEvent, MemoUpdated}
import com.sandbox.chiru.memo.db.MemoDatabase
import com.sandbox.chiru.memo.domain.{Coordinates, Haversine, SearchRadius}
import com.sandbox.chiru.memo.support.GeoFixtures.{boundaryCase, coords, northOf}
import com.sandbox.chiru.memo.support.{PostgresTestContainer, TestDatabase}
import org.apache.pekko.actor.testkit.typed.scaladsl.ActorTestKit
import org.apache.pekko.actor.typed.ActorSystem
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import scala.util.Using

/** PostgreSQL 上の Read Model。テストごとに空のデータベースを使う。 */
class MemoReadModelSpec extends AnyWordSpec with Matchers with ScalaFutures with BeforeAndAfterAll {

  override implicit def patienceConfig: PatienceConfig =
    PatienceConfig(timeout = Span(5, Seconds), interval = Span(50, Millis))

  private val container = PostgresTestContainer.start()
  private val testKit = ActorTestKit("memo-read-model", container.freshDatabase().appConfig)
  private given ActorSystem[?] = testKit.system

  override protected def afterAll(): Unit =
    try testKit.shutdownTestKit()
    finally container.close()

  private val createdAt = Instant.parse("2026-12-20T00:00:00Z")

  private def radius(raw: String): SearchRadius =
    SearchRadius.from(Some(raw)).getOrElse(throw new IllegalArgumentException(s"invalid test radius: $raw"))

  private def created(id: String, content: String, at: Coordinates): MemoCreated =
    MemoCreated(id, content, at.latitude, at.longitude, createdAt)

  private final class Fixture(db: TestDatabase) {
    private val dataSource = db.dataSource
    MemoDatabase.createSchema(dataSource)
    val model = new MemoReadModel(dataSource)

    def write(event: MemoEvent): Unit = db.withConnection(connection => model.apply(connection, event))
  }

  private def fixture(): Fixture = new Fixture(container.freshDatabase())

  "MemoReadModel.get" should {
    "MemoCreated を反映すると、全項目を持つメモを返す" in {
      val f = fixture()
      f.write(created("m1", "a", coords(35.0, 139.0)))
      f.model.get("m1").futureValue shouldBe Some(MemoView("m1", "a", 35.0, 139.0, createdAt))
    }

    "反映していない id には何も返さない" in {
      val f = fixture()
      f.model.get("unknown").futureValue shouldBe None
    }

    "MemoUpdated は本文だけを置き換え、位置と作成日時を保つ" in {
      val f = fixture()
      f.write(created("m1", "a", coords(35.0, 139.0)))
      f.write(MemoUpdated("m1", "b"))
      f.model.get("m1").futureValue shouldBe Some(MemoView("m1", "b", 35.0, 139.0, createdAt))
    }

    "MemoDeleted を反映すると、そのメモを返さない" in {
      val f = fixture()
      f.write(created("m1", "a", coords(35.0, 139.0)))
      f.write(MemoDeleted("m1"))
      f.model.get("m1").futureValue shouldBe None
    }
  }

  "MemoReadModel への書き込み" should {
    "同じメモの MemoCreated を2回反映すると失敗し、最初に反映した内容を保つ" in {
      val f = fixture()
      f.write(created("m1", "a", coords(35.0, 139.0)))

      an[Exception] should be thrownBy f.write(created("m1", "b", coords(35.0, 139.0)))
      f.model.get("m1").futureValue shouldBe Some(MemoView("m1", "a", 35.0, 139.0, createdAt))
    }
  }

  "MemoReadModel.nearby" should {
    "半径内のメモだけを近い順に返し、それぞれに中心からの距離（m）を付ける" in {
      val f = fixture()
      val p = coords(10.0, 20.0)
      val a = northOf(p, 300)
      val b = northOf(p, 100)
      val c = northOf(p, 2000)
      f.write(created("A", "a", a))
      f.write(created("B", "b", b))
      f.write(created("C", "c", c))

      val result = f.model.nearby(p, radius("1000")).futureValue

      result.map(_._1.id) shouldBe Seq("B", "A")
      result.map(_._2) shouldBe Seq(Haversine.distanceMeters(p, b), Haversine.distanceMeters(p, a))
      result.map(_._2) match {
        case Seq(distanceB, distanceA) =>
          distanceB shouldBe (100.0 +- 1e-6)
          distanceA shouldBe (300.0 +- 1e-6)
        case other => fail(s"unexpected distances: $other")
      }
    }

    "半径とちょうど同じ距離（約 500 m）のメモを含める" in {
      val f = fixture()
      val p = coords(10.0, 30.0)
      val (d, boundary) = boundaryCase(p, 500.0)
      f.write(created("D", "d", d))

      f.model.nearby(p, radius(boundary.toString)).futureValue.map(_._1.id) shouldBe Seq("D")
    }

    "削除済みのメモを含めない" in {
      val f = fixture()
      val p = coords(10.0, 40.0)
      f.write(created("M", "m", northOf(p, 10)))
      f.write(MemoDeleted("M"))

      f.model.nearby(p, radius("1000")).futureValue shouldBe empty
    }

    "更新後も作成時の位置で検索する" in {
      val f = fixture()
      val p = coords(10.0, 50.0)
      f.write(created("M", "a", northOf(p, 100)))
      f.write(MemoUpdated("M", "b"))

      f.model.nearby(p, radius("1000")).futureValue.map(r => (r._1.id, r._1.content)) shouldBe Seq(("M", "b"))
    }

    "中心と半径から決まる範囲の外にある行を DB から取得しない" in {
      val db = container.freshDatabase()
      val f = new Fixture(db)
      val p = coords(35.0, 139.0)
      f.write(created("near", "n", northOf(p, 100)))
      // 範囲の外の行。取得して読み込めば作成日時の解析で失敗するので、取得したかどうかを結果で観測できる
      db.withConnection { connection =>
        Using.resource(
          connection.prepareStatement(
            "INSERT INTO memo_read_model (id, content, latitude, longitude, created_at) VALUES (?, ?, ?, ?, ?)"
          )
        ) { statement =>
          statement.setString(1, "far")
          statement.setString(2, "f")
          statement.setDouble(3, 0.0)
          statement.setDouble(4, 0.0)
          statement.setString(5, "not-an-instant")
          statement.executeUpdate()
        }
      }

      f.model.nearby(p, radius("1000")).futureValue.map(_._1.id) shouldBe Seq("near")
    }

    "日付変更線の向こう側にある半径内のメモを含める" in {
      val f = fixture()
      val p = coords(10.0, 179.999)
      val across = coords(10.0, -179.999)
      f.write(created("X", "x", across))

      val result = f.model.nearby(p, radius("1000")).futureValue

      result.map(_._1.id) shouldBe Seq("X")
      result.map(_._2) shouldBe Seq(Haversine.distanceMeters(p, across))
    }

    "極の向こう側にある半径内のメモを含める" in {
      val f = fixture()
      val p = coords(89.9999, 0.0)
      val beyondPole = coords(89.9999, 180.0)
      f.write(created("P", "p", beyondPole))

      val result = f.model.nearby(p, radius("1000")).futureValue

      result.map(_._1.id) shouldBe Seq("P")
      result.map(_._2) shouldBe Seq(Haversine.distanceMeters(p, beyondPole))
    }
  }
}
