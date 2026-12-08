package lesson02

import scala.compiletime.ops.int.*
import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek
import CompiletimeOps.*

@main def lesson02(): Unit = {
  println("--- Step 1: constValue ---")
  println(valueOf_[42])
  println(valueOf_["hello"])
  println(peek(valueOf_[2 + 3]))

  println("--- Step 2: erasedValue + inline match on types ---")
  println(peek(typeName[String]))
  println(peek(typeNames[(Int, String, Boolean, Double)]))

  println("--- Step 3: summonInline ---")
  println(maxOf(List(3, 9, 4)))
  println(maxOf(List("pear", "apple")))
  typeCheckErrors("maxOf(List(new Object))").foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 4: summonFrom ---")
  println(render(7))
  println(render("text"))
  println(render(new Object { override def toString = "an object" }))

  println("--- Step 5: error + codeOf ---")
  println(positive(5))
  typeCheckErrors("positive(-1)").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("positive(2 - 7)").foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 6: constValueTuple + summonAll ---")
  println(labels[("id", "name", "email")])
  val (byInt, byString) = orderings[(Int, String)]
  println(byInt.compare(1, 2))
  println(byString.compare("b", "a"))

  println("--- Step 7: type-level arithmetic ---")
  val v3 = Vec.of1(1) ++ Vec.of2(2, 3)
  println(s"$v3 has length ${Vec.length(v3)}")
  val v5: Vec[5] = v3 ++ Vec.of2(4, 5)
  println(s"$v5 has length ${Vec.length(v5)}")
  typeCheckErrors("val wrong: Vec[4] = v3 ++ Vec.of1(9) ++ Vec.of1(9)")
    .foreach(e => println(s"compile error: ${e.message}"))
}
