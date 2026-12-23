package com.sandbox.chiru
package memo.http

import com.sandbox.chiru.memo.command.{MemoAggregate, MemoCommandRouter}
import com.sandbox.chiru.memo.domain.{Content, Coordinates, SearchRadius}
import com.sandbox.chiru.memo.query.MemoReadModel
import org.apache.pekko.actor.typed.scaladsl.AskPattern.*
import org.apache.pekko.actor.typed.{ActorRef, ActorSystem}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives.*
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.util.Timeout

/** メモの Web API。Command（POST / PUT / DELETE）は MemoCommandRouter へ、Query（GET）は Read Model へ振り分ける。 */
final class MemoRoutes(router: ActorRef[MemoCommandRouter.Command], readModel: MemoReadModel, askTimeout: Timeout)(using
    system: ActorSystem[?]
) {
  import MemoJsonProtocol.given
  import MemoJsonProtocol.*

  private given Timeout = askTimeout

  val route: Route =
    pathPrefix("memos") {
      concat(
        pathEnd {
          post {
            entity(as[CreateMemoRequest]) { request =>
              validated(createInput(request)) { case (content, coordinates) =>
                command(MemoCommandRouter.CreateMemo(content, coordinates, _))
              }
            }
          }
        },
        // "nearby" が id として解釈されないよう、path(Segment) より前に置く
        path("nearby") {
          get {
            parameters("lat".optional, "lng".optional, "radius".optional) { (lat, lng, radius) =>
              validated(nearbyInput(lat, lng, radius)) { case (center, searchRadius) =>
                onSuccess(readModel.nearby(center, searchRadius)) { found =>
                  complete(NearbyResponse(found.map { case (view, distance) => NearbyMemoResponse.from(view, distance) }))
                }
              }
            }
          }
        },
        path(Segment) { id =>
          concat(
            get {
              onSuccess(readModel.get(id)) {
                case Some(view) => complete(MemoResponse.from(view))
                case None       => complete(StatusCodes.NotFound, ErrorResponse("memo not found"))
              }
            },
            put {
              entity(as[UpdateMemoRequest]) { request =>
                validated(Content.from(request.content)) { content =>
                  command(MemoCommandRouter.UpdateMemo(id, content, _))
                }
              }
            },
            delete {
              command(MemoCommandRouter.DeleteMemo(id, _))
            }
          )
        }
      )
    }

  private def createInput(request: CreateMemoRequest): Either[String, (Content, Coordinates)] =
    for {
      content <- Content.from(request.content)
      coordinates <- Coordinates.from(request.latitude, request.longitude)
    } yield (content, coordinates)

  private def nearbyInput(
      lat: Option[String],
      lng: Option[String],
      radius: Option[String]
  ): Either[String, (Coordinates, SearchRadius)] =
    for {
      latitude <- requiredDouble("lat", lat)
      longitude <- requiredDouble("lng", lng)
      center <- Coordinates.from(latitude, longitude)
      searchRadius <- SearchRadius.from(radius)
    } yield (center, searchRadius)

  private def requiredDouble(name: String, raw: Option[String]): Either[String, Double] =
    raw.toRight(s"$name is required").flatMap(text => text.toDoubleOption.toRight(s"$name is not a number: $text"))

  private def validated[A](input: Either[String, A])(inner: A => Route): Route =
    input match {
      case Right(value) => inner(value)
      case Left(reason) => complete(StatusCodes.BadRequest, ErrorResponse(reason))
    }

  private def command(create: ActorRef[MemoAggregate.Reply] => MemoCommandRouter.Command): Route =
    onSuccess(router.ask(create))(commandResponse)

  // Command の結果を HTTP 応答へ変換する唯一の場所。成功時は id だけを返し、失敗時の本文には id を入れない
  private def commandResponse(reply: MemoAggregate.Reply): Route =
    reply match {
      case MemoAggregate.Reply.Created(id) => complete(StatusCodes.Created, IdResponse(id))
      case MemoAggregate.Reply.Done(id)    => complete(StatusCodes.OK, IdResponse(id))
      case MemoAggregate.Reply.NotFound    => complete(StatusCodes.NotFound, ErrorResponse("memo not found"))
      case MemoAggregate.Reply.AlreadyExists =>
        complete(StatusCodes.InternalServerError, ErrorResponse("generated id collided with an existing memo"))
    }
}
