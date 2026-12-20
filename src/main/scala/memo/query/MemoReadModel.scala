package com.sandbox.chiru
package memo.query

import com.sandbox.chiru.memo.command.{MemoCreated, MemoDeleted, MemoEvent, MemoUpdated}
import com.sandbox.chiru.memo.domain.{Coordinates, Haversine, SearchRadius}

import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

final case class MemoView(id: String, content: String, latitude: Double, longitude: Double, createdAt: Instant)

/**
 * メモリ上の Read Model。Projection が書き込み、HTTP の GET が並行して読むため、
 * 不変の Map を AtomicReference で丸ごと差し替える。削除したメモは取り除く（作成前と同じく取得も検索もできない）。
 */
final class MemoReadModel {

  private final case class Entry(content: String, location: Coordinates, createdAt: Instant) {
    def toView(id: String): MemoView = MemoView(id, content, location.latitude, location.longitude, createdAt)
  }

  private val entries = new AtomicReference(Map.empty[String, Entry])

  def apply(event: MemoEvent): Unit = {
    entries.updateAndGet(current => applied(current, event))
    ()
  }

  def get(id: String): Option[MemoView] = entries.get().get(id).map(_.toView(id))

  /** 中心から radius 以内（ちょうど radius を含む）のメモを、距離（m）の昇順で返す。 */
  def nearby(center: Coordinates, radius: SearchRadius): Seq[(MemoView, Double)] =
    entries
      .get()
      .toSeq
      .map { case (id, entry) => (entry.toView(id), Haversine.distanceMeters(center, entry.location)) }
      .filter { case (_, distance) => distance <= radius.meters }
      .sortBy { case (_, distance) => distance }

  // 集約が許した順序でしかイベントは記録されないので、対象のないイベントは Journal の破損として即座に失敗させる
  private def applied(current: Map[String, Entry], event: MemoEvent): Map[String, Entry] =
    event match {
      case MemoCreated(id, content, latitude, longitude, createdAt) =>
        val location = Coordinates
          .from(latitude, longitude)
          .fold(reason => throw new IllegalStateException(s"MemoCreated for $id has invalid location: $reason"), identity)
        current.updated(id, Entry(content, location, createdAt))
      case MemoUpdated(id, content) =>
        current.updated(id, existing(current, id, event).copy(content = content))
      case MemoDeleted(id) =>
        existing(current, id, event)
        current.removed(id)
    }

  private def existing(current: Map[String, Entry], id: String, event: MemoEvent): Entry =
    current.getOrElse(id, throw new IllegalStateException(s"event $event refers to unknown memo $id"))
}
