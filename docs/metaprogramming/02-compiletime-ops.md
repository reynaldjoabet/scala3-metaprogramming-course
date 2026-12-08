# 02 · `scala.compiletime`: computing with types

Lesson 01 showed that `inline` copies code and simplifies it. The `scala.compiletime` package adds a set of
**built-in compile-time operations** you can call inside inline methods: turn types into values, branch on types,
look up givens at the call site, and produce your own compile errors. No macros yet. Everything here is still
"just" `inline`.

**Files**

- definitions: [tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala](../../tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala)
- program: [tutorial/examples/src/main/scala/lesson02/Main.scala](../../tutorial/examples/src/main/scala/lesson02/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson02.lesson02"`

**Background: literal types.** In Scala 3, `42` is not only a value, it is also a *type*: the type whose only value is
`42`. So `val x: 42 = 42` compiles, and `"hello"` is a type too. These *literal* (or *singleton*) types are how
information travels through the type system, and `scala.compiletime` lets you get it back out as values.

---

## Step 1: `constValue`: from a literal type to a value

```scala
// tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala
  // Step 1: constValue turns a literal TYPE into a VALUE.
  inline def valueOf_[N]: N = constValue[N]
```

```scala
// tutorial/examples/src/main/scala/lesson02/Main.scala
  println(valueOf_[42])
  println(valueOf_["hello"])
  println(peek(valueOf_[2 + 3]))
```

**Compiler output** for `valueOf_[2 + 3]`:

```text
-- Info: tutorial/examples/src/main/scala/lesson02/Main.scala:12:14 
12 |  println(peek(valueOf_[2 + 3]))
   |          ^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          5
```

**Program output**

```text
42
hello
5
```

**What happened.** `valueOf_[42]` passes **no value at all**, only a type. `constValue[N]` reads the literal out of
the type. In the third call the type is `2 + 3`: the `+` here is a *type-level* operator from
`scala.compiletime.ops.int`, so the type `2 + 3` *is* the type `5`, and the generated code is just `5`.
`constValue` fails to compile if `N` is not a literal type.

---

## Step 2: `erasedValue` + `inline match`: branching on types

You can't `match` on a type directly, because a match needs a value. `erasedValue[A]` *pretends* to be a value of type
`A`. It is only allowed where the compiler will remove it again, such as the scrutinee of an `inline match`.

```scala
// tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala
  // Step 2: erasedValue[A] pretends to be a value of type A, so `inline match` can branch on TYPES.
  //         It can only be used in a position the compiler removes (here: the scrutinee of an inline match).
  inline def typeName[A]: String = inline erasedValue[A] match {
    case _: Int     => "Int"
    case _: String  => "String"
    case _: Boolean => "Boolean"
    case _          => "unknown"
  }

  //         The same trick recurses over a tuple TYPE: one call per element, all at compile time.
  inline def typeNames[T <: Tuple]: List[String] = inline erasedValue[T] match {
    case _: EmptyTuple => Nil
    case _: (h *: t)   => typeName[h] :: typeNames[t]
  }
```

```scala
// tutorial/examples/src/main/scala/lesson02/Main.scala
  println(peek(typeName[String]))
  println(peek(typeNames[(Int, String, Boolean, Double)]))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson02/Main.scala:15:14 
15 |  println(peek(typeName[String]))
   |          ^^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          ("String": String)
```

```text
-- Info: tutorial/examples/src/main/scala/lesson02/Main.scala:16:14 
16 |  println(peek(typeNames[(Int, String, Boolean, Double)]))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          ({
   |            val elem$1: String = ("Int": String)
   |
   |            ({
   |              val `elem$1₂`: String = ("String": String)
   |
   |              ({
   |                val `elem$1₃`: String = ("Boolean": String)
   |
   |                ({
   |                  val `elem$1₄`: String = ("unknown": String)
   |
   |                  (Nil: List[String]).::[String](`elem$1₄`)
   |                }: List[String]).::[String](`elem$1₃`)
   |              }: List[String]).::[String](`elem$1₂`)
   |            }: List[String]).::[String](elem$1)
   |          }: List[String])
```

**Program output**

```text
String
List(Int, String, Boolean, unknown)
```

**What happened.**

- `typeName[String]` compiled down to the literal `"String"`.
- For the tuple, the type `(Int, String, Boolean, Double)` is really `Int *: String *: Boolean *: Double *: EmptyTuple`.
  The pattern `h *: t` splits off the head type `h` and the tail type `t`, and `typeNames[t]` recurses. The compiler
  unrolled the recursion into four `::` calls: no loop and no reflection, just a list built from literals.

This "recurse over a tuple of types" pattern is the engine of type class derivation, which lesson 03 uses.

---

## Step 3: `summonInline`: find a given at the call site

```scala
// tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala
  // Step 3: summonInline looks for a given at the CALL SITE, after inlining, when A is concrete.
  inline def maxOf[A](xs: List[A]): A = xs.max(using summonInline[Ordering[A]])
```

```scala
// tutorial/examples/src/main/scala/lesson02/Main.scala
  println(maxOf(List(3, 9, 4)))
  println(maxOf(List("pear", "apple")))
  typeCheckErrors("maxOf(List(new Object))").foreach(e => println(s"compile error: ${e.message}"))
```

**Program output**

```text
9
pear
compile error: No given instance of type Ordering[Object] was found.
I found:

    scala.math.Ordering.ordered[Object](
      /* missing */summon[scala.math.Ordering.AsComparable[Object]])

But no implicit values were found that match type scala.math.Ordering.AsComparable[Object].

The following import might make progress towards fixing the problem:

  import scala.math.Ordered.orderingToOrdered
```

**What happened.** Inside the definition of `maxOf`, `A` is unknown, so no `Ordering[A]` can be found there. With a
normal `summon[Ordering[A]]` this would not even compile. `summonInline` **delays the search** until the method has
been inlined at a call site, where `A` is `Int` or `String`. For `Object` there is no ordering, and the error is
reported at the call site, which is where the user can fix it.

---

## Step 4: `summonFrom`: "use this given if there is one"

```scala
// tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala
/** A tiny type class used in this lesson. */
trait Show[A] { def show(a: A): String }
object Show {
  given Show[Int] = (a: Int) => s"Int($a)"
}
```

```scala
// tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala
  // Step 4: summonFrom tries givens in order and picks the first branch that can be satisfied.
  inline def render[A](a: A): String = summonFrom {
    case s: Show[A]     => s"via Show: ${s.show(a)}"
    case _: Ordering[A] => s"no Show, but orderable: $a"
    case _              => s"fallback toString: $a"
  }
```

```scala
// tutorial/examples/src/main/scala/lesson02/Main.scala
  println(render(7))
  println(render("text"))
  println(render(new Object { override def toString = "an object" }))
```

**Program output**

```text
via Show: Int(7)
no Show, but orderable: text
fallback toString: an object
```

**What happened.** Each `case s: Show[A]` is an implicit search, not a runtime type test. The compiler tries them in
order: `Int` has a `Show`, `String` has no `Show` but has an `Ordering`, and the anonymous object has neither. Only the
chosen branch ends up in the program.

---

## Step 5: `error` and `codeOf`: your own compile errors

```scala
// tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala
  // Step 5: error + codeOf produce YOUR OWN compile errors, quoting the user's code.
  inline def positive(inline n: Int): Int =
    inline if (n <= 0) error("expected a positive literal, got: " + codeOf(n))
    else n
```

```scala
// tutorial/examples/src/main/scala/lesson02/Main.scala
  println(positive(5))
  typeCheckErrors("positive(-1)").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("positive(2 - 7)").foreach(e => println(s"compile error: ${e.message}"))
```

**Program output**

```text
5
compile error: expected a positive literal, got: -1
compile error: expected a positive literal, got: -5
```

**What happened.**

- `error(...)` makes compilation fail with your message, but only if the branch containing it is actually chosen.
  `positive(5)` takes the `else` branch, so it compiles.
- `codeOf(n)` gives the source of the argument as a string. Look at the last line: the user wrote `2 - 7`, but the
  message says `-5`. The compiler had already **folded** the constant expression `2 - 7` into `-5` before `codeOf`
  saw it. Keep that in mind: compile-time tools see code *after* the compiler's own simplifications.
- The message passed to `error` must itself be computable at compile time (literals, `codeOf`, `constValue`, `+`).

---

## Step 6: whole tuples at once: `constValueTuple` and `summonAll`

```scala
// tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala
  // Step 6: constValueTuple and summonAll work on whole tuples of types.
  inline def labels[T <: Tuple]: T                   = constValueTuple[T]
  inline def orderings[T <: Tuple]: Tuple.Map[T, Ordering] = summonAll[Tuple.Map[T, Ordering]]
```

```scala
// tutorial/examples/src/main/scala/lesson02/Main.scala
  println(labels[("id", "name", "email")])
  val (byInt, byString) = orderings[(Int, String)]
  println(byInt.compare(1, 2))
  println(byString.compare("b", "a"))
```

**Program output**

```text
(id,name,email)
-1
1
```

**What happened.** `constValueTuple` is `constValue` for every element of a tuple of literal types.
`Tuple.Map[(Int, String), Ordering]` is the *type* `(Ordering[Int], Ordering[String])`, and `summonAll` finds one
given per element. Lesson 03 uses exactly these two to read field names and to find one instance per field.

---

## Step 7: type-level arithmetic: the length lives in the type

```scala
// tutorial/macros/src/main/scala/lesson02/CompiletimeOps.scala
  // Step 7: type-level arithmetic with scala.compiletime.ops. The LENGTH lives in the type.
  final case class Vec[N <: Int](values: List[Int]) {
    def ++[M <: Int](other: Vec[M]): Vec[N + M] = Vec[N + M](values ++ other.values)
  }
  object Vec {
    def of1(a: Int): Vec[1]                 = Vec[1](List(a))
    def of2(a: Int, b: Int): Vec[2]         = Vec[2](List(a, b))
    inline def length[N <: Int](v: Vec[N]): Int = constValue[N]
  }
```

```scala
// tutorial/examples/src/main/scala/lesson02/Main.scala
  val v3 = Vec.of1(1) ++ Vec.of2(2, 3)
  println(s"$v3 has length ${Vec.length(v3)}")
  val v5: Vec[5] = v3 ++ Vec.of2(4, 5)
  println(s"$v5 has length ${Vec.length(v5)}")
  typeCheckErrors("val wrong: Vec[4] = v3 ++ Vec.of1(9) ++ Vec.of1(9)")
    .foreach(e => println(s"compile error: ${e.message}"))
```

**Program output**

```text
Vec(List(1, 2, 3)) has length 3
Vec(List(1, 2, 3, 4, 5)) has length 5
compile error: Found:    lesson02.CompiletimeOps.Vec[(5 : Int)]
Required: lesson02.CompiletimeOps.Vec[(4 : Int)]
```

**What happened.** `Vec[1] ++ Vec[2]` has the type `Vec[1 + 2]`, which the compiler reduces to `Vec[3]`. The length is
checked **while compiling**: declaring a `Vec[4]` that is really a `Vec[5]` is a type error, with the computed
numbers in the message. `Vec.length` reads the number back out of the type with `constValue`, with no counting at
runtime.

---

## Summary

| Operation | Gives you |
|---|---|
| `constValue[T]` | the value of a literal type (`42`, `"name"`) |
| `erasedValue[T]` + `inline match` | branch on a **type** |
| `summonInline[T]` | a given looked up at the call site, after inlining |
| `summonFrom { case x: T => ... }` | the first branch whose given exists |
| `error(msg)` / `codeOf(x)` | your own compile errors / the argument's source text |
| `constValueTuple[T]` / `summonAll[T]` | the same, for every element of a tuple type |
| `scala.compiletime.ops.*` | `+ - * < ...` on literal **types** |

These are enough to derive type classes, as long as the compiler tells us the structure of our data types. It does,
through **Mirrors**: **next: [03 · Mirrors and derivation](03-mirrors-and-derivation.md)**.
