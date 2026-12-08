# 12 · Debugging, testing and pitfalls

The last lesson is about working **with** macros rather than writing new ones:

1. seeing what the compiler actually produced (Hearth's `Debug` helpers);
2. testing macros, including the compile errors they are supposed to report;
3. a list of every error met while writing this course, with its cause and its fix.

**Files**

- program: [tutorial/examples/src/main/scala/lesson12/Main.scala](../../tutorial/examples/src/main/scala/lesson12/Main.scala)
- tests: [tutorial/examples/src/test/scala/lesson12/MacroSuite.scala](../../tutorial/examples/src/test/scala/lesson12/MacroSuite.scala)
- run: `sbt --client "tutorialExamples/runMain lesson12.lesson12"`
- test: `sbt --client "tutorialExamples/test"`

The program uses a small case class and the `JsonEncoder` from lesson 11:

```scala
// tutorial/examples/src/main/scala/lesson12/Main.scala
import hearth.debug.Debug
import lesson11.JsonEncoder

final case class Point(x: Int, y: Int)
```

`hearth.debug.Debug` contains macros that work on **your** code: they leave it unchanged and report something about
it as a compiler info message. In VS Code with Metals, or in IntelliJ, info messages show up when you hover over the
code, which is where the `InIDE` in the names comes from. In a terminal build they are printed in the log, as below.

---

## Step 1: `Debug.withFinalCodeInIDE`: the code after all macros and inlining

```scala
// tutorial/examples/src/main/scala/lesson12/Main.scala
  // Step 1: Hearth's Debug helpers report what the compiler produced (hover in the IDE, or read the build log).
  val json = Debug.withFinalCodeInIDE {
    JsonEncoder.encode(Point(1, 2))
  }
  println(json)
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson12/Main.scala:10:38 
10 |  val json = Debug.withFinalCodeInIDE {
   |             ^
   |Final version of the code:
   |{
   |  val value$proxy1: lesson12.Point = lesson12.Point.apply(1, 2)
   |
   |  ("{".+("\"x\":".+(value$proxy1.x.toString()).+(",").+("\"y\":".+(value$proxy1.y.toString()))).+("}"): scala.Predef.String)
   |}
   |
11 |    JsonEncoder.encode(Point(1, 2))
12 |  }
```

**What happened.** The block is returned unchanged (so `json` is still the JSON string), and the compiler reports
the block's **final** code. `JsonEncoder.encode` was an `inline def` that called a macro, and both have been
expanded. `value$proxy1` is the `val` that inlining created for the argument `Point(1, 2)`, so that it is evaluated
only once (lesson 01 showed these proxies). This is the same idea as the `peek` helper used since lesson 04, but it is
part of Hearth and works on any block, not just one expression.

---

## Step 2: `Debug.withGivenCodeInIDE`: which given, and what is inside it?

```scala
// tutorial/examples/src/main/scala/lesson12/Main.scala
  // Step 2: which given does the compiler pick for a type, and what is its code?
  val encoder = Debug.withGivenCodeInIDE[JsonEncoder[Point]]
  println(encoder.encode(Point(5, 6)))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson12/Main.scala:16:40 
16 |  val encoder = Debug.withGivenCodeInIDE[JsonEncoder[Point]]
   |                ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |Final version of the code:
   |({
   |  final class $anon() extends lesson11.JsonEncoder[lesson12.Point] {
   |    def encode(value: lesson12.Point): java.lang.String = "{".+("\"x\":".+(value.x.toString()).+(",").+("\"y\":".+(value.y.toString()))).+("}")
   |  }
   |
   |  (new $anon(): lesson11.JsonEncoder[lesson12.Point])
   |}: lesson11.JsonEncoder[lesson12.Point])
```

**What happened.** `withGivenCodeInIDE[T]` summons a given `T`, exactly as `summon[T]` would, returns it, and
reports its code. Here it shows the anonymous class that lesson 11's `inline given derived` generated for `Point`,
with the encoding code inside `encode`. Use it when you are not sure **which** given the compiler picks: a
hand-written one, a derived one, or one from an unexpected import.

> A note on strict flags: this build uses `-Wnonunit-statement`. A bare `Debug.withGivenCodeInIDE[...]` statement,
> whose result is thrown away, only produced an "unused value" warning and no useful output. Assigning the result
> and using it, as above, fixes that.

---

## Step 3: `Debug.withInferredTypeInIDE`: what type did the compiler infer?

```scala
// tutorial/examples/src/main/scala/lesson12/Main.scala
  // Step 3: what type does the compiler infer?
  val pairs = Debug.withInferredTypeInIDE {
    List(Point(1, 2), Point(3, 4)).map(p => p.x -> Option(p.y))
  }
  println(pairs)
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson12/Main.scala:20:42 
20 |  val pairs = Debug.withInferredTypeInIDE {
   |              ^
   |Inferred type:
   |scala.collection.immutable.List[scala.Tuple2[scala.Int, scala.Option[scala.Int]]]
   |
21 |    List(Point(1, 2), Point(3, 4)).map(p => p.x -> Option(p.y))
22 |  }
```

**What happened.** The type is printed with full names, so there is no doubt about which `List` or `Option` it is.
This helps when an `inline`/`transparent inline` method returns a more precise type than you expected (lesson 01).

The program output of all three steps: the values are the same as without `Debug`.

**Program output**

```text
{"x":1,"y":2}
{"x":5,"y":6}
List((1,Some(2)), (3,Some(4)))
```

---

## Step 4: testing macros

A macro is tested in two ways:

- **What it generates**: call it and check the result. This is a normal test. The macro expands when the **test**
  is compiled, and the assertion checks the run-time value.
- **What it rejects**: `compileErrors("code")` (munit) compiles a snippet **while the test is compiled**, and returns
  the error messages as a `String`. If the snippet compiles, it returns `""`. It is munit's version of the
  `scala.compiletime.testing.typeCheckErrors` used in the lessons.

```scala
// tutorial/examples/src/test/scala/lesson12/MacroSuite.scala
class MacroSuite extends munit.FunSuite {

  test("power is unrolled and still correct") {
    assertEquals(FirstMacros.power(2.0, 10), 1024.0)
  }

  test("hex parses valid colors at compile time") {
    assertEquals(InspectingExprs.hex("#0a0b0c"), Color(10, 11, 12))
  }

  test("hex rejects invalid colors at compile time") {
    val errors = compileErrors("""lesson05.InspectingExprs.hex("#12")""")
    assert(errors.contains("'#12' is not a #rrggbb color"), errors)
  }

  test("JsonEncoder reports every unsupported field") {
    val errors = compileErrors("""
      final case class Bad(a: java.util.UUID, b: Thread)
      lesson11.JsonEncoder.encode(Bad(java.util.UUID.randomUUID(), Thread.currentThread()))
    """)
    assert(errors.contains("Bad.a: don't know how to encode java.util.UUID"), errors)
    assert(errors.contains("Bad.b: don't know how to encode java.lang.Thread"), errors)
  }

  test("JsonEncoder output") {
    assertEquals(JsonEncoder.encode(Point(1, 2)), """{"x":1,"y":2}""")
  }
}
```

**Test output** (`sbt --client "tutorialExamples/test"`)

```text
lesson12.MacroSuite:
  + power is unrolled and still correct 0.003s
  + hex parses valid colors at compile time 0.001s
  + hex rejects invalid colors at compile time 0.0s
  + JsonEncoder reports every unsupported field 0.0s
  + JsonEncoder output 0.0s
[info] passed: total 1, failed 0, errors 0, passed 1, cached 0
[info] passed: total 1, failed 0, errors 0, passed 1, cached 0
```

**What happened.**

1. munit is added only to the examples module, as a test dependency (`libraryDependencies += munit % Test` in
   `build.sbt`). The tests live there because, like any call site, they must be compiled **after** the macros.
2. The `hex` and `JsonEncoder` error tests check part of the message with `contains`. Matching the whole message
   would break when the compiler changes how it formats errors.
3. The `JsonEncoder` error test defines `Bad` **inside** the snippet. The snippet is compiled as a separate piece of
   code, so it can contain definitions.
4. The tests run in almost no time (`0.0s`). The real work was done by the compiler when it compiled the tests.

**Limits of compile-error tests.** `compileErrors` and `typeCheckErrors` only see errors reported during **type
checking**, which includes macro expansion. Errors from later compiler phases, such as the staging-level error
(pitfall 2 below), cannot be tested this way. For those, compile a separate file and look at the build output, as was
done for this course.

---

## Pitfalls: every error met while writing this course

Each entry gives the symptom, the cause, and the fix. Most were met for real while writing the lessons. The lesson
where it is shown in full is linked.

### 1. Calling a macro from the file that defines it

```scala
object SameFile {
  inline def twice(x: Int): Int = ${ twiceImpl('x) }
  def twiceImpl(x: Expr[Int])(using Quotes): Expr[Int] = '{ $x * 2 }

  def main(args: Array[String]): Unit = println(twice(21))
}
```

```text
-- Error: SameFile.scala:7:53
7 |  def main(args: Array[String]): Unit = println(twice(21))
  |                                                ^^^^^^^^^
  |        Cannot call macro method twiceImpl defined in the same source file
1 error found
```

**Cause:** to expand `twice(21)`, the compiler must **run** `twiceImpl`, which means it must already be compiled.
Code in the same file (in fact, in the same compilation run) is not compiled yet. **Fix:** put macro implementations
and their callers in different modules, compiled one after the other. That is why this build has `tutorialMacros` /
`tutorialHearth` and a separate `tutorialExamples` that depends on them. (Captured with Scala 3.9.0, compiling the
file on its own.)

### 2. Using a compiler-side value inside a quote: "wrong staging level"

`'{ n + 1 }` where `n` is a plain `Int` parameter of the macro. **Cause:** `n` exists while the macro runs (level 0),
and the quote is code for later (level 1). **Fix:** lift it first, `'{ ${ Expr(n) } + 1 }`. Shown in
[lesson 04](04-quotes-and-splices.md).

### 3. Generic type in a quote without `Type`: "requires a given scala.quoted.Type[A]"

`def emptyList[A](using Quotes) = '{ List.empty[A] }`. **Cause:** the quote must write `A` into the generated code,
and only a `Type[A]` can do that. **Fix:** `def emptyList[A: Type]`. Shown in [lesson 06](06-types-in-macros.md).

### 4. "Malformed tree" with `-Xcheck-macros`

The reflection macro built `List(3, 1, 2).reverse()`, with `()` added to a method that takes no parameter list.
**Cause:** with reflection you build trees by hand, and nothing stops you from building an invalid one. Without
`-Xcheck-macros` such a tree may crash a later compiler phase, or produce wrong bytecode. **Fix:** choose between
`Select` and `Apply` by looking at `paramSymss`. **Always** compile macro code with `-Xcheck-macros`. Shown in
[lesson 07](07-reflection.md).

### 5. `ScopeException`: native quotes inside a Hearth cake

"Expression created in a splice was used outside of that splice." **Cause:** native `${ ... }` runs with its own
nested `Quotes`, while Hearth's helpers use the cake's `Quotes`. **Fix:** inside a cake, build code with
`Expr.quote` / `Expr.splice`, and use native quotes only for **patterns**. Shown in
[lesson 10](10-hearth-case-classes-and-enums.md).

### 6. The Cross Quotes plugin breaks plain `scala.quoted` code

**Cause:** the plugin rewrites **every** `Type.of` / `Expr.quote` / `Expr.splice` in the module it is enabled for,
including lesson 06's plain `scala.quoted.Type.of`. **Fix:** enable the plugin only in the Hearth module
(`tutorialHearth`), and keep plain Scala 3 macros in their own module. See [lesson 08](08-hearth-first-steps.md).

### 7. A quote pattern that does not match `Int == Int`

`case '{ ($left: l) == ($right: r) }` matched `"a" == "b"` but not `x == 3`. **Cause:** for `Any` the pattern means
`Any.==(Any)`, but `Int` has its **own** overloaded `==(Int)` method, which is a different method. **Fix:** add a
pattern for `Int` before the generic one:

```scala
// tutorial/hearth/src/main/scala/lesson09/ExprTools.scala
      // Int has its own `==(Int)` method, so it needs its own pattern...
      case '{ ($left: Int) == ($right: Int) } => compare(left, right)
      // ...while every other type uses Any's `==(Any)`.
      case '{ ($left: l) == ($right: r) } => compare(left, right)
```

The same applies to `Long`, `Double` and the other primitives. Shown in [lesson 09](09-hearth-expressions.md).

### 8. A given defined later in a block is already visible

An example meant to show "no given `Ordering` found" found one: a `given` defined a few lines **below** it in the
same block. **Cause:** definitions in a block are in scope in the whole block. **Fix:** wrap the given in
`locally { ... }`, as lessons 06 and 11 do. See [lesson 06](06-types-in-macros.md).

### 9. `codeOf` shows folded constants

`positive(2 - 7)` reported `got: -5`, not `got: 2 - 7`. **Cause:** the compiler folds constant expressions before
`inline` code sees them. **Fix:** nothing to fix, but remember that compile-time tools see code **after** the
compiler's own simplifications. Hearth's `expr.sourceCode` (lesson 09) gives the original text. See
[lesson 02](02-compiletime-ops.md).

### 10. Hearth messages contain terminal colors

`CaseClass.parse[A]` returned a reason with ANSI color codes in it. Fine in a terminal, but unreadable in a string
you print or test. **Fix:** remove them (`replaceAll("\u001b\\[[0-9;]*m", "")`) when the text goes somewhere other
than a compiler message. See [lesson 10](10-hearth-case-classes-and-enums.md).

### 11. Strict compiler flags

This build uses `-no-indent`, `-Wnonunit-statement`, `-Wshadow:all` and `-Xcheck-macros`. Things they caught while
writing this course: code written without braces did not compile (`-no-indent`); a debug call whose result was thrown
away gave a warning (Step 2 above); in lesson 06, passing an implicit argument without `using` gave a warning, fixed by
writing `sorted(using ...)`. **Fix:** keep the strict flags on while you develop a macro. They point at mistakes in
both the macro code and the call sites.

### 12. A macro that recurses into the type it is deriving

Lesson 11's `attemptUserInstance` must ignore `JsonEncoder.derived` during its implicit search. **Cause:** otherwise
the search always finds `derived`, which is the macro itself, and the derivation never reaches its own rules.
**Fix:** `Expr.summonImplicitIgnoring(...)`. Related: recursive data types (`Tree(children: List[Tree])`) need cycle
detection, which lesson 11's encoder does not have: [lesson 13](13-recursive-types.md) adds it. See
[lesson 11](11-hearth-derivation.md).

---

## Where to go from here

- **Hearth documentation and sources**: the `hearth` project by Mateusz Kubuszok (`com.kubuszok %% hearth`) has
  guides on the topics touched here (`MIO`, `Log`, class views, Cross Quotes), and more that this course did not
  cover: method views, `ValDefsCache` for caching derived definitions (the basis for recursive types), and cross-compiling the same macro for
  Scala 2.13 and 3.
- **Scala 3 reference**: the "Metaprogramming" chapter of the Scala 3 reference (inline, compile-time operations,
  macros, reflection, TASTy inspection) is the official description of everything in lessons 01–07.
- **Exercises** that use only what you have learned:
  1. Make lesson 10's `zero` use default values when a parameter has one (`param.hasDefault`).
  2. Add a `JsonDecoder` to lesson 11: the same rules, but `parConstruct` builds the case class from parsed fields.
  3. Make `allValues` (lesson 10) use `MIO` and report **every** case that is not a singleton.
  4. Add a rule for `Map[String, B]` to the encoder, placed **before** the `Iterable` rule (a `Map` is an `Iterable`
     of pairs), and add a test for it to `MacroSuite`.

**Next: [13 · Recursive types](13-recursive-types.md)**: two advanced lessons, on recursive types and on generating
vals, classes and types. Or go back to the [course overview](README.md).
