package com.sandbox.chiru
package memo.command

import java.time.Instant

sealed trait MemoEvent

object MemoEvent {

  /** Projection がメモのイベントだけを読み込むためのタグ。 */
  val Tag: String = "memo"
}

final case class MemoCreated(id: String, content: String, latitude: Double, longitude: Double, createdAt: Instant)
    extends MemoEvent

/** 位置は作成後に変更できないため、本文だけを持つ。 */
final case class MemoUpdated(id: String, content: String) extends MemoEvent

final case class MemoDeleted(id: String) extends MemoEvent
