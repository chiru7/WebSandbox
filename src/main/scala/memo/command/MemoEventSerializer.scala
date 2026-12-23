package com.sandbox.chiru
package memo.command

import org.apache.pekko.serialization.SerializerWithStringManifest
import spray.json.*

import java.io.NotSerializableException
import java.nio.charset.StandardCharsets
import java.time.Instant

/**
 * Event Journal に保存するイベントを JSON に変換する。manifest でイベントの種類を区別する。
 * Double は spray-json が最短で同じ値に戻る10進表記で書き、作成日時は Instant.toString で書くので、どちらも値を欠かさずに戻せる。
 */
final class MemoEventSerializer extends SerializerWithStringManifest {

  import MemoEventSerializer.{given, *}

  // Pekko が予約している 0〜40 と重ならない値
  override val identifier: Int = 7340

  override def manifest(o: AnyRef): String =
    o match {
      case _: MemoCreated => CreatedManifest
      case _: MemoUpdated => UpdatedManifest
      case _: MemoDeleted => DeletedManifest
      case other          => throw new IllegalArgumentException(s"cannot serialize ${other.getClass.getName}")
    }

  override def toBinary(o: AnyRef): Array[Byte] = {
    val json = o match {
      case event: MemoCreated => event.toJson
      case event: MemoUpdated => event.toJson
      case event: MemoDeleted => event.toJson
      case other              => throw new IllegalArgumentException(s"cannot serialize ${other.getClass.getName}")
    }
    json.compactPrint.getBytes(StandardCharsets.UTF_8)
  }

  override def fromBinary(bytes: Array[Byte], manifest: String): AnyRef = {
    val json = new String(bytes, StandardCharsets.UTF_8).parseJson
    manifest match {
      case CreatedManifest => json.convertTo[MemoCreated]
      case UpdatedManifest => json.convertTo[MemoUpdated]
      case DeletedManifest => json.convertTo[MemoDeleted]
      case other           => throw new NotSerializableException(s"unknown manifest for MemoEvent: $other")
    }
  }
}

private object MemoEventSerializer extends DefaultJsonProtocol {

  val CreatedManifest = "MemoCreated"
  val UpdatedManifest = "MemoUpdated"
  val DeletedManifest = "MemoDeleted"

  given JsonFormat[Instant] with {
    override def write(instant: Instant): JsValue = JsString(instant.toString)
    override def read(json: JsValue): Instant =
      json match {
        case JsString(text) => Instant.parse(text)
        case other          => deserializationError(s"expected an ISO-8601 instant but got $other")
      }
  }

  given RootJsonFormat[MemoCreated] = jsonFormat5(MemoCreated.apply)
  given RootJsonFormat[MemoUpdated] = jsonFormat2(MemoUpdated.apply)
  given RootJsonFormat[MemoDeleted] = jsonFormat1(MemoDeleted.apply)
}
