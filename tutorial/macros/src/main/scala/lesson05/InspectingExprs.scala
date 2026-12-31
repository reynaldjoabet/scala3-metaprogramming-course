package lesson05

import scala.quoted.*

final case class Color(red: Int, green: Int, blue: Int)

object Color {

  // Step 2: ToExpr teaches the compiler how to turn a Color VALUE (that exists inside the macro)
  //         into CODE that rebuilds it at runtime. After this, Expr(color) works.
  given ToExpr[Color] with {

    def apply(c: Color)(using Quotes): Expr[Color] =
      '{ Color(${ Expr(c.red) }, ${ Expr(c.green) }, ${ Expr(c.blue) }) }

  }

  //         FromExpr is the opposite: read a Color VALUE out of CODE, if the code is simple enough.
  given FromExpr[Color] with {

    def unapply(e: Expr[Color])(using Quotes): Option[Color] = e match {
      case '{ Color(${ Expr(r) }, ${ Expr(g) }, ${ Expr(b) }) } => Some(Color(r, g, b))
      case _                                                    => None
    }

  }

}

object InspectingExprs {

  // Step 1: `.value` reads a literal out of an Expr (Some) or gives None when it is not a literal.
  inline def describeLiteral(inline n: Int): String = ${ describeLiteralImpl('n) }

  def describeLiteralImpl(n: Expr[Int])(using Quotes): Expr[String] = n.value match {
    case Some(v) => Expr(s"literal $v, known while compiling")
    case None    => Expr(s"not a literal: ${n.show}")
  }

  // Step 2: a compile-time validated literal: "#ff8800" is parsed by the COMPILER.
  inline def hex(inline s: String): Color = ${ hexImpl('s) }

  def hexImpl(s: Expr[String])(using Quotes): Expr[Color] = {
    import quotes.reflect.report
    val text    = s.valueOrAbort // aborts with a standard error if the user passed a non-literal
    val Pattern = "#([0-9a-fA-F]{2})([0-9a-fA-F]{2})([0-9a-fA-F]{2})".r
    text match {
      case Pattern(r, g, b) =>
        Expr(Color(Integer.parseInt(r, 16), Integer.parseInt(g, 16), Integer.parseInt(b, 16)))
      case _ => report.errorAndAbort(s"'$text' is not a #rrggbb color", s)
    }
  }

  //         Using FromExpr[Color]: is the brightness computable while compiling?
  inline def brightness(inline c: Color): String = ${ brightnessImpl('c) }

  def brightnessImpl(c: Expr[Color])(using Quotes): Expr[String] = c.value match {
    case Some(color) => Expr(s"compile time: ${(color.red + color.green + color.blue) / 3}")
    case None        =>
      '{
        val color = $c
        "runtime: " + ((color.red + color.green + color.blue) / 3)
      }
  }

  // Step 3: quote PATTERNS. A quote inside `case` matches code with the same shape.
  //         `$x` binds a sub-expression, `t`/`u`/`v` bind types.
  inline def optimize[A](inline expr: A): A = ${ optimizeImpl('expr) }

  def optimizeImpl[A: Type](expr: Expr[A])(using Quotes): Expr[A] = expr match {
    // xs.map(f).map(g)  ==>  xs.map(x => g(f(x)))   (one traversal instead of two)
    case '{ ($xs: List[t]).map[u]($f).map[v]($g) } =>
      '{ $xs.map(x => ${ Expr.betaReduce('{ $g(${ Expr.betaReduce('{ $f(x) }) }) }) }) }.asExprOf[A]
    // x * 1  ==>  x
    case '{ ($x: Int) * 1 } => x.asExprOf[A]
    // anything else is left alone
    case other => other
  }

  // Step 4: Varargs. Fold every literal argument at compile time, keep the others for runtime.
  inline def sum(inline xs: Int*): Int = ${ sumImpl('xs) }

  def sumImpl(xs: Expr[Seq[Int]])(using Quotes): Expr[Int] = xs match {
    case Varargs(args) =>
      val constant: Int           = args.flatMap(_.value).sum
      val dynamic: Seq[Expr[Int]] = args.filter(_.value.isEmpty)
      dynamic.foldLeft(Expr(constant))((acc, e) => '{ $acc + $e })
    case _ => '{ $xs.sum } // called with `someSeq*`: nothing to inspect
  }

  inline def anyOf(inline conditions: Boolean*): Boolean = ${ anyOfImpl('conditions) }

  private def anyOfImpl(conditions: Expr[Seq[Boolean]])(using Quotes): Expr[Boolean] =
    conditions match {
      case Varargs(args) =>
        args.foldRight(Expr(false)) { (condition, rest) =>
          condition.value match {
            case Some(false) => rest
            case Some(true)  => Expr(true)
            case None        => '{ $condition || $rest }
          }
        }
      case _ => quotes.reflect.report.errorAndAbort("anyOf requires individual conditions", conditions)
    }

}
