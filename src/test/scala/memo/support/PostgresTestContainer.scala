package com.sandbox.chiru
package memo.support

import com.typesafe.config.{Config, ConfigFactory, ConfigValueFactory}
import org.postgresql.ds.PGSimpleDataSource
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

import java.sql.{Connection, DriverManager}
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import scala.util.Using

/**
 * Testcontainers で起動した PostgreSQL のコンテナ。
 * テストごとに空のデータベースを作って渡すので、Journal・Read Model・オフセットがテスト間で混ざらない。
 */
final class PostgresTestContainer private (container: PostgreSQLContainer) extends AutoCloseable {

  private val databaseCount = new AtomicInteger(0)

  def freshDatabase(): TestDatabase = {
    val name = s"memo_test_${databaseCount.incrementAndGet()}"
    Using.resource(DriverManager.getConnection(container.getJdbcUrl, container.getUsername, container.getPassword)) {
      connection => Using.resource(connection.createStatement())(_.execute(s"CREATE DATABASE $name"))
    }
    TestDatabase(
      url = s"jdbc:postgresql://${container.getHost}:${container.getMappedPort(PostgresTestContainer.Port)}/$name",
      user = container.getUsername,
      password = container.getPassword
    )
  }

  override def close(): Unit = container.stop()
}

object PostgresTestContainer {

  private val Port = 5432

  def start(): PostgresTestContainer = {
    val container = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
    container.start()
    new PostgresTestContainer(container)
  }
}

/** コンテナ内の1つのデータベース。アプリの設定と、結果を SQL で直接確かめる手段を持つ。 */
final case class TestDatabase(url: String, user: String, password: String) {

  /**
   * application.conf に、このデータベースへの接続先と HTTP の port 0 を重ねた設定。
   * application.conf の中の `${memo.db.url}` などの置換にも上書きが届くよう、置換を解決する前に重ねてから解決する。
   */
  def appConfig: Config =
    ConfigFactory.load(
      ConfigFactory
        .empty()
        .withValue("memo.db.url", ConfigValueFactory.fromAnyRef(url))
        .withValue("memo.db.user", ConfigValueFactory.fromAnyRef(user))
        .withValue("memo.db.password", ConfigValueFactory.fromAnyRef(password))
        .withValue("memo.http.port", ConfigValueFactory.fromAnyRef(0))
        .withFallback(ConfigFactory.parseResources("application.conf"))
    )

  def dataSource: DataSource = {
    val source = new PGSimpleDataSource()
    source.setUrl(url)
    source.setUser(user)
    source.setPassword(password)
    source
  }

  def withConnection[A](use: Connection => A): A =
    Using.resource(DriverManager.getConnection(url, user, password))(use)

  /** Event Journal に記録された、ある persistence id のイベントの件数。 */
  def journalCount(persistenceId: String): Long =
    withConnection { connection =>
      Using.resource(connection.prepareStatement("SELECT count(*) FROM event_journal WHERE persistence_id = ?")) {
        statement =>
          statement.setString(1, persistenceId)
          Using.resource(statement.executeQuery()) { rs =>
            rs.next()
            rs.getLong(1)
          }
      }
    }

  /** Event Journal の最後のイベントの ordering。このアプリのイベントはすべてタグ memo を持つ。 */
  def maxOrdering: Option[Long] =
    withConnection { connection =>
      Using.resource(connection.createStatement()) { statement =>
        Using.resource(statement.executeQuery("SELECT max(ordering) FROM event_journal")) { rs =>
          rs.next()
          Option(rs.getObject(1)).map(_ => rs.getLong(1))
        }
      }
    }

  /** Projection（memos / all）が PostgreSQL に保存したオフセット。まだ保存していなければ None。 */
  def projectionOffset: Option[Long] =
    withConnection { connection =>
      Using.resource(
        connection.prepareStatement(
          "SELECT current_offset FROM pekko_projection_offset_store WHERE projection_name = ? AND projection_key = ?"
        )
      ) { statement =>
        statement.setString(1, "memos")
        statement.setString(2, "all")
        Using.resource(statement.executeQuery()) { rs =>
          if (rs.next()) Some(rs.getString(1).toLong) else None
        }
      }
    }

  /** public スキーマに、その名前のテーブルがあるか。 */
  def tableExists(name: String): Boolean =
    withConnection { connection =>
      Using.resource(connection.prepareStatement("SELECT to_regclass(?) IS NOT NULL")) { statement =>
        statement.setString(1, s"public.$name")
        Using.resource(statement.executeQuery()) { rs =>
          rs.next()
          rs.getBoolean(1)
        }
      }
    }
}
