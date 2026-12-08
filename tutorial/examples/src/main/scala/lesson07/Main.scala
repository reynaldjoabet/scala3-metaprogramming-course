package lesson07

import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek
import Reflection.*

final case class Box[A](label: String, content: A, weight: Double)
sealed trait Animal
final case class Dog(name: String) extends Animal

@main def lesson07(): Unit = {
  println("--- Step 1: the AST behind an expression ---")
  val x = 10
  println(ast(x + 1))
  println(ast(List(1, 2).map(_ * 2)))

  println("--- Step 2: TypeRepr ---")
  type Names = List[String]
  println(typeInfo[Names, Seq[Any]])
  println(typeInfo[Animal, Dog])

  println("--- Step 3: Symbols: case fields ---")
  println(schema[Box[Int]])
  println(schema[Box[List[String]]])
  typeCheckErrors("schema[Animal]").foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 4: building Select trees ---")
  val box = Box("books", 12, 3.5)
  println(peek(toMap(box)))

  println("--- Step 5: calling methods by name ---")
  val upper: String = call("hello", "toUpperCase")
  println(upper)
  println(peek(call(List(3, 1, 2), "reverse")))
  typeCheckErrors("""call("hello", "uppercase")""").foreach(e =>
    println(s"compile error: ${e.message}")
  )

  println("--- Step 6: positions and owners ---")
  println(here)
  helper()
}

def helper(): Unit = println(here)
