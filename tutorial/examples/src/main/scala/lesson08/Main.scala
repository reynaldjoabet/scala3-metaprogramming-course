package lesson08

final case class User(name: String, age: Int)

sealed trait Payment
final case class Card(number: String)   extends Payment
final case class Transfer(iban: String) extends Payment
case object Cash                        extends Payment

enum Level { case Low, Medium, High }

object Ids {
  opaque type UserId = Long
}

@main def lesson08(): Unit = {
  println("--- Step 2: printing types ---")
  println(Inspect.names[Map[String, List[User]]])

  println("--- Step 3: facts ---")
  println(Inspect.facts[Int])
  println(Inspect.facts[User])
  println(Inspect.facts[Payment])
  println(Inspect.facts[Cash.type])
  println(Inspect.facts[Ids.UserId])
  println(Inspect.facts[(Int, String)])
  println(Inspect.facts[(name: String, age: Int)])
  println(Inspect.facts[Int | String])
  println(Inspect.facts[Int => String])

  println("--- Step 4: structure ---")
  println(Inspect.structure[Either[String, User]])
  println(Inspect.structure[Payment])
  println(Inspect.structure[Level])
  println(Inspect.structure[Ids.UserId])

  println("--- Step 5: relations ---")
  println(Inspect.relation[Card, Payment])
  println(Inspect.relation[Payment, Cash.type])
  println(Inspect.relation[List[Int], Seq[Int]])
  println(Inspect.relation[User, Payment])
}
