# 16 · A configuration DSL in types

Chimney converts one case class into another:

```scala
form.into[User]
  .withFieldConst(_.id, 42L)
  .withFieldRenamed(_.email, _.contact)
  .withFieldComputed(_.age, f => 2026 - f.yearOfBirth)
  .transform
```

Every call before `.transform` is a normal method call that returns a builder. But `.transform` is a macro, and it
generates `new User(...)` **at compile time**. How does a macro know which fields were configured by the earlier
calls, which ran in other expressions, maybe in other `val`s?

The answer is the technique this lesson builds: **each DSL call adds an entry to the builder's type**. The values
(`42L`, the lambda) are stored at run time, and the *description* of each call is stored in the type, where the macro
can read it. Chimney 2.0 describes its version as an "internal type-level config representation (which should not
be used directly, but which has to be publicly visible to work)".

**Files**

- macro: [tutorial/macros/src/main/scala/lesson16/Dsl.scala](../../tutorial/macros/src/main/scala/lesson16/Dsl.scala)
- program: [tutorial/examples/src/main/scala/lesson16/Main.scala](../../tutorial/examples/src/main/scala/lesson16/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson16.lesson16"`

The test data:

```scala
// tutorial/examples/src/main/scala/lesson16/Main.scala
final case class SignupForm(name: String, email: String, yearOfBirth: Int)
final case class User(id: Long, name: String, contact: String, age: Int, active: Boolean = true)
final case class Profile(name: String, email: String)
```

`SignupForm` → `Profile` needs no configuration: both fields exist in the source with the same name and type.
`SignupForm` → `User` needs four decisions: where `id`, `contact`, `age` and `active` come from.

---

## Step 1: the builder and the config entries

```scala
// tutorial/macros/src/main/scala/lesson16/Dsl.scala
final class FieldConst[Name, Index]    // target field `Name` takes the value at `store(Index)`
final class FieldComputed[Name, Index] // target field `Name` = `store(Index)` applied to the source
final class FieldRenamed[From, To]     // target field `To` comes from source field `From`
final class DefaultValues              // missing fields may use their default value

final class Into[From, To, Config <: Tuple](val source: From, val store: Vector[Any])
```

The four classes are never instantiated. They exist only to be written inside the `Config` tuple type, with literal
types as arguments: `FieldConst["id", 0]` means "field `id` gets `store(0)`".

`Into` has two halves:

| Part | Lives in | Holds | Read by |
|---|---|---|---|
| `Config` | the **type** | what each DSL call asked for | the `transform` macro, at compile time |
| `store` | the **object** | the values those calls passed (`42L`, a lambda) | the generated code, at run time |

The macro cannot read `store`: at compile time, `42L` may not exist yet (it could be `readLine().toLong`). It can
read `Config`. So `Config` says *where* each value is, and `store` holds it.

---

## Step 2: each DSL call is a transparent macro

```scala
  extension [From](source: From) {
    def into[To]: Into[From, To, EmptyTuple] = new Into(source, Vector.empty)
  }

  extension [From, To, C <: Tuple](into: Into[From, To, C]) {

    // Step 2: each DSL method is a transparent macro. It checks the selector NOW, at the call,
    //         and returns a builder whose type has one more config entry.
    inline transparent def withFieldConst[A](inline selector: To => A, value: A): Any =
      ${ constImpl[From, To, C, A]('into, 'selector, 'value, computed = false) }

    inline transparent def withFieldComputed[A](inline selector: To => A, f: From => A): Any =
      ${ constImpl[From, To, C, A]('into, 'selector, 'f, computed = true) }

    inline transparent def withFieldRenamed[A, B](
        inline from: From => A,
        inline to: To => B
    ): Any = ${ renamedImpl[From, To, C, A, B]('into, 'from, 'to) }

    // A flag needs no macro: it only adds a type to the config.
    def enableDefaultValues: Into[From, To, DefaultValues *: C] = new Into(into.source, into.store)
```

Why `transparent`? The new type depends on the selector: `withFieldConst(_.id, ...)` must return
`Into[..., FieldConst["id", 0] *: C]`, and the string `"id"` only exists after the macro has read the lambda. A
`transparent inline` method can return a more precise type than it declares (lesson 01), so the declared `Any` is
replaced by the exact type of the generated expression.

The macro turns the field name and the next free store slot into literal types, and splices them into the new type:

```scala
  def constImpl[From: Type, To: Type, C <: Tuple: Type, A: Type](
      into: Expr[Into[From, To, C]],
      selector: Expr[To => A],
      value: Expr[Any],
      computed: Boolean
  )(using Quotes): Expr[Any] = {
    import quotes.reflect.*
    val name  = ConstantType(StringConstant(topLevelField(selector.asTerm))).asType
    val index = ConstantType(IntConstant(stored[C])).asType // the next free slot in `store`
    (name, index) match {
      case ('[n], '[i]) =>
        if (computed) '{
          new Into[From, To, FieldComputed[n, i] *: C]($into.source, $into.store :+ $value)
        }
        else '{ new Into[From, To, FieldConst[n, i] *: C]($into.source, $into.store :+ $value) }
      case _ => report.errorAndAbort("unreachable")
    }
  }
```

- `topLevelField` is lesson 15's `fieldPath`, restricted to one field.
- `ConstantType(StringConstant("id"))` is the literal type `"id"`. `.asType` and the `'[n]` pattern turn it into a
  type variable `n` that a quote can use (lesson 06).
- `stored[C]` counts the entries of `C` that own a store slot. It reads the tuple type with a type pattern:

```scala
  private def tupleElements(using q: Quotes)(t: Type[?]): List[q.reflect.TypeRepr] = {
    import q.reflect.*
    t match {
      case '[h *: tail] => TypeRepr.of[h] :: tupleElements(Type.of[tail])
      case _            => Nil
    }
  }
```

The program prints the config after one call and after four, with a tiny `config` macro that shows `C`:

```scala
  val step1 = form.into[User].withFieldConst(_.id, 42L)
  val step2 = step1.withFieldRenamed(_.email, _.contact)
  val step3 = step2.withFieldComputed(_.age, f => 2026 - f.yearOfBirth)
  val step4 = step3.enableDefaultValues
  println(step1.config)
  println(step4.config)
  println(s"store: ${step4.store.size} values, store(0) = ${step4.store(0)}")
```

**Program output**

```text
--- Step 2: each DSL call adds one entry to the config TYPE ---
*:[FieldConst["id", 0], EmptyTuple]
*:[DefaultValues, *:[FieldComputed["age", 1], *:[FieldRenamed["email", "contact"], *:[FieldConst["id", 0], EmptyTuple]]]]
store: 2 values, store(0) = 42
```

`*:[A, B]` is how the printer spells `A *: B`. The newest call is at the front. The store has two values: `42` and
the `age` lambda. A rename needs no value, and the flag needs none either.

---

## Step 3: `transform` reads the config back

```scala
  private def readConfig[C <: Tuple: Type](using Quotes): (Map[String, Rule], Boolean) = {
    import quotes.reflect.*
    def str(t: TypeRepr): String = t match {
      case ConstantType(StringConstant(s)) => s
      case other                           => report.errorAndAbort(s"bad config: ${other.show}")
    }
    def int(t: TypeRepr): Int = t match {
      case ConstantType(IntConstant(i)) => i
      case other                        => report.errorAndAbort(s"bad config: ${other.show}")
    }
    val entries = tupleElements(Type.of[C])
    // the newest call is first in the tuple: reverse, so that later calls override earlier ones
    val rules = entries.reverse.flatMap { e =>
      e.asType match {
        case '[FieldConst[n, i]]    => List(str(TypeRepr.of[n]) -> Rule.Const(int(TypeRepr.of[i])))
        case '[FieldComputed[n, i]] =>
          List(str(TypeRepr.of[n]) -> Rule.Computed(int(TypeRepr.of[i])))
        case '[FieldRenamed[f, t]] => List(str(TypeRepr.of[t]) -> Rule.Renamed(str(TypeRepr.of[f])))
        case _                     => Nil
      }
    }
    val defaults = entries.exists(_ =:= TypeRepr.of[DefaultValues])
    (rules.toMap, defaults)
  }
```

Then, for each field of the target, in constructor order, it decides where the argument comes from:

```scala
          rules.get(field.name) match {
            case Some(Rule.Const(i))    => Right('{ $in.store(${ Expr(i) }).asInstanceOf[t] }.asTerm)
            case Some(Rule.Computed(i)) =>
              Right('{ $in.store(${ Expr(i) }).asInstanceOf[From => t].apply($in.source) }.asTerm)
            case Some(Rule.Renamed(src))                   => fromSource(src)
            case None if sourceFields.contains(field.name) => fromSource(field.name)
            case None                                      =>
              default.toRight(
                s"field `${field.name}: ${short(fieldTpe)}` has no source. Add one of:\n" +
                  ...
```

The order of the `case`s is the **priority of the rules**: explicit configuration first, then a source field with
the same name, then the default value. Chimney has many more rules (implicit instances, `Option` wrapping, value
classes, collections, sealed hierarchies), and their order is a recurring theme of its release notes. For example,
1.8.1 says: "Prioritize value class unwrapping rules over Option rules".

A default value is a method the compiler generates on the companion object. For `active: Boolean = true`, the 5th
constructor parameter, it is `User.$lessinit$greater$default$5` (the encoded name of `<init>$default$5`):

```scala
    def defaultOf(position: Int): Option[Term] = toCls.companionModule
      .methodMember("$lessinit$greater$default$" + (position + 1))
      .headOption
      .map(m => Ref(toCls.companionModule).select(m))
```

With `-Xmacro-settings:lesson16.log=true` in `build.sbt` (Step 6), the macro prints the code it generates:

**Compiler output**

```text
transform generated:
{
  val in: Into[SignupForm, Profile, EmptyTuple] = into$proxy5
  new Profile(in.source.name, in.source.email)
}
transform generated:
{
  val in: Into[SignupForm, User, *:[DefaultValues, *:[FieldComputed["age", 1], *:[FieldRenamed["email", "contact"], *:[FieldConst["id", 0], EmptyTuple]]]]] = step4
  new User(in.store.apply(0).asInstanceOf[Long], in.source.name, in.source.email, in.store.apply(1).asInstanceOf[Function1[SignupForm, Int]].apply(in.source), User.$lessinit$greater$default$5)
}
```

Read the second one argument by argument: `id` is `store(0)`, `name` is copied, `contact` is the renamed `email`,
`age` is the stored lambda applied to the source, and `active` is the default. No map lookups, no reflection at run
time. The only cost of the DSL is the `Vector` and the casts. `into$proxy5` is a `val` the inliner made for the
`into` extension receiver.

**Program output**

```text
--- Step 1: same field names need no configuration ---
Profile(Ada,ada@example.com)
...
--- Step 3: transform reads the config back and builds the target ---
User(42,Ada,ada@example.com,36,true)
User(42,Ada,ada@example.com,36,false)
--- Step 4: later calls override earlier ones ---
User(7,Ada,ada@example.com,36,true)
```

In Step 4, `step4.withFieldConst(_.id, 7L)` adds `FieldConst["id", 2]` in front of the old `FieldConst["id", 0]`.
`readConfig` reverses the list before `toMap`, so the newer entry wins. The old `42` stays in the store, unused.
Chimney 2.0 handles this better: its store is a linked list of cells, and "the macros try to flatten DSL chains at
compile time into a single pre-initialized array allocation" when the whole chain is visible to the macro.

---

## Step 4: one `val`, built with `Symbol.newVal`

The generated code starts with `val in = ...` so that the builder expression is evaluated once. The first version of
this lesson wrote it as a quote:

```scala
val result = '{ val in = $into; ${ build('in) } }
```

It compiled, but every expansion failed:

```text
Exception occurred while executing macro expansion.
scala.quoted.runtime.impl.ScopeException: Expression created in a splice was used outside of that splice.
...
Hint: A common reason for this to happen is when a `def` that creates a `'{...}`
      captures an outer instance of `Quotes`. If this `def` is called in a splice
      it will not track the `Quotes` provided by that particular splice.
      To fix it add a `given Quotes` to this `def`.
```

`build` and its helpers create quotes with the `Quotes` of `transformImpl`. The nested splice `${ build('in) }` runs
with a **different** `Quotes`, the one for that splice. Mixing the two is what the error is about. The hint (add a
`given Quotes` to the helper) does not fit here, because `build` works with `Symbol`s and `Term`s of the outer
`Quotes`. The fix is to build the `val` with reflection (lesson 14), so that everything uses one `Quotes`:

```scala
    val inSym = Symbol.newVal(
      Symbol.spliceOwner,
      "in",
      TypeRepr.of[Into[From, To, C]],
      Flags.EmptyFlags,
      Symbol.noSymbol
    )
    val body   = build(Ref(inSym).asExprOf[Into[From, To, C]])
    val result =
      Block(List(ValDef(inSym, Some(into.asTerm.changeOwner(inSym)))), body.asTerm).asExprOf[To]
```

---

## Step 5: errors, all of them at once

```scala
  typeCheckErrors("form.into[User].transform").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("form.into[User].withFieldRenamed(_.yearOfBirth, _.contact)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
  typeCheckErrors("form.into[User].withFieldConst(_.name.length, 1)").foreach(e =>
    println(s"compile error: ${e.message}")
  )
```

**Program output**

```text
--- Step 5: errors, all of them at once ---
compile error: cannot transform SignupForm into User:
  field `id: Long` has no source. Add one of:
    .withFieldConst(_.id, ...)
    .withFieldComputed(_.id, from => ...)
    .withFieldRenamed(_.someField, _.id)
  field `contact: String` has no source. Add one of:
    .withFieldConst(_.contact, ...)
    .withFieldComputed(_.contact, from => ...)
    .withFieldRenamed(_.someField, _.contact)
  field `age: Int` has no source. Add one of:
    .withFieldConst(_.age, ...)
    .withFieldComputed(_.age, from => ...)
    .withFieldRenamed(_.someField, _.age)
  field `active: Boolean` has no source. Add one of:
    .withFieldConst(_.active, ...)
    .withFieldComputed(_.active, from => ...)
    .withFieldRenamed(_.someField, _.active)
    .enableDefaultValues
compile error: cannot rename: the source field has type Int, the target needs String
compile error: a selector may only read fields, like `_.a.b`, but found: _$9.name.length()
```

Three design choices, all taken from how Chimney reports errors:

- **Collect, then fail.** `argument` returns `Either[String, Term]` for every field, and `build` fails once with
  all the `Left`s. A user with four missing fields fixes them in one compile, not four. (Hearth's `MIO`, lesson 10,
  does the same thing with less code.)
- **Suggest the fix.** Each message lists the DSL calls that would solve it, and `.enableDefaultValues` only appears
  for `active`, the one field that has a default. A hint must be correct: Chimney 2.1.2 fixed a hint that suggested
  `.enableDefaultValueForType`, a method that does not exist (the real one is `.enableDefaultValueOfType`).
- **Fail early when you can.** The rename error comes from `withFieldRenamed` itself, not from `transform`: the types
  of both fields are known at that call, so there is no reason to wait.

---

## Step 6: a switch in `build.sbt`

The compile-time log above is turned on by a compiler option:

```scala
// build.sbt, tutorialExamples
    scalacOptions += "-Xmacro-settings:lesson16.log=true" // lesson 16: a switch read by a macro
```

Chimney uses the same channel: `-Xmacro-settings:chimney.logDerivation=true` logs every derivation, and
`-Xmacro-settings:chimney.timeout=30s` changes the macro expansion timeout. The eo build passes
`circeDerivation.timeout=30s` and similar settings to the Kindlings derivations it uses, and a comment there warns
that a bare integer is silently ignored: the unit suffix is required.

A macro reads these settings with `CompilationInfo.XmacroSettings`. But that method is `@experimental` in Scala 3.9,
and calling it directly is an error:

```text
method XmacroSettings is marked @experimental

Experimental definition may only be used under experimental mode:
  1. in a definition marked as @experimental, or
  2. an experimental feature is imported at the package level, or
  3. compiling with the -experimental compiler flag.
```

All three options spread: marking `transformImpl` `@experimental` would make every caller experimental too, down to
the user's code. Hearth avoids this with Java reflection. Its source says "workaround to contain @experimental from
polluting the whole codebase". The lesson does the same:

```scala
  private def macroSettings(using Quotes): List[String] = {
    val info = quotes.reflect.CompilationInfo
    info.getClass.getMethod("XmacroSettings").invoke(info).asInstanceOf[List[String]]
  }
```

If you use Hearth, `Environment.XMacroSettings` does this for you (lesson 09), and `Environment.typedSettings` parses
the strings into structured data.

---

## Summary

| Idea | Where |
|---|---|
| a DSL call records itself in the builder's **type** | `FieldConst["id", 0] *: C` |
| `transparent inline` so the call site sees the new type | `withFieldConst`, `withFieldRenamed` |
| values that only exist at run time go in a **store**, the type records their index | `store(0)` |
| a flag is a type with no value and no macro | `enableDefaultValues` |
| the final macro reads the type back and generates plain code | `transform` |
| the order of the `case`s is the priority of the rules | explicit > same name > default |
| collect every error, suggest a fix, fail as early as possible | Step 5 |
| `-Xmacro-settings`, read without spreading `@experimental` | Step 6 |

**Exercises**

1. Add `.withFieldConst(_.address.city, ...)` for nested targets. `fieldPath` already returns the whole path; the
   config needs a path instead of a name (a tuple of literal types), and `transform` must recurse into the nested
   case class.
2. Define a `trait Transformer[A, B]` type class, and use a given instance when a field's types differ (Chimney
   does this before giving up): `Expr.summon[Transformer[a, b]]`, lesson 06.
3. Make unused source fields an error, behind a flag (Chimney has policies for unused source fields since 1.7.0).

**Next:** [17 · Notes from production macro libraries](17-notes-from-production-libraries.md).
