package com.sandbox.chiru
package memo.domain

/** 近くのメモの検索半径（m）。0 より大きく、上限 50,000 m 以下。 */
final case class SearchRadius private (meters: Double)

object SearchRadius {
  private val DefaultMeters = 1_000.0
  private val MaxMeters = 50_000.0

  /** 省略時は既定値、上限超過はエラーにせず上限へ切り詰める。0 以下・数値でない・有限でない値は拒否する。 */
  def from(raw: Option[String]): Either[String, SearchRadius] =
    raw match {
      case None => Right(new SearchRadius(DefaultMeters))
      case Some(text) =>
        text.toDoubleOption match {
          case Some(meters) if meters.isFinite && meters > 0 => Right(new SearchRadius(math.min(meters, MaxMeters)))
          case _                                            => Left(s"invalid radius: $text")
        }
    }
}
