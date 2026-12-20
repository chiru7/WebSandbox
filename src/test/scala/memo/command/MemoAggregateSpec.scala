package com.sandbox.chiru
package memo.command

import com.sandbox.chiru.memo.domain.{Content, Coordinates}
import com.sandbox.chiru.memo.support.GeoFixtures.coords
import org.apache.pekko.actor.testkit.typed.scaladsl.ScalaTestWithActorTestKit
import org.apache.pekko.persistence.testkit.scaladsl.{EventSourcedBehaviorTestKit, PersistenceTestKit}
import org.scalatest.wordspec.AnyWordSpecLike

import java.time.{Clock, Instant, ZoneOffset}

class MemoAggregateSpec extends ScalaTestWithActorTestKit(EventSourcedBehaviorTestKit.config) with AnyWordSpecLike {

  import MemoAggregate.Command.{Create, Delete, Update}
  import MemoAggregate.Reply.{AlreadyExists, Created, Done, NotFound}

  private val createdAt = Instant.parse("2026-12-20T00:00:00Z")
  private val clock = Clock.fixed(createdAt, ZoneOffset.UTC)

  private def content(raw: String): Content =
    Content.from(raw).getOrElse(throw new IllegalArgumentException(s"invalid test content: $raw"))

  private val location: Coordinates = coords(35.0, 139.0)

  private def newKit(id: String): EventSourcedBehaviorTestKit[MemoAggregate.Command, MemoEvent, MemoAggregate.State] =
    EventSourcedBehaviorTestKit[MemoAggregate.Command, MemoEvent, MemoAggregate.State](
      system,
      MemoAggregate(id, clock),
      EventSourcedBehaviorTestKit.SerializationSettings.disabled
    )

  private def journalOf(id: String): Seq[Any] = PersistenceTestKit(system).persistedInStorage(s"Memo|$id")

  "作成前のメモ" should {
    "作成を受け付けて id を返し、本文・位置・作成日時を持つ MemoCreated を記録する" in {
      val kit = newKit("create-ok")
      val result = kit.runCommand[MemoAggregate.Reply](Create(content("a"), location, _))
      result.reply shouldBe Created("create-ok")
      result.events shouldBe Seq(MemoCreated("create-ok", "a", 35.0, 139.0, createdAt))
    }

    "メモごとに PersistenceId(\"Memo\", id) の Journal にイベントを記録する" in {
      val kitA = newKit("pid-a")
      val kitB = newKit("pid-b")
      kitA.runCommand[MemoAggregate.Reply](Create(content("a"), location, _))
      kitB.runCommand[MemoAggregate.Reply](Create(content("b"), location, _))
      journalOf("pid-a") shouldBe Seq(MemoCreated("pid-a", "a", 35.0, 139.0, createdAt))
      journalOf("pid-b") shouldBe Seq(MemoCreated("pid-b", "b", 35.0, 139.0, createdAt))
    }

    "更新を NotFound で拒否し、イベントを記録しない" in {
      val kit = newKit("update-absent")
      val result = kit.runCommand[MemoAggregate.Reply](Update(content("b"), _))
      result.reply shouldBe NotFound
      result.events shouldBe empty
      journalOf("update-absent") shouldBe empty
    }

    "削除を NotFound で拒否し、イベントを記録しない" in {
      val kit = newKit("delete-absent")
      val result = kit.runCommand[MemoAggregate.Reply](Delete(_))
      result.reply shouldBe NotFound
      result.events shouldBe empty
      journalOf("delete-absent") shouldBe empty
    }
  }

  "作成済みのメモ" should {
    "更新を受け付けて id を返し、本文だけを持つ MemoUpdated を記録する" in {
      val kit = newKit("update-ok")
      kit.runCommand[MemoAggregate.Reply](Create(content("a"), location, _))
      val result = kit.runCommand[MemoAggregate.Reply](Update(content("b"), _))
      result.reply shouldBe Done("update-ok")
      result.events shouldBe Seq(MemoUpdated("update-ok", "b"))
    }

    "削除を受け付けて id を返し、MemoDeleted を記録する" in {
      val kit = newKit("delete-ok")
      kit.runCommand[MemoAggregate.Reply](Create(content("a"), location, _))
      val result = kit.runCommand[MemoAggregate.Reply](Delete(_))
      result.reply shouldBe Done("delete-ok")
      result.events shouldBe Seq(MemoDeleted("delete-ok"))
    }

    "同じ id への作成を拒否し、記録済みの MemoCreated 1件と本文 \"a\" を保つ" in {
      val kit = newKit("X")
      kit.initialize(MemoCreated("X", "a", 35.0, 139.0, createdAt))
      val result = kit.runCommand[MemoAggregate.Reply](Create(content("b"), location, _))
      result.reply shouldBe AlreadyExists
      result.events shouldBe empty
      journalOf("X") shouldBe Seq(MemoCreated("X", "a", 35.0, 139.0, createdAt))
    }
  }

  "削除済みのメモ" should {
    def deletedKit(id: String) = {
      val kit = newKit(id)
      kit.runCommand[MemoAggregate.Reply](Create(content("a"), location, _))
      kit.runCommand[MemoAggregate.Reply](Delete(_))
      kit
    }

    "更新を NotFound で拒否し、イベントを記録しない" in {
      val kit = deletedKit("deleted-update")
      val result = kit.runCommand[MemoAggregate.Reply](Update(content("b"), _))
      result.reply shouldBe NotFound
      result.events shouldBe empty
      journalOf("deleted-update") should have size 2
    }

    "再度の削除を NotFound で拒否し、イベントを記録しない" in {
      val kit = deletedKit("deleted-delete")
      val result = kit.runCommand[MemoAggregate.Reply](Delete(_))
      result.reply shouldBe NotFound
      result.events shouldBe empty
      journalOf("deleted-delete") should have size 2
    }

    "作成を拒否し、削除済みの状態から戻らない" in {
      val kit = deletedKit("deleted-create")
      val result = kit.runCommand[MemoAggregate.Reply](Create(content("c"), location, _))
      result.reply shouldBe AlreadyExists
      result.events shouldBe empty
      kit.runCommand[MemoAggregate.Reply](Update(content("d"), _)).reply shouldBe NotFound
    }
  }
}
