# 08 · Hearth: first steps and types

[Hearth](https://github.com/MateuszKubuszok/hearth) calls itself "the first Scala macros' standard library". Lessons
04 - 07 showed that macros are powerful but full of bookkeeping: dealiasing, `memberType`, parameter lists, flags,
error messages, `Quotes` contexts. Hearth wraps that bookkeeping in a well-tested API:

- **extension methods** on `Type` and `Expr` that answer common questions correctly (opaque types, named tuples,
  union types, Java enums, ...),
- **class views** (`CaseClass`, `Enum`, `SingletonValue`, `JavaBean`, ...) for reading and building data types
  (lesson 10),
- **`MIO`**, a small effect type for macros with logging and *error aggregation* (lessons 10 - 11),
- **Cross Quotes** (`Expr.quote` / `Expr.splice`), which keep Hearth and the compiler in sync (lesson 09), and let the
  same macro compile on Scala 2.13 and Scala 3,
- **debug and environment utilities** (lessons 09, 12).

This lesson sets Hearth up and explores its `Type` API.

**Files**

- definitions: [tutorial/hearth/src/main/scala/lesson08/TypeInspector.scala](../../tutorial/hearth/src/main/scala/lesson08/TypeInspector.scala)
- program: [tutorial/examples/src/main/scala/lesson08/Main.scala](../../tutorial/examples/src/main/scala/lesson08/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson08.lesson08"`

---

## Setup

The Hearth lessons live in their own sbt project. From `build.sbt`:

```scala
lazy val tutorialHearth = (project in file("tutorial/hearth"))
  .settings(
    name := "tutorial-hearth",
    libraryDependencies ++= Seq(
      "com.kubuszok" %% "hearth" % "0.4.6",
      compilerPlugin("com.kubuszok" % "hearth-cross-quotes_3" % "0.4.6")
    )
  )
```

- `hearth` is the library. Your macros use it **at compile time**. Hearth is compiled with Scala 3.3, and Scala 3.9
  reads it without problems.
- `hearth-cross-quotes_3` is a **compiler plugin**. It powers `Type.of[...]`, `Expr.quote { ... }` and
  `Expr.splice(...)` inside Hearth macros. Without it, calling `Type.of` fails with
  `Install cross-quotes-plugin to use this method`. The plugin rewrites **every** `Type.of[...]` in the project, which
  is why the plain-Scala lessons live in a separate project.

---

## Step 1: the Hearth "cake"

```scala
// tutorial/hearth/src/main/scala/lesson08/TypeInspector.scala
import hearth.MacroCommonsScala3
import scala.quoted.*

// Step 1: the Hearth "cake". Extending MacroCommonsScala3 gives this class all of Hearth's utilities:
//         Type/Expr extension methods, CaseClass, Enum, Environment, MIO, ...
//         Inside it, Type[A] and Expr[A] ARE scala.quoted.Type[A] and scala.quoted.Expr[A].
class TypeInspector(q: Quotes) extends MacroCommonsScala3(using q) {
```

and at the bottom of the file:

```scala
// tutorial/hearth/src/main/scala/lesson08/TypeInspector.scala
// Step 6: Scala 3 requires the macro implementation to be reachable from a static place,
//         so a small companion creates the cake and forwards to it.
object TypeInspector {
  def names[A: Type](using q: Quotes): Expr[String]              = new TypeInspector(q).names[A]
  def facts[A: Type](using q: Quotes): Expr[String]              = new TypeInspector(q).facts[A]
  def structure[A: Type](using q: Quotes): Expr[String]          = new TypeInspector(q).structure[A]
  def relation[A: Type, B: Type](using q: Quotes): Expr[String]  = new TypeInspector(q).relation[A, B]
}

object Inspect {
  inline def names[A]: String       = ${ TypeInspector.names[A] }
  inline def facts[A]: String       = ${ TypeInspector.facts[A] }
  inline def structure[A]: String   = ${ TypeInspector.structure[A] }
  inline def relation[A, B]: String = ${ TypeInspector.relation[A, B] }
}
```

**Why a class?** Hearth's API needs the current `Quotes` everywhere. Instead of a `(using Quotes)` on every method, you
write your macro as a **class that receives the `Quotes` once** and extends `MacroCommonsScala3`. Inside it, the
whole API is in scope. This is called the *cake pattern*. Each macro call creates a fresh instance:
`new TypeInspector(q)`.

The three layers are the same as in lesson 04:

1. `Inspect.names[A]`: the inline macro method users call,
2. `TypeInspector.names[A]`: a static forwarder (Scala 3 only calls macro implementations on objects),
3. `new TypeInspector(q).names[A]`: the real logic, with Hearth in scope.

> Writing a cross-compiled macro (Scala 2.13 *and* 3)? Put the logic in a trait with the self-type
> `this: hearth.MacroCommons =>` and write two tiny adapters, one extending `MacroCommonsScala2`, one
> `MacroCommonsScala3`. This course is Scala 3 only, so it extends `MacroCommonsScala3` directly.

---

## Step 2: printing types

```scala
// tutorial/hearth/src/main/scala/lesson08/TypeInspector.scala
  def names[A: Type]: Expr[String] = Expr(
    List(
      s"plainPrint : ${Type[A].plainPrint}",
      s"shortName  : ${Type[A].shortName}",
      s"fqcn       : ${Type[A].fqcn}"
    ).mkString("\n")
  )
```

```scala
// tutorial/examples/src/main/scala/lesson08/Main.scala
  println(Inspect.names[Map[String, List[User]]])
```

**Program output**

```text
plainPrint : scala.collection.immutable.Map[java.lang.String, scala.collection.immutable.List[lesson08.User]]
shortName  : Map
fqcn       : scala.collection.immutable.Map
```

**What happened.** `Type[A]` summons the given `Type[A]` (like `implicitly`), and Hearth adds extension methods to it:

- `plainPrint`: the full type, with Scala's `String` alias resolved to `java.lang.String`,
- `shortName`: no package, no type arguments, which is good for user-facing names,
- `fqcn`: the fully qualified class name.

There is also `prettyPrint`, the same as `plainPrint` but with ANSI colors, for messages shown in a terminal.

---

## Step 3: asking questions about a type

```scala
// tutorial/hearth/src/main/scala/lesson08/TypeInspector.scala
  def facts[A: Type]: Expr[String] = {
    val yes = List(
      "isPrimitive"  -> Type[A].isPrimitive,
      "isCaseClass"  -> Type[A].isCaseClass,
      "isCaseObject" -> Type[A].isCaseObject,
      "isSealed"     -> Type[A].isSealed,
      "isAbstract"   -> Type[A].isAbstract,
      "isOpaqueType" -> Type[A].isOpaqueType,
      "isTuple"      -> Type[A].isTuple,
      "isNamedTuple" -> Type[A].isNamedTuple,
      "isUnionType"  -> Type[A].isUnionType,
      "isFunction"   -> Type[A].isFunction
    ).collect { case (name, true) => name }
    Expr(s"${Type[A].shortName}: ${if (yes.isEmpty) "(none of the checks)" else yes.mkString(", ")}")
  }
```

The types used (from the program):

```scala
// tutorial/examples/src/main/scala/lesson08/Main.scala
final case class User(name: String, age: Int)

sealed trait Payment
final case class Card(number: String) extends Payment
final case class Transfer(iban: String) extends Payment
case object Cash extends Payment

enum Level { case Low, Medium, High }

object Ids {
  opaque type UserId = Long
}
```

```scala
// tutorial/examples/src/main/scala/lesson08/Main.scala
  println(Inspect.facts[Int])
  println(Inspect.facts[User])
  println(Inspect.facts[Payment])
  println(Inspect.facts[Cash.type])
  println(Inspect.facts[Ids.UserId])
  println(Inspect.facts[(Int, String)])
  println(Inspect.facts[(name: String, age: Int)])
  println(Inspect.facts[Int | String])
  println(Inspect.facts[Int => String])
```

**Program output**

```text
Int: isPrimitive
User: isCaseClass
Payment: isSealed, isAbstract
Cash: isCaseObject
UserId: isOpaqueType
Tuple2: isCaseClass, isTuple
NamedTuple: isOpaqueType, isNamedTuple
<none>: isUnionType
Function1: isAbstract, isFunction
```

**What happened.** Each predicate replaces some reflection code you would otherwise write (and get subtly wrong) with
`TypeRepr`, `Symbol` and `Flags`. Things worth noticing:

- a tuple **is** a case class (`Tuple2`), which Hearth reports honestly,
- a named tuple `(name: String, age: Int)` is implemented in Scala 3 as an opaque type, and Hearth recognizes it as a
  named tuple anyway,
- a union `Int | String` has no class, so its `shortName` is `<none>`,
- `Int => String` is `Function1`, an abstract trait.

---

## Step 4: navigating: type arguments, children, opaque types

```scala
// tutorial/hearth/src/main/scala/lesson08/TypeInspector.scala
  def structure[A: Type]: Expr[String] = {
    val args     = Type.typeArguments[A].map(_.plainPrint)
    val children = Type[A].directChildren.map(_.keys.mkString(", "))
    val opaque   = Type[A].opaqueUnderlyingType.map(_.plainPrint)
```

```scala
// tutorial/examples/src/main/scala/lesson08/Main.scala
  println(Inspect.structure[Either[String, User]])
  println(Inspect.structure[Payment])
  println(Inspect.structure[Level])
  println(Inspect.structure[Ids.UserId])
```

**Program output**

```text
type     : scala.util.Either[java.lang.String, lesson08.User]
type args: java.lang.String, lesson08.User
children : Left, Right
opaque of: -
type     : lesson08.Payment
type args: -
children : Card, Transfer, Cash
opaque of: -
type     : lesson08.Level
type args: -
children : Low, Medium, High
opaque of: -
type     : lesson08.Ids.UserId
type args: -
children : -
opaque of: scala.Long
```

**What happened.**

- `Type.typeArguments[A]` returns a `List[??]`. `??` is Hearth's **existential type**: "a `Type` of *some* type we
  don't name statically". You can still print it, and lessons 10 - 11 show how to *use* it.
- `directChildren` lists the cases of sealed traits **and** Scala 3 enums **and** `Either` (which is sealed), in
  declaration order. With reflection you would handle each of these separately.
- `opaqueUnderlyingType` sees through `opaque type UserId = Long`, which is usually impossible outside the defining
  scope.

---

## Step 5: comparing types

```scala
// tutorial/hearth/src/main/scala/lesson08/TypeInspector.scala
  def relation[A: Type, B: Type]: Expr[String] = {
    val rel =
      if (Type[A] =:= Type[B]) "is the same type as"
      else if (Type[A] <:< Type[B]) "is a subtype of"
      else if (Type[B] <:< Type[A]) "is a supertype of"
      else "is unrelated to"
    Expr(s"${Type[A].shortName} $rel ${Type[B].shortName}")
  }
```

```scala
// tutorial/examples/src/main/scala/lesson08/Main.scala
  println(Inspect.relation[Card, Payment])
  println(Inspect.relation[Payment, Cash.type])
  println(Inspect.relation[List[Int], Seq[Int]])
  println(Inspect.relation[User, Payment])
```

**Program output**

```text
Card is a subtype of Payment
Payment is a supertype of Cash
List is a subtype of Seq
User is unrelated to Payment
```

**What happened.** The same `<:<` and `=:=` as `TypeRepr` in lesson 07, but directly on `Type[A]`, with no
conversion to reflection.

---

## Lesson 07 vs Hearth, side by side

| Task | Plain reflection (lesson 07) | Hearth |
|---|---|---|
| print a type | `TypeRepr.of[A].show` / `Type.show[A]` | `Type[A].plainPrint`, `.shortName`, `.prettyPrint` |
| is it a case class? | `TypeRepr.of[A].typeSymbol.flags.is(Flags.Case)` (also true for case objects!) | `Type[A].isCaseClass` |
| sealed children | `typeSymbol.children` + handle enums, Java enums, unions separately | `Type[A].directChildren` |
| opaque type's underlying type | not reachable outside its scope | `Type[A].opaqueUnderlyingType` |
| subtyping | `TypeRepr.of[A] <:< TypeRepr.of[B]` | `Type[A] <:< Type[B]` |

**Next: [09 · Hearth: expressions and environment](09-hearth-expressions.md)**: the `Expr` side of Hearth, and
how Hearth builds code.
