package com.sandbox.chiru
package memo.command

import com.sandbox.chiru.memo.domain.{Content, Coordinates}
import org.apache.pekko.actor.typed.scaladsl.{ActorContext, Behaviors}
import org.apache.pekko.actor.typed.{ActorRef, Behavior}

import java.time.Clock
import java.util.UUID
import scala.util.Try

/** id を採番し、メモ1件ごとの MemoAggregate（子アクター）へコマンドを振り分ける。 */
object MemoCommandRouter {

  sealed trait Command
  final case class CreateMemo(content: Content, coordinates: Coordinates, replyTo: ActorRef[MemoAggregate.Reply])
      extends Command
  final case class UpdateMemo(id: String, content: Content, replyTo: ActorRef[MemoAggregate.Reply]) extends Command
  final case class DeleteMemo(id: String, replyTo: ActorRef[MemoAggregate.Reply]) extends Command

  def apply(clock: Clock): Behavior[Command] =
    Behaviors.receive { (context, command) =>
      command match {
        case CreateMemo(content, coordinates, replyTo) =>
          val id = newId(context)
          context.spawn(MemoAggregate(id, clock), id) ! MemoAggregate.Command.Create(content, coordinates, replyTo)
        case UpdateMemo(id, content, replyTo) =>
          withAggregate(context, clock, id, replyTo)(_ ! MemoAggregate.Command.Update(content, replyTo))
        case DeleteMemo(id, replyTo) =>
          withAggregate(context, clock, id, replyTo)(_ ! MemoAggregate.Command.Delete(replyTo))
      }
      Behaviors.same
    }

  // 子アクターの名前は id そのもの。既存のメモはすべてこのルーターの子として存在するので、子と重ならない id を選ぶ
  private def newId(context: ActorContext[Command]): String =
    Iterator.continually(UUID.randomUUID().toString).find(id => context.child(id).isEmpty).get

  // 採番した形式（UUID の正規表記）でない id は、作成されたことがないので子アクターを作らずに NotFound を返す
  private def withAggregate(
      context: ActorContext[Command],
      clock: Clock,
      id: String,
      replyTo: ActorRef[MemoAggregate.Reply]
  )(send: ActorRef[MemoAggregate.Command] => Unit): Unit =
    if (!isIssuedId(id)) replyTo ! MemoAggregate.Reply.NotFound
    else {
      val aggregate = context.child(id) match {
        case Some(child) => child.unsafeUpcast[MemoAggregate.Command]
        case None        => context.spawn(MemoAggregate(id, clock), id)
      }
      send(aggregate)
    }

  private def isIssuedId(id: String): Boolean =
    Try(UUID.fromString(id)).toOption.exists(_.toString == id)
}
