package lesson15

import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek
import Selectors.*

final case class Address(street: String, city: String)

final case class Person(name: String, age: Int, address: Address) {
  val initial: Char = name.head // a member, but not a case class field
}

final case class Box[A](label: String, content: A)

@main def lesson15(): Unit = {
  val alice = Person("Alice", 36, Address("Main St", "Springfield"))

  println("--- Step 1: a selector lambda is a path of fields ---")
  println(lesson07.Reflection.ast((p: Person) => p.address.street))
  println(path[Person](_.address.street))
  println(path[Person](p => p.age))

  println("--- Step 2: a lens from a selector ---")
  val street = peek(lens[Person](_.address.street))
  println(street.get(alice))
  println(street.replace(alice, "Broadway"))
  println(street.modify(_.toUpperCase)(alice))

  println("--- Step 3: composing lenses, and generic case classes ---")
  val byHand = lens[Person](_.address).andThen(lens[Address](_.city))
  println(byHand.replace(alice, "Shelbyville"))
  val content = lens[Box[Person]](_.content.age)
  println(content.modify(_ + 1)(Box("gift", alice)))

  println("--- Step 4: errors point at the bad part of the lambda ---")
  val other = alice
  typeCheckErrors("lens[Person](_.initial)").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("lens[Person](p => p.name.length)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("lens[Person](p => p.address.street.toUpperCase)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("lens[Person](p => other.address)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("lens[Person](p => p)").foreach(e => println(s"compile error: ${e.message}"))
}
