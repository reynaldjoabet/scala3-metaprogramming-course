package lesson04

import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek
import FirstMacros.*

@main def lesson04(): Unit = {
  println("--- Step 1: hello ---")
  println(peek(hello()))

  println("--- Step 2: values computed in the compiler ---")
  println(s"compiled on Java ${peek(compilerJavaVersion())}")
  println(s"running on  Java ${System.getProperty("java.version")}")

  println("--- Step 3: quote + splice ---")
  val items = List(1, 2, 3)
  debug(items.map(_ * 10).sum)
  peek(debug(items.size))

  println("--- Step 4: report.info / warning / error ---")
  checked(items.nonEmpty)
  checked(1 < 2)
  typeCheckErrors("checked(1 > 2)").foreach(e => println(s"compile error: ${e.message}"))
  try checked(items.isEmpty)
  catch { case e: AssertionError => println(s"runtime: ${e.getMessage}") }

  println("--- Step 5: unrolled power ---")
  val x = 3.0
  println(peek(power(x, 4)))
  val k = 4
  println(peek(power(x, k)))

  println("--- Step 6: typed code and evaluation order ---")
  val input = 10
  val labels = peek(mapPair {
    println("building pair")
    (input, input + 1)
  } {
    println("building converter")
    (n: Int) => s"item-$n"
  })
  println(labels)
}
