package com.sandbox.chiru
package memo.command

import com.typesafe.config.ConfigFactory
import org.apache.pekko.actor.testkit.typed.scaladsl.ActorTestKit
import org.apache.pekko.actor.typed.scaladsl.adapter.*
import org.apache.pekko.serialization.{SerializationExtension, Serializers}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant

/** application.conf の設定のまま、Journal に保存する形へイベントを変換し、元のイベントへ戻せることを確かめる。 */
class MemoEventSerializationSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val testKit = ActorTestKit("memo-serialization", ConfigFactory.load())
  private val serialization = SerializationExtension(testKit.system.toClassic)

  override protected def afterAll(): Unit = testKit.shutdownTestKit()

  private val created =
    MemoCreated("m1", "駅前のパン屋", 35.68123456789012, -139.76712345678901, Instant.parse("2026-12-20T00:00:00.123456789Z"))
  private val updated = MemoUpdated("m1", "本文 \"引用\" と改行\nを含む")
  private val deleted = MemoDeleted("m1")

  private def manifestOf(event: MemoEvent): String =
    Serializers.manifestFor(serialization.findSerializerFor(event), event)

  private def roundTrip(event: MemoEvent): AnyRef = {
    val serializer = serialization.findSerializerFor(event)
    val bytes = serialization.serialize(event).get
    serialization.deserialize(bytes, serializer.identifier, manifestOf(event)).get
  }

  "Journal に保存するイベントのシリアライズ" should {
    "MemoCreated を、緯度・経度・作成日時の値を欠かさずに元へ戻す" in {
      roundTrip(created) shouldBe created
    }

    "MemoUpdated を元へ戻す" in {
      roundTrip(updated) shouldBe updated
    }

    "MemoDeleted を元へ戻す" in {
      roundTrip(deleted) shouldBe deleted
    }

    "イベントの種類ごとに異なる manifest を付ける" in {
      Set(manifestOf(created), manifestOf(updated), manifestOf(deleted)) should have size 3
    }
  }
}
