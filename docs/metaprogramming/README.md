# Scala 3 Metaprogramming, from `inline` to Hearth

A hands-on course in sixteen lessons, plus an introduction and a closing page of notes from real libraries. Each lesson is a pair of real source files in this repository: the **definitions**
(inline methods, macros) and a **`@main` program** that uses them. Every output block in these pages was pasted from
an actual compile and run of that code with Scala 3.9.0 and Hearth 0.4.6. None of it is invented.

New to the topic? Start with [00 · What is metaprogramming?](00-what-is-metaprogramming.md): definitions of
metaprogramming and macros, why you might need them, and when you should not use them.

## The one idea behind everything

Normal code runs when your **program** runs. Metaprogramming is code that runs when your program is **compiled**, and
whose result is more code, which is pasted where you called it:

```text
COMPILE TIME (inside the Scala compiler)                                   RUNTIME
┌───────────────────┐    ┌───────────────────┐    ┌───────────────────┐    ┌───────────────────┐
│ 1. you call it    │───►│ 2. the compiler   │───►│ 3. code is pasted │───►│ 4. the JVM runs   │
│    power(x, 4)    │    │    runs the macro │    │    x*x*x*x        │    │    that code      │
└───────────────────┘    └───────────────────┘    └───────────────────┘    └───────────────────┘
```

Everything in this course is a variation on "what can the compiler compute or generate for me in step 2?":

| Tool | What step 2 can do | Lessons |
|---|---|---|
| `inline` | copy a method's body into the call site, simplifying `if`/`match` on known values | 01 |
| `scala.compiletime` | read literal types, branch on types, look up givens, raise custom errors | 02 |
| `Mirror` + `derives` | see the fields/cases of case classes and enums, derive type classes | 03 |
| Quotes `'{ }` and splices `${ }` | run **your own Scala code** inside the compiler and return code (macros) | 04, 05, 06 |
| `quotes.reflect` | inspect and build raw compiler trees, types and symbols; generate defs, classes and types | 07, 13 - 16 |
| **Hearth** | a standard library for macros: types, case classes, enums, derivation, errors, logging | 08 - 13 |

## The lessons

| # | Lesson | You will learn |
|---|---|---|
| 00 | [What is metaprogramming?](00-what-is-metaprogramming.md) | definitions, what macros are, why (and why not) to use them |
| 01 | [inline](01-inline.md) | inline methods, inline parameters, `inline if`, `inline match`, `transparent inline`, compile-time recursion |
| 02 | [scala.compiletime](02-compiletime-ops.md) | `constValue`, `erasedValue`, `summonInline`, `summonFrom`, `error`, `codeOf`, type-level arithmetic |
| 03 | [Mirrors and derivation](03-mirrors-and-derivation.md) | `Mirror.ProductOf` / `SumOf`, `derives`, deriving a `Show` type class |
| 04 | [Quotes and splices](04-quotes-and-splices.md) | your first macros: `Expr`, `'{ }`, `${ }`, `report`, unrolling, staging levels |
| 05 | [Inspecting expressions](05-inspecting-expressions.md) | `.value`, `FromExpr` / `ToExpr`, quote patterns, `Varargs`, compile-time validation |
| 06 | [Types in macros](06-types-in-macros.md) | `Type[A]`, `'[t]` type patterns, generating code per type, `Expr.summon` |
| 07 | [Reflection](07-reflection.md) | `asTerm`, trees, `TypeRepr`, `Symbol`, building `Select` / `Apply` by hand, positions |
| 08 | [Hearth: first steps and types](08-hearth-first-steps.md) | the Hearth "cake", `Type` printing, predicates, children, relations |
| 09 | [Hearth: expressions and environment](09-hearth-expressions.md) | `sourceCode`, `plainPrint`, `Environment`, `summonImplicit`, `Expr.quote` / `Expr.splice` |
| 10 | [Hearth: case classes and enums](10-hearth-case-classes-and-enums.md) | `CaseClass`, `Enum`, `SingletonValue`, `MIO` error aggregation |
| 11 | [Hearth: deriving a type class](11-hearth-derivation.md) | a complete JSON encoder derivation with rules, recursion, logs and aggregated errors |
| 12 | [Debugging, testing and pitfalls](12-debugging-testing-pitfalls.md) | `Debug.*InIDE`, testing macros with munit, and the error messages you will meet |
| 13 | [Recursive types](13-recursive-types.md) | cycle detection, one generated `def` per type (`Symbol.newMethod`), Hearth's `ValDefsCache` |
| 14 | [Generating definitions](14-generating-definitions.md) | `Symbol.newVal`, `Symbol.newClass`, `Refinement` + `Selectable` typed records |
| 15 | [Selector lambdas and lenses](15-selector-lambdas-and-lenses.md) | parsing `_.a.b`, generating a lens with nested `copy`, precise selector errors |
| 16 | [A configuration DSL in types](16-type-level-configuration-dsl.md) | a Chimney-style `into[B].withFieldConst(...).transform`: config in types, values in a store, `-Xmacro-settings` |
| 17 | [Notes from production libraries](17-notes-from-production-libraries.md) | what Chimney's release notes and eo's sources teach about real-world macros (reading, no code) |
| 18 | [Metaprogramming in code generators](18-metaprogramming-in-code-generators.md) | every macro use in smithy-playground (Mirror and Hearth codecs, `TypeRegistry.of`) and openapi-generator's sttp4/jsoniter client (`ParamEncoding` macro, jsoniter config read from its tree) |

Lessons 01 - 07 are plain Scala 3 and build on each other. Lessons 08 - 12 redo the same ideas with Hearth, so you can
see exactly what it saves you. If you already know quotes and splices, you can start at lesson 08. Lessons 13 and 14
are advanced: recursive types (plain Scala 3 and Hearth), and generating vals, classes and types with reflection.
Lessons 15 and 16 rebuild two techniques from real libraries (eo's macro lenses, Chimney's DSL), and page 17 collects
what those libraries' release notes and sources teach. Page 18 reads two code generators that hand their codecs to
macros (smithy-playground and openapi-generator's sttp4/jsoniter client).

## Where the code lives

```text
tutorial/
  macros/    lessons 01-07, 13-16, 18: macros in plain Scala 3          (sbt project: tutorialMacros)
  hearth/    lessons 08-11, 13: macros written with Hearth              (sbt project: tutorialHearth)
  examples/  every call site: one @main program per lesson, plus tests  (sbt project: tutorialExamples)
```

Why three projects? **A macro must be compiled before the code that calls it.** The compiler runs your macro's
implementation as ordinary JVM code, so that code has to be compiled already. Scala 3 refuses to call a macro from the
file that defines it (lesson 12 shows the error), and the clean way to respect this is to put definitions and call sites
in separate projects. Hearth lives in its own project because its Cross Quotes compiler plugin rewrites every
`Type.of[...]` in a project, which would change the meaning of the plain-Scala lessons.

The tutorial projects are defined at the bottom of `build.sbt`. They are not part of your `root` project, so
`sbt --client compile` on its own does not touch them.

## How to run a lesson

```bash
sbt --client "tutorialExamples/runMain lesson04.lesson04"   # any lesson: lessonNN.lessonNN
sbt --client "tutorialExamples/test"                        # the macro tests from lesson 12
```

The lessons show two kinds of output:

- **Compiler output:** messages printed **while compiling** (by `report.info`, by our `peek` helper, by Hearth's
  `Environment.reportInfo`). sbt prints them with an `[info]` or `[warn]` prefix. In these pages the prefix is removed
  so the message is easier to read. sbt only prints them when the file is actually recompiled, so to see them again
  run `sbt --client "tutorialExamples/clean; tutorialExamples/compile"`.
- **Program output:** what `println` prints when the `@main` program **runs**.

## The `peek` helper

Lessons 01 - 07 use a tiny macro, `tools.Peek.peek(expr)`, from
[tutorial/macros/src/main/scala/tools/Peek.scala](../../tutorial/macros/src/main/scala/tools/Peek.scala). It returns
`expr` unchanged, and while compiling it prints the code the compiler actually produced for `expr`. That lets us
*see* what `inline` and macros generate. Lesson 04 explains how it works, but you can use it from lesson 01 on.

## A note on code style

This build compiles with `-no-indent`, so all code uses braces. It also runs with `-Xcheck-macros`, which makes the
compiler double-check every tree a macro returns. Keep that flag on while learning: it turns subtle macro bugs into
clear errors (lessons 07, 10 and 12 show what it catches).
