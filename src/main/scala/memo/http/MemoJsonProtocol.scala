package com.sandbox.chiru
package memo.http

import com.sandbox.chiru.memo.query.MemoView
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import spray.json.{DefaultJsonProtocol, RootJsonFormat}

final case class CreateMemoRequest(content: String, latitude: Double, longitude: Double)

/** 位置は変更できないため本文だけを読む。要求に latitude / longitude があっても無視される。 */
final case class UpdateMemoRequest(content: String)

/** Command が成功したときの応答。対象メモの id だけを返す。 */
final case class IdResponse(id: String)

/** 失敗時（400 / 404 など）の応答。id は入れない。 */
final case class ErrorResponse(error: String)

final case class MemoResponse(id: String, content: String, latitude: Double, longitude: Double, createdAt: String)

object MemoResponse {
  def from(view: MemoView): MemoResponse =
    MemoResponse(view.id, view.content, view.latitude, view.longitude, view.createdAt.toString)
}

final case class NearbyMemoResponse(
    id: String,
    content: String,
    latitude: Double,
    longitude: Double,
    createdAt: String,
    distance: Double
)

object NearbyMemoResponse {
  def from(view: MemoView, distance: Double): NearbyMemoResponse =
    NearbyMemoResponse(view.id, view.content, view.latitude, view.longitude, view.createdAt.toString, distance)
}

final case class NearbyResponse(memos: Seq[NearbyMemoResponse])

object MemoJsonProtocol extends SprayJsonSupport with DefaultJsonProtocol {
  given RootJsonFormat[CreateMemoRequest] = jsonFormat3(CreateMemoRequest.apply)
  given RootJsonFormat[UpdateMemoRequest] = jsonFormat1(UpdateMemoRequest.apply)
  given RootJsonFormat[IdResponse] = jsonFormat1(IdResponse.apply)
  given RootJsonFormat[ErrorResponse] = jsonFormat1(ErrorResponse.apply)
  given RootJsonFormat[MemoResponse] = jsonFormat5(MemoResponse.apply)
  given RootJsonFormat[NearbyMemoResponse] = jsonFormat6(NearbyMemoResponse.apply)
  given RootJsonFormat[NearbyResponse] = jsonFormat1(NearbyResponse.apply)
}
