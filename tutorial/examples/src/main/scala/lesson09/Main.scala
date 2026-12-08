package lesson09

import scala.compiletime.testing.typeCheckErrors

import Tools.*

final case class Point(x: Int, y: Int)

@main def lesson09(): Unit = {
  println("--- Step 1: views of an expression ---")
  val names = List("ada", "alan")
  println(views(names.map(_.capitalize)))
  val any: Any = "a string"
  println(views(any))
  val n = 1
  println(ast(n + 1))

  println("--- Step 2: Environment ---")
  println(environment)

  println("--- Step 3: summonImplicit ---")
  println(orderingInfo[Int])
  println(orderingInfo[(String, Int)])
  println(orderingInfo[Point])

  println("--- Step 4: expect ---")
  val users = List("ada", "alan")
  expect(users.size == 2)
  try expect(users.size == 3)
  catch { case e: AssertionError => println(e.getMessage) }
  try expect(users.map(_.toUpperCase).mkString(",") == "ADA,GRACE")
  catch { case e: AssertionError => println(e.getMessage) }
  try expect(users.contains("grace"))
  catch { case e: AssertionError => println(e.getMessage) }

  println("--- Step 5: reporting ---")
  println(message("ready to ship"))
  typeCheckErrors("""message("TODO: write this")""").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  println(s"[${message("")}]")
}
