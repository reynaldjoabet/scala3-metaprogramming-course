# 04 · Quotes and splices: your first macros

This is where real metaprogramming starts. A **macro** is a method whose implementation is ordinary Scala code that
**runs inside the compiler** and **returns code**. Scala 3 represents "code" as a typed value, `Expr[T]`, and gives
you two pieces of syntax to move between code and values:

| Syntax | Name | Meaning |
|---|---|---|
| `'{ ... }` | quote | "this code, as a value": an `Expr[T]` |
| `${ ... }` | splice | "run this compile-time code and insert the `Expr` it returns here" |
| `'x` | quote of a parameter | the code the caller passed for the inline parameter `x` |
| `$e` | short splice | insert the `Expr` `e` |

**Files**

- definitions: [tutorial/macros/src/main/scala/lesson04/FirstMacros.scala](../../tutorial/macros/src/main/scala/lesson04/FirstMacros.scala)
- program: [tutorial/examples/src/main/scala/lesson04/Main.scala](../../tutorial/examples/src/main/scala/lesson04/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson04.lesson04"`

---

## Scala expressions and their quoted types

An **expression** is a piece of Scala code with a type. Evaluating it produces a value if it completes normally.
For example, in `val answer = 6 * 7`, the expression `6 * 7` has type `Int` and evaluates to `42`. The
`val` definition binds that result to the name `answer`. In the block below, `val n = 3` defines a local
name, and the final expression `List(n, n + 1)` supplies the block's result.

A Scala expression with type `T` is represented in a macro by an instance of `scala.quoted.Expr[T]`.
Quoting an expression with `'{ ... }` captures the typed code for later use without running it.

| Scala expression | Result when evaluated | Quoted expression | Quoted type |
|---|---|---|---|
| `6 * 7` | `42` | `'{ 6 * 7 }` | `Expr[Int]` |
| `"hello"` | `"hello"` | `'{ "hello" }` | `Expr[String]` |
| `3 < 5` | `true` | `'{ 3 < 5 }` | `Expr[Boolean]` |
| `if (3 < 5) 2.5 else 0.0` | `2.5` | `'{ if (3 < 5) 2.5 else 0.0 }` | `Expr[Double]` |
| `{ val n = 3; List(n, n + 1) }` | `List(3, 4)` | `'{ val n = 3; List(n, n + 1) }` | `Expr[List[Int]]` |
| `println("hello")` | Prints `hello` and returns `()` | `'{ println("hello") }` | `Expr[Unit]` |

`println("hello")` illustrates that an expression can have a side effect and still return a value. Here the
value is `()`, the only value of type `Unit`. The same example shows why the distinction between code and
result matters in a macro:

```scala
import scala.quoted.*

def greetingCode(using Quotes): Expr[Unit] =
  '{ println("hello") }
```

`using Quotes` supplies the context needed to build the quote. Calling `greetingCode` during macro
expansion builds an `Expr[Unit]`. If that code is spliced into the program, the program prints `hello`
when it evaluates the inserted call.

## Step 1: anatomy of a macro

```scala
// tutorial/macros/src/main/scala/lesson04/FirstMacros.scala
  // Step 1: the smallest macro. `${ ... }` at the top of an inline def means
  //         "call this method INSIDE THE COMPILER and paste the code it returns here".
  inline def hello(): String = ${ helloImpl }

  def helloImpl(using Quotes): Expr[String] =
    '{ "Hello from a macro!" } // '{ ... } is a QUOTE: code as a value, of type Expr[String]
```

```scala
// tutorial/examples/src/main/scala/lesson04/Main.scala
  println(peek(hello()))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson04/Main.scala:9:14 
9 |  println(peek(hello()))
  |          ^^^^^^^^^^^^^
  |          expanded to:
  |          ("Hello from a macro!": String)
```

**Program output**

```text
Hello from a macro!
```

**What happened.** Every macro has two halves:

1. **The macro method** (`inline def hello()`): what users call. Its body is a single top-level splice
   `${ helloImpl }`.
2. **The implementation** (`def helloImpl(using Quotes): Expr[String]`): a normal method. The compiler calls it while
   compiling the call site. The `using Quotes` parameter is the compiler's API for that call: every quote, splice
   and reflection operation needs it.

`helloImpl` returns `'{ "Hello from a macro!" }`, the *code* of a string literal, and that code replaces `hello()`.

---

## Step 2: the implementation is real code running in the compiler

```scala
// tutorial/macros/src/main/scala/lesson04/FirstMacros.scala
  // Step 2: the implementation is ordinary Scala that runs while compiling.
  //         Expr(value) turns a value computed now into code that recreates it at runtime.
  inline def compilerJavaVersion(): String = ${ compilerJavaVersionImpl }

  def compilerJavaVersionImpl(using Quotes): Expr[String] = {
    val now: String = System.getProperty("java.version") // runs in the compiler's JVM
    Expr(now)                                            // becomes the literal "25.0.5"
  }
```

```scala
// tutorial/examples/src/main/scala/lesson04/Main.scala
  println(s"compiled on Java ${peek(compilerJavaVersion())}")
  println(s"running on  Java ${System.getProperty("java.version")}")
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson04/Main.scala:12:35 
12 |  println(s"compiled on Java ${peek(compilerJavaVersion())}")
   |                               ^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |                               expanded to:
   |                               ("25.0.5.1": String)
```

**Program output**

```text
compiled on Java 25.0.5.1
running on  Java 25.0.5.1
```

**What happened.** `System.getProperty` ran **once, inside the compiler**. Its result was turned into code by
`Expr(now)` (this is called *lifting* a value). The program does not ask for the version at runtime; it contains the
literal `"25.0.5.1"`. Here both versions match because sbt compiled and ran on the same JDK, but if you compiled on one
JDK and ran on another, the two lines would differ. The difference between "computed by the compiler" and "computed
by the program" is the core of macros.

`Expr(value)` works for primitives, `String`, collections, `Option`, tuples and so on, through a type class called
`ToExpr`. Lesson 05 writes one for our own type.

---

## Step 3: quote + splice: wrapping the caller's code

```scala
// tutorial/macros/src/main/scala/lesson04/FirstMacros.scala
  // Step 3: quotes and splices together. Inside a quote, `$expr` (a SPLICE) inserts another Expr.
  inline def debug(inline expr: Any): Unit = ${ debugImpl('expr) }

  def debugImpl(expr: Expr[Any])(using Quotes): Expr[Unit] = {
    val source: String = expr.show // the argument's code, as text, computed at compile time
    '{ println(${ Expr(source) } + " = " + $expr) }
  }
```

```scala
// tutorial/examples/src/main/scala/lesson04/Main.scala
  val items = List(1, 2, 3)
  debug(items.map(_ * 10).sum)
  peek(debug(items.size))
```

**Compiler output** for `debug(items.size)`:

```text
-- Info: tutorial/examples/src/main/scala/lesson04/Main.scala:18:6 
18 |  peek(debug(items.size))
   |  ^^^^^^^^^^^^^^^^^^^^^^^
   |  expanded to:
   |  (println("items.size = ".+(items.size)): Unit)
```

**Program output**

```text
items.map[scala.Int](((_$1: scala.Int) => _$1.*(10))).sum[scala.Int](scala.math.Numeric.IntIsIntegral) = 60
items.size = 3
```

**What happened.** Read `debugImpl` from the inside out:

1. `'expr` in the macro method passes the **code** of the argument (not its value) to the implementation as an
   `Expr[Any]`. For that, the parameter must be `inline`.
2. `expr.show` turns that code into text *in the compiler*.
3. The quote `'{ println(... + $expr) }` builds new code. `$expr` splices the user's original code back in, so it is
   evaluated at runtime. `${ Expr(source) }` splices in the text, as a string literal.

The first program line shows how the compiler *sees* code after type checking: every method call is explicit
(`map[scala.Int]`), lambdas get parameter names (`_$1`), and implicit arguments appear
(`scala.math.Numeric.IntIsIntegral`). Lesson 09 shows how Hearth gets the code *as the user typed it* instead.

### Levels: why you cannot mix the two worlds freely

Code in a macro lives at one of two **levels**:

- **level 0** is code that runs in the compiler (the body of `debugImpl`, and anything inside `${ ... }`),
- **level 1** is code that will be in the program (anything inside `'{ ... }`).

A value that only exists at level 0 (like `source`) can only reach level 1 through `Expr(...)`, which turns it into
code. Using it directly is an error. Here is a broken file compiled on its own:

```scala
import scala.quoted.*

object PhaseError {
  def wrong(n: Int)(using Quotes): Expr[Int] = '{ n + 1 }
}
```

```text
-- Error: PhaseError.scala:4:50
4 |  def wrong(n: Int)(using Quotes): Expr[Int] = '{ n + 1 }
  |                                                  ^
  |                           access to parameter n from wrong staging level:
  |                            - the definition is at level 0,
  |                            - but the access is at level 1.
1 error found
```

The fix is `'{ ${ Expr(n) } + 1 }`: lift the compiler-side `Int` into code first. (This error comes from a compiler
phase after type checking, so `typeCheckErrors` cannot show it. It was captured by compiling the file on its own
with Scala 3.9.0.)

---

## Step 4: talking to the user: `report`

Macros can inspect their arguments and report info, warnings and errors at the user's code.

```scala
// tutorial/macros/src/main/scala/lesson04/FirstMacros.scala
  // Step 4: talking to the user from the compiler with `quotes.reflect.report`.
  inline def checked(inline cond: Boolean): Unit = ${ checkedImpl('cond) }

  def checkedImpl(cond: Expr[Boolean])(using Quotes): Expr[Unit] = {
    import quotes.reflect.report
    cond.value match {
      case Some(true)  => report.warning("this check is always true, you can remove it", cond); '{ () }
      case Some(false) => report.errorAndAbort("this check is always false", cond)
      case None =>
        report.info(s"generating a runtime check for: ${cond.show}")
        '{ if (!$cond) throw new AssertionError(${ Expr("check failed: " + cond.show) }) }
    }
  }
```

```scala
// tutorial/examples/src/main/scala/lesson04/Main.scala
  checked(items.nonEmpty)
  checked(1 < 2)
  typeCheckErrors("checked(1 > 2)").foreach(e => println(s"compile error: ${e.message}"))
  try checked(items.isEmpty)
  catch { case e: AssertionError => println(s"runtime: ${e.getMessage}") }
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson04/Main.scala:21:9 
21 |  checked(items.nonEmpty)
   |  ^^^^^^^^^^^^^^^^^^^^^^^
   |  generating a runtime check for: items.nonEmpty
```

```text
-- Warning: tutorial/examples/src/main/scala/lesson04/Main.scala:22:10 
22 |  checked(1 < 2)
   |          ^^^^^
   |          this check is always true, you can remove it
```

```text
-- Info: tutorial/examples/src/main/scala/lesson04/Main.scala:24:13 
24 |  try checked(items.isEmpty)
   |      ^^^^^^^^^^^^^^^^^^^^^^
   |      generating a runtime check for: items.isEmpty
```

**Program output**

```text
compile error: this check is always false
runtime: check failed: items.isEmpty
```

**What happened.**

- `cond.value` asks: "is this code a constant the compiler knows?" (`Some(true)`, `Some(false)`) or not (`None`).
  Lesson 05 covers it in depth.
- `checked(1 < 2)`: the compiler had already folded `1 < 2` to `true`, so the macro emitted a **warning** pointing at
  the argument (`report.warning(msg, cond)` uses the argument's position) and generated `()`.
- `checked(1 > 2)` is a **compile error**: the program cannot be built with a check that always fails.
- `checked(items.nonEmpty)` cannot be decided while compiling, so the macro printed an **info** message and generated a
  runtime check. The last check fails at runtime with a message the compiler wrote.

`report.errorAndAbort` stops the macro immediately (it returns `Nothing`). `report.error` records an error and lets
the macro continue, so it can report several problems at once.

---

## Step 5: generating different code depending on the arguments

```scala
// tutorial/macros/src/main/scala/lesson04/FirstMacros.scala
  // Step 5: code generation that depends on a compile-time value: an unrolled power function.
  inline def power(x: Double, inline n: Int): Double = ${ powerImpl('x, 'n) }

  def powerImpl(x: Expr[Double], n: Expr[Int])(using Quotes): Expr[Double] =
    n.value match {
      case Some(k) if k >= 0 => unrolled(x, k)                    // n is a literal: unroll
      case _                 => '{ Math.pow($x, $n.toDouble) }    // n is only known at runtime
    }

  private def unrolled(x: Expr[Double], n: Int)(using Quotes): Expr[Double] =
    if (n == 0) '{ 1.0 }
    else if (n % 2 == 1) '{ $x * ${ unrolled(x, n - 1) } }
    else '{ val half = ${ unrolled(x, n / 2) }; half * half }
```

```scala
// tutorial/examples/src/main/scala/lesson04/Main.scala
  val x = 3.0
  println(peek(power(x, 4)))
  val k = 4
  println(peek(power(x, k)))
```

**Compiler output** with a literal `4`:

```text
-- Info: tutorial/examples/src/main/scala/lesson04/Main.scala:29:14 
29 |  println(peek(power(x, 4)))
   |          ^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          ({
   |            val half: Double = {
   |              val `half₂`: Double = x.*(1.0)
   |              `half₂`.*(`half₂`)
   |            }
   |            half.*(half)
   |          }: Double)
```

and with a variable `k`:

```text
-- Info: tutorial/examples/src/main/scala/lesson04/Main.scala:31:14 
31 |  println(peek(power(x, k)))
   |          ^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (Math.pow(x, k.toDouble): Double)
```

**Program output**

```text
81.0
81.0
```

**What happened.** Compare with lesson 01's inline `power`: the result is the same, but the *decision* is now ordinary
Scala code (`n.value match`, `if`/`else`, recursion over a plain `Int`) running in the compiler. Inline code can only
simplify itself; a macro can **decide** what code to write. When `n` is not a literal, the macro falls back to
`Math.pow` instead of failing.

Note that `unrolled` is a recursive *compile-time* function that builds bigger and bigger `Expr`s by splicing smaller
ones: `'{ $x * ${ unrolled(x, n - 1) } }`. Building code from pieces of code is what every macro does.

---

## Step 6: generating typed code that preserves evaluation order

`mapPair` generates code that applies a function to both elements of a pair. Its inline arguments give the
implementation the caller's expressions, including any side effects involved in building the pair or function.

```scala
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
```

The `Type` context bounds make the caller's types `A` and `B` available inside the quote. With an
`(Int, Int)` and an `Int => String`, the implementation builds an `Expr[(String, String)]`.
Lesson 06 covers `Type[T]` in detail.

```scala
val input = 10
val labels = peek(mapPair {
  println("building pair")
  (input, input + 1)
} {
  println("building converter")
  (n: Int) => s"item-$n"
})
println(labels)
```

```text
building pair
building converter
(item-10,item-11)
```

The generated `val` bindings evaluate the pair first and the converter second, once each. The generated
code then calls the same converter on the first and second elements in order. Splicing `$transform`
at both call sites would evaluate the converter expression twice. The caller's `input` inside `$pair`
still refers to the caller's `val input = 10`, even though the quote introduces a local with the same name.
This preservation of bindings is called **macro hygiene**.

In the expansion printed by `peek`, the compiler's printer shows the caller's binding as `input₂`
to distinguish it from the generated `input`. An ordinary method with by-value parameters could
implement the same operation. The macro makes the generated bindings and their evaluation order
visible at the call site.

---

## How `peek` works

You now know enough to read the helper used since lesson 01:

```scala
// tutorial/macros/src/main/scala/tools/Peek.scala
object Peek {
  inline def peek[A](inline expr: A): A = ${ peekImpl('expr) }

  private def peekImpl[A: Type](expr: Expr[A])(using Quotes): Expr[A] = {
    import quotes.reflect.*
    report.info(s"expanded to:\n${expr.asTerm.underlyingArgument.show(using Printer.TreeShortCode)}")
    expr
  }
}
```

It takes the code of its argument, prints it with `report.info`, and returns the **same** `Expr` unchanged. Because
`peek(...)` is expanded after the inline calls inside its argument, it sees the expanded code. (`asTerm`,
`underlyingArgument` and `Printer` come from the reflection API of lesson 07.)

---

## Summary

| Concept | Meaning |
|---|---|
| `inline def m(...) = ${ impl(...) }` | the macro method users call |
| `def impl(...)(using Quotes): Expr[T]` | the implementation, run by the compiler |
| `'{ code }` | code as a value (`Expr[T]`) |
| `$e` / `${ ... }` | insert an `Expr` into a quote |
| `'x` | the caller's code for the inline parameter `x` |
| `Expr(value)` | lift a compile-time value into code (via `ToExpr`) |
| `e.show` | code as text |
| `report.info/warning/error/errorAndAbort` | talk to the user, at a position |
| levels 0 / 1 | compile-time values must be lifted with `Expr(...)` before use in a quote |

So far the macros mostly wrapped their arguments. Next they will **look inside** them:
**next: [05 · Inspecting expressions](05-inspecting-expressions.md)**.
