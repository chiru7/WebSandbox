package com.sandbox.chiru

import com.sandbox.chiru.memo.command.MemoCommandRouter
import com.sandbox.chiru.memo.http.MemoRoutes
import com.sandbox.chiru.memo.query.{MemoProjection, MemoReadModel}
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.actor.typed.{ActorSystem, Behavior}
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.util.Timeout

import java.time.Clock
import scala.concurrent.duration.FiniteDuration
import scala.jdk.DurationConverters.*
import scala.util.{Failure, Success}

@main
def main(): Unit = {
  ActorSystem[Nothing](memoServer, "memo-app")
  ()
}

/** Command 側（ルーターと各メモの集約）、Query 側（Projection と Read Model）、HTTP サーバを起動する。 */
private def memoServer: Behavior[Nothing] =
  Behaviors.setup[Nothing] { context =>
    given system: ActorSystem[Nothing] = context.system
    val settings = system.settings.config.getConfig("memo.http")
    val host = settings.getString("host")
    val port = settings.getInt("port")
    val askTimeout: FiniteDuration = settings.getDuration("ask-timeout").toScala

    val readModel = new MemoReadModel()
    val router = context.spawn(MemoCommandRouter(Clock.systemUTC()), "memo-router")
    context.spawn(MemoProjection(readModel), "memo-projection")
    val routes = new MemoRoutes(router, readModel, Timeout(askTimeout)).route

    Http().newServerAt(host, port).bind(routes).onComplete {
      case Success(binding) =>
        system.log.info("Memo API is listening on {}", binding.localAddress)
      case Failure(error) =>
        system.log.error("Failed to bind the Memo API to {}:{}", host, port, error)
        system.terminate()
    }(using system.executionContext)

    Behaviors.empty
  }
