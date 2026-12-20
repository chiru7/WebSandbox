package com.sandbox.chiru
package memo.query

import com.sandbox.chiru.memo.command.MemoAggregate
import com.sandbox.chiru.memo.domain.Content
import com.sandbox.chiru.memo.support.GeoFixtures.coords
import org.apache.pekko.actor.testkit.typed.scaladsl.ScalaTestWithActorTestKit
import org.apache.pekko.actor.typed.ActorRef
import org.apache.pekko.persistence.testkit.scaladsl.EventSourcedBehaviorTestKit
import org.scalatest.wordspec.AnyWordSpecLike

import java.time.{Clock, Instant, ZoneOffset}

class MemoProjectionSpec extends ScalaTestWithActorTestKit(EventSourcedBehaviorTestKit.config) with AnyWordSpecLike {

  import MemoAggregate.Command.{Create, Delete, Update}
  import MemoAggregate.Reply.{Created, Done}

  private val createdAt = Instant.parse("2026-12-20T00:00:00Z")
  private val clock = Clock.fixed(createdAt, ZoneOffset.UTC)

  private def content(raw: String): Content =
    Content.from(raw).getOrElse(throw new IllegalArgumentException(s"invalid test content: $raw"))

  private def spawnMemo(id: String): ActorRef[MemoAggregate.Command] = spawn(MemoAggregate(id, clock), id)

  "MemoProjection" should {
    "起動前に記録されたイベントと、起動後に続けて記録されたイベントをすべて Read Model に反映する" in {
      val readModel = new MemoReadModel()
      val probe = createTestProbe[MemoAggregate.Reply]()

      val before = spawnMemo("before-start")
      before ! Create(content("before"), coords(35.0, 139.0), probe.ref)
      probe.expectMessage(Created("before-start"))

      spawn(MemoProjection(readModel)(using system), "memo-projection")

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
        readModel.get("last") shouldBe Some(MemoView("last", "last", 35.3, 139.3, createdAt))
      }
      readModel.get("before-start") shouldBe Some(MemoView("before-start", "before", 35.0, 139.0, createdAt))
      readModel.get("kept") shouldBe Some(MemoView("kept", "b", 35.1, 139.1, createdAt))
      readModel.get("removed") shouldBe None
    }
  }
}
