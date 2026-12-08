package lesson11

import java.time.LocalDate

import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek

// Plain data types: no `derives` clause anywhere.
final case class Address(street: String, city: String)

enum Role {

  case Admin, Member
  case Guest(invitedBy: String)

}

final case class User(
    name: String,
    age: Int,
    emails: List[String],
    address: Option[Address],
    role: Role
)

final case class Event(title: String, date: LocalDate)
final case class Broken(id: java.util.UUID, worker: Thread, ok: Int)

@main def lesson11(): Unit = {
  println("--- Step 1: auto-derived instances ---")
  val ada =
    User("Ada", 36, List("ada@example.com"), Some(Address("1 Loop St", "London")), Role.Admin)
  println(JsonEncoder[User].encode(ada))
  println(
    JsonEncoder[User].encode(ada.copy(address = None, emails = Nil, role = Role.Guest("Alan")))
  )
  println(JsonEncoder[List[Option[Int]]].encode(List(Some(1), None, Some(3))))

  println("--- Step 2: inlined encoding: no instance, just code ---")
  val home = Address("2 \"Quoted\" Rd", "Paris")
  println(peek(JsonEncoder.encode(home)))

  println("--- Step 3: a hand-written given wins over derivation ---")
  locally {
    given JsonEncoder[LocalDate] = (d: LocalDate) => "\"" + d.toString + "\""
    println(JsonEncoder[Event].encode(Event("launch", LocalDate.of(2026, 12, 8))))
  }

  println("--- Step 4: all errors at once ---")
  typeCheckErrors(
    "JsonEncoder.encode(Broken(java.util.UUID.randomUUID(), Thread.currentThread(), 1))"
  )
    .foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 5: derivation log ---")
  locally {
    import JsonEncoder.debug.given
    println(JsonEncoder.encode(Role.Guest("Grace")))
  }
}
