package com.sandbox.chiru
package memo.query

import com.sandbox.chiru.memo.command.MemoAggregate
import com.sandbox.chiru.memo.db.MemoDatabase
import com.sandbox.chiru.memo.domain.Content
import com.sandbox.chiru.memo.support.GeoFixtures.coords
import com.sandbox.chiru.memo.support.PostgresTestContainer
import org.apache.pekko.actor.testkit.typed.scaladsl.ActorTestKit
import org.apache.pekko.actor.typed.{ActorRef, ActorSystem}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.{Eventually, ScalaFutures}
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import java.time.{Clock, Instant, ZoneOffset}

/** PostgreSQL の Journal に記録したイベントを、Projection が PostgreSQL の Read Model に反映する。 */
class MemoProjectionSpec extends AnyWordSpec with Matchers with ScalaFutures with Eventually with BeforeAndAfterAll {

  import MemoAggregate.Command.{Create, Delete, Update}
  import MemoAggregate.Reply.{Created, Done}

  override implicit def patienceConfig: PatienceConfig =
    PatienceConfig(timeout = Span(10, Seconds), interval = Span(50, Millis))

  private val container = PostgresTestContainer.start()
  private val database = container.freshDatabase()
  private val testKit = ActorTestKit("memo-projection", database.appConfig)
  private given ActorSystem[?] = testKit.system

  override protected def afterAll(): Unit =
    try testKit.shutdownTestKit()
    finally container.close()

  private val createdAt = Instant.parse("2026-12-20T00:00:00Z")
  private val clock = Clock.fixed(createdAt, ZoneOffset.UTC)

  private def content(raw: String): Content =
    Content.from(raw).getOrElse(throw new IllegalArgumentException(s"invalid test content: $raw"))

  private def spawnMemo(id: String): ActorRef[MemoAggregate.Command] = testKit.spawn(MemoAggregate(id, clock), id)

  "MemoProjection" should {
    "起動前に記録されたイベントと、起動後に続けて記録されたイベントをすべて Read Model に反映する" in {
      val dataSource = database.dataSource
      MemoDatabase.createSchema(dataSource)
      val readModel = new MemoReadModel(dataSource)
      val probe = testKit.createTestProbe[MemoAggregate.Reply]()

      val before = spawnMemo("before-start")
      before ! Create(content("before"), coords(35.0, 139.0), probe.ref)
      probe.expectMessage(Created("before-start"))

      testKit.spawn(MemoProjection(readModel, dataSource), "memo-projection")

      val kept = spawnMemo("kept")
      kept ! Create(content("a"), coords(35.1, 139.1), probe.ref)
      probe.expectMessage(Created("kept"))
      kept ! Update(content("b"), probe.ref)
      probe.expectMessage(Done("kept"))

      val removed = spawnMemo("removed")
      removed ! Create(content("x"), coords(35.2, 139.2), probe.ref)
      probe.expectMessage(Created("removed"))
      removed ! Delete(probe.ref)
      probe.expectMessage(Done("removed"))

      // removed の MemoDeleted より後に記録するイベント。これが反映されていれば、それ以前のイベントも処理済みとみなせる
      val last = spawnMemo("last")
      last ! Create(content("last"), coords(35.3, 139.3), probe.ref)
      probe.expectMessage(Created("last"))

      eventually {
        readModel.get("last").futureValue shouldBe Some(MemoView("last", "last", 35.3, 139.3, createdAt))
      }
      readModel.get("before-start").futureValue shouldBe Some(MemoView("before-start", "before", 35.0, 139.0, createdAt))
      readModel.get("kept").futureValue shouldBe Some(MemoView("kept", "b", 35.1, 139.1, createdAt))
      readModel.get("removed").futureValue shouldBe None
    }
  }
}
