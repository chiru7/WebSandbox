package com.sandbox.chiru
package memo.command

import com.sandbox.chiru.memo.domain.{Content, Coordinates}
import org.apache.pekko.actor.typed.{ActorRef, Behavior}
import org.apache.pekko.persistence.typed.PersistenceId
import org.apache.pekko.persistence.typed.scaladsl.{Effect, EventSourcedBehavior, ReplyEffect}

import java.time.{Clock, Instant}

/** メモ1件の状態をイベントソーシングで持つアクター。状態は 作成前 → 作成済み → 削除済み（最終状態）と遷移する。 */
object MemoAggregate {

  enum Command {
    case Create(content: Content, coordinates: Coordinates, replyTo: ActorRef[Reply])
    case Update(content: Content, replyTo: ActorRef[Reply])
    case Delete(replyTo: ActorRef[Reply])
  }

  enum Reply {
    case Created(id: String)
    case Done(id: String)
    case AlreadyExists
    case NotFound
  }

  enum State {
    case Empty
    case Active
    case Deleted
  }

  def apply(id: String, clock: Clock): Behavior[Command] =
    EventSourcedBehavior
      .withEnforcedReplies[Command, MemoEvent, State](
        persistenceId = PersistenceId("Memo", id),
        emptyState = State.Empty,
        commandHandler = (state, command) => handleCommand(id, clock, state, command),
        eventHandler = applyEvent
      )
      .withTagger(_ => Set(MemoEvent.Tag))

  private def handleCommand(id: String, clock: Clock, state: State, command: Command): ReplyEffect[MemoEvent, State] =
    (state, command) match {
      case (State.Empty, Command.Create(content, coordinates, replyTo)) =>
        val event = MemoCreated(id, content.value, coordinates.latitude, coordinates.longitude, Instant.now(clock))
        Effect.persist(event).thenReply(replyTo)(_ => Reply.Created(id))
      case (_, Command.Create(_, _, replyTo)) =>
        Effect.reply(replyTo)(Reply.AlreadyExists)
      case (State.Active, Command.Update(content, replyTo)) =>
        Effect.persist(MemoUpdated(id, content.value)).thenReply(replyTo)(_ => Reply.Done(id))
      case (_, Command.Update(_, replyTo)) =>
        Effect.reply(replyTo)(Reply.NotFound)
      case (State.Active, Command.Delete(replyTo)) =>
        Effect.persist(MemoDeleted(id)).thenReply(replyTo)(_ => Reply.Done(id))
      case (_, Command.Delete(replyTo)) =>
        Effect.reply(replyTo)(Reply.NotFound)
    }

  // コマンド処理が許した遷移しか記録されないので、それ以外の組み合わせは Journal の破損として即座に失敗させる
  private def applyEvent(state: State, event: MemoEvent): State =
    (state, event) match {
      case (State.Empty, _: MemoCreated)  => State.Active
      case (State.Active, _: MemoUpdated) => State.Active
      case (State.Active, _: MemoDeleted) => State.Deleted
      case _                              => throw new IllegalStateException(s"event $event is not applicable to state $state")
    }
}
