# 17 · Notes from production macro libraries

The earlier lessons build small macros. This page looks at two real libraries and at what their release notes and
source code show about writing macros that other people depend on:

- **[Chimney](https://github.com/scalalandio/chimney)** converts between data types
  (`user.into[UserDto].transform`). Its macros are some of the largest in the Scala ecosystem, and its
  [release notes](https://github.com/scalalandio/chimney/releases) are unusually detailed about how they work.
  Chimney 2.x is built on Hearth (lessons 08 - 13).
- **[eo](https://github.com/Constructive-Programming/eo)** is an optics library for Scala 3 (lenses, prisms,
  traversals), built on cats. Its `eo-generics` module derives optics with macros written with Hearth and
  `quotes.reflect`.

This page has no code to run. Each section links to the lesson that teaches the technique, and ends with what to
take from it. Chimney is cited by release (for example *2.1.0*) and pull request number (`#903`), so you can look up
the details. eo is cited by file, in its `generics` and `core` modules.

---

## 1. Put the shared macro code in a library

Chimney's macros used to share a private module, `chimney-macro-commons`. 1.8.0 moved it to its own repository, and
2.0.0 replaced it with Hearth (`#903`), which the release calls cross-platform metaprogramming primitives shared with
other Hearth-based libraries. eo's `HearthMacro.scala` sets up its macros on Hearth's base class:

```scala
abstract private[eo] class HearthMacro(q: Quotes) extends _root_.hearth.MacroCommonsScala3(using q)
```

The 2.0.0-M2 notes argue that breaking changes in that module should not affect users, because its code is "used
only in macros". It runs inside the compiler, at compile time, so nothing in the user's program links against it.

**Take away:** the helpers every macro needs (parse a case class, match on an enum, summon an implicit, aggregate
errors, log) are a library, not something to rewrite per project. That is what Hearth is (lesson 08).

But eo also shows that a library does not have to be all-or-nothing. `LensMacro.scala` reads field names with plain
`quotes.reflect` (`TypeRepr.of[S].typeSymbol.caseFields`) instead of Hearth's `cc.caseFields`, because, per its
comment, the Hearth version forces the companion object (issue `#171`). Mixing both is fine (lesson 09).

---

## 2. Read trees by their structure, never by their printed text

Chimney's DSL has selectors like `_.field`, `.matching[A]`, `.everyItem`. 2.1.0 rewrote the selector parser on top of
Hearth's `DestructuredExpr` (kubuszok/hearth `#385`), and the release notes list what got simpler:

- Scala 3 **context-function** selectors (`ChimneySelector ?=> From => T`) are unwrapped with
  `DestructuredExpr.skipContextualWrappers`. Chimney no longer has to recognise each wrapper shape the compiler can
  produce (a block that binds the given, or a nested lambda).
- The receiver of a path method is read with `MethodCall.receiver`, which treats Scala 2 implicit classes and Scala 3
  extension methods the same way.
- References to local `val`s and to the enclosing method's parameters are recognised as `LocalReference`s "instead of
  matching the printed tree".

eo's `MacroSelectors.scala` does it by hand: unwrap `Inlined` and `Typed`, match `Lambda(_, body)`, then
`Select(receiver, name)`, and accept only a receiver that is an `Ident`.

**Take away:** lesson 15's `fieldPath` follows the same rules: strip wrappers, match `Lambda`, walk `Select`s, and
compare **symbols**. Code that matches `tree.show` text breaks when the printer changes, when a name is shadowed, or
when the compiler adds a wrapper. Every wrapper you have not seen yet is a bug report waiting to happen.

---

## 3. Configuration in types, values in a store

The Chimney DSL (`withFieldConst`, `withFieldRenamed`, flags like `enableDefaultValues`) records each call in the
builder's type. 2.0.0 calls it an "internal type-level config representation (which should not be used directly,
but which has to be publicly visible to work)". It also changed the runtime half (`#602`):

- the runtime data store went from a `Vector[Any]` to a linked list of cells, so each DSL call prepends one cell;
- "the macros try to flatten DSL chains at compile time into a single pre-initialized array allocation" when the
  whole chain is visible to the macro;
- the store turns into an `Array` only when an index is first read.

**Take away:** lesson 16 builds the simple version (a `Vector`). The type has to be public, because the user's code
mentions it (it is the type of `val step1`), even though no one should write it by hand. The runtime cost of a DSL
is in the store, and a macro that sees the whole chain can remove even that.

---

## 4. Use givens to scope a DSL

The path extensions `.matching`, `.everyItem`, `.everyMapKey`, `.matchingSome` and others only make sense inside a
selector, like `_.items.everyItem.name`. In 2.0.0 (`#770`) they require a `ChimneySelector` given, and only DSL
selector lambdas provide one, through a context function (`ChimneySelector ?=> From => T`). Outside a selector,
`.everyItem` does not compile. The release notes say this is safe because selector functions are inline macro
parameters: they are never actually called.

**Take away:** a given that only exists in one place is a compile-time permission. The pattern, as a sketch:

```scala
final class InSelector private ()                      // no public constructor: users cannot make one
extension [A](as: List[A]) def everyItem(using InSelector): A = ???  // never called at run time
inline def withField[A](inline path: InSelector ?=> To => A) = ...  // only here is an InSelector given
```

The macro reads `everyItem` from the tree, the same way lesson 15 reads `Select` nodes.

---

## 5. Be careful with implicit priority

Chimney 2.0.0 exists because of a change in Scala 3.7: the release notes say Chimney relied on implicit priorities
that "got changed in 3.7.0", and fixing it needed a breaking release (the API rewrite in `#713`). 2.0.0 also uses
Hearth's macro plugins, "so that importing implicits is less needed".

eo's `Composer.scala` uses the classic priority pattern. Direct conversions are givens in `object Composer`, and the
transitive fallback lives in a parent trait, so it is only tried when nothing more specific matches:

```scala
object Composer extends LowPriorityComposerInstances
// in LowPriorityComposerInstances:
given chainViaTuple2[F[_, _], G[_, _]](using f2tuple: Composer[F, Tuple2], tuple2g: Composer[Tuple2, G])
```

eo's `Optic.scala` has a comment about a related trap: once a receiver is one of the concrete classes, its `andThen`
member overloads enter resolution, and "Scala 3 never falls back to extension methods when they all fail". That is
why one `andThen` is a trait member and not an extension.

**Take away:** when a macro or a derivation depends on which given wins, test it on every Scala version you support.
Prefer an explicit decision inside the macro (lesson 16's `case` order) to a chain of prioritised implicits.

---

## 6. Make the macro observable

Chimney 2.0.0 (`#908`) added a debugging API:

- `import io.scalaland.chimney.debug._` logs one derivation;
- `-Xmacro-settings:chimney.logDerivation=true` logs every derivation in the project;
- `-Xmacro-settings:chimney.timeout=30s` changes the expansion timeout.

1.7.1 fixed a subtle bug: turning on logging for one derivation counted as a configuration override, which changed
the result (`#682`). Logging must never change what is generated.

**Take away:** lessons 11 and 12 use Hearth's logging and `Debug`. Lesson 16 shows `-Xmacro-settings` from plain
Scala 3, with the reflection workaround that keeps `@experimental` from spreading.

---

## 7. Let the user decide how much is derived

Automatic derivation is convenient, but a deep, accidental derivation can be slow to compile and hard to read. 2.0.0
(`#909`) added an opt-in policy: `-Xmacro-settings:chimney.policy.*` plus an import, so that automatic structural
derivation only happens in allowed scopes, and anything else is a compile error. The release links a blog post on
"sanely-automatic derivation". 1.7.3 started caching intermediate results during expansion (`#691`), and its docs
explain why some usages recurse forever.

**Take away:** lesson 13 covers recursion and caching. A per-project switch for derivation, like lesson 16's log
switch, is a few lines of code.

---

## 8. Error messages are API

From the Chimney release notes:

- 1.8.0 (`#694`): failed derivations report "more detailed paths to nested failed transformation".
- 1.6.0 (`#655`, `#656`): error paths show where a value came from, as `<const for _.targetField>` or
  `<computed for _.targetField>`.
- 2.0.0 (`#765`): a stray `}` in a suggested fix.
- 2.1.2 (`#1007`): a hint suggested `.enableDefaultValueForType`, which does not exist. The real method is
  `.enableDefaultValueOfType`.

eo's macros prefix each message with the call that failed, and list what would have been valid:

```scala
s"lens[${Type.prettyPrint[S]}]: $reason"
"'$name' is not a field of $typeShown. Known fields: ..."
```

`PrismMacro.scala` goes further: when `A` is not a direct child of `S`, it suggests composing two prisms,
`prism[S, Child].andThen(prism[Child, Grandchild])`.

**Take away:** test error messages like any other output (lesson 12, `typeCheckErrors`). Lesson 16 collects all
missing fields into one message and suggests only fixes that exist for that field.

---

## 9. Type equality is not type spelling

eo's `MacroSelectors.scala` builds tuple types with `TupleN` up to arity 22, and as an `A *: B *: ...` chain above
that:

```scala
if ts.sizeIs <= 22 then Symbol.requiredClass(s"scala.Tuple${ts.size}").typeRef.appliedTo(ts)
```

Its comment (issue `#96`) explains why: `T1 *: T2 *: EmptyTuple` and `(T1, T2)` are `=:=`, but they are not
interchangeable when a Hearth derivation has to **construct** a value of the type. Named tuples are built the same
way, as `TypeRepr.of[scala.NamedTuple.NamedTuple].appliedTo(List(namesTpe, valuesTpe))`, with the names as literal
string types.

**Take away:** `=:=` answers "are these the same type?". Code that constructs or pattern-matches on a type often
needs to know *how it is written*. When you generate a type, generate the spelling users would write. Lesson 16 sees
the other side: the printer shows `A *: B` as `*:[A, B]`.

---

## 10. A test list of edge cases

Every item below was a bug fixed in a Chimney release. Each is a type shape that a lesson-11-style derivation would
probably get wrong. Use the list to test your own macros:

| Edge case | Chimney release |
|---|---|
| a type reached through a Scala 3 `export` alias | 1.8.2 (`#758`), and again in 2.1.2 (`#986`) |
| `private` and `private[pkg]` enums and singletons | 2.1.2 (`#998`, `#1002`) |
| `::` (a non-empty `List`) as a collection | 2.1.2 (`#989`) |
| opaque types inside `Option` | 2.1.1 (`#962`, `#970`) |
| a generic sealed hierarchy into a non-generic one | 2.0.0 (`#707`) |
| an override silently dropped when the target is `Option[T]` | 2.0.0 (`#935`) |
| DSL calls chained inside an `inline def` | 1.10.0 (`#857`) |
| constructor parameter order (stable, same on Scala 2 and 3) | 1.10.0 (`#818`) |
| inherited fields | 1.10.0 (`#835`) |
| Scala 2 and Scala 3 trees differ for default values and `@BeanProperty` | 1.6.0 (`#647`) |
| warnings in **generated** code (an unused parameter) | 2.1.1 (`#966`, `#968`) |

The last row deserves attention: users compile with `-Wunused:all` and fatal warnings (eo's build does both), so a
warning in code the macro generated is a compile error in their project.

---

## 11. Let other libraries extend the macro

Chimney 2.1.1 made its macro extension API public (`ChimneyMacroExtension`, `#982`), so another library can add
transformation rules for its own types with access to the derivation engine, instead of shipping implicit instances.
The release notes add that Hearth's cross-quotes plugin is only needed for an extension that is cross-compiled for
Scala 2 and 3 from one source.

eo's README lists a Chimney integration among its modules.

---

## eo: the type-level design around the macros

eo's macros are small. The interesting Scala 3 code is in its core. One trait covers every optic family:

```scala
trait Optic[S, T, A, B, F[_, _]] extends Serializable:
  type X
  def to(s: S): F[X, A]
  def from(b: F[X, B]): T
```

The class comment calls this an "existential encoding of a profunctor optic". `X` is a type member that each optic
chooses for itself (the part of `S` that is not `A`), and `F` is the "carrier": "`Tuple2` for Lens, `Either` for
Prism, `Affine` for Optional, …". From the same file:

- `andThen` is an `inline def` that finds its composition evidence at compile time with
  `summonInline[AssociativeFunctor[F, self.X, o.X]]` (lesson 02).
- capabilities are extension methods that only exist when the carrier supports them: `get` needs `Accessor[F]`,
  `modify` needs `ForgetfulFunctor[F]`, `reverseGet` needs `ReverseAccessor[F]`. Calling `get` on a prism is not a
  runtime error, it does not compile.
- a cross-carrier `andThen` returns `Optic[S, T, C, D, m.Out]`, a path-dependent type computed by the `Morph`
  instance that was found.
- the profunctor instance uses a type lambda, `Profunctor[[S, T] =>> Optic[S, T, A, B, F]]`.

The README states the goal: "An optic should cost no more than the code you would write by hand", and the project
benchmarks allocations against Monocle. Lesson 15's macro lens has the same goal: its `peek` output is the code you
would write.

---

## Reading order

If you want to read the real code after this course:

1. eo's `generics/.../MacroSelectors.scala`, then `LensMacro.scala` (compare with lesson 15) and `PrismMacro.scala`
   (`Enum.parse` and `matchOn`, compare with lesson 10).
2. eo's `core/.../optics/Optic.scala` and `compose/Composer.scala`, for inline composition and given priority.
3. Chimney's [macro extensions cookbook](https://chimney.readthedocs.io/en/stable/cookbook/#chimney-macro-extensions),
   then the release notes for 2.0.0 and 2.1.0, with the pull requests they link.

**Next:** [18 · Metaprogramming in code generators](18-metaprogramming-in-code-generators.md). **Back to the
[course overview](README.md).**
