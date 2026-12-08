# 10 · Hearth: case classes and enums

Most real macros work on **data types**. They read the fields of a case class, build a new instance, or go through the
cases of an enum. In lesson 07 you did this by hand with reflection: `caseFields`, `primaryConstructor`, `Select`,
`Apply`. Hearth wraps all of that in **class views**:

- `CaseClass.parse[A]`: a view of `A` as a case class, with its constructor, its fields, and helpers to read and build.
- `Enum.parse[A]`: a view of a sealed trait or Scala 3 `enum`, with its subtypes and a helper that writes the `match`.
- `Expr.singletonOf[A]`: the expression for an `object` or a parameterless enum case.

This lesson also introduces `MIO`, Hearth's effect type. With it a macro can report **every** problem it finds,
instead of stopping at the first one.

**Files**

- definitions: [tutorial/hearth/src/main/scala/lesson10/ClassTools.scala](../../tutorial/hearth/src/main/scala/lesson10/ClassTools.scala)
- program: [tutorial/examples/src/main/scala/lesson10/Main.scala](../../tutorial/examples/src/main/scala/lesson10/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson10.lesson10"`

The data types used in this lesson are defined at the top of `Main.scala`:

```scala
// tutorial/examples/src/main/scala/lesson10/Main.scala
final case class Database(url: String, poolSize: Int = 10)
final case class Config(host: String, port: Int, debug: Boolean, tags: List[String], db: Database, owner: Option[String])
final case class Broken(started: java.time.Instant, worker: Thread, retries: Int)

sealed trait Payment
final case class Card(number: String) extends Payment
final case class Transfer(iban: String) extends Payment
case object Cash extends Payment

enum Level { case Low, Medium, High }
```

The macros follow the same three-layer layout as lessons 08 and 09: a cake class with the logic, an object forwarder,
and the `inline def`s that users call:

```scala
// tutorial/hearth/src/main/scala/lesson10/ClassTools.scala
object Classes {
  inline def describe[A]: String                         = ${ ClassTools.describe[A] }
  inline def toMap[A](inline a: A): Map[String, Any]     = ${ ClassTools.toMap('a) }
  inline def zero[A]: A                                  = ${ ClassTools.zero[A] }
  inline def caseName[A](inline value: A): String        = ${ ClassTools.caseName('value) }
  inline def allValues[A]: List[A]                       = ${ ClassTools.allValues[A] }
}
```

---

## Step 1: `CaseClass.parse`: is this a case class, and what does its constructor look like?

```scala
// tutorial/hearth/src/main/scala/lesson10/ClassTools.scala
  // Step 1: CaseClass.parse gives a "view" of A as a case class, or a reason why it is not one.
  def describe[A: Type]: Expr[String] = Expr(CaseClass.parse[A].toEither match {
    case Left(reason) => s"not a case class: ${reason.replaceAll("\u001b\\[[0-9;]*m", "")}" // drop ANSI colors
    case Right(cc) =>
      val params = cc.primaryConstructor.totalParameters.flatten.map { case (name, param) =>
        s"$name: ${param.tpe.plainPrint}${if (param.hasDefault) " (has default)" else ""}"
      }
      params.mkString(s"${Type[A].shortName}(", ", ", ")")
  })
```

```scala
// tutorial/examples/src/main/scala/lesson10/Main.scala
  println(describe[Config])
  println(describe[Database])
  println(describe[Payment])
```

**Program output**

```text
Config(host: java.lang.String, port: scala.Int, debug: scala.Boolean, tags: scala.collection.immutable.List[java.lang.String], db: lesson10.Database, owner: scala.Option[java.lang.String])
Database(url: java.lang.String, poolSize: scala.Int (has default))
not a case class: lesson10.Payment is not a case class
```

**What happened.**

1. `CaseClass.parse[A]` returns a result that is either the view or a **reason** why `A` is not a case class.
   `.toEither` turns it into a normal `Either[String, CaseClass[A]]`. The reason is a message ready to show to users.
   Hearth adds terminal colors to it, which this example removes with the regex so the output stays readable.
2. `cc.primaryConstructor` is a `Method` view of the constructor. `totalParameters` gives the parameter lists (a
   constructor can have more than one), each a map from name to `Parameter`. `.flatten` joins them.
3. Each `Parameter` knows its type (`param.tpe`, a `??`, so `plainPrint` works on it) and whether it has a **default
   value** (`hasDefault`). That is how `poolSize: scala.Int (has default)` is reported. With raw reflection you would
   have to look for the compiler-generated `$lessinit$greater$default$2` method yourself.
4. `Payment` is a sealed trait, so `parse` fails and the reason is printed.

---

## Step 2: `caseFieldValuesAt`: reading the fields of a value

```scala
// tutorial/hearth/src/main/scala/lesson10/ClassTools.scala
  // Step 2: reading field values. Each value is an Expr_?? - an Expr together with its Type.
  //         The code is built with Expr.quote / Expr.splice (Cross Quotes, lesson 09), not '{ ... } / ${ ... }:
  //         with native quotes Hearth would run on the wrong Quotes context here (see the lesson text).
  def toMap[A: Type](a: Expr[A]): Expr[Map[String, Any]] = CaseClass.parse[A].toEither match {
    case Left(reason) => Environment.reportErrorAndAbort(reason)
    case Right(cc) =>
      val pairs: List[Expr[(String, Any)]] = cc.caseFieldValuesAt(a).toList.map { case (name, fieldValue) =>
        import fieldValue.{Underlying as F, value as fieldExpr} // name the unknown type F; Type[F] comes along
        Expr.quote((Expr.splice(Expr(name)), Expr.splice(fieldExpr): Any))
      }
      val all: Expr[Seq[(String, Any)]] = Varargs(pairs)
      Expr.quote(Map(Expr.splice(all)*))
  }
```

```scala
// tutorial/examples/src/main/scala/lesson10/Main.scala
  val db = Database("jdbc:h2:mem", 4)
  println(peek(toMap(db)))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson10/Main.scala:26:14 
26 |  println(peek(toMap(db)))
   |          ^^^^^^^^^^^^^^^
   |expanded to:
   |(Map.apply[String, Any](Tuple2.apply[String, Any]("url", (db.url: Any)), Tuple2.apply[String, Any]("poolSize", (db.poolSize: Any))): Map[String, Any])
```

**Program output**

```text
Map(url -> jdbc:h2:mem, poolSize -> 4)
```

**What happened.**

1. `cc.caseFieldValuesAt(a)` takes the expression `a` (here: `db`) and returns, for every case field, the field's name
   and the expression that reads it: `db.url`, `db.poolSize`. This replaces lesson 07's
   `Select(a.asTerm, fieldSymbol)` by hand.
2. Each field has a different type, so the value is an **`Expr_??`**: an existential pair of "some type `F`" and an
   `Expr[F]`. `import fieldValue.{Underlying as F, value as fieldExpr}` gives that unknown type a name, `F`, and brings
   its `Type[F]` into scope. This is the same trick as `import tpe.Underlying` in lesson 08.
3. `Expr.quote((..., Expr.splice(fieldExpr): Any))` builds one `("url", db.url: Any)` pair per field.
   `Varargs(pairs)` turns the list into a single `Seq` expression, and `Map(Expr.splice(all)*)` passes it as varargs.
4. The `peek` output shows the generated code. There is no runtime reflection and no `productIterator`: just a `Map`
   built from direct field reads.

### A real error: why this step uses `Expr.quote` and not `'{ ... }`

The first version of this method built the pair with native quotes, like this (not compiled; shown for comparison):

```scala
        '{ (${ Expr(name) }, $fieldExpr: Any) }
```

It compiled, but **calling** it failed when the example was compiled. This is the start of the real error:

```text
[error] -- Error: tutorial/examples/src/main/scala/lesson10/Main.scala:26:20
[error]  26 |  println(peek(toMap(db)))
[error]     |               ^^^^^^^^^
[error]     |Exception occurred while executing macro expansion.
[error]     |scala.quoted.runtime.impl.ScopeException: Expression created in a splice was used outside of that splice.
[error]     |Created in: tutorial/hearth/src/main/scala/lesson10/ClassTools.scala:30 at column 17
[error]     |Used in: tutorial/hearth/src/main/scala/lesson10/ClassTools.scala:104 at column 60
[error]     |Type: Any
```

What went wrong: every native `${ ... }` runs with its **own nested `Quotes`**. Expressions made inside it belong to
that nested scope. Hearth's helpers, however, use the `Quotes` the cake was created with (`q`). Mixing the two made the
compiler think an expression had escaped from the splice where it was created. `-Xcheck-macros` caught it.

`Expr.quote` / `Expr.splice` (the Cross Quotes plugin, lesson 09) are rewritten so that the right `Quotes` is passed
everywhere, and the error disappears. That gives the rule used in the rest of this course:

> Inside a Hearth cake, **match** code with native patterns (`case '[Int] =>`, `case '{ ... } =>`), and **build** code
> with `Expr.quote` / `Expr.splice`.

---

## Step 3: building a value with `parConstruct` and `MIO`

`zero[A]` creates a "zero" value of any case class: `0` for `Int`, `""` for `String`, `List()` for lists, `None` for
options, and, recursively, a zero for nested case classes. If some fields cannot be filled, it reports **all** of them.

```scala
// tutorial/hearth/src/main/scala/lesson10/ClassTools.scala
  // Step 3: BUILDING a value. Every field gets a "zero"; nested case classes recurse.
  //         MIO collects ALL the problems instead of stopping at the first one.
  def zero[A: Type]: Expr[A] =
    zeroOf[A](Type[A].shortName).runToExprOrFail("zero") { (_, errors) =>
      errors.toVector.map(_.getMessage).mkString(s"Cannot build zero[${Type[A].shortName}]:\n  - ", "\n  - ", "")
    }

  private def zeroOf[A: Type](path: String): MIO[Expr[A]] = {
    def ok(e: Expr[Any]): MIO[Expr[A]] = MIO.pure(e.asExprOf[A])
    Type[A] match {
      case '[Int]       => ok(Expr.quote(0))
      case '[Long]      => ok(Expr.quote(0L))
      case '[Double]    => ok(Expr.quote(0.0))
      case '[Boolean]   => ok(Expr.quote(false))
      case '[String]    => ok(Expr.quote(""))
      case '[List[t]]   => ok(Expr.quote(List.empty[t]))
      case '[Option[t]] => ok(Expr.quote(Option.empty[t]))
      case _ =>
        CaseClass.parse[A].toOption match {
          case Some(cc) =>
            // parConstruct: run the callback for every constructor parameter, keep going on failures
            cc.parConstruct[MIO] { param =>
              import param.tpe.Underlying as F
              zeroOf[F](s"$path.${param.name}").map(_.as_??)
            }.flatMap {
              case Some(built) => MIO.pure(built)
              case None        => MIO.fail(new Exception(s"$path: constructor is not accessible"))
            }
          case None => MIO.fail(new Exception(s"$path: no zero value for ${Type[A].plainPrint}"))
        }
    }
  }
```

```scala
// tutorial/examples/src/main/scala/lesson10/Main.scala
  println(peek(zero[Database]))
  println(zero[Config])
  typeCheckErrors("zero[Broken]").foreach(e => println(s"compile error: ${e.message}"))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson10/Main.scala:29:14 
29 |  println(peek(zero[Database]))
   |          ^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          (new Database("", 0): Database)
```

**Program output**

```text
Database(,0)
Config(,0,false,List(),Database(,0),None)
compile error: Cannot build zero[Broken]:
  - Broken.started: no zero value for java.time.Instant
  - Broken.worker: no zero value for java.lang.Thread
```

**What happened.**

1. **Matching types** uses native type patterns (`case '[Int] =>`, `case '[List[t]] =>`), as in lesson 06. Matching
   is safe inside the cake. **Building** uses `Expr.quote`, following the rule from Step 2.
2. `MIO[A]` is a description of a computation that produces `A` or fails with **one or more** errors. `MIO.pure`
   succeeds, and `MIO.fail` fails with an exception that carries the message.
3. `cc.parConstruct[MIO] { param => ... }` calls the callback for **every** constructor parameter. The callback
   returns `MIO[Expr_??]`: an expression of the parameter's type, wrapped (`.as_??`) because each parameter has a
   different type. The `par` in the name means **parallel error handling**: if several parameters fail, all failures
   are kept. It is like `Validated` / `parTraverse` in Cats. The result is `Option[Expr[A]]`, which is `None` only if
   the constructor is not accessible.
4. The recursion `zeroOf[F](s"$path.${param.name}")` handles nested case classes (`Config.db` → `Database`). The
   `path` string records where we are, so the error messages say `Broken.started` and not just `Instant`.
5. `runToExprOrFail("zero") { (_, errors) => ... }` runs the `MIO`. On success it returns the `Expr[A]`. On failure
   it calls your function with **all** errors, and reports the text you return as a compile error.
6. `zero[Database]` expands to `new Database("", 0)`. Note that `poolSize` gets `0`, not its default `10`:
   `zeroOf` does not look at defaults (Step 1 showed that `param.hasDefault` would let it).
7. `zero[Broken]` lists **both** bad fields, `started` and `worker`, in one error. A macro that stops at the first
   problem would make the user fix `started`, recompile, and only then find out about `worker`. `retries: Int` is
   fine, so it does not appear.

---

## Step 4: `Enum.parse` and `matchOn`: one branch per subtype

```scala
// tutorial/hearth/src/main/scala/lesson10/ClassTools.scala
  // Step 4: Enum.parse sees sealed traits and Scala 3 enums; matchOn writes an exhaustive `match`.
  def caseName[A: Type](value: Expr[A]): Expr[String] = Enum.parse[A].toEither match {
    case Left(reason) => Environment.reportErrorAndAbort(reason)
    case Right(enumm) =>
      implicit val StringType: Type[String] = Type.of[String]
      enumm
        .matchOn[Id, String](value) { matched =>
          import matched.Underlying as Subtype
          Expr(Type[Subtype].shortName) // one branch per subtype, decided at compile time
        }
        .getOrElse(Environment.reportErrorAndAbort(s"${Type[A].shortName} has no subtypes"))
  }
```

```scala
// tutorial/examples/src/main/scala/lesson10/Main.scala
  val payments: List[Payment] = List(Card("4111"), Cash, Transfer("PT50"))
  payments.foreach(p => println(s"$p -> ${caseName(p)}"))
  def levelName(l: Level): String = peek(caseName(l))
  println(levelName(Level.Medium))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson10/Main.scala:36:40 
36 |  def levelName(l: Level): String = peek(caseName(l))
   |                                    ^^^^^^^^^^^^^^^^^
   |                                   expanded to:
   |                                   ((l: Level @unchecked) match {
   |                                     case Low$macro$1: Low.type =>
   |                                       {
   |                                         Low$macro$1
   |                                         ()
   |                                       }
   |                                       "Low"
   |                                     case Medium$macro$1: Medium.type =>
   |                                       {
   |                                         Medium$macro$1
   |                                         ()
   |                                       }
   |                                       "Medium"
   |                                     case High$macro$1: High.type =>
   |                                       {
   |                                         High$macro$1
   |                                         ()
   |                                       }
   |                                       "High"
   |                                   }: String)
```

**Program output**

```text
Card(4111) -> Card
Cash -> Cash
Transfer(PT50) -> Transfer
Medium
```

**What happened.**

1. `Enum.parse[A]` accepts both a `sealed trait` (`Payment`) and a Scala 3 `enum` (`Level`). It knows all the
   subtypes, in declaration order.
2. `enumm.matchOn[Id, String](value) { matched => ... }` generates a `match` on `value` with **one `case` per
   subtype**. Your callback is called once per subtype, at compile time. `matched` holds the subtype (as `Underlying`)
   and an expression for the value, already narrowed to that subtype. You return the code for that branch, here the
   constant subtype name.
3. The first type argument is the effect. `Id` means "no effect", that is, plain values. Lesson 11 uses the `MIO`
   version (`parMatchOn`) so that failures in several branches are collected.
4. `implicit val StringType: Type[String]` is needed because `matchOn` needs a `Type` for the result type of the
   match.
5. The `peek` output shows the generated `match`. Each case is a type test (`case Low$macro$1: Low.type`) followed by
   the constant string. The `{ Low$macro$1; () }` block comes from Hearth, not from our code. It references the bound
   name, most likely so that "unused variable" checks stay quiet when your branch ignores the value, as ours does.
6. The result is `Option`: `None` if the type has no subtypes, which is reported as an error.

Compare with lesson 03, where `Mirror.SumOf.ordinal` gave you the index of the case at **run time**, and you then
looked up the name in a tuple of labels. Here the dispatch is ordinary compiled code.

---

## Step 5: singletons: listing every value of an enum

```scala
// tutorial/hearth/src/main/scala/lesson10/ClassTools.scala
  // Step 5: SingletonValue / Expr.singletonOf: list every value of an enum made only of objects.
  def allValues[A: Type]: Expr[List[A]] = Enum.parse[A].toEither match {
    case Left(reason) => Environment.reportErrorAndAbort(reason)
    case Right(enumm) =>
      val values = enumm.directChildren.toList.map { case (name, child) =>
        import child.Underlying as S
        Expr.singletonOf[S] match {
          case Some(single) => single.upcast[A]
          case None         => Environment.reportErrorAndAbort(s"$name is not a singleton, it has fields")
        }
      }
      val all: Expr[Seq[A]] = Varargs(values)
      Expr.quote(List(Expr.splice(all)*))
  }
```

```scala
// tutorial/examples/src/main/scala/lesson10/Main.scala
  println(allValues[Level])
  typeCheckErrors("allValues[Payment]").foreach(e => println(s"compile error: ${e.message}"))
```

**Program output**

```text
List(Low, Medium, High)
compile error: Card is not a singleton, it has fields
```

**What happened.**

1. `enumm.directChildren` gives each subtype with its name, in declaration order.
2. `Expr.singletonOf[S]` returns `Some(expr)` if `S` has exactly one value (a `case object`, a parameterless enum
   case, or a singleton type), and the expression is a reference to that value. For a case class it returns `None`.
3. `single.upcast[A]` widens `Expr[Low.type]` to `Expr[Level]`. That is always safe here, because `S` is a subtype of
   `A`, and it gives every element the same type for the `List`.
4. `Payment` contains `Card`, which has a field, so the macro aborts with a clear message. Because it aborts at the
   **first** bad case, `Transfer` is not mentioned. Using `MIO` as in Step 3 would report both.

This is the compile-time equivalent of `Level.values`, but it also works for sealed traits of `case object`s, which
have no `values` method.

---

## Summary

| Hearth API | What it gives you | Raw reflection equivalent (lesson 07) |
|---|---|---|
| `CaseClass.parse[A]` | a case class view, or a reason | `TypeRepr.of[A].typeSymbol.flags.is(Flags.Case)` |
| `cc.primaryConstructor.totalParameters` | parameters, their types, `hasDefault` | `primaryConstructor.paramSymss` plus default lookup |
| `cc.caseFieldValuesAt(a)` | `name → Expr_??` for every field | `Select(a.asTerm, field)` per `caseFields` symbol |
| `cc.parConstruct[MIO] { param => ... }` | `new A(...)`, collecting all errors | `Apply(Select(New(...), ctor), args)` |
| `Enum.parse[A]` | sealed trait / enum view | `typeSymbol.children` |
| `enumm.matchOn[Id, R](value) { ... }` | an exhaustive `match` with one case per subtype | `Match(...)` with `CaseDef`s and `TypedOrTest` |
| `Expr.singletonOf[S]`, `.upcast[A]` | the object itself, widened | `Ref(termSymbol)` |
| `MIO`, `runToExprOrFail` | errors collected and reported together | none: you write it yourself |

The important rule from this lesson: **match** with native quote patterns, **build** with `Expr.quote` /
`Expr.splice`.

**Next: [11 · Hearth: type class derivation](11-hearth-derivation.md)**: everything so far, combined into a
real `JsonEncoder` derivation with user overrides, logs and aggregated errors.
