package lesson05

import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek
import InspectingExprs.*

@main def lesson05(): Unit = {
  println("--- Step 1: .value ---")
  val n = 7
  println(describeLiteral(42))
  println(describeLiteral(n * 2))

  println("--- Step 2: FromExpr / ToExpr ---")
  println(peek(hex("#ff8800")))
  typeCheckErrors("""hex("orange")""").foreach(e => println(s"compile error: ${e.message}"))
  val userInput = "#000000"
  typeCheckErrors("hex(userInput)").foreach(e => println(s"compile error: ${e.message}"))
  println(brightness(Color(30, 60, 90)))
  println(brightness {
    println("building color")
    Color(n, n, n)
  })

  println("--- Step 3: quote patterns ---")
  val xs = List(1, 2, 3)
  println(peek(optimize(xs.map(_ + 1).map(_ * 10))))
  println(peek(optimize(n * 1)))
  println(peek(optimize(n * 2)))

  println("--- Step 4: Varargs ---")
  val a = 100
  val b = 1000
  println(peek(sum(1, 2, a, 3, b)))
  println(peek(sum(List(4, 5, 6)*)))

  println("--- Step 5: short-circuiting Varargs ---")
  def probe(label: String, result: Boolean): Boolean = {
    println(label)
    result
  }
  println(peek(anyOf(false, probe("first", false), true, probe("skipped", true))))
  println(peek(anyOf(probe("already true", true), probe("also skipped", false))))
  val conditions = List(false, true)
  typeCheckErrors("anyOf(conditions*)").foreach(e => println(s"compile error: ${e.message}"))
}
