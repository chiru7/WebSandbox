package com.sandbox.chiru
package memo.http

import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity}
import spray.json.*

import java.time.{Clock, Instant, ZoneOffset}
import scala.util.Try

object MemoHttpTestSupport {

  val createdAt: Instant = Instant.parse("2026-12-20T00:00:00Z")
  val fixedClock: Clock = Clock.fixed(createdAt, ZoneOffset.UTC)

  def json(fields: (String, JsValue)*): HttpEntity.Strict =
    HttpEntity(ContentTypes.`application/json`, JsObject(fields*).compactPrint)

  def createBody(content: String, latitude: Double, longitude: Double): HttpEntity.Strict =
    json("content" -> JsString(content), "latitude" -> JsNumber(latitude), "longitude" -> JsNumber(longitude))

  /** 応答本文が JSON オブジェクトならそのキー集合、JSON オブジェクトでなければ None。 */
  def jsonKeys(body: String): Option[Set[String]] =
    Try(body.parseJson).toOption.collect { case JsObject(fields) => fields.keySet }
}
