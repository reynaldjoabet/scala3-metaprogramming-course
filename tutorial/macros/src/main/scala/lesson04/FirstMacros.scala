package lesson04

import scala.quoted.*

object FirstMacros {

  // Step 1: the smallest macro. `${ ... }` at the top of an inline def means
  //         "call this method INSIDE THE COMPILER and paste the code it returns here".
  inline def hello(): String = ${ helloImpl }

  def helloImpl(using Quotes): Expr[String] =
    '{ "Hello from a macro!" } // '{ ... } is a QUOTE: code as a value, of type Expr[String]

  // Step 2: the implementation is ordinary Scala that runs while compiling.
  //         Expr(value) turns a value computed now into code that recreates it at runtime.
  inline def compilerJavaVersion(): String = ${ compilerJavaVersionImpl }

  def compilerJavaVersionImpl(using Quotes): Expr[String] = {
    val now: String = System.getProperty("java.version") // runs in the compiler's JVM
    Expr(now) // becomes the literal "25.0.5"
  }

  // Step 3: quotes and splices together. Inside a quote, `$expr` (a SPLICE) inserts another Expr.
  inline def debug(inline expr: Any): Unit = ${ debugImpl('expr) }

  def debugImpl(expr: Expr[Any])(using Quotes): Expr[Unit] = {
    val source: String = expr.show // the argument's code, as text, computed at compile time
    '{ println(${ Expr(source) } + " = " + $expr) }
  }

  // Step 4: talking to the user from the compiler with `quotes.reflect.report`.
  inline def checked(inline cond: Boolean): Unit = ${ checkedImpl('cond) }

  def checkedImpl(cond: Expr[Boolean])(using Quotes): Expr[Unit] = {
    import quotes.reflect.report
    cond.value match {
      case Some(true) =>
        report.warning("this check is always true, you can remove it", cond); '{ () }
      case Some(false) => report.errorAndAbort("this check is always false", cond)
      case None        =>
        report.info(s"generating a runtime check for: ${cond.show}")
        '{ if (! $cond) throw new AssertionError(${ Expr("check failed: " + cond.show) }) }
    }
  }

  // Step 5: code generation that depends on a compile-time value: an unrolled power function.
  inline def power(x: Double, inline n: Int): Double = ${ powerImpl('x, 'n) }

  def powerImpl(x: Expr[Double], n: Expr[Int])(using Quotes): Expr[Double] =
    n.value match {
      case Some(k) if k >= 0 => unrolled(x, k)                 // n is a literal: unroll
      case _                 => '{ Math.pow($x, $n.toDouble) } // n is only known at runtime
    }

  private def unrolled(x: Expr[Double], n: Int)(using Quotes): Expr[Double] =
    if (n == 0) '{ 1.0 }
    else if (n % 2 == 1) '{ $x * ${ unrolled(x, n - 1) } }
    else '{ val half = ${ unrolled(x, n / 2) }; half * half }

  inline def mapPair[A, B](inline pair: (A, A))(inline transform: A => B): (B, B) =
    ${ mapPairImpl[A, B]('pair, 'transform) }

  private def mapPairImpl[A: Type, B: Type](
      pair: Expr[(A, A)],
      transform: Expr[A => B]
  )(using Quotes): Expr[(B, B)] =
    '{
      val input = $pair
      val convert = $transform
      (convert(input._1), convert(input._2))
    }

}
