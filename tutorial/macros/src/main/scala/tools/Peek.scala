package tools

import scala.quoted.*

/**
  * Teaching helper used from lesson 01 on.
  *
  * `peek(expr)` returns `expr` unchanged, but while compiling it prints the code the compiler
  * produced for `expr` (after every `inline` call inside it has been expanded). How it works is
  * explained in lesson 04.
  */
object Peek {

  inline def peek[A](inline expr: A): A = ${ peekImpl('expr) }

  private def peekImpl[A: Type](expr: Expr[A])(using Quotes): Expr[A] = {
    import quotes.reflect.*
    report.info(
      s"expanded to:\n${expr.asTerm.underlyingArgument.show(using Printer.TreeShortCode)}"
    )
    expr
  }

}
