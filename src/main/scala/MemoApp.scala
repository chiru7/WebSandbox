package com.sandbox.chiru

import com.sandbox.chiru.memo.command.MemoCommandRouter
import com.sandbox.chiru.memo.db.MemoDatabase
import com.sandbox.chiru.memo.http.MemoRoutes
import com.sandbox.chiru.memo.query.{MemoProjection, MemoReadModel}
import com.typesafe.config.Config
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.actor.typed.{ActorSystem, Behavior}
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.util.Timeout

import java.time.Clock
import javax.sql.DataSource
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.jdk.DurationConverters.*
import scala.util.{Failure, Success}

/**
 * Command 側（ルーターと各メモの集約）、Query 側（Projection と Read Model）、HTTP サーバを起動する。
 * Event Journal、Read Model、Projection のオフセットは、すべて設定 `memo.db` の PostgreSQL に置く。
 */
object MemoApp {

  final case class Running(system: ActorSystem[Nothing], binding: Http.ServerBinding)

  /** テーブルを用意してから ActorSystem を起動し、HTTP の bind が終わった時点で完了する。 */
  def start(config: Config): Future[Running] = {
    val dataSource = MemoDatabase.dataSource(config)
    try MemoDatabase.createSchema(dataSource)
    catch {
      case error: Throwable =>
        dataSource.close()
        throw error
    }

    val bound = Promise[Http.ServerBinding]()
    val system = ActorSystem[Nothing](server(dataSource, bound), "memo-app", config)
    // Projection と Read Model が接続を使い終えるのは、すべてのアクターが止まった後
    system.whenTerminated.onComplete(_ => dataSource.close())(using ExecutionContext.parasitic)

    bound.future.transform {
      case Success(binding) =>
        system.log.info("Memo API is listening on {}", binding.localAddress)
        Success(Running(system, binding))
      case Failure(error) =>
        system.log.error("Failed to bind the Memo API", error)
        system.terminate()
        Failure(error)
    }(using system.executionContext)
  }

  private def server(dataSource: DataSource, bound: Promise[Http.ServerBinding]): Behavior[Nothing] =
    Behaviors.setup[Nothing] { context =>
      given system: ActorSystem[Nothing] = context.system
      val settings = system.settings.config.getConfig("memo.http")
      val askTimeout: FiniteDuration = settings.getDuration("ask-timeout").toScala

      val readModel = new MemoReadModel(dataSource)
      val router = context.spawn(MemoCommandRouter(Clock.systemUTC()), "memo-router")
      context.spawn(MemoProjection(readModel, dataSource), "memo-projection")
      val routes = new MemoRoutes(router, readModel, Timeout(askTimeout)).route

      bound.completeWith(Http().newServerAt(settings.getString("host"), settings.getInt("port")).bind(routes))
      Behaviors.empty
    }
}
