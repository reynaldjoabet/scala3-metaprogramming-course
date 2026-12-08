# 15 · Selector lambdas and lenses

Many macro libraries let you point at a field with a lambda:

```scala
lens[Person](_.address.street)                   // eo, Monocle: an optic for that field
user.into[UserDto].withFieldConst(_.id, 42L)     // chimney: configure that field
```

`_.address.street` is never **called**. The macro reads the lambda's tree, finds the path `address → street`, and
generates code from it. This lesson builds that parser and uses it to generate a **lens**: a getter plus a setter
that rebuilds every level of a nested case class. Lesson 16 reuses the same parser for a Chimney-style DSL.

**Files**

- macro: [tutorial/macros/src/main/scala/lesson15/Selectors.scala](../../tutorial/macros/src/main/scala/lesson15/Selectors.scala)
- program: [tutorial/examples/src/main/scala/lesson15/Main.scala](../../tutorial/examples/src/main/scala/lesson15/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson15.lesson15"`

The test data:

```scala
// tutorial/examples/src/main/scala/lesson15/Main.scala
final case class Address(street: String, city: String)
final case class Person(name: String, age: Int, address: Address) {
  val initial: Char = name.head // a member, but not a case class field
}
final case class Box[A](label: String, content: A)
```

---

## Step 1: a selector lambda is a tree

What does `p => p.address.street` look like to a macro? Lesson 07's `ast` helper prints its tree:

```scala
  println(lesson07.Reflection.ast((p: Person) => p.address.street))
```

**Program output** (wrapped here; it is one line)

```text
Block(List(DefDef("$anonfun", List(TermParamClause(List(ValDef("p", TypeIdent("Person"), None)))), Inferred(),
  Some(Select(Select(Ident("p"), "address"), "street")))), Closure(Ident("$anonfun"), None))
```

A lambda is a `Block` holding a `DefDef` (the anonymous function) and a `Closure`. Its body is a chain of `Select`s
that ends at an `Ident`, the lambda's own parameter. `quotes.reflect` has an extractor for the lambda part,
`Lambda(params, body)`, so the parser only has to walk the body:

```scala
// tutorial/macros/src/main/scala/lesson15/Selectors.scala
  def fieldPath(using q: Quotes)(selector: q.reflect.Term): List[q.reflect.Symbol] = {
    import q.reflect.*

    // An inline argument arrives wrapped in `Inlined`, `Typed` and `Block` nodes: peel them off.
    def strip(t: Term): Term = t match {
      case Inlined(_, Nil, inner) => strip(inner)
      case Typed(inner, _)        => strip(inner)
      case Block(Nil, inner)      => strip(inner)
      case other                  => other
    }

    strip(selector) match {
      case Lambda(List(param), body) =>
        def loop(t: Term): List[Symbol] = strip(t) match {
          case id: Ident if id.symbol == param.symbol => Nil // reached the lambda's own parameter
          case id: Ident                              =>
            report.errorAndAbort(
              s"a selector must start at its parameter `${param.name}`, not at `${id.name}`",
              id.pos
            )
          case sel @ Select(qualifier, name) =>
            val owner = qualifier.tpe.widen.dealias.typeSymbol
            if (owner.caseFields.exists(_.name == name)) loop(qualifier) :+ sel.symbol
            else
              report.errorAndAbort(
                s"`$name` is not a case class field of ${qualifier.tpe.widen.show}",
                sel.pos
              )
          case other =>
            report.errorAndAbort(
              s"a selector may only read fields, like `_.a.b`, but found: ${other.show}",
              other.pos
            )
        }
        loop(body)
      case other =>
        report.errorAndAbort(s"expected a lambda like `_.field`, found: ${other.show}", other.pos)
    }
  }
```

Four details matter:

1. **The parameter is a `Quotes` value, not a type.** `fieldPath(using q: Quotes)(selector: q.reflect.Term)` returns
   `List[q.reflect.Symbol]`. This is how a helper that is not itself a macro entry point shares reflection types with
   its caller (lessons 13 and 14 do the same).
2. **Compare symbols, not names.** `id.symbol == param.symbol` checks that the path starts at *this* lambda's
   parameter. Comparing printed names (`"_$1"`) would also match an unrelated variable with the same name. Chimney
   2.1.0 replaced exactly this kind of code: its release notes say local references are now recognised "instead of
   matching the printed tree".
3. **Strip the wrappers.** An `inline` parameter arrives wrapped in `Inlined`, and sometimes in `Typed` or an empty
   `Block`. eo's `MacroSelectors.scala` peels off the same `Inlined` and `Typed` layers before it matches `Lambda`.
4. **Report at the bad node.** `report.errorAndAbort(msg, sel.pos)` underlines `initial` in `_.initial`, not the
   whole call. Step 4 shows the messages.

`path` is the smallest macro that uses it:

```scala
  inline def path[S](inline selector: S => Any): List[String] = ${ pathImpl('selector) }

  def pathImpl[S: Type](selector: Expr[S => Any])(using Quotes): Expr[List[String]] = {
    import quotes.reflect.*
    Expr(fieldPath(selector.asTerm).map(_.name))
  }
```

**Program output**

```text
--- Step 1: a selector lambda is a path of fields ---
Block(List(DefDef("$anonfun", ...   (the tree shown above)
List(address, street)
List(age)
```

`_.address.street` and `p => p.age` are the same shape to the parser: the placeholder `_` is just a lambda whose
parameter has a generated name.

---

## Step 2: a lens from a selector

A lens is plain data, a getter and a setter:

```scala
final case class Lens[S, A](get: S => A, replace: (S, A) => S) {

  def modify(f: A => A)(s: S): S = replace(s, f(get(s)))

  def andThen[B](next: Lens[A, B]): Lens[S, B] =
    Lens(s => next.get(get(s)), (s, b) => replace(s, next.replace(get(s), b)))

}
```

Writing one by hand for `_.address.street` means writing
`(p, v) => p.copy(address = p.address.copy(street = v))`. The macro generates that from the path:

```scala
  inline def lens[S]: LensFor[S] = new LensFor[S]

  final class LensFor[S] {
    inline def apply[A](inline selector: S => A): Lens[S, A] = ${ lensImpl[S, A]('selector) }
  }

  def lensImpl[S: Type, A: Type](selector: Expr[S => A])(using Quotes): Expr[Lens[S, A]] = {
    import quotes.reflect.*
    val fields = fieldPath(selector.asTerm)
    if (fields.isEmpty)
      report.errorAndAbort("the selector selects nothing: write a field, like `_.name`", selector)

    // s.f1.f2...fn
    def get(s: Term): Term = fields.foldLeft(s)((term, field) => Select(term, field))

    // s.copy(f1 = s.f1.copy(f2 = ... v)), with EVERY argument written out: reflection does not
    // fill in default arguments, so `copy(f1 = x)` alone would be missing the other parameters.
    def set(s: Term, path: List[Symbol], v: Term): Term = path match {
      case Nil           => v
      case field :: rest =>
        val tpe  = s.tpe.widen.dealias
        val args = tpe.typeSymbol.caseFields.map { f =>
          if (f.name == field.name) set(Select(s, f), rest, v) else Select(s, f)
        }
        Select.overloaded(s, "copy", tpe.typeArgs, args)
    }

    '{
      Lens[S, A](
        (s: S) => ${ get('s.asTerm).asExprOf[A] },
        (s: S, a: A) => ${ set('s.asTerm, fields, 'a.asTerm).asExprOf[S] }
      )
    }
  }
```

- **`lens[S]` then `(selector)`.** The user names `S` and the compiler infers `A` from the lambda. A single
  `lens[S, A](...)` would force the user to write both. This "partially applied type" trick needs a class with an
  `inline def apply`. eo's `lens[S](...)` entry point goes through a `PartiallyAppliedLens` for the same purpose.
- **`get`** folds the path into `s.address.street`.
- **`set`** recurses down the path. At each level it calls `copy` with **every** field: the one on the path gets the
  recursively updated value, and the others are copied as they are. In source code you write `copy(street = v)` and
  the compiler fills in the rest from default arguments. A macro that builds an `Apply` tree gets no such help: the
  tree must list every argument.
- **`tpe.typeArgs`** passes `copy`'s type arguments, so `Box[Person]` gets `copy[Person](...)`. Without them a
  generic case class would fail with a type error.

**Compiler output** (from `peek`, lesson 04)

```text
expanded to:
(Lens.apply[Person, String](((s: Person) => s.address.street), ((`s₂`: Person, a: String) => `s₂`.copy(`s₂`.name, `s₂`.age, `s₂`.address.copy(a, `s₂`.address.city)))): Lens[Person, String])
```

That is the code you would have written by hand. The `s₂` is the printer renaming the second lambda's `s`, so the
two `s` parameters do not look the same.

**Program output**

```text
--- Step 2: a lens from a selector ---
Main St
Person(Alice,36,Address(Broadway,Springfield))
Person(Alice,36,Address(MAIN ST,Springfield))
```

eo builds its setter differently: through Hearth's `CaseClass.construct`, which calls the primary constructor once
per field instead of `copy`. Both work. A constructor call also works for types without a `copy` method.

---

## Step 3: composing lenses, and generic case classes

```scala
  val byHand = lens[Person](_.address).andThen(lens[Address](_.city))
  println(byHand.replace(alice, "Shelbyville"))
  val content = lens[Box[Person]](_.content.age)
  println(content.modify(_ + 1)(Box("gift", alice)))
```

**Program output**

```text
--- Step 3: composing lenses, and generic case classes ---
Person(Alice,36,Address(Main St,Shelbyville))
Box(gift,Person(Alice,37,Address(Main St,Springfield)))
```

`lens[Person](_.address.street)` and `lens[Person](_.address).andThen(lens[Address](_.street))` give the same
results, but the composed version allocates two `Lens` objects and calls `get` twice when setting. The single
macro-generated lens is what you would write by hand.

eo's README describes its goal like this: "An optic should cost no more than the code you would write by hand". Its
macro handles one field per selector: eo's `extractSingleFieldName` rejects `_.a.b` with a "Nested paths ... are not
yet supported" message, and nested optics are built with `andThen`.

---

## Step 4: errors point at the bad part of the lambda

```scala
  val other = alice
  typeCheckErrors("lens[Person](_.initial)").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("lens[Person](p => p.name.length)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("lens[Person](p => p.address.street.toUpperCase)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("lens[Person](p => other.address)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("lens[Person](p => p)").foreach(e => println(s"compile error: ${e.message}"))
```

**Program output**

```text
--- Step 4: errors point at the bad part of the lambda ---
compile error: `initial` is not a case class field of lesson15.Person
compile error: a selector may only read fields, like `_.a.b`, but found: p.name.length()
compile error: a selector may only read fields, like `_.a.b`, but found: p.address.street.toUpperCase()
compile error: a selector must start at its parameter `p`, not at `other`
compile error: the selector selects nothing: write a field, like `_.name`
```

Each of these would compile as an ordinary lambda. The macro rejects them because it cannot turn them into a setter:

| Selector | Why it cannot be a lens |
|---|---|
| `_.initial` | `initial` is a `val` computed from `name`: there is no `copy(initial = ...)` |
| `p => p.name.length` | `length()` is a method call: the tree is an `Apply`, not a `Select` |
| `p => other.address` | the path does not start at the lambda's parameter |
| `p => p` | an empty path: use an identity lens (an `Iso`) instead |

Note `length()` with parentheses: `String.length` is a Java method, so even `p.name.length` is a call.

---

## Summary

- A selector lambda is `Lambda(List(param), body)`, and its body is a chain of `Select`s ending at `Ident(param)`.
  Strip `Inlined`, `Typed` and empty `Block` wrappers first.
- Compare **symbols**, not printed names, to decide whether a path starts at the parameter.
- A tree built by hand gets no default arguments: a `copy` call must list every field.
- Pass `typeArgs` to `copy` (or to a constructor) so generic case classes work.
- Validate the selector and report at `sel.pos`: an error that points at `initial` is much easier to act on than
  one that points at the whole call.

**Next:** [16 · A configuration DSL in types](16-type-level-configuration-dsl.md) uses `fieldPath` to build a
Chimney-style `into[B].withFieldConst(...).transform`.
