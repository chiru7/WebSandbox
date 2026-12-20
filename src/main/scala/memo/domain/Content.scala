package com.sandbox.chiru
package memo.domain

/** 空でないメモ本文。要求が拒否するのは空文字列だけなので、空白の除去や空白だけの本文の拒否はしない。 */
final case class Content private (value: String)

object Content {
  def from(raw: String): Either[String, Content] =
    if (raw.isEmpty) Left("content must not be empty") else Right(new Content(raw))
}
