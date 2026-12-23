package com.sandbox.chiru
package memo

import com.sandbox.chiru.memo.command.{MemoAggregate, MemoCommandRouter}
import com.sandbox.chiru.memo.db.MemoDatabase
import com.sandbox.chiru.memo.domain.{Content, Coordinates, Haversine}
import com.sandbox.chiru.memo.support.GeoFixtures.{coords, northOf}
import com.sandbox.chiru.memo.support.{PostgresTestContainer, TestDatabase}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.AskPattern.*
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.http.scaladsl.unmarshalling.Unmarshal
import org.apache.pekko.util.Timeout
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import spray.json.*

import java.time.Clock
import scala.concurrent.duration.*
import scala.concurrent.{Await, ExecutionContext}
import scala.util.Using

/**
 * Testcontainers の PostgreSQL に、本番と同じ起動関数（MemoApp.start）でつないだアプリを、HTTP で操作する。
 * 再起動は、ActorSystem を終了させて終了を待ち、同じデータベースの設定でアプリを起動し直すことで表す。
 */
class MemoPersistenceIntegrationSpec extends AnyWordSpec with Matchers with Eventually with BeforeAndAfterAll {

  override implicit def patienceConfig: PatienceConfig =
    PatienceConfig(timeout = Span(15, Seconds), interval = Span(100, Millis))

  private val timeout = 30.seconds

  private val container = PostgresTestContainer.start()

  private given client: ActorSystem[Nothing] = ActorSystem(Behaviors.empty[Nothing], "memo-it-client")
  private given ExecutionContext = client.executionContext

  override protected def afterAll(): Unit =
    try {
      client.terminate()
      Await.result(client.whenTerminated, timeout)
    } finally container.close()

  // ---- アプリの起動と停止 ----

  private final case class App(running: MemoApp.Running) {
    private val base = s"http://127.0.0.1:${running.binding.localAddress.getPort}"

    def request(method: HttpMethod, path: String, body: Option[JsValue] = None): (StatusCode, String) = {
      val entity = body.fold(HttpEntity.Empty)(json => HttpEntity(ContentTypes.`application/json`, json.compactPrint))
      val response = Await.result(Http().singleRequest(HttpRequest(method, Uri(base + path), entity = entity)), timeout)
      (response.status, Await.result(Unmarshal(response.entity).to[String], timeout))
    }
  }

  /** 本番の起動関数でアプリを起動し、use の後に必ず停止して終了を待つ。 */
  private def withApp[A](db: TestDatabase)(use: App => A): A = {
    val running = Await.result(MemoApp.start(db.appConfig), timeout)
    try use(App(running))
    finally {
      running.system.terminate()
      Await.result(running.system.whenTerminated, timeout)
    }
  }

  // ---- HTTP の操作 ----

  private def createBody(content: String, at: Coordinates): JsValue =
    JsObject("content" -> JsString(content), "latitude" -> JsNumber(at.latitude), "longitude" -> JsNumber(at.longitude))

  private def stringField(obj: JsObject, name: String): String =
    obj.fields(name) match {
      case JsString(v) => v
      case other       => fail(s"$name is not a string: $other")
    }

  private def numberField(obj: JsObject, name: String): Double =
    obj.fields(name) match {
      case JsNumber(v) => v.toDouble
      case other       => fail(s"$name is not a number: $other")
    }

  private def create(app: App, content: String, at: Coordinates): String = {
    val (status, body) = app.request(HttpMethods.POST, "/memos", Some(createBody(content, at)))
    status shouldBe StatusCodes.Created
    stringField(body.parseJson.asJsObject, "id")
  }

  private def get(app: App, id: String): (StatusCode, String) = app.request(HttpMethods.GET, s"/memos/$id")

  private def getMemo(app: App, id: String): JsObject = {
    val (status, body) = get(app, id)
    status shouldBe StatusCodes.OK
    body.parseJson.asJsObject
  }

  private def awaitReflected(app: App, id: String): JsObject = eventually(getMemo(app, id))

  private def nearby(app: App, center: Coordinates): Vector[JsObject] = {
    val (status, body) = app.request(HttpMethods.GET, s"/memos/nearby?lat=${center.latitude}&lng=${center.longitude}")
    status shouldBe StatusCodes.OK
    body.parseJson.asJsObject.fields("memos") match {
      case JsArray(items) => items.map(_.asJsObject)
      case other          => fail(s"memos is not an array: $other")
    }
  }

  private def readModelContent(db: TestDatabase, id: String): Option[String] =
    db.withConnection { connection =>
      Using.resource(connection.prepareStatement("SELECT content FROM memo_read_model WHERE id = ?")) { statement =>
        statement.setString(1, id)
        Using.resource(statement.executeQuery())(rs => if (rs.next()) Some(rs.getString(1)) else None)
      }
    }

  /**
   * Projection を起動する前に、反映の途中で必ず失敗するトリガーを置く。
   * 失敗を1回以上観測した後、Read Model の行もオフセットも残っていないことを確かめる。
   * トリガーを削除して再起動した後、イベントが一度だけ反映され、オフセットが最後のイベントまで進み、もう一度再起動しても変わらないことを確かめる。
   * 失敗の回数は、rollback されないシーケンスで数える。
   */
  private def failOnceThenReflect(failureCounter: String, createTrigger: String, dropTrigger: String): Unit = {
    val db = container.freshDatabase()
    val center = coords(35.0, 139.0)

    val id = journalWithoutProjection(db, northOf(center, 100))
    val last = db.maxOrdering.getOrElse(fail("no events in the journal"))
    executeAll(
      db,
      s"CREATE SEQUENCE $failureCounter",
      s"""CREATE FUNCTION test_fail_write() RETURNS trigger AS $$$$
         |BEGIN
         |  PERFORM nextval('$failureCounter');
         |  RAISE EXCEPTION 'write rejected by test';
         |END
         |$$$$ LANGUAGE plpgsql""".stripMargin,
      createTrigger
    )

    withApp(db) { _ =>
      eventually(failures(db, failureCounter) should be >= 1L)
      readModelContent(db, id) shouldBe None
      db.projectionOffset shouldBe None
    }
    readModelContent(db, id) shouldBe None
    db.projectionOffset shouldBe None

    executeAll(db, dropTrigger)

    withApp(db) { app =>
      eventually(stringField(getMemo(app, id), "content") shouldBe "b")
      eventually(db.projectionOffset shouldBe Some(last))
    }

    withApp(db) { app =>
      db.projectionOffset shouldBe Some(last)
      stringField(getMemo(app, id), "content") shouldBe "b"
      nearby(app, center).map(stringField(_, "id")) shouldBe Vector(id)
    }
  }

  private def failures(db: TestDatabase, failureCounter: String): Long =
    db.withConnection { connection =>
      Using.resource(connection.createStatement()) { statement =>
        Using.resource(
          statement.executeQuery(s"SELECT CASE WHEN is_called THEN last_value ELSE 0 END FROM $failureCounter")
        ) { rs =>
          rs.next()
          rs.getLong(1)
        }
      }
    }

  private def executeAll(db: TestDatabase, statements: String*): Unit =
    db.withConnection { connection =>
      Using.resource(connection.createStatement())(statement => statements.foreach(statement.execute))
    }

  private def content(raw: String): Content =
    Content.from(raw).getOrElse(throw new IllegalArgumentException(s"invalid test content: $raw"))

  /**
   * Projection を動かさずに、Command 側だけで Journal にイベントを保存してから停止する。
   * 本番と同じ PostgreSQL の設定の ActorSystem に MemoCommandRouter だけを置き、作成と本文の更新を送る。
   */
  private def journalWithoutProjection(db: TestDatabase, at: Coordinates): String = {
    MemoDatabase.createSchema(db.dataSource)
    val system = ActorSystem(Behaviors.empty[Nothing], "memo-app", db.appConfig)
    try {
      given ActorSystem[Nothing] = system
      given Timeout = Timeout(timeout)
      val router = system.systemActorOf(MemoCommandRouter(Clock.systemUTC()), "memo-router")
      val id = Await.result(router.ask(MemoCommandRouter.CreateMemo(content("a"), at, _)), timeout) match {
        case MemoAggregate.Reply.Created(createdId) => createdId
        case other                                => fail(s"unexpected reply to create: $other")
      }
      Await.result(router.ask(MemoCommandRouter.UpdateMemo(id, content("b"), _)), timeout) shouldBe
        MemoAggregate.Reply.Done(id)
      id
    } finally {
      system.terminate()
      Await.result(system.whenTerminated, timeout)
    }
  }

  // ---- 振る舞い（Gherkin のシナリオ） ----

  "作成したメモ" should {
    "再起動の直後の GET で同じ id・本文・緯度・経度・作成日時が返り、近くのメモの検索で距離付きで返る" in {
      val db = container.freshDatabase()
      val center = coords(35.0, 139.0)
      val at = northOf(center, 100)

      val (id, before) = withApp(db) { app =>
        val id = create(app, "駅前のパン屋", at)
        (id, awaitReflected(app, id))
      }

      withApp(db) { app =>
        // 再起動の直後の最初の要求なので、Projection が追いつくのを待たない
        val after = getMemo(app, id)
        after shouldBe before
        stringField(after, "id") shouldBe id
        stringField(after, "content") shouldBe "駅前のパン屋"
        numberField(after, "latitude") shouldBe at.latitude
        numberField(after, "longitude") shouldBe at.longitude

        val found = nearby(app, center)
        found.map(stringField(_, "id")) shouldBe Vector(id)
        numberField(found.head, "distance") shouldBe Haversine.distanceMeters(center, at)
        stringField(found.head, "createdAt") shouldBe stringField(before, "createdAt")
      }
    }

    "停止している間も、Read Model の内容が PostgreSQL のテーブルに残っている" in {
      val db = container.freshDatabase()

      val id = withApp(db) { app =>
        val id = create(app, "残る本文", coords(35.0, 139.0))
        awaitReflected(app, id)
        id
      }

      readModelContent(db, id) shouldBe Some("残る本文")
    }
  }

  "本文を更新したメモ" should {
    "再起動後も GET で更新後の本文が返り、近くのメモの検索ではそのメモが1件だけ返る" in {
      val db = container.freshDatabase()
      val center = coords(35.0, 139.0)
      val at = northOf(center, 100)

      val id = withApp(db) { app =>
        val id = create(app, "a", at)
        app.request(HttpMethods.PUT, s"/memos/$id", Some(JsObject("content" -> JsString("b"))))._1 shouldBe
          StatusCodes.OK
        eventually(stringField(getMemo(app, id), "content") shouldBe "b")
        id
      }

      withApp(db) { app =>
        stringField(getMemo(app, id), "content") shouldBe "b"
        val found = nearby(app, center)
        found.map(stringField(_, "id")) shouldBe Vector(id)
        stringField(found.head, "content") shouldBe "b"
      }
    }
  }

  "削除したメモ" should {
    "再起動後も GET・PUT・DELETE が 404 になり、検索に含まれず、新しいイベントを Journal に記録しない" in {
      val db = container.freshDatabase()
      val center = coords(35.0, 139.0)

      val (deleted, kept) = withApp(db) { app =>
        val deleted = create(app, "消す", northOf(center, 100))
        val kept = create(app, "残す", northOf(center, 200))
        awaitReflected(app, kept)
        app.request(HttpMethods.DELETE, s"/memos/$deleted")._1 shouldBe StatusCodes.OK
        eventually(get(app, deleted)._1 shouldBe StatusCodes.NotFound)
        (deleted, kept)
      }
      db.journalCount(s"Memo|$deleted") shouldBe 2

      withApp(db) { app =>
        get(app, deleted)._1 shouldBe StatusCodes.NotFound
        app.request(HttpMethods.PUT, s"/memos/$deleted", Some(JsObject("content" -> JsString("x"))))._1 shouldBe
          StatusCodes.NotFound
        app.request(HttpMethods.DELETE, s"/memos/$deleted")._1 shouldBe StatusCodes.NotFound

        val ids = nearby(app, center).map(stringField(_, "id"))
        ids should contain(kept)
        ids should not contain deleted
      }
      db.journalCount(s"Memo|$deleted") shouldBe 2
    }
  }

  "停止前に Read Model へ反映されていなかったイベント" should {
    "再起動後に Read Model へ反映され、GET と近くのメモの検索で取得できる" in {
      val db = container.freshDatabase()
      val center = coords(35.0, 139.0)
      val at = northOf(center, 100)

      val id = journalWithoutProjection(db, at)
      db.journalCount(s"Memo|$id") shouldBe 2
      readModelContent(db, id) shouldBe None

      withApp(db) { app =>
        eventually(stringField(getMemo(app, id), "content") shouldBe "b")
        val found = nearby(app, center)
        found.map(stringField(_, "id")) shouldBe Vector(id)
        stringField(found.head, "content") shouldBe "b"
      }
    }

    "一度だけ反映される。オフセットは最後のイベントまで進み、もう一度再起動しても変わらない" in {
      val db = container.freshDatabase()
      val center = coords(35.0, 139.0)

      val id = journalWithoutProjection(db, northOf(center, 100))
      val last = db.maxOrdering.getOrElse(fail("no events in the journal"))
      db.projectionOffset.forall(_ < last) shouldBe true

      withApp(db) { app =>
        eventually(stringField(getMemo(app, id), "content") shouldBe "b")
        eventually(db.projectionOffset shouldBe Some(last))
      }

      withApp(db) { app =>
        db.projectionOffset shouldBe Some(last)
        stringField(getMemo(app, id), "content") shouldBe "b"
        nearby(app, center).map(stringField(_, "id")) shouldBe Vector(id)
        db.projectionOffset shouldBe Some(last)
      }
    }
  }

  // ---- 永続化の契約 ----

  "Event Journal" should {
    "再起動前に作成したメモを、再起動後は Journal から戻した状態で更新できる" in {
      val db = container.freshDatabase()

      val id = withApp(db)(app => create(app, "a", coords(35.0, 139.0)))
      db.journalCount(s"Memo|$id") shouldBe 1

      withApp(db) { app =>
        app.request(HttpMethods.PUT, s"/memos/$id", Some(JsObject("content" -> JsString("b"))))._1 shouldBe
          StatusCodes.OK
      }
      db.journalCount(s"Memo|$id") shouldBe 2
    }
  }

  "Read Model の更新とオフセットの保存" should {
    "オフセットを保存した後の Read Model の書き込みで失敗すると、オフセットも残らず、原因を取り除いて再起動すると一度だけ反映される" in {
      failOnceThenReflect(
        "test_read_model_failures",
        """CREATE TRIGGER test_fail_write BEFORE INSERT ON memo_read_model
          |FOR EACH ROW EXECUTE FUNCTION test_fail_write()""".stripMargin,
        "DROP TRIGGER test_fail_write ON memo_read_model"
      )
    }

    "両方を書き込んだ後のコミットで失敗すると、Read Model もオフセットも残らず、原因を取り除いて再起動すると一度だけ反映される" in {
      failOnceThenReflect(
        "test_commit_failures",
        """CREATE CONSTRAINT TRIGGER test_fail_write AFTER INSERT OR UPDATE ON pekko_projection_offset_store
          |DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION test_fail_write()""".stripMargin,
        "DROP TRIGGER test_fail_write ON pekko_projection_offset_store"
      )
    }
  }

  "Projection のオフセット" should {
    "PostgreSQL に保存され、再起動しても戻らず、再起動後は新しいイベントの分だけ進む" in {
      val db = container.freshDatabase()

      val first = withApp(db) { app =>
        val id = create(app, "first", coords(35.0, 139.0))
        awaitReflected(app, id)
        val last = db.maxOrdering.getOrElse(fail("no events in the journal"))
        eventually(db.projectionOffset shouldBe Some(last))
        last
      }

      withApp(db) { app =>
        db.projectionOffset shouldBe Some(first)

        val second = create(app, "second", coords(35.0, 139.0))
        stringField(awaitReflected(app, second), "content") shouldBe "second"
        val last = db.maxOrdering.getOrElse(fail("no events in the journal"))
        last should be > first
        eventually(db.projectionOffset shouldBe Some(last))
      }
    }
  }

  "スナップショット" should {
    "作成・更新・削除と再起動を経ても保存されず、snapshot store も設定されていない" in {
      val db = container.freshDatabase()

      val id = withApp(db) { app =>
        val id = create(app, "a", coords(35.0, 139.0))
        app.request(HttpMethods.PUT, s"/memos/$id", Some(JsObject("content" -> JsString("b"))))._1 shouldBe
          StatusCodes.OK
        app.request(HttpMethods.DELETE, s"/memos/$id")._1 shouldBe StatusCodes.OK
        id
      }

      withApp(db) { app =>
        app.request(HttpMethods.DELETE, s"/memos/$id")._1 shouldBe StatusCodes.NotFound
        app.running.system.settings.config.getString("pekko.persistence.snapshot-store.plugin") shouldBe ""
      }
      db.tableExists("snapshot") shouldBe false
    }
  }
}
