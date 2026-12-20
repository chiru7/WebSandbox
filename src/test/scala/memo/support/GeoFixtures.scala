package com.sandbox.chiru
package memo.support

import com.sandbox.chiru.memo.domain.{Coordinates, Haversine}

object GeoFixtures {

  private val EarthRadiusMeters = 6_371_000.0

  def coords(latitude: Double, longitude: Double): Coordinates =
    Coordinates
      .from(latitude, longitude)
      .getOrElse(throw new IllegalArgumentException(s"test fixture coordinates out of range: ($latitude, $longitude)"))

  /** 同じ経線上で、origin から北へおよそ meters メートルの地点。 */
  def northOf(origin: Coordinates, meters: Double): Coordinates =
    coords(origin.latitude + math.toDegrees(meters / EarthRadiusMeters), origin.longitude)

  /**
   * 「半径ちょうど」の境界ケース。中心 P、P から北へおよそ meters の地点 D、
   * Haversine.distanceMeters(P, D) の値そのもの（境界の半径）を返す。
   *
   * Haversine の計算結果は最後の `2R × asin(...)` の丸めで飛び飛びの値しか取らず、
   * 実装の式の書き方によっては 500.0 ちょうどにならない。許容誤差を入れると `<=` と `<` を区別できなくなるため、
   * 半径には計算済みの距離をそのまま使う（Double.toString は同じ値に戻る10進表記を返す）。
   */
  def boundaryCase(origin: Coordinates, meters: Double): (Coordinates, Double) = {
    val target = northOf(origin, meters)
    val distance = Haversine.distanceMeters(origin, target)
    require(
      Haversine.distanceMeters(target, origin) == distance,
      "the boundary fixture assumes Haversine.distanceMeters is symmetric for this pair"
    )
    (target, distance)
  }
}
