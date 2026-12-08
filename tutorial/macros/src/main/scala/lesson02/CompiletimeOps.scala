package lesson02

import scala.compiletime.*
import scala.compiletime.ops.int.+

/**
  * A tiny type class used in this lesson.
  */
trait Show[A] { def show(a: A): String }
object Show   {
  given Show[Int] = (a: Int) => s"Int($a)"
}

object CompiletimeOps {

  // Step 1: constValue turns a literal TYPE into a VALUE.
  inline def valueOf_[N]: N = constValue[N]

  // Step 2: erasedValue[A] pretends to be a value of type A, so `inline match` can branch on TYPES.
  //         It can only be used in a position the compiler removes (here: the scrutinee of an inline match).
  inline def typeName[A]: String = inline erasedValue[A] match {
    case _: Int     => "Int"
    case _: String  => "String"
    case _: Boolean => "Boolean"
    case _          => "unknown"
  }

  //         The same trick recurses over a tuple TYPE: one call per element, all at compile time.
  inline def typeNames[T <: Tuple]: List[String] = inline erasedValue[T] match {
    case _: EmptyTuple => Nil
    case _: (h *: t)   => typeName[h] :: typeNames[t]
  }

  // Step 3: summonInline looks for a given at the CALL SITE, after inlining, when A is concrete.
  inline def maxOf[A](xs: List[A]): A = xs.max(using summonInline[Ordering[A]])

  // Step 4: summonFrom tries givens in order and picks the first branch that can be satisfied.
  inline def render[A](a: A): String = summonFrom {
    case s: Show[A]     => s"via Show: ${s.show(a)}"
    case _: Ordering[A] => s"no Show, but orderable: $a"
    case _              => s"fallback toString: $a"
  }

  // Step 5: error + codeOf produce YOUR OWN compile errors, quoting the user's code.
  inline def positive(inline n: Int): Int =
    inline if (n <= 0) error("expected a positive literal, got: " + codeOf(n))
    else n

  // Step 6: constValueTuple and summonAll work on whole tuples of types.
  inline def labels[T <: Tuple]: T                         = constValueTuple[T]
  inline def orderings[T <: Tuple]: Tuple.Map[T, Ordering] = summonAll[Tuple.Map[T, Ordering]]

  // Step 7: type-level arithmetic with scala.compiletime.ops. The LENGTH lives in the type.
  final case class Vec[N <: Int](values: List[Int]) {
    def ++[M <: Int](other: Vec[M]): Vec[N + M] = Vec[N + M](values ++ other.values)
  }

  object Vec {

    def of1(a: Int): Vec[1]                     = Vec[1](List(a))
    def of2(a: Int, b: Int): Vec[2]             = Vec[2](List(a, b))
    inline def length[N <: Int](v: Vec[N]): Int = constValue[N]

  }

}
