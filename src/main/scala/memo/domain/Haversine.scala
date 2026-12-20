package com.sandbox.chiru
package memo.domain

object Haversine {
  private val EarthRadiusMeters = 6_371_000.0

  def distanceMeters(a: Coordinates, b: Coordinates): Double = {
    val deltaLatitude = math.toRadians(b.latitude - a.latitude)
    val deltaLongitude = math.toRadians(b.longitude - a.longitude)
    val sinHalfLatitude = math.sin(deltaLatitude / 2)
    val sinHalfLongitude = math.sin(deltaLongitude / 2)
    val h = sinHalfLatitude * sinHalfLatitude +
      math.cos(math.toRadians(a.latitude)) * math.cos(math.toRadians(b.latitude)) * sinHalfLongitude * sinHalfLongitude
    2 * EarthRadiusMeters * math.asin(math.sqrt(h))
  }
}
