package lesson14

import scala.compiletime.testing.typeCheckErrors

import hearth.debug.Debug
import tools.Peek.peek
import Generate.*

trait Greeter {

  def greet(name: String): String
  def farewell(name: String, times: Int): String
  def language: String = "en" // concrete: the stub keeps it

}

trait Counter {
  def next(): Int
}

def slow(n: Int): Int = { println(s"  (computing $n)"); n * 10 }

@main def lesson14(): Unit = {
  println("--- Step 1: newVal: one val per argument ---")
  val values = peek(traced(slow(1), "two", slow(3) + 1))
  println(values)

  println("--- Step 2: newClass: implement a trait at compile time ---")
  val greeter: Greeter = peek(stub[Greeter])
  println(greeter.greet("Ada"))
  println(greeter.farewell("Alan", 2))
  println(greeter.language)
  println(greeter.getClass.getSimpleName)
  typeCheckErrors("stub[Counter]").foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 3: Refinement: a type computed by the macro ---")
  val ada = Debug.withInferredTypeInIDE {
    record("name" -> "Ada", "age" -> 36, "langs" -> List("Scala", "Haskell"))
  }
  println(ada)
  println(ada.name.toUpperCase)
  println(ada.age + 1)
  println(ada.langs.map(_.length))
  typeCheckErrors("ada.email").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("ada.age.toUpperCase").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("""record("a" -> 1, "a" -> 2)""").foreach(e =>
    println(s"compile error: ${e.message}")
  )
}
