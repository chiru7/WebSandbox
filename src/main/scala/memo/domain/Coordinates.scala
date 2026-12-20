package com.sandbox.chiru
package memo.domain

/** 緯度 -90〜90、経度 -180〜180（両端を含む）の地点。 */
final case class Coordinates private (latitude: Double, longitude: Double)

object Coordinates {
  // `a <= v && v <= b` の形にしておくと、NaN はどちらの比較も false になり拒否される
  def from(latitude: Double, longitude: Double): Either[String, Coordinates] =
    if (!(-90.0 <= latitude && latitude <= 90.0)) Left(s"latitude out of range: $latitude")
    else if (!(-180.0 <= longitude && longitude <= 180.0)) Left(s"longitude out of range: $longitude")
    else Right(new Coordinates(latitude, longitude))
}
