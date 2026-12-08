# 07 · Reflection: trees, `TypeRepr`, symbols and positions

`Expr` and `Type` are the **typed, safe** view of code: you can only build code the compiler can type-check. Below them
sits the compiler's own data model, available through `quotes.reflect`:

| Typed view | Reflection view | What it is |
|---|---|---|
| `Expr[T]` | `Term` (a `Tree`) | a piece of code: `Apply`, `Select`, `Ident`, `Literal`, ... |
| `Type[T]` | `TypeRepr` | a type you can compare, dealias, decompose |
| - | `Symbol` | a *definition*: a class, a method, a field, a parameter |
| - | `Position` | a place in a source file |

Reflection can do anything the compiler can, which also means it can build **wrong** code. Use it when the typed API
is not enough, and keep `-Xcheck-macros` on (Step 5 shows why).

**Files**

- definitions: [tutorial/macros/src/main/scala/lesson07/Reflection.scala](../../tutorial/macros/src/main/scala/lesson07/Reflection.scala)
- program: [tutorial/examples/src/main/scala/lesson07/Main.scala](../../tutorial/examples/src/main/scala/lesson07/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson07.lesson07"`

Every reflection method starts with `import quotes.reflect.*`, which brings in the API of the `Quotes` the macro was
given.

---

## Step 1: the tree behind an expression

```scala
// tutorial/macros/src/main/scala/lesson07/Reflection.scala
  // Step 1: every Expr is a typed wrapper around a compiler TREE (a Term). `asTerm` unwraps it.
  inline def ast(inline expr: Any): String = ${ astImpl('expr) }

  def astImpl(expr: Expr[Any])(using Quotes): Expr[String] = {
    import quotes.reflect.*
    val term: Term = expr.asTerm.underlyingArgument // underlyingArgument drops the inline-parameter wrapper
    Expr(term.show(using Printer.TreeStructure))
  }
```

```scala
// tutorial/examples/src/main/scala/lesson07/Main.scala
  val x = 10
  println(ast(x + 1))
  println(ast(List(1, 2).map(_ * 2)))
```

**Program output**

```text
Apply(Select(Ident("x"), "+"), List(Literal(IntConstant(1))))
Apply(TypeApply(Select(Apply(TypeApply(Select(Ident("List"), "apply"), List(Inferred())), List(Typed(Repeated(List(Literal(IntConstant(1)), Literal(IntConstant(2))), Inferred()), Inferred()))), "map"), List(Inferred())), List(Block(List(DefDef("$anonfun", List(TermParamClause(List(ValDef("_$1", Inferred(), None)))), Inferred(), Some(Apply(Select(Ident("_$1"), "*"), List(Literal(IntConstant(2))))))), Closure(Ident("$anonfun"), None))))
```

**How to read it.** `x + 1` is a method call: `Apply(fun, args)` where `fun` is `Select(Ident("x"), "+")` (the
method `+` selected on `x`) and `args` is the literal `1`. The second tree shows what a "simple" line really
contains: `List.apply` with an inferred type argument, the varargs wrapped in `Typed(Repeated(...))`, and a lambda
represented as a local method `$anonfun` plus a `Closure`.

You will rarely build trees like these by hand, but printing them with `Printer.TreeStructure` is the best way to
learn what to match on.

---

## Step 2: `TypeRepr`: comparing, dealiasing, decomposing types

```scala
// tutorial/macros/src/main/scala/lesson07/Reflection.scala
  def typeInfoImpl[A: Type, B: Type](using Quotes): Expr[String] = {
    import quotes.reflect.*
    val a = TypeRepr.of[A]
    val b = TypeRepr.of[B]
    Expr(
      List(
        s"A as written : ${a.show}",
        s"A dealiased  : ${a.dealias.show}",
        s"A <:< B      : ${a <:< b}",
        s"A =:= B      : ${a =:= b}",
        s"A type args  : ${a.dealias.typeArgs.map(_.show).mkString(", ")}",
        s"A's class    : ${a.dealias.typeSymbol.fullName}",
        s"A is sealed  : ${a.dealias.typeSymbol.flags.is(Flags.Sealed)}"
      ).mkString("\n")
    )
  }
```

```scala
// tutorial/examples/src/main/scala/lesson07/Main.scala
  type Names = List[String]
  println(typeInfo[Names, Seq[Any]])
  println(typeInfo[Animal, Dog])
```

**Program output**

```text
A as written : Names
A dealiased  : scala.collection.immutable.List[scala.Predef.String]
A <:< B      : true
A =:= B      : false
A type args  : scala.Predef.String
A's class    : scala.collection.immutable.List
A is sealed  : true
A as written : lesson07.Animal
A dealiased  : lesson07.Animal
A <:< B      : false
A =:= B      : false
A type args  : 
A's class    : lesson07.Animal
A is sealed  : true
```

**What happened.**

- `TypeRepr.of[A]` converts the typed `Type[A]` into the reflection view.
- `dealias` sees through `type Names = List[String]`. (Lesson 06's `Type.show` printed aliases as written.)
- `<:<` is "is a subtype of", and `=:=` is "is the same type as". `List[String] <:< Seq[Any]` holds because both
  `List` and `Seq` are covariant.
- `typeArgs` decomposes an applied type, and `typeSymbol` is the class *definition* behind the type. Its `flags` say
  whether it is `sealed`, `case`, `abstract`, and so on. (Yes, `List` itself is a sealed class.)

---

## Step 3: symbols: the fields of a case class

```scala
// tutorial/macros/src/main/scala/lesson07/Reflection.scala
  // Step 3: Symbols describe definitions. A case class symbol knows its case fields,
  //         and `memberType` tells us each field's type as seen from A.
  inline def schema[A]: String = ${ schemaImpl[A] }

  def schemaImpl[A: Type](using Quotes): Expr[String] = {
    import quotes.reflect.*
    val tpe = TypeRepr.of[A]
    val cls = tpe.typeSymbol
    if (!cls.flags.is(Flags.Case)) report.errorAndAbort(s"${tpe.show} is not a case class")
    val fields = cls.caseFields.map(f => s"${f.name}: ${tpe.memberType(f).show}")
    Expr(fields.mkString(s"${cls.name}(", ", ", ")"))
  }
```

```scala
// tutorial/examples/src/main/scala/lesson07/Main.scala
  println(schema[Box[Int]])
  println(schema[Box[List[String]]])
  typeCheckErrors("schema[Animal]").foreach(e => println(s"compile error: ${e.message}"))
```

with `final case class Box[A](label: String, content: A, weight: Double)`.

**Program output**

```text
Box(label: scala.Predef.String, content: scala.Int, weight: scala.Double)
Box(label: scala.Predef.String, content: scala.collection.immutable.List[scala.Predef.String], weight: scala.Double)
compile error: lesson07.Animal is not a case class
```

**What happened.** `caseFields` lists the case class's field *symbols* (`label`, `content`, `weight`). A symbol
belongs to the *definition*, where `content` has type `A`. `tpe.memberType(field)` asks "what is the type of this
field **as seen from `Box[Int]`**?", which substitutes `A := Int`. Forgetting `memberType` is a classic bug in
generic derivations.

---

## Step 4: building trees by hand: `Select`

```scala
// tutorial/macros/src/main/scala/lesson07/Reflection.scala
  // Step 4: building trees by hand. `Select(term, symbol)` is the tree for `term.field`.
  inline def toMap[A <: Product](inline a: A): Map[String, Any] = ${ toMapImpl('a) }

  def toMapImpl[A: Type](a: Expr[A])(using Quotes): Expr[Map[String, Any]] = {
    import quotes.reflect.*
    val pairs: List[Expr[(String, Any)]] = TypeRepr.of[A].typeSymbol.caseFields.map { field =>
      val value: Expr[Any] = Select(a.asTerm, field).asExpr
      '{ ${ Expr(field.name) } -> $value }
    }
    '{ Map(${ Varargs(pairs) }*) }
  }
```

```scala
// tutorial/examples/src/main/scala/lesson07/Main.scala
  val box = Box("books", 12, 3.5)
  println(peek(toMap(box)))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson07/Main.scala:29:14 
29 |  println(peek(toMap(box)))
   |          ^^^^^^^^^^^^^^^^
   |expanded to:
   |(Map.apply[String, Any](ArrowAssoc[String]("label").->[Any](box.label), ArrowAssoc[String]("content").->[Any](box.content), ArrowAssoc[String]("weight").->[Any](box.weight)): Map[String, Any])
```

**Program output**

```text
Map(label -> books, content -> 12, weight -> 3.5)
```

**What happened.** For each field symbol, `Select(a.asTerm, field)` builds the tree `box.label`, and `.asExpr` turns it
back into a typed `Expr` so it can be spliced into an ordinary quote. Unlike lesson 03's Mirror-based code, this
reads each field **directly** (`box.label`), with no `productIterator` and no casts. `Varargs(pairs)` is the reverse
of lesson 05's pattern: it turns a `List[Expr[T]]` into one `Expr[Seq[T]]`.

---

## Step 5: calling a method chosen by name, and the bug `-Xcheck-macros` caught

```scala
// tutorial/macros/src/main/scala/lesson07/Reflection.scala
  def callImpl(target: Expr[Any], method: Expr[String])(using Quotes): Expr[Any] = {
    import quotes.reflect.*
    val name = method.valueOrAbort
    val term = target.asTerm
    val owner = term.tpe.widen.typeSymbol
    val candidates = owner.methodMember(name).filter(_.paramSymss.flatten.isEmpty)
    if (candidates.isEmpty) {
      val similar = owner.methodMembers.map(_.name).filter(n => !n.contains("$") && n.toLowerCase.contains(name.toLowerCase.take(4))).distinct.sorted
      report.errorAndAbort(s"${owner.name} has no parameterless method '$name'. Similar: ${similar.mkString(", ")}", method)
    }
    val chosen = candidates.head
    val select = Select(term, chosen) // the tree for `target.name`
    // `def reverse: List[A]` has NO parameter list, `def toUpperCase(): String` has ONE EMPTY list.
    if (chosen.paramSymss.isEmpty) select.asExpr   // target.reverse
    else Apply(select, Nil).asExpr                 // target.toUpperCase()
  }
```

The macro method is `transparent inline def call(inline target: Any, inline method: String): Any`. As in lesson 01,
`transparent` lets the caller see the real result type.

```scala
// tutorial/examples/src/main/scala/lesson07/Main.scala
  val upper: String = call("hello", "toUpperCase")
  println(upper)
  println(peek(call(List(3, 1, 2), "reverse")))
  typeCheckErrors("""call("hello", "uppercase")""").foreach(e => println(s"compile error: ${e.message}"))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson07/Main.scala:34:14 
34 |  println(peek(call(List(3, 1, 2), "reverse")))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          List.apply[Int](3, 1, 2).reverse
```

**Program output**

```text
HELLO
List(2, 1, 3)
compile error: String has no parameterless method 'uppercase'. Similar: toUpperCase
```

**What happened.** The macro looked the method up by name on the target's class symbol (`methodMember`), chose an
overload without parameters, and built `target.reverse` or `target.toUpperCase()`. Thanks to `transparent`,
`val upper: String = ...` type-checks. A wrong name produces a helpful error with similar names.

**The bug.** The first version of this macro used `Select.overloaded(term, name, Nil, Nil)`, which always builds
`target.name()`, *with* empty parentheses. That is right for Java's `toUpperCase()`, but `List.reverse` is declared
with **no** parameter list. Because the build runs with `-Xcheck-macros`, the compiler re-checked the returned tree
and reported:

```text
Malformed tree was found while expanding macro with -Xcheck-macros.
The tree does not conform to the compiler's tree invariants.

Macro was:
scala.quoted.runtime.Expr.splice[scala.Any](((contextual$8: scala.quoted.Quotes) ?=> lesson07.Reflection.callImpl(scala.quoted.runtime.Expr.quote[scala.Any](scala.List.apply[scala.Int](3, 1, 2)).apply(using contextual$8), scala.quoted.runtime.Expr.quote[scala.Predef.String]("reverse").apply(using contextual$8))(contextual$8)))

The macro returned:
scala.List.apply[scala.Int](3, 1, 2).reverse()

Error:
method reverse in class List: List[Int] does not take parameters
```

The fix is in the code above: `paramSymss` lists a method's parameter *lists*. If it is empty there are no
parentheses (`Select` alone); a single empty list means `()` (`Apply(select, Nil)`). This is the kind of detail the
typed API hides from you, and the reason to keep `-Xcheck-macros` on.

---

## Step 6: positions and owners: "where am I?"

```scala
// tutorial/macros/src/main/scala/lesson07/Reflection.scala
  def hereImpl(using Quotes): Expr[String] = {
    import quotes.reflect.*
    val pos = Position.ofMacroExpansion
    // walk outwards from the splice until we find the enclosing method (skipping compiler-made ones)
    def enclosingMethod(s: Symbol): Symbol =
      if (s.isDefDef && !s.flags.is(Flags.Synthetic) && !s.name.contains("$")) s else enclosingMethod(s.owner)
    Expr(s"${pos.sourceFile.name}:${pos.startLine + 1} in method ${enclosingMethod(Symbol.spliceOwner).name}")
  }
```

```scala
// tutorial/examples/src/main/scala/lesson07/Main.scala
  println(here)
  helper()
}

def helper(): Unit = println(here)
```

**Program output**

```text
Main.scala:38 in method lesson07
Main.scala:42 in method helper
```

**What happened.** `Position.ofMacroExpansion` is the place where the macro was called. Its lines are 0-based, hence
`+ 1`. `Symbol.spliceOwner` is the definition the generated code will live in. Walking up `.owner` until we reach a
real method finds the enclosing `def`. This is how logging libraries capture file, line and method name for free.

---

## Summary

| API | Use it for |
|---|---|
| `expr.asTerm`, `term.asExpr` | switch between the typed and the tree view |
| `term.show(using Printer.TreeStructure)` | learn what a tree looks like |
| `TypeRepr.of[A]`, `dealias`, `<:<`, `=:=`, `typeArgs`, `typeSymbol` | reason about types |
| `sym.caseFields`, `sym.flags`, `tpe.memberType(sym)` | read definitions |
| `Select(term, sym)`, `Apply(fun, args)` | build trees by hand |
| `methodMember(name)`, `paramSymss` | find methods and their parameter lists |
| `Position.ofMacroExpansion`, `Symbol.spliceOwner` | where the macro is expanded |

You have now seen everything Scala 3 itself offers. Notice how much *bookkeeping* the last few lessons needed:
dealiasing, `memberType`, parameter lists, case flags, error messages. **Hearth** packages that bookkeeping:
**next: [08 · Hearth: first steps and types](08-hearth-first-steps.md)**.
