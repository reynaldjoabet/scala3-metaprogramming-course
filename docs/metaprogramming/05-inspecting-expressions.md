# 05 · Inspecting expressions: values, patterns and varargs

In lesson 04 our macros mostly *wrapped* the caller's code. Now they will *read* it:

- get the **value** out of a literal (`"#ff8800"` → a `Color` computed by the compiler),
- recognize the **shape** of code with quote patterns (`xs.map(f).map(g)`),
- take a variable number of arguments apart (`sum(1, 2, a, 3, b)`).

**Files**

- definitions: [tutorial/macros/src/main/scala/lesson05/InspectingExprs.scala](../../tutorial/macros/src/main/scala/lesson05/InspectingExprs.scala)
- program: [tutorial/examples/src/main/scala/lesson05/Main.scala](../../tutorial/examples/src/main/scala/lesson05/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson05.lesson05"`

---

## Step 1: `.value`: is this code a known constant?

```scala
// tutorial/macros/src/main/scala/lesson05/InspectingExprs.scala
  // Step 1: `.value` reads a literal out of an Expr (Some) or gives None when it is not a literal.
  inline def describeLiteral(inline n: Int): String = ${ describeLiteralImpl('n) }

  def describeLiteralImpl(n: Expr[Int])(using Quotes): Expr[String] = n.value match {
    case Some(v) => Expr(s"literal $v, known while compiling")
    case None    => Expr(s"not a literal: ${n.show}")
  }
```

```scala
// tutorial/examples/src/main/scala/lesson05/Main.scala
  val n = 7
  println(describeLiteral(42))
  println(describeLiteral(n * 2))
```

**Program output**

```text
literal 42, known while compiling
not a literal: n.*(2)
```

**What happened.** `n.value` returns `Some(42)` when the code is a literal the compiler can read, and `None`
otherwise. `n * 2` depends on a runtime variable, so the macro can only describe its *code*. (The compiler does not
track that `n` is `7`: only literals and constant-folded expressions count.)

---

## Step 2: `FromExpr` / `ToExpr`: compile-time validation of a literal

`.value` works through a type class, `FromExpr[T]`, which knows how to read a `T` out of code. Its opposite,
`ToExpr[T]`, knows how to turn a `T` into code, and is what `Expr(value)` uses. Scala provides both for primitives,
strings, collections and so on. Here is a pair for our own `Color`:

```scala
// tutorial/macros/src/main/scala/lesson05/InspectingExprs.scala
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
      case _                                                     => None
    }
  }
}
```

The `hex` macro parses a color string **in the compiler**, and rejects invalid ones as compile errors:

```scala
// tutorial/macros/src/main/scala/lesson05/InspectingExprs.scala
  inline def hex(inline s: String): Color = ${ hexImpl('s) }

  def hexImpl(s: Expr[String])(using Quotes): Expr[Color] = {
    import quotes.reflect.report
    val text = s.valueOrAbort // aborts with a standard error if the user passed a non-literal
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
```

```scala
// tutorial/examples/src/main/scala/lesson05/Main.scala
  println(peek(hex("#ff8800")))
  typeCheckErrors("""hex("orange")""").foreach(e => println(s"compile error: ${e.message}"))
  val userInput = "#000000"
  typeCheckErrors("hex(userInput)").foreach(e => println(s"compile error: ${e.message}"))
  println(brightness(Color(30, 60, 90)))
  println(brightness {
    println("building color")
    Color(n, n, n)
  })
```

**Compiler output** for `hex("#ff8800")`:

```text
-- Info: tutorial/examples/src/main/scala/lesson05/Main.scala:15:14
15 |  println(peek(hex("#ff8800")))
   |          ^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (Color.apply(255, 136, 0): Color)
```

**Program output**

```text
Color(255,136,0)
compile error: 'orange' is not a #rrggbb color
compile error: Expected a known value. 

The value of: userInput
could not be extracted using scala.quoted.FromExpr$PrimitiveFromExpr@6eac33a2
compile time: 60
building color
runtime: 7
```

**What happened.**

- `hex("#ff8800")`: the regex ran in the compiler and `Expr(Color(255, 136, 0))` used our `ToExpr` to write
  `Color.apply(255, 136, 0)`. At runtime there is no parsing at all.
- `hex("orange")`: our own error, pointing at the argument.
- `hex(userInput)`: `valueOrAbort` gives a standard error when the argument is not a literal. (The
  `PrimitiveFromExpr@5482b673` in the message is the default `toString` of Scala's built-in `FromExpr`; the number
  changes from run to run.) This is the honest limit of compile-time validation: it only works for values written in
  the source.
- `brightness(Color(30, 60, 90))`: our `FromExpr` matched the constructor call (see Step 3 for how that `case` works),
  so the average was computed by the compiler. The block with `println` falls back to runtime code.
  The generated `val color` evaluates that block once. Splicing `$c` separately for each channel
  would evaluate it three times.

This "validated literal" technique is how libraries check SQL, regexes, JSON or URLs at compile time.

---

## Step 3: quote patterns: matching on the shape of code

A quote can also be used as a **pattern**. Inside it, `$x` binds a sub-expression, and lowercase type names (`t`, `u`,
`v`) bind types:

```scala
// tutorial/macros/src/main/scala/lesson05/InspectingExprs.scala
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
```

```scala
// tutorial/examples/src/main/scala/lesson05/Main.scala
  val xs = List(1, 2, 3)
  println(peek(optimize(xs.map(_ + 1).map(_ * 10))))
  println(peek(optimize(n * 1)))
  println(peek(optimize(n * 2)))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson05/Main.scala:27:14
27 |  println(peek(optimize(xs.map(_ + 1).map(_ * 10))))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (xs.map[Int](((x: Int) => {
   |            val _$2: Int = x.+(1)
   |            _$2.*(10)
   |          })): List[Int])
```

```text
-- Info: tutorial/examples/src/main/scala/lesson05/Main.scala:28:14
28 |  println(peek(optimize(n * 1)))
   |          ^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (n: Int)
```

```text
-- Info: tutorial/examples/src/main/scala/lesson05/Main.scala:29:14
29 |  println(peek(optimize(n * 2)))
   |          ^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (n.*(2): Int)
```

**Program output**

```text
List(20, 30, 40)
7
14
```

**What happened.**

1. `xs.map(_ + 1).map(_ * 10)` matched the first pattern, binding `xs`, `f = _ + 1` and `g = _ * 10` (and the types
   `t`, `u`, `v` = `Int`). The macro rewrote it into **one** `map` call.
2. `Expr.betaReduce` turns `((y: Int) => y + 1)(x)` into `x + 1`, so the result contains no lambda calls, just the
   inlined body.
3. `n * 1` became `n`, and `n * 2` matched nothing and was returned unchanged.

`.asExprOf[A]` is needed because, inside the `case`, the compiler only knows the rewritten code is a `List[v]`, while
the method must return an `Expr[A]`. `asExprOf` checks at compile time that the types really match.

> This is a toy optimizer. Real ones must be careful: `f` and `g` could have side effects whose order changes after
> fusion. It shows the mechanism, not a production rule.

---

## Step 4: `Varargs`: taking `xs: Int*` apart

```scala
// tutorial/macros/src/main/scala/lesson05/InspectingExprs.scala
  // Step 4: Varargs. Fold every literal argument at compile time, keep the others for runtime.
  inline def sum(inline xs: Int*): Int = ${ sumImpl('xs) }

  def sumImpl(xs: Expr[Seq[Int]])(using Quotes): Expr[Int] = xs match {
    case Varargs(args) =>
      val constant: Int        = args.flatMap(_.value).sum
      val dynamic: Seq[Expr[Int]] = args.filter(_.value.isEmpty)
      dynamic.foldLeft(Expr(constant))((acc, e) => '{ $acc + $e })
    case _ => '{ $xs.sum } // called with `someSeq*`: nothing to inspect
  }
```

```scala
// tutorial/examples/src/main/scala/lesson05/Main.scala
  val a = 100
  val b = 1000
  println(peek(sum(1, 2, a, 3, b)))
  println(peek(sum(List(4, 5, 6)*)))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson05/Main.scala:34:14
34 |  println(peek(sum(1, 2, a, 3, b)))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (6.+(a).+(b): Int)
```

```text
-- Info: tutorial/examples/src/main/scala/lesson05/Main.scala:35:14
35 |  println(peek(sum(List(4, 5, 6)*)))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (List.apply[Int](4, 5, 6): _*.sum[Int](IntIsIntegral): Int)
```

**Program output**

```text
1106
15
```

**What happened.** `Varargs(args)` splits a varargs argument into one `Expr` per argument. The macro added the
literals `1 + 2 + 3 = 6` itself and generated `6 + a + b`. When the caller passes a whole sequence (`List(...)*`),
there are no separate arguments to inspect, so `Varargs` does not match and the macro generates `.sum` at runtime.

---

## Step 5: generating short-circuiting code from varargs

`anyOf` accepts individual conditions and generates a chain of `||` expressions. Each condition is
inspected at compile time, and dynamic conditions run from left to right until one returns `true`.

```scala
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
```

The compiler builds the chain from right to left so each condition can wrap the code for the
remaining conditions. A known `false` contributes nothing. A known `true` discards the remaining
code while keeping earlier dynamic conditions, which may have side effects.

```scala
def probe(label: String, result: Boolean): Boolean = {
  println(label)
  result
}
println(peek(anyOf(false, probe("first", false), true, probe("skipped", true))))
println(peek(anyOf(probe("already true", true), probe("also skipped", false))))
```

```text
first
true
already true
true
```

The first call drops `probe("skipped", true)` during expansion because it follows a known `true`.
The second call keeps both probes in the generated code. At runtime, `||` skips the second probe
when the first returns `true`. A spread such as `anyOf(conditions*)` gets a compile-time error
because its sequence expression does not expose individual conditions to `Varargs`.

---

## Summary

| Tool | What it does |
|---|---|
| `e.value` / `e.valueOrAbort` | read a constant out of code (`Option` / error) |
| `FromExpr[T]` | teach `.value` and `Expr(x)` patterns to read your type |
| `ToExpr[T]` | teach `Expr(value)` to write your type as code |
| `case '{ ... $x ... }` | match code by shape, binding sub-expressions |
| `case '{ ($x: List[t]) ... }` | also bind **types** (lowercase names) |
| `Expr.betaReduce` | simplify `(x => body)(arg)` into `body[x := arg]` |
| `Varargs(args)` | one `Expr` per vararg argument |
| `e.asExprOf[A]` | re-type an `Expr`, checked by the compiler |

Every pattern so far named concrete types. Next: macros that work for **any** type, by reasoning about `Type[A]`:
**next: [06 · Types in macros](06-types-in-macros.md)**.
