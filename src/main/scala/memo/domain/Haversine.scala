package com.sandbox.chiru
package memo.domain

/** 経度 min〜max（両端を含む）。 */
final case class LongitudeRange(min: Double, max: Double)

/**
 * 緯度 minLatitude〜maxLatitude で、経度がいずれかの範囲に入る領域（両端を含む）。
 * 経度の範囲は1つか、日付変更線をまたぐときは2つになる。経度を制約しないときは -180〜180 の1つになる。
 */
final case class BoundingBox(minLatitude: Double, maxLatitude: Double, longitudeRanges: Seq[LongitudeRange])

object Haversine {
  private val EarthRadiusMeters = 6_371_000.0

  // 浮動小数点の丸めで、半径ちょうどの地点が範囲の外に出ないようにするための余裕（度、およそ 0.1 m）
  private val MarginDegrees = 1e-6

  private val AllLongitudes = Seq(LongitudeRange(-180.0, 180.0))

  def distanceMeters(a: Coordinates, b: Coordinates): Double = {
    val deltaLatitude = math.toRadians(b.latitude - a.latitude)
    val deltaLongitude = math.toRadians(b.longitude - a.longitude)
    val sinHalfLatitude = math.sin(deltaLatitude / 2)
    val sinHalfLongitude = math.sin(deltaLongitude / 2)
    val h = sinHalfLatitude * sinHalfLatitude +
      math.cos(math.toRadians(a.latitude)) * math.cos(math.toRadians(b.latitude)) * sinHalfLongitude * sinHalfLongitude
    2 * EarthRadiusMeters * math.asin(math.sqrt(h))
  }

  /**
   * center から radiusMeters 以内（distanceMeters と同じ球）の地点をすべて含む、緯度・経度の外接範囲。
   * 範囲の中には半径の外の地点も含まれるので、半径以内かどうかは distanceMeters で判定する。
   */
  def boundingBox(center: Coordinates, radiusMeters: Double): BoundingBox = {
    val angularDegrees = math.toDegrees(radiusMeters / EarthRadiusMeters)
    val minLatitude = center.latitude - angularDegrees - MarginDegrees
    val maxLatitude = center.latitude + angularDegrees + MarginDegrees
    // 円が極を含むと、極の向こう側（反対の経度）の地点も半径以内になるので経度は制約できない
    if (minLatitude <= -90.0 || maxLatitude >= 90.0)
      BoundingBox(minLatitude.max(-90.0), maxLatitude.min(90.0), AllLongitudes)
    else BoundingBox(minLatitude, maxLatitude, longitudeRanges(center, radiusMeters / EarthRadiusMeters))
  }

  // 球面上の円に外接する経度の幅は asin(sin(角距離) / cos(緯度))。円が極を含まないとき（|緯度| + 角距離 < 90 度）は
  // cos(緯度) > sin(角距離) なので、asin の引数は 1 未満になる
  private def longitudeRanges(center: Coordinates, angularRadians: Double): Seq[LongitudeRange] = {
    val deltaDegrees =
      math.toDegrees(math.asin(math.sin(angularRadians) / math.cos(math.toRadians(center.latitude)))) + MarginDegrees
    val min = center.longitude - deltaDegrees
    val max = center.longitude + deltaDegrees
    if (min < -180.0) Seq(LongitudeRange(min + 360.0, 180.0), LongitudeRange(-180.0, max))
    else if (max > 180.0) Seq(LongitudeRange(min, 180.0), LongitudeRange(-180.0, max - 360.0))
    else Seq(LongitudeRange(min, max))
  }
}
