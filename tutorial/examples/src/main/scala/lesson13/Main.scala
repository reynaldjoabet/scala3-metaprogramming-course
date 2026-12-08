package lesson13

import scala.compiletime.testing.typeCheckErrors

import tools.Peek.peek
import RecursiveEncode.*

final case class Point(x: Int, y: Int)
final case class Line(from: Point, to: Point)

// directly recursive: a Tree contains Trees
final case class Tree(label: String, children: List[Tree])

// recursive through an enum: Add and Neg contain Calc
enum Calc {

  case Zero
  case Num(value: Int)
  case Add(left: Calc, right: Calc)
  case Neg(inner: Calc)

}

// mutually recursive: a Dept has Employees, an Employee may have a Dept
final case class Dept(name: String, staff: List[Employee])
final case class Employee(name: String, manages: Option[Dept])

@main def lesson13(): Unit = {
  println("--- Step 2: naive: works for plain types, fails for recursive ones ---")
  println(naive(Line(Point(0, 0), Point(3, 4))))
  typeCheckErrors("naive(Tree(\"root\", Nil))").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("naive(Dept(\"R&D\", Nil))").foreach(e => println(s"compile error: ${e.message}"))

  println("--- Step 3: one generated def per type ---")
  println(peek(encode(Line(Point(0, 0), Point(3, 4)))))
  val tree = Tree("root", List(Tree("a", Nil), Tree("b", List(Tree("b1", Nil)))))
  println(peek(encode(tree)))

  println("--- Step 4: recursion through an enum, and mutual recursion ---")
  val calc: Calc = Calc.Add(Calc.Num(1), Calc.Neg(Calc.Zero))
  println(encode(calc))
  val rnd = Dept(
    "R&D",
    List(Employee("Ada", None), Employee("Alan", Some(Dept("AI", List(Employee("Grace", None))))))
  )
  println(peek(encode(rnd)))

  println("--- Step 5: the same with Hearth's ValDefsCache ---")
  println(peek(Cached.encode(tree)))
  println(Cached.encode(rnd))
}
