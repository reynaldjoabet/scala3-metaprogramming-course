package lesson06

import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek
import TypesInMacros.*

final case class Money(cents: Long)

@main def lesson06(): Unit = {
  println("--- Step 1: Type.show ---")
  println(typeName[Int])
  println(typeName[Map[String, List[Option[Int]]]])
  type UserId = Long
  println(typeName[UserId])

  println("--- Step 2: matching on types ---")
  println(describe[List[Option[Int]]])
  println(describe[Map[String, (Int, List[String])]])
  println(describe[Double])

  println("--- Step 3: code per type ---")
  println(peek(empty[(Int, (String, List[Boolean]))]))
  println(peek(empty[Option[Money]]))
  typeCheckErrors("empty[Money]").foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 4: Expr.summon ---")
  println(peek(sortedDesc(List(3, 1, 2))))
  typeCheckErrors("sortedDesc(List(Money(1), Money(2)))").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  locally {
    given Ordering[Money] = Ordering.by(_.cents)
    println(sortedDesc(List(Money(1), Money(5), Money(3))))
  }
}
