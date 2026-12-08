package lesson06

import scala.quoted.*

object TypesInMacros {

  // Step 1: Type[A] is the compile-time description of a type. `[A: Type]` asks the caller for it.
  inline def typeName[A]: String = ${ typeNameImpl[A] }

  def typeNameImpl[A: Type](using Quotes): Expr[String] = Expr(Type.show[A])

  // Step 2: matching on types with '[ ... ]. `t`, `k`, `v` are type VARIABLES bound by the pattern,
  //         and each one comes with its own Type[t], so we can recurse into it.
  inline def describe[A]: String = ${ describeImpl[A] }

  def describeImpl[A: Type](using Quotes): Expr[String] = Expr(describeType[A])

  private def describeType[A: Type](using Quotes): String = Type.of[A] match {
    case '[Int]       => "Int"
    case '[String]    => "String"
    case '[List[t]]   => s"List of ${describeType[t]}"
    case '[Option[t]] => s"optional ${describeType[t]}"
    case '[Map[k, v]] => s"Map from ${describeType[k]} to ${describeType[v]}"
    case '[(a, b)]    => s"pair of ${describeType[a]} and ${describeType[b]}"
    case _            => s"other (${Type.show[A]})"
  }

  // Step 3: generating DIFFERENT CODE per type. Quotes can mention `t` because Type[t] is in scope.
  inline def empty[A]: A = ${ emptyImpl[A] }

  def emptyImpl[A: Type](using Quotes): Expr[A] = {
    import quotes.reflect.report
    val result: Expr[Any] = Type.of[A] match {
      case '[Int]       => '{ 0 }
      case '[String]    => '{ "" }
      case '[Boolean]   => '{ false }
      case '[List[t]]   => '{ List.empty[t] }
      case '[Option[t]] => '{ Option.empty[t] }
      case '[(a, b)]    => '{ (${ emptyImpl[a] }, ${ emptyImpl[b] }) }
      case _            => report.errorAndAbort(s"I don't know the empty value of ${Type.show[A]}")
    }
    result.asExprOf[A] // checks, while compiling, that the code really has type A
  }

  // Step 4: summoning givens from inside a macro, with our own error message when it is missing.
  inline def sortedDesc[A](xs: List[A]): List[A] = ${ sortedDescImpl('xs) }

  def sortedDescImpl[A: Type](xs: Expr[List[A]])(using Quotes): Expr[List[A]] = {
    import quotes.reflect.report
    Expr.summon[Ordering[A]] match {
      case Some(ord) => '{ $xs.sorted(using $ord.reverse) }
      case None      =>
        report.errorAndAbort(
          s"sortedDesc needs an Ordering for ${Type.show[A]}. Define: given Ordering[${Type.show[A]}] = ..."
        )
    }
  }

}
