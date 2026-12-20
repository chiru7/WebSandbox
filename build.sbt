scalaVersion := "3.9.0"

// Projection に 2.x が無いため Pekko コアは 1.x 系に揃える。Pekko HTTP 1.5.0 が要求する下限が 1.1.5。
val pekkoVersion = "1.1.5"
val pekkoHttpVersion = "1.5.0"
val pekkoProjectionVersion = "1.1.0"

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
      // メモリ上の Journal と、Projection が読む ReadJournal（eventsByTag）を提供する
      "org.apache.pekko" %% "pekko-persistence-testkit" % pekkoVersion,
      "org.apache.pekko" %% "pekko-projection-core" % pekkoProjectionVersion,
      "org.apache.pekko" %% "pekko-projection-eventsourced" % pekkoProjectionVersion,
      // メモリ上にオフセットを保存する Projection 実装（TestProjection）を提供する
      "org.apache.pekko" %% "pekko-projection-testkit" % pekkoProjectionVersion,
      // projection-testkit が実行時に依存する testkit 群。Projection 1.1.0 は 1.1.3 を持ち込むため、
      // Pekko のモジュールのバージョン混在（起動時の検査で失敗する）を避けて pekkoVersion に揃える
      "org.apache.pekko" %% "pekko-actor-testkit-typed" % pekkoVersion,
      "org.apache.pekko" %% "pekko-testkit" % pekkoVersion,
      "org.apache.pekko" %% "pekko-stream-testkit" % pekkoVersion,
      "org.apache.pekko" %% "pekko-http" % pekkoHttpVersion,
      "org.apache.pekko" %% "pekko-http-spray-json" % pekkoHttpVersion,
      "org.scalatest" %% "scalatest" % "3.2.19" % Test,
      "org.apache.pekko" %% "pekko-http-testkit" % pekkoHttpVersion % Test
    )
  )
