package lesson01

import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek
import InlineBasics.*

@main def lesson01(): Unit = {
  println("--- Step 1: inline def ---")
  val n = 21
  println(peek(double(n)))

  println("--- Step 2: inline val + inline if ---")
  peek(debugLog("this is removed at compile time"))
  println("debugLog produced no output")

  println("--- Step 3: normal vs inline parameter ---")
  println(s"twiceNormal = ${peek(twiceNormal(noisy(5)))}")
  println(s"twiceInline = ${peek(twiceInline(noisy(5)))}")

  println("--- Step 4: inline if ---")
  println(peek(sign(10)))
  println(sign(-3))
  println(sign(0))
  val runtimeValue = scala.util.Random.nextInt()
  typeCheckErrors("sign(runtimeValue)").foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 5: inline match ---")
  println(kind(1))
  println(kind("hi"))
  println(kind(2.5))
  val hidden: Any = 1
  println(kind(hidden))

  println("--- Step 6: transparent inline ---")
  val a = pickOpaque(true)
  val b = pickPrecise(true)
  println(s"pickOpaque(true)  = $a")
  println(s"pickPrecise(true) = $b, plus one = ${b + 1}")
  typeCheckErrors("pickOpaque(true) + 1").foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 7: compile-time recursion ---")
  val x = 2.0
  println(peek(power(x, 5)))
}
