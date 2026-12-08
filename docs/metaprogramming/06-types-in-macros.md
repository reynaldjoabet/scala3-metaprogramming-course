# 06 · Types in macros: `Type[A]`, type patterns and summoning

A macro that works for *any* type needs to know, while compiling, **which** type it was called with. In Scala 3 that
information is a value of type `Type[A]`: the compile-time description of the type `A`. This lesson shows how to
print it, match on it, generate different code for different types, and look up givens for it.

**Files**

- definitions: [tutorial/macros/src/main/scala/lesson06/TypesInMacros.scala](../../tutorial/macros/src/main/scala/lesson06/TypesInMacros.scala)
- program: [tutorial/examples/src/main/scala/lesson06/Main.scala](../../tutorial/examples/src/main/scala/lesson06/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson06.lesson06"`

---

## Step 1: `[A: Type]`: asking the caller for the type

```scala
// tutorial/macros/src/main/scala/lesson06/TypesInMacros.scala
  // Step 1: Type[A] is the compile-time description of a type. `[A: Type]` asks the caller for it.
  inline def typeName[A]: String = ${ typeNameImpl[A] }

  def typeNameImpl[A: Type](using Quotes): Expr[String] = Expr(Type.show[A])
```

```scala
// tutorial/examples/src/main/scala/lesson06/Main.scala
  println(typeName[Int])
  println(typeName[Map[String, List[Option[Int]]]])
  type UserId = Long
  println(typeName[UserId])
```

**Program output**

```text
scala.Int
scala.collection.immutable.Map[scala.Predef.String, scala.collection.immutable.List[scala.Option[scala.Int]]]
UserId
```

**What happened.** `[A: Type]` is a context bound: the implementation receives a given `Type[A]`. The compiler
creates it automatically at the splice `${ typeNameImpl[A] }`. `Type.show[A]` prints the fully qualified type.
Note that the alias `UserId` is printed as written, not as `Long`. Lesson 07 shows how to *dealias* a type.

**Why `Type[A]` is required.** Generic type parameters are erased on the JVM, so a macro implementation cannot know
what `A` is unless the compiler passes it in. Using `A` inside a quote without a `Type[A]` is a compile error. Here is
a broken file compiled on its own:

```scala
import scala.quoted.*

object MissingType {
  def emptyList[A](using Quotes): Expr[List[A]] = '{ List.empty[A] }
}
```

```text
-- [E202] Staging Issue Error: MissingType.scala:4:64
4 |  def emptyList[A](using Quotes): Expr[List[A]] = '{ List.empty[A] }
  |                                                                ^
  |Reference to A within quotes requires a given scala.quoted.Type[A] in scope
```

Writing `def emptyList[A: Type](using Quotes)` fixes it.

---

## Step 2: matching on types with `'[ ... ]`

Just as `'{ ... }` patterns match code (lesson 05), `'[ ... ]` patterns match **types**. Lowercase names bind type
variables, and each comes with its own `Type`, so we can recurse:

```scala
// tutorial/macros/src/main/scala/lesson06/TypesInMacros.scala
  private def describeType[A: Type](using Quotes): String = Type.of[A] match {
    case '[Int]       => "Int"
    case '[String]    => "String"
    case '[List[t]]   => s"List of ${describeType[t]}"
    case '[Option[t]] => s"optional ${describeType[t]}"
    case '[Map[k, v]] => s"Map from ${describeType[k]} to ${describeType[v]}"
    case '[(a, b)]    => s"pair of ${describeType[a]} and ${describeType[b]}"
    case _            => s"other (${Type.show[A]})"
  }
```

```scala
// tutorial/examples/src/main/scala/lesson06/Main.scala
  println(describe[List[Option[Int]]])
  println(describe[Map[String, (Int, List[String])]])
  println(describe[Double])
```

**Program output**

```text
List of optional Int
Map from String to pair of Int and List of String
other (scala.Double)
```

**What happened.** `Type.of[A]` gets the `Type[A]` in scope as a value to match on. In `case '[List[t]]`, `t` becomes a
new type variable bound to the element type, together with a given `Type[t]`. That is why `describeType[t]` compiles:
the recursive call gets its `Type[t]` from the pattern.

---

## Step 3: generating different code per type

The same patterns can **build** code. Inside the quote `'{ List.empty[t] }`, the type `t` is usable because the
pattern provided `Type[t]`:

```scala
// tutorial/macros/src/main/scala/lesson06/TypesInMacros.scala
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
```

```scala
// tutorial/examples/src/main/scala/lesson06/Main.scala
  println(peek(empty[(Int, (String, List[Boolean]))]))
  println(peek(empty[Option[Money]]))
  typeCheckErrors("empty[Money]").foreach(e => println(s"compile error: ${e.message}"))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson06/Main.scala:22:14 
22 |  println(peek(empty[(Int, (String, List[Boolean]))]))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |expanded to:
   |(Tuple2.apply[Int, Tuple2[String, List[Boolean]]](0, Tuple2.apply[String, List[Boolean]]("", List.empty[Boolean])): Tuple2[Int, Tuple2[String, List[Boolean]]])
```

```text
-- Info: tutorial/examples/src/main/scala/lesson06/Main.scala:23:14 
23 |  println(peek(empty[Option[Money]]))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (Option.empty[Money]: Option[Money])
```

**Program output**

```text
(0,(,List()))
None
compile error: I don't know the empty value of lesson06.Money
```

**What happened.** For the nested tuple, the macro recursed into each element *type* and spliced the results into
`Tuple2.apply(...)`. The generated code is exactly what you would write by hand. (The empty string prints as nothing,
so the first output line reads `(0,(,List()))`.) For `Money`, a case class the macro does not know, the user gets a
message naming the type.

Why `result: Expr[Any]` and then `asExprOf[A]`? In each branch the compiler sees a different type (`Expr[Int]`,
`Expr[List[t]]`, ...). It cannot prove they are all `Expr[A]`, even though the pattern guarantees it. Collecting them
as `Expr[Any]` and checking once with `asExprOf[A]` is the usual idiom.

---

## Step 4: `Expr.summon`: looking up givens from a macro

```scala
// tutorial/macros/src/main/scala/lesson06/TypesInMacros.scala
  // Step 4: summoning givens from inside a macro, with our own error message when it is missing.
  inline def sortedDesc[A](xs: List[A]): List[A] = ${ sortedDescImpl('xs) }

  def sortedDescImpl[A: Type](xs: Expr[List[A]])(using Quotes): Expr[List[A]] = {
    import quotes.reflect.report
    Expr.summon[Ordering[A]] match {
      case Some(ord) => '{ $xs.sorted(using $ord.reverse) }
      case None =>
        report.errorAndAbort(
          s"sortedDesc needs an Ordering for ${Type.show[A]}. Define: given Ordering[${Type.show[A]}] = ..."
        )
    }
  }
```

```scala
// tutorial/examples/src/main/scala/lesson06/Main.scala
  println(peek(sortedDesc(List(3, 1, 2))))
  typeCheckErrors("sortedDesc(List(Money(1), Money(2)))").foreach(e => println(s"compile error: ${e.message}"))
  locally {
    given Ordering[Money] = Ordering.by(_.cents)
    println(sortedDesc(List(Money(1), Money(5), Money(3))))
  }
```

**Compiler output** for the `Int` list:

```text
-- Info: tutorial/examples/src/main/scala/lesson06/Main.scala:27:14 
27 |  println(peek(sortedDesc(List(3, 1, 2))))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          {
   |            val xs$proxy2: List[Int] = List.apply[Int](3, 1, 2)
   |
   |            (xs$proxy2.sorted[Int](Int.reverse): List[Int])
   |          }
```

**Program output**

```text
List(3, 2, 1)
compile error: sortedDesc needs an Ordering for lesson06.Money. Define: given Ordering[lesson06.Money] = ...
List(Money(5), Money(3), Money(1))
```

**What happened.**

- `Expr.summon[Ordering[A]]` runs an implicit search **at the call site**, like `summonInline` in lesson 02, but from
  inside the macro, and it returns an `Option`, so the macro decides what to do when nothing is found.
- For `Int` it found `Ordering.Int` and spliced it into the generated code (`Int.reverse` is `Ordering.Int.reverse`).
- For `Money` without an ordering, the user gets *our* message, which says exactly what to write.
- With a local given in scope, the same macro finds it. Givens are resolved where the macro is *expanded*, not where
  it is defined.

> A trap met while writing this lesson: a `given` declared *later in the same block* is already visible to earlier
> lines, because Scala definitions in a block are in scope for the whole block. Wrapping the given in `locally { ... }`
> keeps the error example above honest.

---

## Summary

| Tool | What it does |
|---|---|
| `[A: Type]` | receive the compile-time description of `A` |
| `Type.show[A]` | print a type |
| `Type.of[A]` | get the `Type[A]` in scope as a value |
| `case '[List[t]] =>` | match a type, binding `t` together with a given `Type[t]` |
| `'{ List.empty[t] }` | use a bound type inside generated code |
| `Expr.summon[T]` | implicit search at the call site, as `Option[Expr[T]]` |

`Type` patterns only match type **shapes**. To ask "is this a case class, what are its fields, what are the members of
this class, where is this code?" we need the compiler's full API: **next: [07 · Reflection](07-reflection.md)**.
