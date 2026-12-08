# 01 · `inline`: let the compiler copy code for you

`inline` is the gentlest form of metaprogramming in Scala 3. It does not let you run arbitrary code in the compiler
yet, but it changes **where** code ends up: an inline method's body is copied into every place that calls it, and
then simplified using whatever the compiler knows at that place.

**Files**

- definitions: [tutorial/macros/src/main/scala/lesson01/InlineBasics.scala](../../tutorial/macros/src/main/scala/lesson01/InlineBasics.scala)
- program: [tutorial/examples/src/main/scala/lesson01/Main.scala](../../tutorial/examples/src/main/scala/lesson01/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson01.lesson01"`

Every step below shows the definition, the call, what the compiler produced (via `peek`, see the
[README](README.md#the-peek-helper)) and what the program printed.

---

## Step 1: an inline method is copied into the call site

```scala
// tutorial/macros/src/main/scala/lesson01/InlineBasics.scala
  // Step 1: an inline method. Every call is replaced by the method's body.
  inline def double(x: Int): Int = x * 2
```

```scala
// tutorial/examples/src/main/scala/lesson01/Main.scala
  val n = 21
  println(peek(double(n)))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson01/Main.scala:10:14 
10 |  println(peek(double(n)))
   |          ^^^^^^^^^^^^^^^
   |          expanded to:
   |          (n.*(2): Int)
```

**Program output**

```text
42
```

**What happened.** There is no call to `double` left in the program. The compiler replaced `double(n)` with the
body `x * 2`, with `x` replaced by `n`. (`n.*(2)` is simply how the compiler prints `n * 2`: in Scala, `*` is a
method.) At runtime there is no method call and no stack frame, just a multiplication.

This is the key mental shift for this whole course: **the code you write at the call site is not necessarily the code
that runs.** The compiler is allowed to rewrite it, and with `inline` you decide how.

---

## Step 2: `inline val` and `inline if`: code that disappears

```scala
// tutorial/macros/src/main/scala/lesson01/InlineBasics.scala
  // Step 2: an inline val is a compile-time constant: uses are replaced by the value.
  inline val Debug = false

  // `inline if` is checked at compile time. With Debug = false the println is deleted from the program.
  inline def debugLog(inline msg: String): Unit =
    inline if (Debug) println(s"[debug] $msg")
```

```scala
// tutorial/examples/src/main/scala/lesson01/Main.scala
  peek(debugLog("this is removed at compile time"))
  println("debugLog produced no output")
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson01/Main.scala:13:6 
13 |  peek(debugLog("this is removed at compile time"))
   |  ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |  expanded to:
   |  ((): Unit)
```

**Program output**

```text
debugLog produced no output
```

**What happened.**

1. `inline val Debug = false` is a constant the compiler knows. Every use of `Debug` is replaced by `false`.
2. `inline if (Debug)` *must* be decided by the compiler. It becomes `inline if (false)`, so the compiler keeps the
   (missing) `else` branch, which is `()`.
3. The whole `println(...)`, including building the string, is gone from the program. That is why logging libraries
   use this trick: disabled log calls cost nothing at runtime.

---

## Step 3: normal parameters vs `inline` parameters

This is the step people most often get wrong, so look at the evaluation count carefully.

```scala
// tutorial/macros/src/main/scala/lesson01/InlineBasics.scala
  // Step 3: normal parameter vs inline parameter.
  def noisy(n: Int): Int = { println(s"  evaluating noisy($n)"); n }

  // `x` is evaluated ONCE, stored in a val, then the val is used twice.
  inline def twiceNormal(x: Int): Int = x + x
  // `inline x` pastes the argument's code at every use: it is evaluated TWICE.
  inline def twiceInline(inline x: Int): Int = x + x
```

```scala
// tutorial/examples/src/main/scala/lesson01/Main.scala
  println(s"twiceNormal = ${peek(twiceNormal(noisy(5)))}")
  println(s"twiceInline = ${peek(twiceInline(noisy(5)))}")
```

**Compiler output** for `twiceNormal`:

```text
-- Info: tutorial/examples/src/main/scala/lesson01/Main.scala:17:32 
17 |  println(s"twiceNormal = ${peek(twiceNormal(noisy(5)))}")
   |                            ^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |                            expanded to:
   |                            {
   |                              val x$proxy1: Int = noisy(5)
   |
   |                              (x$proxy1.+(x$proxy1): Int)
   |                            }
```

and for `twiceInline`:

```text
-- Info: tutorial/examples/src/main/scala/lesson01/Main.scala:18:32 
18 |  println(s"twiceInline = ${peek(twiceInline(noisy(5)))}")
   |                            ^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |                            expanded to:
   |                            (noisy(5).+(noisy(5)): Int)
```

**Program output**

```text
  evaluating noisy(5)
twiceNormal = 10
  evaluating noisy(5)
  evaluating noisy(5)
twiceInline = 10
```

**What happened.**

- With a **normal** parameter of an inline method, the compiler keeps normal Scala semantics: the argument is
  evaluated once. It does this by creating a `val` (`x$proxy1`) holding the argument and using that `val`.
- With an **`inline` parameter**, the argument's *code* is pasted wherever the parameter is used, like a macro in C.
  `noisy(5)` therefore runs twice. This is powerful (it is how the compiler can look *inside* the argument, as the next
  steps and all the macro lessons do), but if the argument has side effects you must use it only once.

**Rule of thumb:** use `inline` parameters when the compiler needs to *see* the argument (to check it's a constant or
to inspect its shape). Otherwise keep normal parameters.

---

## Step 4: `inline if` on a parameter: decisions made at compile time

```scala
// tutorial/macros/src/main/scala/lesson01/InlineBasics.scala
  // Step 4: `inline if` on an inline parameter. The condition must be known at compile time.
  inline def sign(inline n: Int): String =
    inline if (n > 0) "positive"
    else inline if (n < 0) "negative"
    else "zero"
```

```scala
// tutorial/examples/src/main/scala/lesson01/Main.scala
  println(peek(sign(10)))
  println(sign(-3))
  println(sign(0))
  val runtimeValue = scala.util.Random.nextInt()
  typeCheckErrors("sign(runtimeValue)").foreach(e => println(s"compile error: ${e.message}"))
```

**Compiler output** for `sign(10)`:

```text
-- Info: tutorial/examples/src/main/scala/lesson01/Main.scala:21:14 
21 |  println(peek(sign(10)))
   |          ^^^^^^^^^^^^^^
   |          expanded to:
   |          ("positive": String)
```

**Program output**

```text
positive
negative
zero
compile error: Cannot reduce `inline if` because its condition is not a constant value: runtimeValue > 0
```

**What happened.**

- `sign(10)` became the literal `"positive"`: the comparison `10 > 0` was done by the compiler.
- `sign(runtimeValue)` does **not compile**, because `inline if` refuses conditions that are only known at runtime.
  The last line is the compiler's real error message.

> **About `typeCheckErrors`.** `scala.compiletime.testing.typeCheckErrors("code")` compiles the string `code` at
> compile time and returns the errors as a list. It is how this course shows you *real compile errors* without breaking
> the build. Note that it only runs the type checker; lesson 04 shows an error it cannot catch.

---

## Step 5: `inline match`: choosing a branch by static type

```scala
// tutorial/macros/src/main/scala/lesson01/InlineBasics.scala
  // Step 5: `inline match` picks a branch using the STATIC type of the argument.
  inline def kind(inline x: Any): String = inline x match {
    case _: Int    => "an Int"
    case _: String => "a String"
    case _         => "something else"
  }
```

```scala
// tutorial/examples/src/main/scala/lesson01/Main.scala
  println(kind(1))
  println(kind("hi"))
  println(kind(2.5))
  val hidden: Any = 1
  println(kind(hidden))
```

**Program output**

```text
an Int
a String
something else
something else
```

**What happened.** The compiler picks the branch from the type it *sees* at the call site, not the runtime value.
`hidden` holds an `Int` at runtime, but its declared type is `Any`, so the compiler chose `"something else"`. This
difference between the static (compile-time) type and the dynamic (runtime) value comes back in every lesson.

---

## Step 6: `transparent inline`: a more precise result type

```scala
// tutorial/macros/src/main/scala/lesson01/InlineBasics.scala
  // Step 6: `transparent inline` lets the call site see the more precise type of the result.
  inline def pickOpaque(inline b: Boolean): Any             = inline if (b) 42 else "forty-two"
  transparent inline def pickPrecise(inline b: Boolean): Any = inline if (b) 42 else "forty-two"
```

```scala
// tutorial/examples/src/main/scala/lesson01/Main.scala
  val a = pickOpaque(true)
  val b = pickPrecise(true)
  println(s"pickOpaque(true)  = $a")
  println(s"pickPrecise(true) = $b, plus one = ${b + 1}")
  typeCheckErrors("pickOpaque(true) + 1").foreach(e => println(s"compile error: ${e.message}"))
```

**Program output**

```text
pickOpaque(true)  = 42
pickPrecise(true) = 42, plus one = 43
compile error: value + is not a member of Any
```

**What happened.** Both methods return `42` at runtime, but:

- `pickOpaque(true)` has the declared type `Any`, so `+ 1` is rejected.
- `pickPrecise(true)` is `transparent`: after inlining, the call site sees the type of the expanded code, `Int`.
  So `b + 1` compiles.

`transparent` is how a single method can return different types depending on its arguments. Lesson 07 uses it for a
macro that calls a method chosen by name.

---

## Step 7: compile-time recursion

```scala
// tutorial/macros/src/main/scala/lesson01/InlineBasics.scala
  // Step 7: recursion. The compiler unrolls it because `n` is known at compile time.
  inline def power(x: Double, inline n: Int): Double =
    inline if (n == 0) 1.0
    else inline if (n % 2 == 1) x * power(x, n - 1)
    else { val half = power(x, n / 2); half * half }
```

```scala
// tutorial/examples/src/main/scala/lesson01/Main.scala
  val x = 2.0
  println(peek(power(x, 5)))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson01/Main.scala:43:14 
43 |  println(peek(power(x, 5)))
   |          ^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (x.*(({
   |            val half: Double = ({
   |              val `half₂`: Double = (x.*((1.0: Double)): Double)
   |              `half₂`.*(`half₂`)
   |            }: Double)
   |            half.*(half)
   |          }: Double)): Double)
```

**Program output**

```text
32.0
```

**What happened.** `power(x, 5)` was unrolled by the compiler, one level per recursive call:
`x * power(x, 4)` → `x * (half*half where half = power(x, 2))` → ... until `n == 0` gave `1.0`. The result is
straight-line code with only three multiplications and no loop. (The `half₂` names are the compiler keeping the
nested `val half`s apart. This is called *hygiene*.)

The build sets `-Xmax-inlines:64`, which limits how deep inlining can go. That protects you from inline recursion
that never ends.

---

## Summary

| Feature | What the compiler does |
|---|---|
| `inline def` | copies the body into each call site |
| `inline val` | replaces uses with the constant |
| normal parameter of an inline method | evaluates the argument once into a `val` |
| `inline` parameter | pastes the argument's code at each use (may evaluate several times) |
| `inline if` | picks a branch at compile time; compile error if the condition is not constant |
| `inline match` | picks a branch from the **static** type |
| `transparent inline` | the call site sees the precise type of the expanded code |

`inline` can only *copy and simplify* code. To compute with types, look up givens and raise your own errors, you need
`scala.compiletime`: **next: [02 · scala.compiletime](02-compiletime-ops.md)**.
