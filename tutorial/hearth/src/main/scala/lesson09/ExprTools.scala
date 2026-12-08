package lesson09

import scala.quoted.*

import hearth.MacroCommonsScala3

class ExprTools(q: Quotes) extends MacroCommonsScala3(using q) {

  // Step 1: four ways to look at the same expression.
  def views[A: Type](expr: Expr[A]): Expr[String] = Expr(
    List(
      s"sourceCode : ${expr.sourceCode.getOrElse("<no source>")}", // exactly what the user typed
      s"plainPrint : ${expr.plainPrint}",                          // the typed tree, as Scala code
      s"static type: ${Type[A].plainPrint}",                       // the type the macro was given
      s"tree type  : ${expr.tpe.plainPrint}",                      // the (possibly narrower) type of the tree
      s"position   : ${expr.position.map(_.prettyPrint).getOrElse("?")}"
    ).mkString("\n")
  )

  //         plainAST shows the tree as data (long, so it gets its own helper).
  def ast[A: Type](expr: Expr[A]): Expr[String] = Expr(expr.plainAST)

  // Step 2: Environment: facts about the compilation that is running this macro.
  def environment: Expr[String] = Expr(
    List(
      s"expanded at  : ${Environment.currentPosition.prettyPrint}",
      s"Scala version: ${Environment.currentScalaVersion}",
      s"JDK version  : ${Environment.currentJDKVersion}",
      s"platform     : ${Environment.currentPlatform}"
    ).mkString("\n")
  )

  // Step 3: summoning implicits. SummoningResult tells us WHY a search failed.
  def orderingInfo[A: Type]: Expr[String] = {
    implicit val ordA: Type[Ordering[A]] = Type.of[Ordering[A]]
    val result                           = Expr.summonImplicit[Ordering[A]]
    Expr(result.toOption match {
      case Some(found) => s"found: ${found.plainPrint}"
      case None        => s"not found, because: ${result.reason.getOrElse("?").linesIterator.next()}"
    })
  }

  // Step 4: a useful macro: `expect(a == b)` that reports the source code AND the runtime values.
  def expect(cond: Expr[Boolean]): Expr[Unit] = {
    val source = cond.sourceCode.getOrElse(cond.plainPrint)
    val where  = Environment.currentPosition.prettyPrint
    // builds the runtime check once we know the two sides of the ==
    def compare[L: Type, R: Type](left: Expr[L], right: Expr[R]): Expr[Unit] = {
      val leftSrc  = left.sourceCode.getOrElse(left.plainPrint)
      val rightSrc = right.sourceCode.getOrElse(right.plainPrint)
      // Expr.quote / Expr.splice are Hearth's versions of '{ ... } / ${ ... } (see the lesson text)
      Expr.quote {
        val l = Expr.splice(left)
        val r = Expr.splice(right)
        if (l != r)
          throw new AssertionError(
            Expr.splice(Expr(s"$where: expected $source")) +
              "\n  " + Expr.splice(Expr(leftSrc)) + " = " + l +
              "\n  " + Expr.splice(Expr(rightSrc)) + " = " + r
          )
      }
    }
    // Reading code still uses Scala's quote PATTERNS ('{ ... } inside `case`): they only inspect, never build.
    cond match {
      // Int has its own `==(Int)` method, so it needs its own pattern...
      case '{ ($left: Int) == ($right: Int) } => compare(left, right)
      // ...while every other type uses Any's `==(Any)`.
      case '{ ($left: l) == ($right: r) } => compare(left, right)
      case _                              =>
        Environment.reportInfo(s"expect: '$source' is not an ==, only the result will be reported")
        Expr.quote(
          if (!Expr.splice(cond))
            throw new AssertionError(Expr.splice(Expr(s"$where: expected $source")))
        )
    }
  }

  // Step 5: reporting. Warnings and errors point at the user's code.
  def noTodo(text: Expr[String]): Expr[String] = text.value match {
    case Some(t) if t.contains("TODO") =>
      Environment.reportErrorAndAbort(s"remove the TODO before shipping: \"$t\"", text.position.get)
    case Some(t) if t.isEmpty =>
      Environment.reportWarn("empty message", text.position.get)
      text
    case _ => text
  }

}

object ExprTools {

  def views[A: Type](expr: Expr[A])(using q: Quotes): Expr[String] = new ExprTools(q).views(expr)
  def ast[A: Type](expr: Expr[A])(using q: Quotes): Expr[String]   = new ExprTools(q).ast(expr)
  def environment(using q: Quotes): Expr[String]                   = new ExprTools(q).environment
  def orderingInfo[A: Type](using q: Quotes): Expr[String]         = new ExprTools(q).orderingInfo[A]
  def expect(cond: Expr[Boolean])(using q: Quotes): Expr[Unit]     = new ExprTools(q).expect(cond)
  def noTodo(text: Expr[String])(using q: Quotes): Expr[String]    = new ExprTools(q).noTodo(text)

}

object Tools {

  inline def views[A](inline expr: A): String     = ${ ExprTools.views('expr) }
  inline def ast[A](inline expr: A): String       = ${ ExprTools.ast('expr) }
  inline def environment: String                  = ${ ExprTools.environment }
  inline def orderingInfo[A]: String              = ${ ExprTools.orderingInfo[A] }
  inline def expect(inline cond: Boolean): Unit   = ${ ExprTools.expect('cond) }
  inline def message(inline text: String): String = ${ ExprTools.noTodo('text) }

}
