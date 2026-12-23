scalaVersion := "3.9.0"

// Projection に 2.x が無いため Pekko コアは 1.x 系に揃える。Pekko HTTP 1.5.0 が要求する下限が 1.1.5。
val pekkoVersion = "1.1.5"
val pekkoHttpVersion = "1.5.0"
val pekkoProjectionVersion = "1.1.0"
// pekko-persistence-jdbc 1.2.0 は pekko 1.1.5 に依存する（1.1.x 系の最新でコアの版上げが要らない）
val pekkoPersistenceJdbcVersion = "1.2.0"

lazy val root = rootProject
  .settings(
    name := "WebSandbox",
    idePackagePrefix := Some("com.sandbox.chiru"),
    // sbt のプロセス内で実行すると、sbt 自身の slf4j とクラスローダーが分かれて Pekko のログ初期化が失敗するため別 JVM で起動する
    run / fork := true,
    libraryDependencies ++= Seq(
      "org.apache.pekko" %% "pekko-actor-typed" % pekkoVersion,
      "org.apache.pekko" %% "pekko-stream" % pekkoVersion,
      "org.apache.pekko" %% "pekko-persistence-typed" % pekkoVersion,
      "org.apache.pekko" %% "pekko-persistence-query" % pekkoVersion,
      // Event Journal と、Projection が読む ReadJournal（eventsByTag）を PostgreSQL に置く
      "org.apache.pekko" %% "pekko-persistence-jdbc" % pekkoPersistenceJdbcVersion,
      "org.apache.pekko" %% "pekko-projection-core" % pekkoProjectionVersion,
      "org.apache.pekko" %% "pekko-projection-eventsourced" % pekkoProjectionVersion,
      // Read Model の更新とオフセットの保存を同じ JDBC トランザクションでコミットする（exactlyOnce）
      "org.apache.pekko" %% "pekko-projection-jdbc" % pekkoProjectionVersion,
      "org.postgresql" % "postgresql" % "42.7.5",
      "com.zaxxer" % "HikariCP" % "4.0.3",
      "org.apache.pekko" %% "pekko-http" % pekkoHttpVersion,
      "org.apache.pekko" %% "pekko-http-spray-json" % pekkoHttpVersion,
      "org.scalatest" %% "scalatest" % "3.2.19" % Test,
      "org.apache.pekko" %% "pekko-http-testkit" % pekkoHttpVersion % Test,
      // MemoAggregateSpec が使うメモリ上の Journal（EventSourcedBehaviorTestKit）
      "org.apache.pekko" %% "pekko-persistence-testkit" % pekkoVersion % Test,
      // Projection 1.1.0 は 1.1.3 の testkit 群を持ち込むため、
      // Pekko のモジュールのバージョン混在（起動時の検査で失敗する）を避けて pekkoVersion に揃える
      "org.apache.pekko" %% "pekko-actor-testkit-typed" % pekkoVersion % Test,
      "org.apache.pekko" %% "pekko-testkit" % pekkoVersion % Test,
      "org.apache.pekko" %% "pekko-stream-testkit" % pekkoVersion % Test,
      "org.testcontainers" % "testcontainers-postgresql" % "2.0.5" % Test
    )
  )
