package lesson18

import scala.compiletime.testing.typeCheckErrors

import ConfigFromTree.*

// The shape of openapi-generator's JsonSupport: one inline given, used by every derivation.
object JsonSupport {
  inline given Config = Config.withRecursive(true).withTransientNone(false)
}

// The same given, but not inline: the macro only sees a reference to it.
object PlainSupport {
  given plain: Config = Config.withRecursive(true)
}

@main def lesson18(): Unit = {
  println("--- Step 1 and 2: the macro reads the config from its tree ---")
  println(make(Config))
  println(make(Config.withRecursive(true)))

  println("--- Step 3: through an inline given ---")
  import JsonSupport.given
  println(derive)

  println("--- what the macro cannot read ---")
  typeCheckErrors("""{ val cfg = Config.withRecursive(true); make(cfg) }""").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("derive(using PlainSupport.plain)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
}
