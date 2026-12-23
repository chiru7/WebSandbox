package com.sandbox.chiru

import com.typesafe.config.ConfigFactory

@main
def main(): Unit = {
  MemoApp.start(ConfigFactory.load())
  ()
}
