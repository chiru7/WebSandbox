package com.sandbox.chiru
package memo.http

import com.sandbox.chiru.memo.command.MemoCommandRouter
import com.sandbox.chiru.memo.db.MemoDatabase
import com.sandbox.chiru.memo.http.MemoHttpTestSupport.*
import com.sandbox.chiru.memo.query.{MemoProjection, MemoReadModel}
import com.sandbox.chiru.memo.support.PostgresTestContainer
import com.typesafe.config.Config
import org.apache.pekko.actor.typed.ActorSystem as TypedActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter.*
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.testkit.{RouteTestTimeout, ScalatestRouteTest}
import org.apache.pekko.util.Timeout
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import spray.json.*

import scala.concurrent.duration.*

/**
 * 反映前の GET と反映後の GET を、同じ ActorSystem・PostgreSQL の Journal と Read Model・Route の上で続けて観測する。
 * 「まだ反映されていない」状態を確実に作るため、Projection は最初の GET の後に起動する。
 */
class MemoReadLagSpec extends AnyWordSpec with Matchers with ScalatestRouteTest with Eventually {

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
  private val route: Route = Route.seal(new MemoRoutes(router, readModel, Timeout(3.seconds)).route)

  "GET /memos/{id}" should {
    "作成直後で Read Model に反映されていないメモには 404 を返し、反映後に同じ要求を送ると 200 を返す" in {
      val id = Post("/memos", createBody("a", 35.0, 139.0)) ~> route ~> check {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields("id") match {
          case JsString(v) => v
          case other       => fail(s"id is not a string: $other")
        }
      }

      Get(s"/memos/$id") ~> route ~> check {
        status shouldBe StatusCodes.NotFound
      }

      system.spawn(MemoProjection(readModel, dataSource), "memo-projection")

      eventually {
        Get(s"/memos/$id") ~> route ~> check {
          status shouldBe StatusCodes.OK
          responseAs[String].parseJson.asJsObject.fields("content") shouldBe JsString("a")
        }
      }
    }
  }
}
