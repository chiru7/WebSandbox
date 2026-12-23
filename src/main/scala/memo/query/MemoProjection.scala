package com.sandbox.chiru
package memo.query

import com.sandbox.chiru.memo.command.MemoEvent
import com.sandbox.chiru.memo.db.MemoJdbcSession
import org.apache.pekko.actor.typed.{ActorSystem, Behavior}
import org.apache.pekko.persistence.jdbc.query.scaladsl.JdbcReadJournal
import org.apache.pekko.persistence.query.Offset
import org.apache.pekko.projection.eventsourced.EventEnvelope
import org.apache.pekko.projection.eventsourced.scaladsl.EventSourcedProvider
import org.apache.pekko.projection.jdbc.scaladsl.{JdbcHandler, JdbcProjection}
import org.apache.pekko.projection.scaladsl.SourceProvider
import org.apache.pekko.projection.{ProjectionBehavior, ProjectionId}

import javax.sql.DataSource

/**
 * PostgreSQL の Journal のイベントを、保存済みのオフセットの続きから読み続け、MemoReadModel に反映する Projection。
 * Read Model の更新とオフセットの保存を同じトランザクションでコミットするので（exactlyOnce）、
 * 停止や再起動を挟んでも、各イベントはちょうど1回だけ反映される。
 */
object MemoProjection {

  def apply(readModel: MemoReadModel, dataSource: DataSource)(using
      system: ActorSystem[?]
  ): Behavior[ProjectionBehavior.Command] = {
    // live の eventsByTag を使い、起動後に記録されたイベントも読み続ける
    val sourceProvider: SourceProvider[Offset, EventEnvelope[MemoEvent]] =
      EventSourcedProvider.eventsByTag[MemoEvent](system, JdbcReadJournal.Identifier, MemoEvent.Tag)
    ProjectionBehavior(
      JdbcProjection.exactlyOnce(
        ProjectionId("memos", "all"),
        sourceProvider,
        () => new MemoJdbcSession(dataSource),
        () => new ReadModelHandler(readModel)
      )
    )
  }

  private final class ReadModelHandler(readModel: MemoReadModel)
      extends JdbcHandler[EventEnvelope[MemoEvent], MemoJdbcSession] {
    override def process(session: MemoJdbcSession, envelope: EventEnvelope[MemoEvent]): Unit =
      session.withConnection(connection => readModel.apply(connection, envelope.event))
  }
}
