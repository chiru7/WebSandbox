package com.sandbox.chiru
package memo.query

import com.sandbox.chiru.memo.command.MemoEvent
import org.apache.pekko.Done
import org.apache.pekko.actor.typed.{ActorSystem, Behavior}
import org.apache.pekko.persistence.query.Offset
import org.apache.pekko.persistence.testkit.query.scaladsl.PersistenceTestKitReadJournal
import org.apache.pekko.projection.eventsourced.EventEnvelope
import org.apache.pekko.projection.eventsourced.scaladsl.EventSourcedProvider
import org.apache.pekko.projection.scaladsl.{Handler, SourceProvider}
import org.apache.pekko.projection.testkit.scaladsl.TestProjection
import org.apache.pekko.projection.{ProjectionBehavior, ProjectionId}

import scala.concurrent.Future

/**
 * Journal のイベントを先頭から順に読み続け、MemoReadModel に反映する Projection。
 * Journal も Read Model もメモリ上だけにあるので、オフセットもメモリ上に保存する TestProjection を使う。
 */
object MemoProjection {

  def apply(readModel: MemoReadModel)(using system: ActorSystem[?]): Behavior[ProjectionBehavior.Command] = {
    // live の eventsByTag を使い、起動後に記録されたイベントも読み続ける
    val sourceProvider: SourceProvider[Offset, EventEnvelope[MemoEvent]] =
      EventSourcedProvider.eventsByTag[MemoEvent](system, PersistenceTestKitReadJournal.Identifier, MemoEvent.Tag)
    ProjectionBehavior(TestProjection(ProjectionId("memos", "all"), sourceProvider, () => new ReadModelHandler(readModel)))
  }

  private final class ReadModelHandler(readModel: MemoReadModel) extends Handler[EventEnvelope[MemoEvent]] {
    override def process(envelope: EventEnvelope[MemoEvent]): Future[Done] = {
      readModel.apply(envelope.event)
      Future.successful(Done)
    }
  }
}
