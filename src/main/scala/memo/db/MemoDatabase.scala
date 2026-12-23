package com.sandbox.chiru
package memo.db

import com.typesafe.config.Config
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}

import javax.sql.DataSource
import scala.util.Using

/** アプリが使う PostgreSQL の接続プールとテーブル。 */
object MemoDatabase {

  /** Read Model の読み書きを動かす dispatcher の設定パス。 */
  val BlockingDispatcher: String = "memo.db.blocking-dispatcher"

  /** `memo.db` の接続先とプールの大きさで、接続プールを作る。 */
  def dataSource(config: Config): HikariDataSource = {
    val settings = config.getConfig("memo.db")
    val hikari = new HikariConfig()
    hikari.setJdbcUrl(settings.getString("url"))
    hikari.setUsername(settings.getString("user"))
    hikari.setPassword(settings.getString("password"))
    hikari.setMaximumPoolSize(settings.getInt("pool-size"))
    new HikariDataSource(hikari)
  }

  /**
   * Event Journal、Read Model、Projection のオフセットのテーブルを作る。すでにあれば何もしない。
   * Journal のテーブルは pekko-persistence-jdbc 1.2.0 の schema/postgres/postgres-create-schema.sql、
   * オフセットのテーブルは pekko-projection-jdbc 1.1.0 の postgres-dialect（小文字のスキーマ）と同じ定義。
   * スナップショットは作らないので snapshot テーブルは作らない。
   */
  def createSchema(dataSource: DataSource): Unit =
    Using.resource(dataSource.getConnection) { connection =>
      Using.resource(connection.createStatement()) { statement =>
        SchemaStatements.foreach(statement.execute)
      }
    }

  private val SchemaStatements: Seq[String] = Seq(
    """CREATE TABLE IF NOT EXISTS event_journal (
      |  ordering BIGSERIAL,
      |  persistence_id VARCHAR(255) NOT NULL,
      |  sequence_number BIGINT NOT NULL,
      |  deleted BOOLEAN DEFAULT FALSE NOT NULL,
      |  writer VARCHAR(255) NOT NULL,
      |  write_timestamp BIGINT,
      |  adapter_manifest VARCHAR(255),
      |  event_ser_id INTEGER NOT NULL,
      |  event_ser_manifest VARCHAR(255) NOT NULL,
      |  event_payload BYTEA NOT NULL,
      |  meta_ser_id INTEGER,
      |  meta_ser_manifest VARCHAR(255),
      |  meta_payload BYTEA,
      |  PRIMARY KEY (persistence_id, sequence_number)
      |)""".stripMargin,
    "CREATE UNIQUE INDEX IF NOT EXISTS event_journal_ordering_idx ON event_journal (ordering)",
    """CREATE TABLE IF NOT EXISTS event_tag (
      |  event_id BIGINT,
      |  tag VARCHAR(256),
      |  PRIMARY KEY (event_id, tag),
      |  CONSTRAINT fk_event_journal FOREIGN KEY (event_id) REFERENCES event_journal (ordering) ON DELETE CASCADE
      |)""".stripMargin,
    """CREATE TABLE IF NOT EXISTS pekko_projection_offset_store (
      |  projection_name VARCHAR(255) NOT NULL,
      |  projection_key VARCHAR(255) NOT NULL,
      |  current_offset VARCHAR(255) NOT NULL,
      |  manifest VARCHAR(4) NOT NULL,
      |  mergeable BOOLEAN NOT NULL,
      |  last_updated BIGINT NOT NULL,
      |  PRIMARY KEY (projection_name, projection_key)
      |)""".stripMargin,
    "CREATE INDEX IF NOT EXISTS projection_name_index ON pekko_projection_offset_store (projection_name)",
    """CREATE TABLE IF NOT EXISTS pekko_projection_management (
      |  projection_name VARCHAR(255) NOT NULL,
      |  projection_key VARCHAR(255) NOT NULL,
      |  paused BOOLEAN NOT NULL,
      |  last_updated BIGINT NOT NULL,
      |  PRIMARY KEY (projection_name, projection_key)
      |)""".stripMargin,
    // 作成日時は Instant.toString のまま保存する。timestamptz はマイクロ秒に丸めるため、イベントの値と変わってしまう
    """CREATE TABLE IF NOT EXISTS memo_read_model (
      |  id TEXT PRIMARY KEY,
      |  content TEXT NOT NULL,
      |  latitude DOUBLE PRECISION NOT NULL,
      |  longitude DOUBLE PRECISION NOT NULL,
      |  created_at TEXT NOT NULL
      |)""".stripMargin
  )
}
