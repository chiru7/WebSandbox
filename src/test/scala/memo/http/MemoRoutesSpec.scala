package com.sandbox.chiru
package memo.http

import com.sandbox.chiru.memo.command.MemoCommandRouter
import com.sandbox.chiru.memo.db.MemoDatabase
import com.sandbox.chiru.memo.domain.{Coordinates, Haversine}
import com.sandbox.chiru.memo.http.MemoHttpTestSupport.*
import com.sandbox.chiru.memo.query.{MemoProjection, MemoReadModel}
import com.sandbox.chiru.memo.support.GeoFixtures.{boundaryCase, coords, northOf}
import com.sandbox.chiru.memo.support.PostgresTestContainer
import com.typesafe.config.Config
import org.apache.pekko.actor.typed.ActorSystem as TypedActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter.*
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.testkit.{RouteTestTimeout, ScalatestRouteTest}
import org.apache.pekko.util.Timeout
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import spray.json.*

import java.util.UUID
import scala.concurrent.duration.*

class MemoRoutesSpec extends AnyWordSpec with Matchers with ScalatestRouteTest with Eventually {

  // RouteTest は初期化の途中で testConfig を読むので、コンテナとデータベースは lazy val で用意する
  private lazy val container = PostgresTestContainer.start()
  private lazy val database = container.freshDatabase()

  override def testConfig: Config = database.appConfig

  override protected def afterAll(): Unit =
    try super.afterAll()
    finally container.close()

  override implicit def patienceConfig: PatienceConfig =
    PatienceConfig(timeout = Span(10, Seconds), interval = Span(50, Millis))

  given RouteTestTimeout = RouteTestTimeout(5.seconds)

  private given typedSystem: TypedActorSystem[?] = system.toTyped

  private val dataSource = database.dataSource
  MemoDatabase.createSchema(dataSource)
  private val readModel = new MemoReadModel(dataSource)
  private val router = system.spawn(MemoCommandRouter(fixedClock), "memo-router")
  system.spawn(MemoProjection(readModel, dataSource), "memo-projection")
  // 本番の Http().newServerAt(...).bind と同じく、拒否（rejection）を既定の処理で応答に変換した状態で検証する
  private val route: Route = Route.seal(new MemoRoutes(router, readModel, Timeout(3.seconds)).route)

  // ---- helpers ----

  private def idOf(body: String): String =
    body.parseJson.asJsObject.fields("id") match {
      case JsString(id) => id
      case other        => fail(s"id is not a string: $other")
    }

  private def createMemo(content: String, at: Coordinates): String =
    Post("/memos", createBody(content, at.latitude, at.longitude)) ~> route ~> check {
      status shouldBe StatusCodes.Created
      idOf(responseAs[String])
    }

  private def awaitReflected(id: String): JsObject =
    eventually {
      Get(s"/memos/$id") ~> route ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject
      }
    }

  private def createReflected(content: String, at: Coordinates): String = {
    val id = createMemo(content, at)
    awaitReflected(id)
    id
  }

  private def deleteMemo(id: String): Unit =
    Delete(s"/memos/$id") ~> route ~> check {
      status shouldBe StatusCodes.OK
    }

  private def nearby(query: String): Seq[(String, Double)] =
    Get(s"/memos/nearby?$query") ~> route ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("memos") match {
        case JsArray(items) =>
          items.map { item =>
            val fields = item.asJsObject.fields
            val id = fields("id") match {
              case JsString(v) => v
              case other       => fail(s"id is not a string: $other")
            }
            val distance = fields("distance") match {
              case JsNumber(v) => v.toDouble
              case other       => fail(s"distance is not a number: $other")
            }
            (id, distance)
          }
        case other => fail(s"memos is not an array: $other")
      }
    }

  private def nearbyAround(p: Coordinates, extra: String): Seq[(String, Double)] =
    nearby(s"lat=${p.latitude}&lng=${p.longitude}$extra")

  private def journalOf(id: String): Long = database.journalCount(s"Memo|$id")

  private def assertNoIdInBody(body: String, knownIds: String*): Unit = {
    jsonKeys(body).foreach(keys => keys should not contain "id")
    knownIds.foreach(id => body should not include id)
  }

  private def numberField(obj: JsObject, name: String): Double =
    obj.fields(name) match {
      case JsNumber(v) => v.toDouble
      case other       => fail(s"$name is not a number: $other")
    }

  // ---- Command 側 ----

  "POST /memos" should {
    "本文・緯度・経度でメモを作成すると 201 を返し、応答本文には採番した id だけが入る" in {
      Post("/memos", createBody("駅前のパン屋", 35.681, 139.767)) ~> route ~> check {
        status shouldBe StatusCodes.Created
        val body = responseAs[String].parseJson.asJsObject
        body.fields.keySet shouldBe Set("id")
        body.fields("id") match {
          case JsString(id) => id should not be empty
          case other        => fail(s"id is not a string: $other")
        }
      }
    }

    "2回続けて作成すると別々の id を採番し、それぞれのメモが別々に取得できる" in {
      val i1 = createMemo("a", coords(35.0, 139.0))
      val i2 = createMemo("b", coords(35.0, 139.0))

      i2 should not be i1
      awaitReflected(i1).fields("content") shouldBe JsString("a")
      awaitReflected(i2).fields("content") shouldBe JsString("b")
    }

    "本文が空文字列なら 400 を返し、id を返さない" in {
      Post("/memos", createBody("", 35.0, 139.0)) ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        assertNoIdInBody(responseAs[String])
      }
    }

    "緯度 91.0 なら 400 を返し、id を返さない" in {
      Post("/memos", createBody("a", 91.0, 139.0)) ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        assertNoIdInBody(responseAs[String])
      }
    }

    "経度 181.0 なら 400 を返し、id を返さない" in {
      Post("/memos", createBody("a", 35.0, 181.0)) ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        assertNoIdInBody(responseAs[String])
      }
    }

    "必須の項目がない JSON は 400 を返す" in {
      Post("/memos", json("latitude" -> JsNumber(35.0), "longitude" -> JsNumber(139.0))) ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "PUT /memos/{id}" should {
    "本文だけを置き換えて 200 と id だけを返し、反映後の位置は作成時のまま" in {
      val m = createReflected("a", coords(35.0, 139.0))

      Put(
        s"/memos/$m",
        json("content" -> JsString("b"), "latitude" -> JsNumber(0.0), "longitude" -> JsNumber(0.0))
      ) ~> route ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson shouldBe JsObject("id" -> JsString(m))
      }

      eventually {
        val memo = awaitReflected(m)
        memo.fields("content") shouldBe JsString("b")
        numberField(memo, "latitude") shouldBe 35.0
        numberField(memo, "longitude") shouldBe 139.0
      }
    }

    "作成済みのメモに空の本文を送ると 400 を返し、イベントを記録せず本文も変わらない" in {
      val m = createReflected("a", coords(35.0, 139.0))

      Put(s"/memos/$m", json("content" -> JsString(""))) ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
        assertNoIdInBody(responseAs[String], m)
      }

      journalOf(m) shouldBe 1
      awaitReflected(m).fields("content") shouldBe JsString("a")
    }

    "一度も作成されていないメモへの更新は 404 を返し、id を返さずイベントも記録しない" in {
      val id = UUID.randomUUID().toString
      Put(s"/memos/$id", json("content" -> JsString("b"))) ~> route ~> check {
        status shouldBe StatusCodes.NotFound
        assertNoIdInBody(responseAs[String], id)
      }
      journalOf(id) shouldBe 0
    }

    "削除済みのメモへの更新は 404 を返し、イベントを記録しない" in {
      val m = createMemo("a", coords(35.0, 139.0))
      deleteMemo(m)

      Put(s"/memos/$m", json("content" -> JsString("b"))) ~> route ~> check {
        status shouldBe StatusCodes.NotFound
        assertNoIdInBody(responseAs[String], m)
      }
      journalOf(m) shouldBe 2
    }

    "UUID の形式でない id への更新は 404 を返す" in {
      Put("/memos/not-a-uuid", json("content" -> JsString("b"))) ~> route ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "作成済みのメモに content を含まない JSON を送ると 400 を返し、イベントを記録しない" in {
      val m = createMemo("a", coords(35.0, 139.0))

      Put(s"/memos/$m", json()) ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      journalOf(m) shouldBe 1
    }

    "作成済みのメモに壊れた JSON を送ると 400 を返し、イベントを記録しない" in {
      val m = createMemo("a", coords(35.0, 139.0))

      Put(s"/memos/$m", HttpEntity(ContentTypes.`application/json`, """{"content": """)) ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      journalOf(m) shouldBe 1
    }
  }

  "DELETE /memos/{id}" should {
    "削除すると 200 と id だけを返し、反映後は取得も検索もできない" in {
      val p = coords(10.0, 110.0)
      val m = createReflected("m", northOf(p, 10))
      nearbyAround(p, "").map(_._1) should contain(m)

      Delete(s"/memos/$m") ~> route ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson shouldBe JsObject("id" -> JsString(m))
      }

      eventually {
        Get(s"/memos/$m") ~> route ~> check {
          status shouldBe StatusCodes.NotFound
        }
      }
      nearbyAround(p, "").map(_._1) should not contain m
    }

    "一度も作成されていないメモの削除は 404 を返し、id を返さずイベントも記録しない" in {
      val id = UUID.randomUUID().toString
      Delete(s"/memos/$id") ~> route ~> check {
        status shouldBe StatusCodes.NotFound
        assertNoIdInBody(responseAs[String], id)
      }
      journalOf(id) shouldBe 0
    }

    "削除済みのメモの削除は 404 を返し、イベントを記録しない" in {
      val m = createMemo("a", coords(35.0, 139.0))
      deleteMemo(m)

      Delete(s"/memos/$m") ~> route ~> check {
        status shouldBe StatusCodes.NotFound
        assertNoIdInBody(responseAs[String], m)
      }
      journalOf(m) shouldBe 2
    }

    "UUID の形式でない id の削除は 404 を返す" in {
      Delete("/memos/not-a-uuid") ~> route ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  // ---- Query 側 ----

  "GET /memos/{id}" should {
    "Read Model に反映されたメモの id・content・latitude・longitude・createdAt を 200 で返す" in {
      val m = createMemo("駅前のパン屋", coords(35.681, 139.767))

      eventually {
        Get(s"/memos/$m") ~> route ~> check {
          status shouldBe StatusCodes.OK
          val memo = responseAs[String].parseJson.asJsObject
          memo.fields.keySet shouldBe Set("id", "content", "latitude", "longitude", "createdAt")
          memo.fields("id") shouldBe JsString(m)
          memo.fields("content") shouldBe JsString("駅前のパン屋")
          numberField(memo, "latitude") shouldBe 35.681
          numberField(memo, "longitude") shouldBe 139.767
          memo.fields("createdAt") shouldBe JsString("2026-12-20T00:00:00Z")
        }
      }
    }

    "一度も作成されていない id には 404 を返す" in {
      Get(s"/memos/${UUID.randomUUID()}") ~> route ~> check {
        status shouldBe StatusCodes.NotFound
      }
      Get("/memos/not-a-uuid") ~> route ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "GET /memos/nearby" should {
    "半径内のメモを近い順に距離（m）付きで返し、半径外のメモを含めない" in {
      val p = coords(10.0, 60.0)
      val a = northOf(p, 300)
      val b = northOf(p, 100)
      val c = northOf(p, 2000)
      val idA = createReflected("A", a)
      val idB = createReflected("B", b)
      createReflected("C", c)

      val result = nearbyAround(p, "&radius=1000")

      result.map(_._1) shouldBe Seq(idB, idA)
      result.map(_._2) shouldBe Seq(Haversine.distanceMeters(p, b), Haversine.distanceMeters(p, a))
      result.map(_._2) match {
        case Seq(db, da) =>
          db shouldBe (100.0 +- 1e-6)
          da shouldBe (300.0 +- 1e-6)
        case other => fail(s"unexpected distances: $other")
      }
    }

    "結果の各要素はメモの全項目と距離を持つ" in {
      val p = coords(10.0, 120.0)
      val m = createReflected("full", northOf(p, 50))

      Get(s"/memos/nearby?lat=${p.latitude}&lng=${p.longitude}") ~> route ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[String].parseJson.asJsObject.fields("memos") match {
          case JsArray(values) => values
          case other           => fail(s"memos is not an array: $other")
        }
        items.map(_.asJsObject.fields.keySet) shouldBe Vector(
          Set("id", "content", "latitude", "longitude", "createdAt", "distance")
        )
        items.head.asJsObject.fields("id") shouldBe JsString(m)
      }
    }

    "半径とちょうど同じ距離（約 500 m）にあるメモを結果に含める" in {
      val p = coords(10.0, 100.0)
      val (d, boundary) = boundaryCase(p, 500.0)
      val idD = createReflected("D", d)

      nearbyAround(p, s"&radius=$boundary").map(_._1) shouldBe Seq(idD)
    }

    "radius を省略すると 1,000 m で検索する" in {
      val p = coords(10.0, 70.0)
      val idX = createReflected("X", northOf(p, 900))
      createReflected("Y", northOf(p, 1100))

      nearbyAround(p, "").map(_._1) shouldBe Seq(idX)
    }

    "50,000 m を超える radius は 50,000 m に切り詰めて検索する" in {
      val p = coords(10.0, 80.0)
      val idS = createReflected("S", northOf(p, 40000))
      createReflected("T", northOf(p, 60000))

      nearbyAround(p, "&radius=80000").map(_._1) shouldBe Seq(idS)
    }

    "radius=0 は 400" in {
      Get("/memos/nearby?lat=35.0&lng=139.0&radius=0") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "radius=-5 は 400" in {
      Get("/memos/nearby?lat=35.0&lng=139.0&radius=-5") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "radius=abc は 400" in {
      Get("/memos/nearby?lat=35.0&lng=139.0&radius=abc") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "lat=91.0 は 400" in {
      Get("/memos/nearby?lat=91.0&lng=139.0&radius=1000") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "lng=181.0 は 400" in {
      Get("/memos/nearby?lat=35.0&lng=181.0&radius=1000") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "lat または lng を省略すると 400" in {
      Get("/memos/nearby?lng=139.0&radius=1000") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
      Get("/memos/nearby?lat=35.0&radius=1000") ~> route ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }
}
