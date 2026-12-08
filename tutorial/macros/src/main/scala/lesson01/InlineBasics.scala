package lesson01

object InlineBasics {

  // Step 1: an inline method. Every call is replaced by the method's body.
  inline def double(x: Int): Int = x * 2

  // Step 2: an inline val is a compile-time constant: uses are replaced by the value.
  inline val Debug = false

  // `inline if` is checked at compile time. With Debug = false the println is deleted from the program.
  inline def debugLog(inline msg: String): Unit =
    inline if (Debug) println(s"[debug] $msg")

  // Step 3: normal parameter vs inline parameter.
  def noisy(n: Int): Int = { println(s"  evaluating noisy($n)"); n }

  // `x` is evaluated ONCE, stored in a val, then the val is used twice.
  inline def twiceNormal(x: Int): Int = x + x
  // `inline x` pastes the argument's code at every use: it is evaluated TWICE.
  inline def twiceInline(inline x: Int): Int = x + x

  // Step 4: `inline if` on an inline parameter. The condition must be known at compile time.
  inline def sign(inline n: Int): String =
    inline if (n > 0) "positive"
    else inline if (n < 0) "negative"
    else "zero"

  // Step 5: `inline match` picks a branch using the STATIC type of the argument.
  inline def kind(inline x: Any): String = inline x match {
    case _: Int    => "an Int"
    case _: String => "a String"
    case _         => "something else"
  }

  // Step 6: `transparent inline` lets the call site see the more precise type of the result.
  inline def pickOpaque(inline b: Boolean): Any              = inline if (b) 42 else "forty-two"
  inline transparent def pickPrecise(inline b: Boolean): Any = inline if (b) 42 else "forty-two"

  // Step 7: recursion. The compiler unrolls it because `n` is known at compile time.
  inline def power(x: Double, inline n: Int): Double =
    inline if (n == 0) 1.0
    else inline if (n % 2 == 1) x * power(x, n - 1)
    else { val half = power(x, n / 2); half * half }

}
