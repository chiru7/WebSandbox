package com.sandbox.chiru
package memo.db

import org.apache.pekko.japi.function
import org.apache.pekko.projection.jdbc.JdbcSession

import java.sql.Connection
import javax.sql.DataSource

/** Projection の1回の処理（Read Model の更新とオフセットの保存）を、1つの接続の1つのトランザクションで行う。 */
final class MemoJdbcSession(dataSource: DataSource) extends JdbcSession {

  private val connection: Connection = {
    val opened = dataSource.getConnection
    opened.setAutoCommit(false)
    opened
  }

  override def withConnection[Result](func: function.Function[Connection, Result]): Result = func(connection)

  override def commit(): Unit = connection.commit()

  override def rollback(): Unit = connection.rollback()

  override def close(): Unit = connection.close()
}
