package com.sandbox.chiru
package memo.query

import com.sandbox.chiru.memo.command.{MemoCreated, MemoDeleted, MemoEvent, MemoUpdated}
import com.sandbox.chiru.memo.db.MemoDatabase
import com.sandbox.chiru.memo.domain.{Coordinates, Haversine, SearchRadius}
import org.apache.pekko.actor.typed.{ActorSystem, DispatcherSelector}

import java.sql.{Connection, ResultSet}
import java.time.Instant
import javax.sql.DataSource
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Using

final case class MemoView(id: String, content: String, latitude: Double, longitude: Double, createdAt: Instant)

/**
 * PostgreSQL の memo_read_model テーブルに置く Read Model。
 * 書き込みは Projection が渡す接続（オフセットの保存と同じトランザクション）で行い、読み出しは接続プールから専用の dispatcher で行う。
 * 削除したメモは行ごと取り除く（作成前と同じく取得も検索もできない）。
 */
final class MemoReadModel(dataSource: DataSource)(using system: ActorSystem[?]) {

  private given ExecutionContext = system.dispatchers.lookup(DispatcherSelector.fromConfig(MemoDatabase.BlockingDispatcher))

  // 集約が許した順序でしかイベントは記録されないので、対象のないイベントや同じメモの2回目の作成は Journal の破損として即座に失敗させる
  def apply(connection: Connection, event: MemoEvent): Unit =
    event match {
      case MemoCreated(id, content, latitude, longitude, createdAt) =>
        val location = Coordinates
          .from(latitude, longitude)
          .fold(reason => throw new IllegalStateException(s"MemoCreated for $id has invalid location: $reason"), identity)
        Using.resource(
          connection.prepareStatement(
            "INSERT INTO memo_read_model (id, content, latitude, longitude, created_at) VALUES (?, ?, ?, ?, ?)"
          )
        ) { statement =>
          statement.setString(1, id)
          statement.setString(2, content)
          statement.setDouble(3, location.latitude)
          statement.setDouble(4, location.longitude)
          statement.setString(5, createdAt.toString)
          statement.executeUpdate()
        }
        ()
      case MemoUpdated(id, content) =>
        val updated = Using.resource(connection.prepareStatement("UPDATE memo_read_model SET content = ? WHERE id = ?")) {
          statement =>
            statement.setString(1, content)
            statement.setString(2, id)
            statement.executeUpdate()
        }
        requireExisting(updated, id, event)
      case MemoDeleted(id) =>
        val deleted = Using.resource(connection.prepareStatement("DELETE FROM memo_read_model WHERE id = ?")) {
          statement =>
            statement.setString(1, id)
            statement.executeUpdate()
        }
        requireExisting(deleted, id, event)
    }

  def get(id: String): Future[Option[MemoView]] =
    Future {
      Using.resource(dataSource.getConnection) { connection =>
        Using.resource(connection.prepareStatement(s"$SelectViews WHERE id = ?")) { statement =>
          statement.setString(1, id)
          Using.resource(statement.executeQuery())(rs => if (rs.next()) Some(view(rs)) else None)
        }
      }
    }

  /** 中心から radius 以内（ちょうど radius を含む）のメモを、距離（m）の昇順で返す。 */
  def nearby(center: Coordinates, radius: SearchRadius): Future[Seq[(MemoView, Double)]] =
    Future {
      // 緯度・経度の外接範囲の行だけを DB から取得し、半径以内かどうかは Haversine で判定する
      val box = Haversine.boundingBox(center, radius.meters)
      val longitudeCondition = box.longitudeRanges.map(_ => "longitude BETWEEN ? AND ?").mkString("(", " OR ", ")")
      Using.resource(dataSource.getConnection) { connection =>
        Using.resource(
          connection.prepareStatement(s"$SelectViews WHERE latitude BETWEEN ? AND ? AND $longitudeCondition")
        ) { statement =>
          val bounds = Seq(box.minLatitude, box.maxLatitude) ++ box.longitudeRanges.flatMap(r => Seq(r.min, r.max))
          bounds.zipWithIndex.foreach { case (value, index) => statement.setDouble(index + 1, value) }
          Using.resource(statement.executeQuery()) { rs =>
            Iterator
              .continually(rs)
              .takeWhile(_.next())
              .map { row =>
                val v = view(row)
                (v, Haversine.distanceMeters(center, locationOf(v)))
              }
              .filter { case (_, distance) => distance <= radius.meters }
              .toVector
          }
        }
      }
    }.map(_.sortBy { case (_, distance) => distance })

  private val SelectViews = "SELECT id, content, latitude, longitude, created_at FROM memo_read_model"

  private def view(rs: ResultSet): MemoView =
    MemoView(
      rs.getString("id"),
      rs.getString("content"),
      rs.getDouble("latitude"),
      rs.getDouble("longitude"),
      Instant.parse(rs.getString("created_at"))
    )

  private def locationOf(view: MemoView): Coordinates =
    Coordinates
      .from(view.latitude, view.longitude)
      .fold(reason => throw new IllegalStateException(s"memo ${view.id} has invalid location: $reason"), identity)

  private def requireExisting(affectedRows: Int, id: String, event: MemoEvent): Unit =
    if (affectedRows == 0) throw new IllegalStateException(s"event $event refers to unknown memo $id")
}
