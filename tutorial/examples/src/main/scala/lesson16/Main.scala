package lesson16

import scala.compiletime.testing.typeCheckErrors

import Dsl.*

final case class SignupForm(name: String, email: String, yearOfBirth: Int)
final case class User(id: Long, name: String, contact: String, age: Int, active: Boolean = true)
final case class Profile(name: String, email: String)

@main def lesson16(): Unit = {
  val form = SignupForm("Ada", "ada@example.com", 1990)

  println("--- Step 1: same field names need no configuration ---")
  println(form.into[Profile].transform)

  println("--- Step 2: each DSL call adds one entry to the config TYPE ---")
  val step1 = form.into[User].withFieldConst(_.id, 42L)
  val step2 = step1.withFieldRenamed(_.email, _.contact)
  val step3 = step2.withFieldComputed(_.age, f => 2026 - f.yearOfBirth)
  val step4 = step3.enableDefaultValues
  println(step1.config)
  println(step4.config)
  println(s"store: ${step4.store.size} values, store(0) = ${step4.store(0)}")

  println("--- Step 3: transform reads the config back and builds the target ---")
  println(step4.transform)
  println(step3.withFieldConst(_.active, false).transform)

  println("--- Step 4: later calls override earlier ones ---")
  println(step4.withFieldConst(_.id, 7L).transform)

  println("--- Step 5: errors, all of them at once ---")
  typeCheckErrors("form.into[User].transform").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("form.into[User].withFieldRenamed(_.yearOfBirth, _.contact)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("form.into[User].withFieldConst(_.name.length, 1)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
}
