# 00 · What is metaprogramming? What are macros, and why use them?

This page has no code to run. It gives the definitions the rest of the course relies on, and answers the question to
ask before writing any macro: **do I need one?**

---

## Metaprogramming

> **Metaprogramming is writing programs that work on programs.** A metaprogram reads, checks, generates or changes
> code, the way a normal program reads, checks, generates or changes data.

You already rely on metaprogramming every day, mostly without noticing:

| Example | Who wrote the metaprogram | What it does with code |
|---|---|---|
| `case class User(name: String)` gets `equals`, `hashCode`, `copy`, `toString` | the Scala compiler | **generates** methods you did not write |
| `derives CanEqual`, `derives Show` (lesson 03) | the compiler + a library | **generates** a type class instance from the type's shape |
| Java reflection: `obj.getClass.getDeclaredFields` | the JVM | **reads** a class's structure while the program runs |
| protobuf / OpenAPI code generators | a separate tool | **generates** source files before compilation |
| munit's `assert(a == b)` showing the failing expression | a library macro | **reads** your source code and puts it in the message |

The key question is **when** the metaprogram runs:

| | Runtime metaprogramming | Compile-time metaprogramming |
|---|---|---|
| When | while your program runs | while your program is compiled |
| Example | Java reflection, `productElementNames` | `inline`, `Mirror`, macros |
| Sees | values and classes, with types partly erased | typed code and full types, including generics |
| Mistakes found | in production, as exceptions | at your desk, as compile errors |
| Cost | paid on **every** run | paid **once**, when compiling |

Scala 3 puts its effort into the **compile-time** column, and so does this course.

---

## Macros

> **A macro is a function that the compiler calls while compiling your code. Its arguments are pieces of code, and
> its result is a new piece of code that replaces the call.**

In Scala 3, a macro has two halves (lesson 04):

```scala
// what users call: an ordinary-looking method
inline def power(x: Double, inline n: Int): Double = ${ powerImpl('x, 'n) }

// what the compiler runs: a normal Scala function from code to code
def powerImpl(x: Expr[Double], n: Expr[Int])(using Quotes): Expr[Double] = ...
```

When the compiler meets `power(y, 4)`, it runs `powerImpl` **inside the compiler**. `powerImpl` receives the code
`y` and the code `4` as `Expr` values, and returns the code `y * y * y * y`. That code is compiled in place of the
call. At run time there is no `power` call and no loop left, only the multiplications.

Some important properties of Scala 3 macros:

- **Typed.** Macros work on type-checked trees, not on text. The result is type-checked again, so a macro cannot
  produce ill-typed code that slips through. C preprocessor macros, by contrast, paste raw text.
- **Hygienic.** Names inside generated code cannot accidentally capture or be captured by the user's names. Trees
  refer to definitions by symbol, not by name (lesson 14, Step 1).
- **Ordinary Scala.** The macro implementation is a normal function. It can use collections, pattern matching and
  libraries such as Hearth, and it is tested like other code (lesson 12).
- **Compiled first.** A macro must be compiled before the code that calls it, which is why this repository has
  separate modules (lesson 12, pitfall 1).

Macros are the most powerful tool on a ladder of compile-time features. Each rung can do more than the one before, and
costs more:

| Rung | Can do | Lessons |
|---|---|---|
| `inline` | copy a method body into the call site, simplify on known values | 01 |
| `scala.compiletime` | read literal types, branch on types, summon givens, raise custom errors | 02 |
| `Mirror` + `derives` | see the fields and cases of data types, derive type classes | 03 |
| quotes and splices (macros) | run any Scala code at compile time and return code | 04 – 06 |
| `quotes.reflect` | build any tree: methods, classes, types | 07, 13, 14 |

---

## Why you might need macros

Each reason below is shown in the course with real code and real output.

### 1. Remove boilerplate

Writing a JSON encoder, an `Eq`, a `Show`, or a mapping between two similar case classes for every type is repetitive
and error-prone. The structure of the type already says what the code must be. A macro reads the structure and writes
the code: lesson 11 derives a `JsonEncoder` for any case class, enum, `Option` or collection without a single
`derives` clause. Libraries: circe and jsoniter-scala (JSON), chimney (case class transformations).

### 2. Performance without giving up abstraction

Generic code usually pays at run time: reflection, boxing, walking a `Product` tuple. A macro generates code
specialized for the exact type, as if you had written it by hand. Lesson 11, Step 2 shows the result for `Address`: a
plain chain of string concatenations reading `home.street` and `home.city`. There is no instance, no reflection, and
no lookup. Lesson 04 unrolls `power(x, 4)` into multiplications.

### 3. Catch mistakes at compile time

If a value is known when compiling, it can be checked when compiling. Lesson 05's `hex("#12")` is a **compile error**
(`'#12' is not a #rrggbb color`), not an exception in production. The same idea checks SQL queries, regular
expressions, string formats, or configuration keys. Lesson 11 reports **every** field that cannot be encoded, with its
path, in one error.

### 4. Better messages and debugging tools

Macros can see the **source code** of their arguments. Lesson 09's `expect(x == 3)` prints the failing expression
and the values on each side. munit and ScalaTest assertions work the same way, and the `sourcecode` library gives a
function its caller's file and line number.

### 5. Types computed from code

Lesson 14's `record("name" -> "Ada", "age" -> 36)` gets the type `Record { val name: String; val age: Int }`, so
`ada.age.toUpperCase` does not compile. No one wrote that type: the macro computed it from the arguments. Typed SQL
libraries use the same trick to give query results precise types.

### 6. Generate what you cannot write by hand

Lesson 14 generates a class implementing any trait (`stub[Greeter]`). Lesson 13 generates a set of mutually
recursive methods for `Dept` and `Employee`. Mocking libraries, dependency-injection wiring (for example ZIO's
`ZLayer.make`), and serializers for recursive types all rely on this.

---

## Why you might **not** need them

Macros have real costs:

- **Compile time.** Every call runs your code inside the compiler, and big expansions are slow to type-check.
- **Harder to debug.** The code that runs is code nobody wrote. Lesson 12's `Debug` helpers and this course's `peek`
  exist because of this.
- **Harder to maintain.** Macro APIs (`quotes.reflect` especially) are large and full of compiler details. Lessons
  07, 10 and 13 each show a real error that only appeared under `-Xcheck-macros`.
- **Binary compatibility.** The generated code is compiled into your **users'** programs. Changing a macro in a
  library can break code that was compiled against the old version.

So the rule is: **use the lowest rung of the ladder that solves the problem.** Try plain code and type classes first,
then `inline`, then `Mirror`s. Reach for a macro when you need what only a macro gives: reading the code itself,
error messages written for your users, generating specialized code, or computing types. When you do, a library such
as Hearth (lessons 08–13) removes much of the low-level work.

**Next: [01 · inline](01-inline.md)**
