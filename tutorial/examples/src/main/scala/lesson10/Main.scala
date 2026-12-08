package lesson10

import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek
import Classes.*

final case class Database(url: String, poolSize: Int = 10)

final case class Config(
    host: String,
    port: Int,
    debug: Boolean,
    tags: List[String],
    db: Database,
    owner: Option[String]
)

final case class Broken(started: java.time.Instant, worker: Thread, retries: Int)

sealed trait Payment
final case class Card(number: String)   extends Payment
final case class Transfer(iban: String) extends Payment
case object Cash                        extends Payment

enum Level { case Low, Medium, High }

@main def lesson10(): Unit = {
  println("--- Step 1: CaseClass.parse ---")
  println(describe[Config])
  println(describe[Database])
  println(describe[Payment])

  println("--- Step 2: caseFieldValuesAt ---")
  val db = Database("jdbc:h2:mem", 4)
  println(peek(toMap(db)))

  println("--- Step 3: construct with error aggregation ---")
  println(peek(zero[Database]))
  println(zero[Config])
  typeCheckErrors("zero[Broken]").foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 4: Enum + matchOn ---")
  val payments: List[Payment] = List(Card("4111"), Cash, Transfer("PT50"))
  payments.foreach(p => println(s"$p -> ${caseName(p)}"))
  def levelName(l: Level): String = peek(caseName(l))
  println(levelName(Level.Medium))

  println("--- Step 5: singletons ---")
  println(allValues[Level])
  typeCheckErrors("allValues[Payment]").foreach(e => println(s"compile error: ${e.message}"))
}
