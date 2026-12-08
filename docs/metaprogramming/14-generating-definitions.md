# 14 · Generating definitions: vals, classes and types

Until now, macros produced **expressions**: a value, a call, a `match`. Lesson 13 went one step further with local
methods. This lesson generates the other kinds of definitions a program is made of:

| Step | What is generated | Tool |
|---|---|---|
| 1 | a variable number of local `val`s | `Symbol.newVal` + `ValDef` |
| 2 | a whole **class** implementing a trait, with methods | `Symbol.newClass` + `ClassDef` |
| 3 | a **type** with members, computed from the arguments | `Refinement` + `Selectable` + `transparent inline` |

All three use plain Scala 3 reflection (`quotes.reflect`). They are what libraries use to build mocks and stubs,
typed records, and proxies.

**Files**

- definitions: [tutorial/macros/src/main/scala/lesson14/Generate.scala](../../tutorial/macros/src/main/scala/lesson14/Generate.scala)
- program: [tutorial/examples/src/main/scala/lesson14/Main.scala](../../tutorial/examples/src/main/scala/lesson14/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson14.lesson14"`

Every definition is made in the same three moves, the same as for the methods in lesson 13:

1. **declare** a symbol (`Symbol.newVal`, `newMethod`, `newClass`): name, type, flags, owner;
2. **define** it with a tree (`ValDef`, `DefDef`, `ClassDef`) that gives it a body;
3. **use** it: put the definition in a `Block` and refer to it with `Ref(symbol)` or `New(...)`.

---

## Step 1: `Symbol.newVal`: one `val` per argument

`traced(a, b, c)` evaluates each argument **exactly once, in order**, prints it with its source code, and returns all
the values. The number of `val`s depends on the call, so a single quote cannot write them: a quote contains a
**fixed** number of definitions.

```scala
// tutorial/macros/src/main/scala/lesson14/Generate.scala
  // Step 1: Symbol.newVal: a variable number of local vals. Each argument is evaluated exactly once, in
  //         order, and printed with its source code. A quote can only contain a FIXED number of vals.
  inline def traced(inline args: Any*): List[Any] = ${ tracedImpl('args) }

  def tracedImpl(args: Expr[Seq[Any]])(using Quotes): Expr[List[Any]] = {
    import quotes.reflect.*
    val exprs: List[Expr[Any]] = args match {
      case Varargs(es) => es.toList
      case _           => report.errorAndAbort("traced needs its arguments written out, not a Seq passed with *")
    }
    val vals: List[ValDef] = exprs.zipWithIndex.map { case (arg, i) =>
      val term = arg.asTerm
      val sym  = Symbol.newVal(Symbol.spliceOwner, s"arg$i", term.tpe.widen, Flags.EmptyFlags, Symbol.noSymbol)
      ValDef(sym, Some(term.changeOwner(sym))) // val argN: T = <the argument>
    }
    val prints: List[Term] = vals.zip(exprs).map { case (v, arg) =>
      val label = arg.asTerm.pos.sourceCode.getOrElse(arg.show) + " = "
      '{ println(${ Expr(label) } + ${ Ref(v.symbol).asExpr }) }.asTerm
    }
    val result = '{ List(${ Varargs(vals.map(v => Ref(v.symbol).asExpr)) }*) }
    Block(vals ++ prints, result.asTerm).asExprOf[List[Any]]
  }
```

```scala
// tutorial/examples/src/main/scala/lesson14/Main.scala
def slow(n: Int): Int = { println(s"  (computing $n)"); n * 10 }
```

```scala
// tutorial/examples/src/main/scala/lesson14/Main.scala
  val values = peek(traced(slow(1), "two", slow(3) + 1))
  println(values)
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson14/Main.scala:22:19 
22 |  val values = peek(traced(slow(1), "two", slow(3) + 1))
   |               ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |               expanded to:
   |               ({
   |                 val arg0: Int = slow(1)
   |                 val arg1: String = "two"
   |                 val arg2: Int = slow(3).+(1)
   |                 println("slow(1) = ".+(arg0))
   |                 println("\"two\" = ".+(arg1))
   |                 println("slow(3) + 1 = ".+(arg2))
   |                 List.apply[Any](arg0, arg1, arg2)
   |               }: List[Any])
```

**Program output**

```text
  (computing 1)
  (computing 3)
slow(1) = 10
"two" = two
slow(3) + 1 = 31
List(10, two, 31)
```

**What happened.**

1. `Symbol.newVal(owner, name, type, flags, privateWithin)` declares `val argN: T`. The type is `term.tpe.widen`: the
   argument's type, widened from a literal type such as `"two"` to `String`. `Flags.EmptyFlags` makes a plain `val`.
   `Flags.Lazy` would make a `lazy val`, and `Flags.Mutable` a `var`. `Symbol.noSymbol` means "no
   `private[...]` qualifier".
2. `ValDef(sym, Some(rhs))` defines it. `term.changeOwner(sym)` moves any definitions inside the argument (a lambda,
   for example) under the new `val`. This is the same rule as `changeOwner(method)` in lesson 13.
3. `Ref(v.symbol)` is the tree for "a reference to this val". It is used twice (in the `println` and in the `List`),
   and the argument is still evaluated only once. The output shows both `(computing ...)` lines **before** the
   prints: all `val`s come first in the block, in argument order.
4. `pos.sourceCode` gives the source text of each argument, so the label is `slow(3) + 1` as the user typed it.
5. The vals are named `arg0`, `arg1`, … in the printed code, but trees refer to definitions by **symbol**, not by
   name. Even if the user had a variable called `arg0` and passed it to `traced`, the reference in the argument would
   still point to the user's variable.

---

## Step 2: `Symbol.newClass`: implementing a trait at compile time

`stub[T]` generates a class that implements every **abstract** method of the trait `T`. Each method returns its own
name and arguments as a string, which is useful in tests. Mocking libraries generate classes the same way.

```scala
// tutorial/examples/src/main/scala/lesson14/Main.scala
trait Greeter {
  def greet(name: String): String
  def farewell(name: String, times: Int): String
  def language: String = "en" // concrete: the stub keeps it
}

trait Counter {
  def next(): Int
}
```

```scala
// tutorial/macros/src/main/scala/lesson14/Generate.scala
  // Step 2: Symbol.newClass: generate a whole class at compile time. `stub[T]` implements every abstract
  //         method of the trait T; each implementation returns its name and arguments as a String.
  inline def stub[T]: T = ${ stubImpl[T] }

  def stubImpl[T: Type](using Quotes): Expr[T] = {
    import quotes.reflect.*
    val traitTpe = TypeRepr.of[T]
    val traitSym = traitTpe.typeSymbol
    if (!traitSym.flags.is(Flags.Trait)) report.errorAndAbort(s"${traitTpe.show} is not a trait")

    def resultOf(t: TypeRepr): TypeRepr = t match {
      case MethodType(_, _, res) => resultOf(res) // (a: A)(b: B): R -> R
      case ByNameType(res)       => res           // def x: R has the type `=> R`
      case other                 => other
    }
    val abstractMethods = traitSym.methodMembers.filter(_.flags.is(Flags.Deferred))
    abstractMethods.filterNot(m => resultOf(traitTpe.memberType(m)) <:< TypeRepr.of[String]).foreach { m =>
      report.errorAndAbort(s"stub only implements methods returning String, but ${m.name} returns ${resultOf(traitTpe.memberType(m)).show}")
    }

    // 1. DECLARE the class: its name, parents, and the signatures of its members
    def decls(cls: Symbol): List[Symbol] = abstractMethods.map { m =>
      Symbol.newMethod(cls, m.name, traitTpe.memberType(m), Flags.Override, Symbol.noSymbol)
    }
    val cls = Symbol.newClass(Symbol.spliceOwner, s"${traitSym.name}Stub", List(TypeRepr.of[Object], traitTpe), decls, selfType = None)

    // 2. DEFINE the members: one DefDef per declared method, its body built from the parameters
    val body: List[DefDef] = cls.declaredMethods.map { method =>
      DefDef(
        method,
        paramss => {
          val args: List[Expr[Any]] = paramss.flatten.collect { case arg: Term => arg.asExpr }
          Some('{ ${ Expr(method.name) } + List(${ Varargs(args) }*).mkString("(", ", ", ")") }.asTerm.changeOwner(method))
        }
      )
    }
    val classDef = ClassDef(cls, List(TypeTree.of[Object], TypeTree.of[T]), body)

    // 3. USE it: { class GreeterStub extends Object with Greeter { ... }; new GreeterStub(): Greeter }
    val instance = Typed(Apply(Select(New(TypeIdent(cls)), cls.primaryConstructor), Nil), TypeTree.of[T])
    Block(List(classDef), instance).asExprOf[T]
  }
```

```scala
// tutorial/examples/src/main/scala/lesson14/Main.scala
  val greeter: Greeter = peek(stub[Greeter])
  println(greeter.greet("Ada"))
  println(greeter.farewell("Alan", 2))
  println(greeter.language)
  println(greeter.getClass.getSimpleName)
  typeCheckErrors("stub[Counter]").foreach(e => println(s"compile error: ${e.message}"))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson14/Main.scala:26:29 
26 |  val greeter: Greeter = peek(stub[Greeter])
   |                         ^^^^^^^^^^^^^^^^^^^
   |expanded to:
   |({
   |  class GreeterStub() extends Object with Greeter {
   |    override def greet(name: String): String = "greet".+(List.apply[Any](name).mkString("(", ", ", ")"))
   |    override def farewell(`name₂`: String, times: Int): String = "farewell".+(List.apply[Any](`name₂`, times).mkString("(", ", ", ")"))
   |  }
   |
   |  (new GreeterStub(): Greeter)
   |}: Greeter)
```

**Program output**

```text
greet(Ada)
farewell(Alan, 2)
en
GreeterStub
compile error: stub only implements methods returning String, but next returns scala.Int
```

**What happened.**

1. **Finding what to implement.** `traitSym.methodMembers` lists all methods, including inherited ones.
   `Flags.Deferred` marks the **abstract** ones: `greet` and `farewell`, not `language`, which has a body. The
   generated class only overrides what is missing, and `greeter.language` still returns the trait's `"en"`.
2. **Checking first.** `traitTpe.memberType(m)` is the method's type as seen from `T`, for example
   `(name: String, times: Int): String`. `resultOf` digs out the result type. The stub can only produce strings, so
   `Counter.next(): Int` is rejected with a clear message, before any tree is built. Always validate before
   generating. An error in the generated tree is much harder for the user to understand.
3. **Declaring the class.** `Symbol.newClass(owner, name, parents, decls, selfType)` takes the members as a
   **function** from the class symbol to the member symbols. The members need the class as their owner, and the
   class needs its members, so neither can be created first. The function breaks this circle: Scala calls it with
   the new class. Each member is a `newMethod` with the **same name and type** as the trait method, and
   `Flags.Override`.
4. **Defining the members.** `cls.declaredMethods` gives the member symbols back. Each gets a `DefDef`, exactly as in
   lesson 13. `paramss` holds the parameter lists as trees, so the body can use the arguments. The printer shows
   `` `name₂` `` for the second method's `name` parameter. As in lesson 13, these are two different parameters
   with the same name.
5. **The class tree.** `ClassDef(cls, parents, body)` with parents `Object` and `Greeter`. A Scala class always has a
   superclass. For a trait-only parent list, that is `Object`, just like `new Greeter { ... }` is really
   `new Object with Greeter { ... }`.
6. **Using it.** `New(TypeIdent(cls))` + `Select(..., cls.primaryConstructor)` + `Apply(..., Nil)` is
   `new GreeterStub()`. `Typed(..., TypeTree.of[T])` gives the expression the static type `Greeter`, because
   `GreeterStub` is a **local** class and must not appear in the type seen outside the block. At run time it is a
   real class with a real name: `getSimpleName` prints `GreeterStub`.

**Limits.** A class created with `newClass` this way is **local** to the expression: user code cannot name it,
extend it, or see members that the trait does not have. Making top-level, user-visible definitions (for example a
companion `object` with generated methods) needs **macro annotations** (`scala.annotation.MacroAnnotation`). They are still `@experimental` in Scala 3.9:
using them needs the `-experimental` flag or an `@experimental` annotation on the code that uses them. For that
reason they are not covered here.

---

## Step 3: `Refinement`: a type computed by the macro

The last step generates a **type**. `record("name" -> "Ada", "age" -> 36)` returns a value whose static type is
`Record { val name: String; val age: Int }`. The compiler then checks `ada.name` and `ada.age` as if `Record` had been
written by hand with those fields.

Two pieces work together:

- **at run time**, a `Record` is just a `Map`. `Selectable` is the standard Scala 3 trait for this: `record.name`
  compiles to `record.selectDynamic("name")`, plus a cast to the member's type;
- **at compile time**, the macro computes the refinement type from the arguments, and `transparent inline` lets the
  call site see it.

```scala
// tutorial/macros/src/main/scala/lesson14/Generate.scala
/** The run-time side of Step 3: a map of values. `selectDynamic` is what `record.name` compiles to. */
final class Record(fields: Map[String, Any]) extends Selectable {
  def selectDynamic(name: String): Any = fields(name)
  override def toString: String = fields.map { case (k, v) => s"$k = $v" }.mkString("Record(", ", ", ")")
}
```

```scala
// tutorial/macros/src/main/scala/lesson14/Generate.scala
  // Step 3: Refinement: compute a TYPE with members. `Record("name" -> "Ada", "age" -> 36)` has the type
  //         `Record { val name: String; val age: Int }`, so `.name` and `.age` are checked by the compiler.
  transparent inline def record(inline fields: (String, Any)*): Record = ${ recordImpl('fields) }

  def recordImpl(fields: Expr[Seq[(String, Any)]])(using Quotes): Expr[Record] = {
    import quotes.reflect.*
    val parsed: List[(String, TypeRepr, Expr[Any])] = fields match {
      case Varargs(pairs) =>
        pairs.toList.map {
          case '{ ($name: String) -> ($value: v) } => (name.valueOrAbort, TypeRepr.of[v].widen, value)
          case other                               => report.errorAndAbort("expected \"name\" -> value", other)
        }
      case _ => report.errorAndAbort("record needs its fields written out")
    }
    parsed.groupBy(_._1).collectFirst { case (name, list) if list.size > 1 => name }.foreach { dup =>
      report.errorAndAbort(s"field '$dup' is defined twice")
    }
    // Record  ->  Record { val name: String }  ->  Record { val name: String; val age: Int }
    val refined = parsed.foldLeft(TypeRepr.of[Record]) { case (acc, (name, tpe, _)) => Refinement(acc, name, tpe) }
    val pairs   = Varargs(parsed.map { case (name, _, value) => '{ (${ Expr(name) }, $value) } })
    refined.asType match {
      case '[r] => '{ new Record(Map($pairs*)).asInstanceOf[r & Record] }
    }
  }
```

```scala
// tutorial/examples/src/main/scala/lesson14/Main.scala
  val ada = Debug.withInferredTypeInIDE {
    record("name" -> "Ada", "age" -> 36, "langs" -> List("Scala", "Haskell"))
  }
  println(ada)
  println(ada.name.toUpperCase)
  println(ada.age + 1)
  println(ada.langs.map(_.length))
  typeCheckErrors("ada.email").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("ada.age.toUpperCase").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("""record("a" -> 1, "a" -> 2)""").foreach(e => println(s"compile error: ${e.message}"))
```

**Compiler output** (from Hearth's `Debug.withInferredTypeInIDE`, lesson 12)

```text
-- Info: tutorial/examples/src/main/scala/lesson14/Main.scala:34:40 
34 |  val ada = Debug.withInferredTypeInIDE {
   |            ^
   |          Inferred type:
   |          lesson14.Record {
   |            val name: java.lang.String
   |            val age: scala.Int
   |            val langs: scala.collection.immutable.List[java.lang.String]
   |          }
   |
35 |    record("name" -> "Ada", "age" -> 36, "langs" -> List("Scala", "Haskell"))
36 |  }
```

**Program output**

```text
Record(name = Ada, age = 36, langs = List(Scala, Haskell))
ADA
37
List(5, 7)
compile error: value email is not a member of lesson14.Record{val name: String; val age: Int; val langs: List[String]}
compile error: value toUpperCase is not a member of Int
compile error: field 'a' is defined twice
```

**What happened.**

1. **Reading the arguments.** The quote pattern `'{ ($name: String) -> ($value: v) }` matches each `"key" -> value`
   pair (the `->` of `ArrowAssoc`). It binds the value's **own** type to `v`: `String`, `Int`, `List[String]`, not
   the `Any` of the parameter type. `name.valueOrAbort` requires the key to be a literal, because a type member's
   name must be known at compile time.
2. **Building the type.** `Refinement(parent, name, info)` is the reflection form of `parent { val name: info }`.
   Folding over the fields adds one member at a time. `.widen` makes sure that a literal type such as `36` or
   `"Ada"` becomes `Int` or `String`, so the field gets the general type a user would write.
3. **Making the type visible.** The quote casts the `Record` to the computed type `r`. Because `record` is
   `transparent inline`, the call site gets the **precise** type of the expansion, not the declared `Record`. With a
   normal `inline def`, `ada` would be a plain `Record` and `ada.name` would not compile. This is the reason
   `transparent` exists (lesson 01).
4. **Using it.** `ada.name.toUpperCase` compiles because `name: String`. At run time it is
   `ada.selectDynamic("name").asInstanceOf[String].toUpperCase`. `ada.email` is rejected because the refinement has
   no `email`. `ada.age.toUpperCase` is rejected because `age` is an `Int`. The checks a hand-written case class
   would give, for a type that no one wrote.
5. **Validating input.** The duplicate check runs before the type is built. Without it, the type would mention `a`
   twice, and the `Map` would silently keep only the last value.

This is the technique behind typed SQL rows, typed JSON records, and the "structural types" APIs of several
libraries. Since Scala 3.7, **named tuples** (`(name: String, age: Int)`) cover part of the same ground without a
macro. A macro is still needed when the field names come from somewhere else at compile time: a schema file, a SQL
query, or the fields of another type.

---

## Summary

| Generate | Declare | Define | Use |
|---|---|---|---|
| local `val` | `Symbol.newVal(owner, name, tpe, flags, Symbol.noSymbol)` | `ValDef(sym, Some(rhs.changeOwner(sym)))` | `Ref(sym)` |
| local `def` (lesson 13) | `Symbol.newMethod(owner, name, MethodType(...)(...))` | `DefDef(sym, paramss => Some(body))` | `Apply(Ref(sym), args)` |
| class | `Symbol.newClass(owner, name, parents, cls => members, None)` | `ClassDef(cls, parentTrees, defDefs)` | `Apply(Select(New(TypeIdent(cls)), cls.primaryConstructor), Nil)` |
| type | — | `Refinement(parent, name, memberType)` | `transparent inline` + a cast in the quote |

Three rules from this lesson:

- **declare, define, use**, and put the definitions in a `Block` together with the code that uses them;
- **`changeOwner`** every tree you move under a new definition;
- **check the input first**, and generate only when you know generation will succeed.

**Next:** [15 · Selector lambdas and lenses](15-selector-lambdas-and-lenses.md). **Back to the
[course overview](README.md)**, or to the list of
[pitfalls](12-debugging-testing-pitfalls.md#pitfalls-every-error-met-while-writing-this-course).
