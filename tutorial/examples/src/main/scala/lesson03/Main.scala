package lesson03

import scala.deriving.Mirror

import tools.Peek.peek

final case class Address(city: String, zip: Int) derives Show
final case class Person(name: String, age: Int, tags: List[String], address: Address) derives Show

enum Shape derives Show {

  case Circle(radius: Int)
  case Rect(width: Int, height: Int)
  case Empty

}

@main def lesson03(): Unit = {
  println("--- Step 1: what is in a Mirror? ---")
  val m = summon[Mirror.Of[Person]]
  println(peek(scala.compiletime.constValue[m.MirroredLabel]))
  println(MirrorBasics.describe[Person])
  println(MirrorBasics.describe[Shape])

  println("--- Step 2: Mirror.SumOf.ordinal ---")
  val sum = summon[Mirror.SumOf[Shape]]
  List(Shape.Circle(1), Shape.Rect(2, 3), Shape.Empty).foreach { s =>
    println(s"$s has ordinal ${sum.ordinal(s)}")
  }

  println("--- Step 3: Mirror.ProductOf.fromProduct builds a value ---")
  val product = summon[Mirror.ProductOf[Address]]
  println(product.fromProduct(("Lisbon", 1100)))

  println("--- Step 4: derived Show instances ---")
  val alice = Person("Alice", 31, List("admin", "dev"), Address("Lisbon", 1100))
  println(summon[Show[Person]].show(alice))
  List[Shape](Shape.Circle(5), Shape.Rect(2, 3), Shape.Empty).foreach { s =>
    println(summon[Show[Shape]].show(s))
  }
}
