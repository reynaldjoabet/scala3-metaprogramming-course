# 18 · Metaprogramming in two code generators

This page reads two real projects that turn an API description into a Scala client:

- **smithy-playground** reads a [Smithy](https://smithy.io) model and generates a Scala 3 client. Its codecs are
  derived at compile time, in two interchangeable ways: with `Mirror`s and `inline` (lessons 01 - 03), or with a
  Hearth macro (lessons 08 - 13).
- **openapi-generator**'s `scala-sttp4-jsoniter` templates read an OpenAPI spec and generate an
  [sttp](https://sttp.softwaremill.com) client whose JSON codecs come from the
  [jsoniter-scala](https://github.com/plokhotnyuk/jsoniter-scala) macro.

Both use **two kinds of metaprogramming**, one after the other:

| When | What | smithy-playground | openapi-generator |
|---|---|---|---|
| before compiling | a program writes Scala **source text** | `ScalaClientGenerator.scala` (Scala strings) | `*.mustache` templates, filled by Java |
| while compiling | a macro writes the **code** of each codec | `ShapeCodec.struct` (Mirror) or `HearthCodec.derived` | `JsonCodecMaker.make` |
| while compiling | a macro checks and encodes request **parameters** | (none) | `ParamEncoding` (a macro the templates ship) |

The generator writes what it knows from the API description: names, fields, wire names, schemas. Then it writes
**one line** per type, a `given codec = <macro>[T]`, and lets the compiler do the rest. The reason: the codec for a
type depends on the codecs of all its fields, their fields, and so on. The compiler already knows every type, and a
macro can ask it. A template only has strings.

The first half of this page is about smithy-playground, and the second half about openapi-generator. Snippets are
copied from the projects, with their paths. The one runnable example (B2) is in this repository:

- macro: [tutorial/macros/src/main/scala/lesson18/ConfigFromTree.scala](../../tutorial/macros/src/main/scala/lesson18/ConfigFromTree.scala)
- program: [tutorial/examples/src/main/scala/lesson18/Main.scala](../../tutorial/examples/src/main/scala/lesson18/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson18.lesson18"`

---

## Every use, at a glance

This page covers **every** place where the two projects use `inline`, `scala.compiletime`, `Mirror`s, quotes,
reflection, a macro library, or derivation. The tables list them, with the section that explains each one.
Generated files are counted, not listed one by one: they are copies of what the generator writes.

**smithy-playground** (`modules/`, the root `src/` with the example clients, and `build.sbt`)

| Where | What | Technique | Section |
|---|---|---|---|
| `codegen/.../ScalaClientGenerator.scala` | writes `given codec = <derivation>[T](schema)` | source generation, `Derivation` enum | A1 |
| `protocol-tests/src/main` (generated) | 285 `HearthCodec.derived`, 19 `HearthCodec.enumValues`, 187 `TypeRegistry.of` | call sites | A1, A4 |
| `runtime/core/.../ShapeCodec.scala` | `struct`, `union`, `enumValues` | `Mirror`, `inline erasedValue`, `summonInline`, `constValue`, `summonFrom` + `ValueOf` | A2 |
| `runtime/core/.../Defaults.scala` | `Defaults.of[A]` | quoted macro, `Flags.HasDefault`, `Varargs` | A3 |
| `runtime/client-core/.../TypeRegistry.scala` | `TypeRegistry.of[E1 *: E2 *: EmptyTuple]` | `inline erasedValue`, a subtype test, `compiletime.error` | A4 |
| `runtime/core/.../Schema.scala`, `codecs/cbor/.../CborCodec.scala` | trait ids, `EpochTag` | `inline val` constants | A5 |
| `runtime/...`, generated enums and unions, `ScalaClientGenerator` | `derives CanEqual`, `CanEqual.derived` | type class derivation under `-language:strictEquality` | A5 |
| the codecs, the benchmarks | `var x: T = scala.compiletime.uninitialized` | not metaprogramming (see A5) | A5 |
| `derivation/hearth/.../HearthCodec.scala`, `internal/HearthCodecMacros.scala` | `derived`, `enumValues`, the Scala 3 adapter | macro entry points, `MacroCommonsScala3` | A6 |
| `derivation/hearth/.../internal/HearthCodecMacrosImpl.scala` | the whole derivation (1390 lines) | Hearth: `CaseClass`, `Enum`, `IsOption`, `IsCollection`, `IsValueType`, `MIO`, `ValDefsCache` | A6 |
| `derivation/hearth/.../debug.scala` | `import ...debug.logDerivation` | a given as a compile-time switch | A6 |
| `derivation/hearth/src/test/...` | `compileErrors(...)` tests, Kindlings (Iron, cats) | testing macros, macro extensions | A6 |
| `codegen/src/test/.../ScalaClientGeneratorSpec.scala` | `Derivation.Mirror` output | testing the generator's text | A1 |
| `src/main/scala/example/*` (generated) | 1,686 `HearthCodec.derived` in 8 example services (IAM, Cognito, DynamoDB, ...) | call sites | A1 |
| `src/test/scala/example/mirror/*`, `opaque/mirror/*` (generated) | the same clients with `Derivation.Mirror` | call sites, a second derivation | A7 |
| `src/test/scala/example/DerivationSpec.scala` | both derivations on one type, `compileErrors` for `TypeRegistry.of` | testing macros | A4, A7 |
| `src/test/scala/example/OpaqueTypesSpec.scala` | `typeChecks(...)` | testing that code does **not** compile | A5 |
| `build.sbt` | `-Xcheck-macros`, `-Xmax-inlines:64`, `-language:strictEquality` | compiler flags for macros and `inline` | A5 |
| `codecs/zio-blocks/.../ZioBlocksCodecs.scala` | `ZSchema[DynamicValue].derive(JsonFormat)` | **not** a macro: run-time derivation | A5 |

**openapi-generator** (`scala-sttp4-jsoniter/*.mustache`)

| Template | What | Technique | Section |
|---|---|---|---|
| `model.mustache` | `@named("...")`, `@stringified` on fields | annotations read by macros | B1 |
| `jsonSupport.mustache` | `inline given CodecMakerConfig`, `deriveJsonCodec` | config read from its tree (`FromExpr`) | B2 |
| `additionalTypeSerializers.mustache`, `jsonSupport.mustache` | codecs for `URI`, `OffsetDateTime`, circe's `Json` | implicit codecs the macro picks up | B2 |
| Java `ScalaSttp4JsoniterClientCodegen` | when to write `@stringified` | generator-side decision for the macro | B1 |
| `jsonSupport.mustache` + Java `jsonCodecNeedingTypes` | one `given XCodec = deriveJsonCodec` per wire type | choosing where macros run | B3 |
| `paramEncoding.mustache` | `ParamEncoding.query/path/header/cookie/form/...` | a hand-written quoted macro: rules, annotations, compile-time validation | B4 |
| `paramValue.mustache` | `ParamEncoder[T]`, `JsonCodecMaker.make` for `String` | a type class the macro summons | B5 |
| `enumCodec.mustache`, `enumStringCodec.mustache` | one shared `EnumCodec` class | **not** a macro: `values` and `ordinal` | B6 |
| `model.mustache`, `numericEnumProperty.mustache` | numeric enum codecs | **not** a macro: written out per enum | B6 |
| `build.sbt.mustache` | `jsoniter-scala-macros % "compile-internal"` | a compile-time-only dependency | B7 |
| `samples/.../style-examples/src/test/.../ParamEncodingSuite.scala` | the macro's exact compile errors | `typeCheckErrors` + `assertNoDiff` | B4 |
| `samples/.../style-examples/src/test/.../JsonSupportSuite.scala` | codecs derived the way `JsonSupport` derives them | testing the derived codecs | B2 |
| `src/test/java/.../ScalaSttp4Jsoniter*Test.java` | the generated text calls the macro | testing the generator's text | B4 |

`helpers.mustache` (an `extension` on sttp's `Request`) and `api.mustache` (the calls into `ParamEncoding`) use
ordinary Scala 3 features. They are mentioned in B4 only where they call the macro.

---

# Part A: smithy-playground

## A1. The generator writes one line per codec

The generator is ordinary Scala that builds strings. The choice of derivation is an enum whose cases carry the
name of the method to call:

```scala
// modules/codegen/src/main/scala/smithy/scala/codegen/ScalaClientGenerator.scala
enum Derivation(val struct: String, val union: String, val enumValues: String) derives CanEqual {

  case Mirror
      extends Derivation("rt.ShapeCodec.struct", "rt.ShapeCodec.union", "rt.ShapeCodec.enumValues")

  case Hearth
      extends Derivation(
        "smithy.scala.hearth.HearthCodec.derived",
        "smithy.scala.hearth.HearthCodec.derived",
        "smithy.scala.hearth.HearthCodec.enumValues"
      )

}
```

and every structure ends with:

```scala
      s"  given codec: rt.SchemaCodec[$name] = ${derivation.struct}[$name](schema)\n}\n"
```

The generated file for a Smithy union, with the default (Hearth) derivation:

```scala
// modules/protocol-tests/src/main/scala/protocoltests/restjson/SimpleUnion.scala
enum SimpleUnion derives CanEqual {

  case Int(value: scala.Int)
  case String(value: java.lang.String)

  /**
    * A member this client doesn't know (added to the model later).
    */
  case UnknownMember(name: java.lang.String)

}

object SimpleUnion {

  lazy val schema: rt.Schema = rt.Schema.aggregate(
    rt.ShapeId("aws.protocoltests.restjson", "SimpleUnion"),
    rt.ShapeType.Union,
    rt.Traits.empty
  )(
    rt.MemberDef("int", () => rt.Prelude.Integer, rt.Traits.empty),
    rt.MemberDef("string", () => rt.Prelude.String, rt.Traits.empty)
  )

  given codec: rt.SchemaCodec[SimpleUnion] =
    smithy.scala.hearth.HearthCodec.derived[SimpleUnion](schema)

}
```

The repository's example clients (IAM, Cognito, DynamoDB, ELBv2, KMS, SQS, Secrets Manager, a weather service)
are generated this way: 1,686 `HearthCodec.derived` lines under `src/main/scala/example`. The generator's own test
checks the text it writes for the `Mirror` option:

```scala
// modules/codegen/src/test/scala/smithy/scala/codegen/ScalaClientGeneratorSpec.scala
  test("derivation = mirror: the given codecs and enum values call the runtime's Mirror derivation instead") {
    val mirror = ScalaClientGenerator.generate(
      model,
      ShapeId.from("example.weather#Weather"),
      "gen.weather",
      Derivation.Mirror
    )
    def file(n: String) = mirror(s"gen/weather/$n.scala")
    assert(file("GetForecastInput").contains("= rt.ShapeCodec.struct[GetForecastInput](schema)"))
    assert(file("Kind").contains("= rt.ShapeCodec.union[Kind](schema)"))
    assert(file("Units").contains("= rt.ShapeCodec.enumValues[Units]"))
    assert(!file("GetForecastInput").contains("HearthCodec"))
  }
```

The split is clean: the **schema** (wire names, traits such as `@httpQuery`) is data the generator writes out,
because only the Smithy model knows it. The **codec** is code the macro writes, because only the compiler knows
the Scala types. Switching `derivation` changes one method name per file and nothing else.

---

## A2. The Mirror derivation: `inline` and `scala.compiletime`

`ShapeCodec.struct` is lesson 02 and 03 in production. It walks the tuple of field types with `inline erasedValue`,
and finds each field's codec with `summonInline`:

```scala
// modules/runtime/core/src/main/scala/smithy/scala/runtime/ShapeCodec.scala
  inline def struct[A <: Product](schema: Schema)(using m: Mirror.ProductOf[A]): SchemaCodec[A] =
    new StructCodec[A](schema, m, () => fieldCodecs[m.MirroredElemTypes], Defaults.of[A])

  private inline def fieldCodecs[T <: Tuple]: List[ShapeCodec[Any]] = inline erasedValue[T] match {
    case _: EmptyTuple => Nil
    case _: (h *: t)   => summonInline[ShapeCodec[h]].asInstanceOf[ShapeCodec[Any]] :: fieldCodecs[t]
  }
```

Unions use `Mirror.SumOf`, then a `Mirror.ProductOf` for each case, with `constValue[m.MirroredLabel]` for the
case's name (lesson 02):

```scala
  private inline def unionCase[C, U](using m: Mirror.ProductOf[C]): UnionCase[U] =
    inline erasedValue[m.MirroredElemTypes] match {
      case _: EmptyTuple =>
        UnionCase[U](
          constValue[m.MirroredLabel],
          None,
          _ => m.fromProduct(EmptyTuple).asInstanceOf[U]
        )
      case _: (v *: EmptyTuple) =>
        UnionCase[U](
          constValue[m.MirroredLabel],
          Some(summonInline[ShapeCodec[v]].asInstanceOf[ShapeCodec[Any]]),
          x => m.fromProduct(Tuple1(x)).asInstanceOf[U]
        )
    }
```

And the known values of an enum are its singleton cases, found with `summonFrom` and `ValueOf` (a case that takes
parameters, like `UnknownValue(raw)`, has no `ValueOf` and is skipped):

```scala
  private inline def singleton[C, E]: List[E] = summonFrom {
    case v: ValueOf[C] => List(v.value.asInstanceOf[E])
    case _             => Nil
  }
```

Three details are worth copying:

1. **A thunk for the field codecs.** `() => fieldCodecs[...]` is only called the first time the codec is used, and
   the containers take their element codec **by name**:

   ```scala
     // The element codec is a by-name context parameter, so recursive shapes (DynamoDB's
     // AttributeValue holds maps and lists of AttributeValue) resolve without an infinite loop.

     given optionCodec[A](using inner: => ShapeCodec[A]): ShapeCodec[Option[A]] with {
       private lazy val c = inner
   ```

   This is the `Mirror` answer to lesson 13's problem (recursive types). Nothing is evaluated while the codec of
   `AttributeValue` is being built, so it can refer to itself.

2. **A shape check at compile time.** `unionCase` matches only `EmptyTuple` and `v *: EmptyTuple`. A union case with
   two fields matches neither `inline` case, so it does not compile. The generator never produces one, but a
   hand-written type that breaks the rule fails early.

3. **What it costs.** The codec is generic code driven by data: `product.productElement(i)`, an `Array[Any]` of
   values, `mirror.fromProduct(Tuple.fromArray(...))`, and one codec object per field. That is the price of not
   writing a macro. The Hearth derivation (A6) removes it.

---

## A3. When `Mirror` is not enough: default values

A `Mirror` gives field types and labels, but not default values. A Smithy `@default` member that is missing from a
response must get its default, so the runtime has one small quoted macro:

```scala
// modules/runtime/core/src/main/scala/smithy/scala/runtime/Defaults.scala
object Defaults {

  /**
    * Field index -> default value, for every field that has one.
    */
  inline def of[A]: Map[Int, Any] = ${ ofImpl[A] }

  def ofImpl[A: Type](using Quotes): Expr[Map[Int, Any]] = {
    import quotes.reflect.*
    val cls       = TypeRepr.of[A].typeSymbol
    val companion = cls.companionModule
    val params    = cls.primaryConstructor.paramSymss.flatten.filterNot(_.isTypeParam)
    val entries   = params.zipWithIndex.collect {
      case (p, i) if p.flags.is(Flags.HasDefault) =>
        val getter =
          companion.declaredMethod(s"$$lessinit$$greater$$default$$${i + 1}").headOption.getOrElse {
            report.errorAndAbort(s"${cls.name}.${p.name} has a default but no default getter")
          }
        '{ (${ Expr(i) }, ${ Ref(companion).select(getter).asExprOf[Any] }) }
    }
    '{ Map[Int, Any](${ Varargs(entries) }*) }
  }

}
```

It is the trick lesson 16 uses for `enableDefaultValues` (the `$lessinit$greater$default$N` methods), with one
improvement: it checks `Flags.HasDefault` on the constructor parameter first, so a missing getter is a bug it
reports, not a field it silently skips. Note `paramSymss.flatten.filterNot(_.isTypeParam)`: for a generic case
class, the first parameter list holds the **type** parameters, which must not count as fields.

**Take away:** `Mirror` derivation and a quoted macro mix well. Use `Mirror` for the structure, and a ten-line macro
for the one fact `Mirror` does not carry.

---

## A4. `TypeRegistry.of`: a tuple of types, checked at compile time

Every generated operation lists the errors it can return, as a **tuple type**:

```scala
// modules/protocol-tests/src/main/scala/protocoltests/restjson/RestJsonProtocolClient.scala (generated)
        rt.TypeRegistry.of[InvalidGreeting *: ComplexError *: EmptyTuple],
```

`TypeRegistry.of` turns the tuple into a list of readers, one per error, at compile time:

```scala
// modules/runtime/client-core/src/main/scala/smithy/scala/runtime/TypeRegistry.scala
  /**
    * A registry from a tuple of error types, `TypeRegistry.of[A *: B *: EmptyTuple]`. The tuple is
    * walked at compile time: each type's codec is summoned, and a type that isn't a
    * `ServiceException` is a compile error rather than a runtime surprise.
    */
  inline def of[Es <: Tuple]: TypeRegistry = new TypeRegistry(errorTypes[Es])

  private inline def errorTypes[Es <: Tuple]: List[ErrorType] = inline erasedValue[Es] match {
    case _: EmptyTuple => Nil
    case _: (e *: es)  =>
      inline erasedValue[e] match {
        case _: ServiceException =>
          val codec = summonInline[SchemaCodec[e]]
          ErrorType(
            codec.schema,
            r => codec.read(r, codec.schema).asInstanceOf[ServiceException]
          ) :: errorTypes[es]
        case _ => error("TypeRegistry.of: every error type must extend ServiceException")
      }
  }
```

All the lesson 02 tools in twenty lines:

- the **outer** `inline erasedValue[Es] match` walks the tuple, as `fieldCodecs` does in A2;
- the **inner** `inline erasedValue[e] match { case _: ServiceException => ... }` is a **subtype test at compile
  time**: the case is chosen if `e <: ServiceException`, and the other branch is never compiled;
- `error(...)` from `scala.compiletime` turns the fallback branch into a compile error with that message, at the
  call site (lesson 02, `error`);
- `summonInline[SchemaCodec[e]]` finds the error's codec. It is the `given codec` the generator wrote in the error's
  companion (A1).

The project tests the compile error itself:

```scala
// src/test/scala/example/DerivationSpec.scala
  test("TypeRegistry.of rejects a type that isn't a ServiceException at compile time") {
    val errors =
      compileErrors("smithy.scala.runtime.TypeRegistry.of[java.lang.String *: EmptyTuple]")
    assert(errors.contains("every error type must extend ServiceException"), errors)
    assert(TypeRegistry.of[Busy *: EmptyTuple].find("example.weather#Busy").isDefined)
  }
```

`compileErrors` (munit) is lesson 12's `typeCheckErrors` with the messages joined into one string.

Why a tuple type, and not a `List` of values? The generator only has to write **type names**, which it knows.
`TypeRegistry.of` finds the codecs itself. There are 187 such calls in the protocol tests, 177 of them
`TypeRegistry.of[EmptyTuple]`, for operations that declare no errors. That expands to `new TypeRegistry(Nil)`.

---

## A5. Small compile-time features

**`inline val` constants.** Trait ids are compile-time constants:

```scala
// modules/runtime/core/src/main/scala/smithy/scala/runtime/Schema.scala
  // `inline val`s are compile-time constants: uses compile to the string literal.
  inline val Required         = "smithy.api#required"
  inline val JsonName         = "smithy.api#jsonName"
  ...
  inline val HttpQuery         = "smithy.api#httpQuery"
```

An `inline val` must have a literal right-hand side. Its type is the literal type (`"smithy.api#required"`, not
`String`), and every use is replaced by the literal itself (lesson 01). The same goes for
`private[codecs] inline val EpochTag = 1` in `CborCodec.scala` (CBOR tag 1, a date-time as seconds since the epoch).
A plain `final val` with a literal behaves almost the same. `inline val` makes the promise explicit and is checked:
a non-literal right-hand side does not compile.

**`derives CanEqual`, everywhere.** The build turns on strict equality:

```scala
// build.sbt (smithy-playground)
  "-language:strictEquality",
```

With it, `a == b` only compiles when a `CanEqual[A, B]` exists. So every type that is compared gets one: the
runtime's (`ShapeId`, `ShapeType`, `Blob`, `Document`, `ProtocolInfo`), the generator's own enums (`Kind`, `Mode`,
`Derivation`), and every generated enum and union (32 in the protocol tests: `enum FooEnum(...) derives CanEqual`).
`derives CanEqual` is type class derivation (lesson 03) for a class with no methods: the compiler generates
`given CanEqual[FooEnum, FooEnum] = CanEqual.derived`. Opaque types cannot use `derives`, so the generator writes the
given by hand:

```scala
      s"  given scala.CanEqual[$name, $name] = scala.CanEqual.derived\n}\n"
```

and `Credentials.scala` does the same for a private type:
`private given CanEqual[JsonToken, JsonToken] = CanEqual.derived`.

**Opaque types, tested by what does not compile.** With the generator's `opaqueTypes` option, a `string CityName`
shape becomes `opaque type CityName <: String = String`. The point is that a plain `String` is **not** a
`CityName`, and the test checks exactly that, with `typeChecks` from `scala.compiletime.testing`:

```scala
// src/test/scala/example/OpaqueTypesSpec.scala
    assert(
      typeChecks(
        """example.opaque.weather.GetForecastInput(example.opaque.weather.CityName("Oslo"))"""
      )
    )
    assert(!typeChecks("""example.opaque.weather.GetForecastInput("Oslo")"""))
    ...
    assert(typeChecks("""example.weather.GetForecastInput("Oslo")"""))
```

`typeChecks` returns a `Boolean` instead of a list of errors. It is the right tool when the test only cares
**whether** the code compiles: the same call compiles with the plain-`String` client and is rejected by the opaque
one.

**Compiler flags.** The build sets:

```scala
// build.sbt (smithy-playground)
  "-language:strictEquality",
  "-Xcheck-macros",
  "-Xmax-inlines:64"
```

- `-Xcheck-macros` makes the compiler re-check every tree a macro returns, the same flag this course uses (README,
  "A note on code style"). With 1,390 lines of Hearth macro, it turns a wrong tree into a clear error at the call
  site instead of a crash in a later compiler phase.
- `-Xmax-inlines:64` raises the limit on **nested** inline expansions (the default is 32). A2's `fieldCodecs` is
  recursive: a structure with N fields expands `fieldCodecs` N times, one inside the other, so the Mirror
  derivation of a structure with more than 32 fields needs a higher limit. The build does not say why it sets 64;
  this is the part of the project that the limit affects.

**Run-time derivation is not a macro.** `ZioBlocksCodecs.scala` has lines that look like derivation:

```scala
// modules/codecs/zio-blocks/src/main/scala/smithy/scala/runtime/codecs/ZioBlocksCodecs.scala
  lazy val messagePack = ZSchema[DynamicValue].derive(MessagePackFormat)
  lazy val json        = ZSchema[DynamicValue].derive(JsonFormat)
```

In zio-blocks 0.0.56, `derive` is an ordinary method,
`def derive[D, TC[_]](d: D)(implicit ev: Derivable[D, TC]): TC[A]`, that builds the codec at **run time** from the
schema's data, once, in a `lazy val`. No code is generated at compile time. Not everything called "derive" is
metaprogramming.

**`scala.compiletime.uninitialized`.** The codecs and benchmarks declare fields like
`private var structWriter: JsonShapeWriter = scala.compiletime.uninitialized`. It lives in `scala.compiletime`,
but it is not metaprogramming. It is Scala 3's spelling of Scala 2's `var x: T = _` (a field left at its JVM
default, `null` or `0`). It is listed here because a search for `scala.compiletime` finds it.

---

## A6. The Hearth derivation

`HearthCodec.derived` replaces all of A2 with one macro that writes direct calls. Its file comment is a good
summary of a production derivation's design:

```scala
// modules/derivation/hearth/src/main/scala/smithy/scala/hearth/internal/HearthCodecMacrosImpl.scala
/**
  * Compile-time derivation of [[SchemaCodec]] with Hearth, following its "sanely-automatic"
  * pattern:
  *
  *   - the macro walks the type itself (simple types, options, lists, maps, structures, unions) and
  *     emits direct calls such as `w.writeString(member, value.name)`: no reflection, no boxing, no
  *     per-field codec objects;
  *   - a codec someone provides for a type (generated code, or the user) is used instead of
  *     deriving it, so any shape can be overridden; the library's own fallback instances are
  *     ignored, and so is the type being derived, which is reached through a cached helper `def`
  *     instead (recursive shapes such as DynamoDB's `AttributeValue`);
  *   - every type gets one helper `def` per direction, declared before its body is derived, so each
  *     is derived once and recursion needs no tricks;
  *   - rules say why they did not apply; failures are collected across fields and cases and
  *     rendered once, with a hint on how to see the derivation log (`import
  *     smithy.scala.hearth.debug.logDerivation`, or
  *     `-Xmacro-settings:smithy.scala.hearth.logDerivation=true`).
  */
```

Each bullet maps to a lesson. The code for each one:

### The entry point (lessons 09 and 11)

```scala
  def deriveCodec[A: Type](schema: Expr[Schema]): Expr[SchemaCodec[A]] = {
    ...
    run[A, SchemaCodec[A]]("HearthCodec.derived") {
      val shared = Shared(ValDefsCache.mlocal, Type[A].as_??)
      // The two bodies are derived with parTuple, not one after the other, so a type that fails both ways reports
      // every error of both; identical messages are merged when they're rendered.
      for {
        _             <- loadExtensionsOnce
        (write, read) <- writer[A](shared).parTuple(reader[A](shared))
        absent        <- absentOf[A]
        cache         <- shared.cache.get
      } yield cache.toValDefs.use { _ =>
        Expr.quote {
          smithy.scala.hearth.HearthCodec.instance[A](
            Expr.splice(schema),
            (w: ShapeWriter, s: Schema, v: A) =>
              Expr.splice(write(Expr.quote(w), Expr.quote(s), Expr.quote(v))),
            (r: ShapeReader, s: Schema) => Expr.splice(read(Expr.quote(r), Expr.quote(s))),
            Expr.splice(absent)
          )
        }
      }
    }
  }
```

- `parTuple` derives the writer and the reader side by side in `MIO`, so a type that fails in both reports both.
  This is lesson 10's error aggregation, one level up.
- `cache.toValDefs.use` puts every helper `def` and `lazy val` the derivation created in front of the result
  (lesson 13's `ValDefsCache`).
- `HearthCodec.instance` is a plain factory that takes lambdas, so every derived codec is the same class. Its
  comment says why: "Derived codecs are built through this factory, from lambdas, rather than one anonymous class per
  type." Fewer classes mean smaller output and faster compiles (B6 makes the same choice).

### Rules in priority order (lesson 16, step 3)

```scala
  /**
    * Rules in priority order: the first that applies wins; if none does, every rule's reason is
    * reported.
    */
  private def firstRule[T](tpe: String, rules: List[(String, () => Attempt[T])]): MIO[T] = {
    def loop(rest: List[(String, () => Attempt[T])], reasons: List[String]): MIO[T] = rest match {
      case Nil                  => MIO.fail(DerivationError.UnsupportedType(tpe, reasons.reverse))
      case (name, rule) :: tail =>
        rule().flatMap {
          case Right(result) => Log.info(s"$tpe: handled as $name") >> MIO.pure(result)
          case Left(reason)  =>
            Log.info(s"$tpe: not $name ($reason)") >> loop(tail, s"not $name: $reason" :: reasons)
        }
    }
    loop(rules, Nil)
  }
```

and the list itself, for writing:

```scala
        List(
          "an opaque type over a Smithy simple type" -> (() => ...),
          "a provided ShapeCodec" -> (() => ...),
          "a Smithy simple type" -> (() => ...),
          "a Java enum"     -> (() => MIO.pure(writeJavaEnum[B](w, s, v))),
          "an Option"       -> (() => writeOption[B](shared, w, s, v)),
          "a list or a map" -> (() => writeCollection[B](shared, w, s, v)),
          "a value type"    -> (() => writeValueType[B](shared, w, s, v)),
          "a structure"     -> (() => writeStructure[B](shared, w, s, v)),
          "a union"         -> (() => writeUnion[B](shared, w, s, v))
        )
```

Lesson 16's `transform` has the same structure as a `match`. Here each rule is a named value, which buys two
things: the log says which rule handled each type ("handled as a structure"), and when nothing applies, the error
lists **every** rule with its reason. A `match` can only say "no case matched".

### A provided codec wins, unless it is the library's own

```scala
  private def provided[B: Type](shared: Shared): MIO[Option[Expr[ShapeCodec[B]]]] = {
    implicit val CodecB: Type[ShapeCodec[B]] = Types.Codec[B]
    import shared.self.Underlying as Self
    if (Type[B] =:= Type[Self]) MIO.pure(None)
    else {
      val result = Expr.summonImplicitIgnoring[ShapeCodec[B]](ignoredImplicits*)
      ...
      if (result.isEmpty && result.isCandidateMacroFailure)
        MIO.fail(DerivationError.ProvidedCodecFailed(codec, why))
      else
        result.fold(
          instance => ... cachedInstance[B](shared, instance).map(Some(_)),
          _ => MIO.fail(DerivationError.AmbiguousProvidedCodec(codec, why)),
          _ => ... MIO.pure(None),
          _ => MIO.pure(None)
        )
    }
  }
```

Three cases that a simple `Expr.summon` (lesson 06) gets wrong:

- **The type being derived.** `given codec: SchemaCodec[Tree] = HearthCodec.derived[Tree](schema)` is in scope
  while it is being defined. Summoning `ShapeCodec[Tree]` would find it and generate a call to itself. The `=:=`
  check skips it, and the helper `def` handles recursion instead.
- **The library's fallbacks.** `ignoredImplicits` lists the methods of `ShapeCodec` and `HearthCodec`. Summoning
  would otherwise find `ShapeCodec.listCodec` for a `List[A]` and call it, instead of generating the direct loop.
  `summonImplicitIgnoring` is Hearth's way to search "everything but these".
- **An ambiguous codec.** If two user codecs match, the derivation fails with the compiler's reason, rather than
  silently deriving a third one. The test checks the message:

```scala
// modules/derivation/hearth/src/test/scala/smithy/scala/hearth/HearthDerivationSpec.scala
  test("an ambiguous provided codec is reported, not silently replaced by a derived one") {
    val errors = compileErrors(
      """smithy.scala.hearth.HearthCodec.derived[smithy.scala.hearth.HearthDerivationSpec.Thermostat](smithy.scala.runtime.Prelude.Unit)"""
    )
    assert(errors.contains("more than one is provided, so none was used"), errors)
    assert(errors.contains("Kelvin"), errors)
  }
```

### One helper `def` per type (lesson 13)

```scala
  private def writer[B: Type](shared: Shared): MIO[WriteCall[B]] = {
    ...
    shared.cache.get3Ary[ShapeWriter, Schema, B, Unit]("write").flatMap {
      case Some(call) => Log.info(s"Reusing write_${Type.shortName[B]}") >> MIO.pure(call)
      case None       =>
        val builder =
          ValDefBuilder.ofDef3[ShapeWriter, Schema, B, Unit](s"write_${Type.shortName[B]}")
        for {
          _ <- shared.cache.forwardDeclare("write", builder)
          ...
```

`forwardDeclare` registers `write_Tree` **before** its body is derived, so when the body reaches `children:
List[Tree]`, the lookup finds `write_Tree` and generates a call. This is lesson 13's Hearth version, unchanged.

### A marker type that tells the macro it may inline

Generated opaque types (with the generator's `opaqueTypes` option) look like this:

```scala
      s"opaque type $name <: ${base.scalaType} = ${base.scalaType}\n\nobject $name {\n\n" +
      s"  def apply(value: ${base.scalaType}): $name = value\n\n" +
      s"  extension (self: $name) def value: ${base.scalaType} = self\n\n" +
      s"  given codec: rt.SimpleCodec[$name] = rt.ShapeCodec.$codec\n\n" +
```

`SimpleCodec` is a `sealed trait` that only the runtime's own simple codecs extend:

```scala
// modules/runtime/core/src/main/scala/smithy/scala/runtime/ShapeCodec.scala
/**
  * The runtime's codec for a Smithy simple type: `ShapeCodec.string`, `ShapeCodec.integer` and the
  * rest, and nothing else (it's sealed). A generated opaque type declares its codec with this type
  * (`given codec: rt.SimpleCodec[CityName] = rt.ShapeCodec.string`), which tells the Hearth
  * derivation it may write and read the value inline as its base type. A codec of your own for an
  * opaque type is a plain `ShapeCodec`, so the derivation still calls it.
  */
sealed trait SimpleCodec[A] extends ShapeCodec[A]
```

The macro checks for it, then writes the opaque value as its underlying type with a free cast:

```scala
  private def opaqueSimple[B: Type]: Option[Simple[B]] =
    if (!Type[B].isOpaqueType) None
    else
      Type[B].opaqueUnderlyingType.flatMap { underlying =>
        import underlying.Underlying as U
        ...
          simple[U].map { base =>
            Simple[B](
              (w, s, v) => base.write(w, s, Expr.quote(Expr.splice(v).asInstanceOf[U])),
              (r, s) => Expr.quote(Expr.splice(base.read(r, s)).asInstanceOf[B]),
              Expr.quote(Expr.splice(base.zero).asInstanceOf[B])
            )
          }
      }
```

**Take away:** a type can carry a promise to the macro. "This given is a `SimpleCodec`" means "you may skip it and
write the base type directly". Because the trait is `sealed`, users cannot make that promise by accident: their own
codecs are plain `ShapeCodec`s and are always called.

### Housekeeping that a big macro needs

**`Type`s kept out of implicit scope.**

```scala
  /**
    * Kept out of implicit scope, so that a `Type[X]` never resolves to itself (Hearth's
    * recommendation).
    */
  private object Types {

    val Writer: Type[ShapeWriter]                      = Type.of[ShapeWriter]
    ...
    val Codec: Type.Ctor1[ShapeCodec]                  = Type.Ctor1.of[ShapeCodec]
```

and each method brings in only what it needs, as local implicits:

```scala
    implicit val SchemaT: Type[Schema]        = Types.Schema
    implicit val WriterT: Type[ShapeWriter]   = Types.Writer
```

With Hearth's cross quotes, `Type.of[X]` itself looks for an implicit `Type[X]`. If `Type.of[Schema]` were stored in
an `implicit val SchemaT`, that same `Type.of` call would find `SchemaT` while initialising it, and resolve to itself.
Keeping the values in a plain object, and the implicits local, avoids the cycle. `Type.Ctor1.of[ShapeCodec]` stores
a **type constructor**, so `Types.Codec[B]` builds `Type[ShapeCodec[B]]` for any `B`.

**Errors as values.** The derivation's errors are a sealed hierarchy, so `MIO` can collect them and the renderer
can print each one:

```scala
  sealed trait DerivationError
      extends scala.util.control.NoStackTrace
      with Product
      with Serializable {

    def message: String
    override def getMessage: String = message

  }
```

`NoStackTrace` because these are expected outcomes (the type is not supported), not bugs: filling in a stack trace
for every failed rule would cost time and print nothing useful.

**A summoned codec is resolved once.** When a provided codec is used, the macro stores it in a `lazy val` of the
generated instance, instead of calling `summon` at every use:

```scala
  /**
    * A summoned codec, held in a lazy val of the instance: resolved once, not on every call.
    */
  private def cachedInstance[B: Type](
      shared: Shared,
      instance: Expr[ShapeCodec[B]]
  ): MIO[Expr[ShapeCodec[B]]] = {
    ...
        shared.cache.buildCachedWith(
          "instance",
          ValDefBuilder.ofLazy[ShapeCodec[B]](s"codec_${Type.shortName[B]}")
        ) { _ =>
          instance
        } >> shared.cache.get0Ary[ShapeCodec[B]]("instance").map(_.get)
```

The same `ValDefsCache` that holds the helper `def`s (lesson 13) also holds these `lazy val`s, and
`cache.toValDefs.use` puts all of them in front of the result.

**Generated code that has behaviour, not just data.** Smithy's `@idempotencyToken` member must get a fresh UUID when
the caller leaves it empty. `fieldWriter` generates that check only for `Option` fields whose element is a `String`,
and reads the trait from the schema at run time:

```scala
          val ifEmpty =
            if (Type[Item] <:< Types.String)
              Expr.quote {
                if (Expr.splice(member(ms)).hasTrait(smithy.scala.runtime.Traits.IdempotencyToken))
                  Expr
                    .splice(sw)
                    .writeString(
                      Expr.splice(member(ms)),
                      smithy.scala.hearth.HearthCodec.idempotencyToken()
                    )
              }
            else Expr.quote(())
```

The decision is split. **Compile time:** the type (`Option[String]`, or an opaque type bounded by `String`, hence
`<:<`). **Run time:** the trait, which is in the schema data. A2's `StructCodec` does the same at run time for every
field (`tokens(i)`).

### Every other rule

`firstRule` above lists nine rules. These are the ones not shown yet, in the order they are tried.

**Java enums.** A `java.time.DayOfWeek` field is written as its constant's name:

```scala
  /**
    * A Java enum's constants by name, in declaration order: `java.time.DayOfWeek` gives `MONDAY` to
    * `SUNDAY`. Since Hearth 0.4.6 this works for an enum read from a class file (the JDK, a library
    * jar) too, where it used to find no constants. Such an enum also parses as an `Enum` now, so
    * this rule has to come before the union rule, which would write a constant as a union member.
    */
  private def javaEnumConstants[B: Type]: Either[String, List[(String, Expr[B])]] =
    if (!Type.isJavaEnum[B]) Left("not a Java enum")
    else
      Enum
        .parse[B]
        .toEither
        .map(_.directChildren.toList.flatMap { case (name, child) =>
          import child.Underlying as C
          Expr.singletonOf[C].map(constant => name -> constant.upcast[B])
        })
```

The comment is a lesson about rule order. When a library update made `Enum.parse` accept Java enums, two rules
started to match the same type, and the earlier one wins. Writing reads all constants into a `List` at compile time
(`Expr.singletonOf`, then `::` in a quote), and looks the name up at run time with `HearthCodec.javaEnumConstant`.

**Value types.** Without this rule, `final case class RoomName(value: String) extends AnyVal` would match the
structure rule and be written as `{"value": "..."}`:

```scala
  /**
    * A value type is written as the value it wraps: an `AnyVal` class, a Scala 3 opaque type, a
    * Java boxed primitive, or any type a Hearth `IsValueType` extension on the classpath
    * recognises. Without this rule an `AnyVal` case class would be taken for a structure and
    * written as `{"value": ...}`.
    */
  private def writeValueType[B: Type](...): Attempt[Expr[Unit]] =
    Type[B] match {
      case _ if Type.isNamedTuple[B] => MIO.pure(Left("a named tuple, not a value type"))
      case IsValueType(isValueType)  =>
        import isValueType.Underlying as Inner
        ...
        writer[Inner](shared).map { write =>
          val written = write(w, s, isValueType.value.unwrap(v))
```

`IsValueType` is a Hearth **extractor on types**: it matches when `B` wraps another type, and gives `Inner` and the
`unwrap`/`wrap` expressions. Reading is where it gets interesting, because Hearth reports **how** the type is built:

```scala
          (wrap match {
            case CtorLikeOf.PlainValue(ctor, _) =>
              reader[Inner](shared).map { read =>
                val wrapped = ctor(read(r, s))
                ...
            case CtorLikeOf.EitherStringOrValue(ctor, _) =>
              implicit val EitherT: Type[Either[String, B]] = Type.of[Either[String, B]]
              reader[Inner](shared).map { read =>
                Right(Expr.quote {
                  Expr.splice(ctor(read(r, s))) match {
                    case Right(value)  => value
                    case Left(message) =>
                      smithy.scala.hearth.HearthCodec.invalidValue(Expr.splice(s), message)
                  }
                })
              }
```

A plain constructor wraps the value. A **smart constructor** that returns `Either[String, B]` (an Iron refined
type, for example) runs while reading, and a `Left` becomes a `SerializationException` naming the member. The
validation happens during decoding, in generated code, with no reflection.

The eight `java.lang` boxes (`Integer`, `Long`, ...) are value types too, but nullable. The macro compares `B`
against a list of `Type`s (`isJavaBoxed`) and adds a null check only for them.

**Option.** Hearth's `IsOption` gives the element type and three code builders, `empty`, `of(x)` and
`fold(v)(onEmpty, onSome)`:

```scala
      case IsOption(isOption) =>
        import isOption.Underlying as Item
        reader[Item](shared).map { read =>
          Right(Expr.quote {
            if (Expr.splice(r).isNull) Expr.splice(isOption.value.empty)
            else Expr.splice(isOption.value.of(read(r, s)))
          })
        }
```

**Lists and maps.** `IsCollection` covers every collection type, `List`, `Vector`, `Set`, `Map`, and (through
extensions) cats' `NonEmptyList`. It gives the element type, a way to iterate (`asIterable`), a builder
(`factory`), and `asMap` when the collection is a map:

```scala
      case IsCollection(isCollection) =>
        import isCollection.Underlying as Item
        isCollection.value.asMap match {
          case Some(isMap) =>
            import isMap.{Key, Value}
            if (!(Type[Key] =:= Types.String))
              MIO.fail(DerivationError.UnsupportedMapKey(Type.plainPrint[B], Type.plainPrint[Key]))
```

A Smithy map always has `String` keys, so a `Map[Int, String]` field is a derivation error with its own message.
To finish reading, the builder's result goes through Hearth's `build`, which is a plain constructor or a validating
one, exactly as for value types:

```scala
  /**
    * Turns a filled builder into the collection, through Hearth's `build` for that collection type:
    * a plain constructor (`List`, `Vector`, `Map`, ...), or a validating one returning
    * `Either[String, B]` (cats' `NonEmptyList` refuses an empty list), whose `Left` is a
    * `SerializationException` naming the member.
    */
```

**Reading a structure.** The write side was shown above. The read side generates one `var` per field, plus a
`seen` flag, assigns them inside a single `readStruct` callback, and then calls the constructor:

```scala
            // var value_i: F_i; var seen_i = false, then one readStruct that assigns them, then the constructor call
            // with `if (seen_i) value_i else <missing>` for each field.
            def slot[F](f: FieldRead[F]): ValDefs[FieldSlot] = {
              implicit val FieldT: Type[F] = f.tpe
              ValDefs.directStyle.scoped { runSafe =>
                val (value, setValue) =
                  runSafe(ValDefs.createVar[F](Expr.quote(null.asInstanceOf[F])))
                val (seen, setSeen) = runSafe(ValDefs.createVar[Boolean](Expr.quote(false)))
```

`ValDefs.createVar` returns the variable **and** a function that builds an assignment to it, the Hearth version of
lesson 14's `Symbol.newVal` + `Assign`. The field dispatch is a chain of
`if (m.memberIndex == i) ... else ...` built with `foldRight`, one branch per field. The constructor call comes
from `caseClass.parConstruct`, which asks for each constructor parameter in turn. The macro answers by parameter
name (`byName(param.name).arg`), so the arguments come out in constructor order whatever order the slots were built
in. The order of the fields in the **input** does not matter either: the dispatch is by `memberIndex`.

What goes in place of a missing field (`missingValue`) is a rule list of its own: the field's default value (through
Hearth's `param.defaultValue`, which A3 does by hand), `null` for a Java box, `None`, a simple type's zero, an empty
collection if the type can be empty, a provided codec's `absent`, and otherwise a `SerializationException`.

**Unions.** A Smithy union is a Scala 3 enum whose cases are singletons or one-field case classes, plus
`UnknownMember(name)`. Writing matches on the value with `Enum.parMatchOn`, which generates one `case` per enum case
and derives the branches side by side:

```scala
        enumm
          .parMatchOn[MIO, Unit](v) { matched =>
            import matched.{Underlying as C, value as caseValue}
            val index  = caseIndex[B, C](cases)
            val name   = cases(index)._1
            def member = Expr.quote(Expr.splice(s).members(Expr.splice(Expr(index))))
            if (name == UnknownMemberCase)
              MIO.pure(
                Expr.quote(smithy.scala.hearth.HearthCodec.unknownUnionMember(Expr.splice(s)))
              )
            else if (Expr.singletonOf[C].isDefined)
```

The case's **position** in the enum is its member index in the schema. The generator writes the cases in member
order, so the macro can pass `members(index)` and needs no lookup by name. Reading builds one constructor per known
case, and falls back to `UnknownMember(name)` with the name the input actually had.

**`absentOf`.** A missing required union reads as its `UnknownMember("")` case. To build that value at compile time,
the macro runs a Hearth `MIO` **synchronously** inside the macro:

```scala
      CaseClass.parse[C].toOption.flatMap { cc =>
        cc.parConstruct[MIO](_ => MIO.pure(Expr("").as_??))
          .unsafe
          .runSync
          ._2
          .toOption
          .flatten
          .map(_.upcast[A])
      }
```

`MIO` is a description of a computation, as in lesson 10. Most of the derivation composes `MIO`s and runs them once,
at the end, with `runToExprOrFail`. Here a value is needed outside that flow, so it is run on the spot.

**`enumValues`.** The Hearth version of A2's `summonFrom { case v: ValueOf[C] => ... }`:

```scala
        case Right(enumm) =>
          val singletons: List[Expr[E]] = enumm.directChildren.toList.flatMap { case (_, child) =>
            import child.Underlying as C
            Expr.singletonOf[C].map(_.upcast[E])
          }
          MIO.pure(singletons.foldRight(Expr.quote(List.empty[E])) { (head, tail) =>
            Expr.quote(Expr.splice(head) :: Expr.splice(tail))
          })
```

`Expr.singletonOf[C]` is `Some` for `case FOO` and `None` for `case UnknownValue(raw: String)`, so the generated
list holds the known values only. The generated enum then uses it at run time:
`knownValues.find(_.value == value).getOrElse(UnknownValue(value))`.

### Macro extensions: Kindlings, Iron and cats

`deriveCodec` starts with `loadExtensionsOnce`:

```scala
  private def loadExtensionsOnce: MIO[Unit] =
    if (extensionsLoaded) MIO.pure(())
    else
      Environment
        .loadStandardExtensions()
        .toMIO(allowFailures = false)
        .map(_ => extensionsLoaded = true)
```

Hearth looks for **macro extensions** on the compile classpath and registers them. An extension teaches
`IsValueType`, `IsCollection` and the other extractors new types. The test shows the result: with Kindlings' Iron
and cats integrations on the classpath, the derivation handles types it has no code for:

```scala
// modules/derivation/hearth/src/test/scala/smithy/scala/hearth/KindlingsIntegrationSpec.scala
/**
  * Kindlings' integrations are Hearth macro extensions. With one on the classpath,
  * `HearthCodec.derived` handles its types with no change to the derivation: Iron's refined types
  * through `IsValueType`, cats' collections through `IsCollection`.
  */
...
  type Username = String :| MinLength[3]

  final case class Account(name: Username, tags: NonEmptyList[String])
```

and the tests check that the Iron constraint runs while reading (`"al"` is rejected with
`Invalid value for test#Account$name`), and that an empty `NonEmptyList` is invalid while a missing one is
`Missing required member`. This is the same idea as Chimney's `ChimneyMacroExtension` (page 17, section 11): the
derivation stays closed, and other libraries extend it.

### Settings, logging and a timeout (lesson 16, step 6)

```scala
  /**
    * This module's `-Xmacro-settings:smithy.scala.hearth.<key>=<value>` settings.
    */
  private def setting(key: String): Option[hearth.data.Data] = for {
    data   <- Environment.typedSettings.toOption
    smithy <- data.get("smithy")
    sc     <- smithy.get("scala")
    scope  <- sc.get("hearth")
    value  <- scope.get(key)
  } yield value

  /**
    * The log is on with `import smithy.scala.hearth.debug.logDerivation`, or `logDerivation=true`
    * for every expansion, or `logDerivation=File.scala:12` (or `File.scala:12:5`) for the one
    * expansion at that position.
    */
  private def shouldLogDerivation: Boolean = {
    implicit val LogT: Type[HearthCodec.LogDerivation] = Types.LogDerivation
    def imported                                       = Expr.summonImplicit[HearthCodec.LogDerivation].isDefined
    def configured                                     = setting("logDerivation").exists { value =>
      value.asBoolean.getOrElse(value.asString.exists(Environment.isExpandedAt))
    }
    imported || configured
  }
```

Lesson 16 reads `-Xmacro-settings` as raw strings. Hearth's `typedSettings` parses dotted keys into a tree, so
`smithy.scala.hearth.timeout=60` is `data("smithy")("scala")("hearth")("timeout")`. Logging has three switches,
like Chimney's (page 17, section 6): an import for one file, a setting for the project, and a setting with a
position (`File.scala:12`) for exactly one expansion. The last one is the most useful on a big generated client,
where logging every codec would print thousands of lines.

### Error messages with a hint (lesson 12)

```scala
      ) { (logs, errors) =>
        val rendered = errors.toVector.map(_.getMessage).distinct.mkString("\n")
        val hint     = "See how it was derived with: import smithy.scala.hearth.debug.logDerivation, " +
          "or the scalac option -Xmacro-settings:smithy.scala.hearth.logDerivation=true"
```

`.distinct` matters because the writer and reader are derived in parallel and usually fail on the same field. The
test checks that the message appears once:

```scala
    // Writing and reading are derived side by side and both fail on UUID; the report says it once.
    assertEquals(
      "No rule could derive a codec for java.util.UUID".r.findAllIn(errors).size,
      1,
      errors
    )
```

---

## A7. Two derivations, one test suite

The build comment on the root project:

```scala
// build.sbt (smithy-playground)
// derived with Hearth (the generator's default), and tests that run them against a local HTTP server. Mirror-derived
// copies in its tests check that both derivations agree.
```

That is literal: `src/test/scala/example/mirror/` holds the DynamoDB and weather clients generated a second time
with `Derivation.Mirror` (432 DynamoDB files, 9 weather files), next to the Hearth ones in `src/main`. And `DerivationSpec` derives
one type both ways and checks they read the same value, including the default values that each derivation finds
differently (Hearth through `param.defaultValue`, Mirror through A3's `Defaults` macro):

```scala
// src/test/scala/example/DerivationSpec.scala
  test("missing @default members get the case class default, with either derivation") {
    import DerivationSpec.Settings
    assertEquals(read[Settings]("{}")(using Settings.hearth), Settings())
    assertEquals(read[Settings]("{}")(using Settings.mirror), Settings())
    // The runtime's Defaults macro (used by the Mirror derivation) reads the case class defaults.
    assertEquals(Defaults.of[Settings], Map(0 -> Units.METRIC, 1 -> Detail.LOW, 2 -> None))
  }
...
    val hearth: SchemaCodec[Settings] = smithy.scala.hearth.HearthCodec.derived[Settings](schema)
    val mirror: SchemaCodec[Settings] = ShapeCodec.struct[Settings](schema)
```

When you replace a derivation with a faster one, keep the old one as a **test oracle**: encode the same values with
both and compare the bytes. The `Mirror` version is short enough to trust by reading. The Hearth version is the one
that ships.

---

# Part B: openapi-generator, `scala-sttp4-jsoniter`

## B1. Templates write annotations for the macro to read

`model.mustache` writes each schema as a case class. Every field gets `@named` with its JSON name, because OpenAPI
names (`first-name`, `@type`) are often not valid Scala identifiers:

```mustache
{{! modules/openapi-generator/src/main/resources/scala-sttp4-jsoniter/model.mustache }}
case class {{classname}}(
  {{#vars}}
  ...
  {{#vendorExtensions.x-sttp-stringified}}@stringified {{/vendorExtensions.x-sttp-stringified}}@named("{{baseName}}") {{{name}}}: ...
  {{/vars}}
)
```

The template writes the annotation and jsoniter's macro reads it. In jsoniter's source, `named` is a plain
`StaticAnnotation`, and the macro finds it with reflection (lesson 07):

```scala
// jsoniter-scala-macros 2.45.0, JsonCodecMaker.scala
@field
final class named(val name: String) extends StaticAnnotation

    val named = symbol.annotations.filter(_.tpe =:= TypeRepr.of[named])
    if (named ne Nil) {
      if (named.size > 1) fail(s"Duplicated '${TypeRepr.of[named].show}' defined for '${tpe.show}'.")
```

`@stringified` tells jsoniter to write a number as a JSON **string** (`"12.50"` instead of `12.50`). The Java side
decides when, from the spec:

```java
// ScalaSttp4JsoniterClientCodegen.java
            for (CodegenProperty property : model.vars) {
                if (isStringEncodedNumber(property)) {
                    property.vendorExtensions.put("x-sttp-stringified", true);
                    // on the model too, so its file imports the annotation only when it is used
                    model.vendorExtensions.put("x-sttp-stringified", true);
                }
            }
    ...
    private static boolean isStringEncodedNumber(CodegenProperty property) {
        CodegenProperty value = (property.isArray || property.isMap) && property.items != null ? property.items : property;
        return "string".equals(value.openApiType) && "BigDecimal".equals(value.dataType);
    }
```

A schema with `type: string` whose Scala type is `BigDecimal` (OpenAPI's `format: number` on a string, for
example) is a decimal sent as text. The generator cannot change how jsoniter writes it, but it can **annotate the
field** and let the macro do it. The `x-sttp-stringified` flag on the model exists only so that the file imports
`stringified` when it uses it, because an unused import would be a warning.

The same `@named` annotation is read a second time by the parameter macro in B4, with a different technique.

**Take away:** annotations are how a code generator passes per-field facts to a macro. The generated code stays
readable (`@named("first-name") firstName: String`), and the macro needs no external file.

---

## B2. A configuration the macro reads from its tree

`jsonSupport.mustache` writes one object with the codec configuration and a helper:

```scala
// modules/openapi-generator/src/main/resources/scala-sttp4-jsoniter/jsonSupport.mustache
object JsonSupport extends AdditionalTypeSerializers:
  // None is written as null and an empty collection as [] or {}, except for optional
  // fields: their default is None and transientDefault (on by default) still leaves them
  // out. So a required field is always sent: a nullable one as "field": null, an empty
  // array as "field": [], as the spec requires.
  inline given CodecMakerConfig =
    CodecMakerConfig.withAllowRecursiveTypes(true).withTransientNone(false).withTransientEmpty(false)

  inline def deriveJsonCodec[A](using inline config: CodecMakerConfig): JsonValueCodec[A] =
    JsonCodecMaker.make(config)
```

Why `inline given` and `inline config`? Because `JsonCodecMaker.make` does not receive a config **value**. It
receives the **tree** of the expression, and rebuilds the value from it, one `withX` call at a time:

```scala
// jsoniter-scala-macros 2.45.0, JsonCodecMaker.scala
  inline def make[A](inline config: CodecMakerConfig): JsonValueCodec[A] = ${Impl.makeWithSpecifiedConfig('config)}

  private[macros] given FromExpr[CodecMakerConfig] with {
    def unapply(x: Expr[CodecMakerConfig])(using Quotes): Option[CodecMakerConfig] = {
      import quotes.reflect._

      x match
        case '{ CodecMakerConfig } => new Some(CodecMakerConfig)
        case '{ ($x: CodecMakerConfig).withDiscriminatorFieldName($v) } => new Some(x.valueOrAbort.withDiscriminatorFieldName(v.valueOrAbort))
        ...
        case '{ ($x: CodecMakerConfig).withAllowRecursiveTypes($v) } => new Some(x.valueOrAbort.withAllowRecursiveTypes(v.valueOrAbort))
        ...
```

That is lesson 05's `FromExpr`, applied to a builder chain. It only works if the macro sees the chain. A plain
`given` or a `val` would arrive as a reference (`JsonSupport.given_CodecMakerConfig`), with no `withX` calls in it.
`inline` on both the given and the parameter makes the compiler paste the chain itself into the macro call.

This repository's lesson 18 rebuilds the pattern in thirty lines:

```scala
// tutorial/macros/src/main/scala/lesson18/ConfigFromTree.scala
class Config(val recursive: Boolean, val transientNone: Boolean) {

  def withRecursive(b: Boolean): Config     = new Config(b, transientNone)
  def withTransientNone(b: Boolean): Config = new Config(recursive, b)

}

object Config extends Config(recursive = false, transientNone = true)

object ConfigFromTree {

  given FromExpr[Config] with {

    override def toString: String = "FromExpr[Config]" // it is named in valueOrAbort's error

    def unapply(x: Expr[Config])(using Quotes): Option[Config] = x match {
      case '{ Config }                             => Some(Config)
      case '{ ($c: Config).withRecursive($v) }     => Some(c.valueOrAbort.withRecursive(v.valueOrAbort))
      case '{ ($c: Config).withTransientNone($v) } =>
        Some(c.valueOrAbort.withTransientNone(v.valueOrAbort))
      case _ => None
    }

  }

  inline def make(inline config: Config): String = ${ makeImpl('config) }

  def makeImpl(config: Expr[Config])(using Quotes): Expr[String] = {
    val cfg = config.valueOrAbort // compile error if the tree is not a chain of `withX` calls
    Expr(s"generated with recursive=${cfg.recursive}, transientNone=${cfg.transientNone}")
  }

  inline def derive(using inline config: Config): String = make(config)

}
```

`object Config extends Config(...)` copies jsoniter's design: the companion **is** the default config, so the
pattern `'{ Config }` is the base case of the recursion. The program:

```scala
// tutorial/examples/src/main/scala/lesson18/Main.scala
object JsonSupport {
  inline given Config = Config.withRecursive(true).withTransientNone(false)
}

object PlainSupport {
  given plain: Config = Config.withRecursive(true)
}

  println(make(Config))
  println(make(Config.withRecursive(true)))
  import JsonSupport.given
  println(derive)
  typeCheckErrors("""{ val cfg = Config.withRecursive(true); make(cfg) }""").foreach(...)
  typeCheckErrors("derive(using PlainSupport.plain)").foreach(...)
```

**Program output**

```text
--- Step 1 and 2: the macro reads the config from its tree ---
generated with recursive=false, transientNone=true
generated with recursive=true, transientNone=true
--- Step 3: through an inline given ---
generated with recursive=true, transientNone=false
--- what the macro cannot read ---
compile error: Expected a known value. 

The value of: cfg
could not be extracted using FromExpr[Config]
compile error: Expected a known value. 

The value of: lesson18.PlainSupport.plain
could not be extracted using FromExpr[Config]
```

The last two are the mistakes the `inline` keywords prevent: a `val`, and a `given` that is not `inline`. Both hold
the right value at run time. Neither shows the macro how it was built.

### Codecs in scope are used by the macro

`JsonSupport` **extends** `AdditionalTypeSerializers`, and imports a codec for circe's `Json` type:

```scala
// jsonSupport.mustache
import com.github.plokhotnyuk.jsoniter_scala.circe.JsoniterScalaCodec.*

object JsonSupport extends AdditionalTypeSerializers:
```

```scala
// additionalTypeSerializers.mustache
  /** format: date-time is RFC 3339, which requires seconds: jsoniter's own writer drops zero
    * seconds (`12:10Z`), so values are written as `12:10:00Z`. Reading stays jsoniter's.
    */
  implicit final lazy val OffsetDateTimeCodec: JsonValueCodec[OffsetDateTime] = new JsonValueCodec[OffsetDateTime]:
    def nullValue: OffsetDateTime = null
    def decodeValue(in: JsonReader, default: OffsetDateTime): OffsetDateTime = in.readOffsetDateTime(default)
    def encodeValue(x: OffsetDateTime, out: JsonWriter): Unit =
      if (x != null) out.writeVal(DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(x))
      else out.writeNull()
```

So every `deriveJsonCodec` call in `JsonSupport` has these codecs in implicit scope. When jsoniter's macro derives
a model with an `OffsetDateTime` field, it finds the implicit codec and **calls it** instead of generating its own
code for that type. This is the same "a provided codec wins" rule as smithy-playground's (A6), and it is how a
generated client fixes a library default without forking the macro. The sample's test derives its codecs the same
way and checks the result:

```scala
// samples/client/others/scala-sttp4-jsoniter-style-examples/src/test/scala/org/openapitools/client/JsonSupportSuite.scala
/** Derived the way the generated JsonSupport derives its codecs. */
object StampedSupport extends AdditionalTypeSerializers:
  given JsonValueCodec[Stamped] = com.github.plokhotnyuk.jsoniter_scala.macros.JsonCodecMaker.make
  ...
  test("date-time with zero seconds keeps them") {
    val at = OffsetDateTime.parse("2019-01-08T12:10:00Z")
    assertEquals(writeToString(Stamped(at, Some(at))), """{"at":"2019-01-08T12:10:00Z","maybe":"2019-01-08T12:10:00Z"}""")
  }
```

The `maybe: Option[OffsetDateTime]` field shows that the implicit is used **inside** other types too: the macro
derives the `Option` and calls the provided codec for its element.

**Take away:** "configure a macro with an ordinary value" has a catch: the value must be written inline, as an
expression the macro can parse. If users will build the config in a `val`, use a different channel: types
(lesson 16), annotations (B1), or `-Xmacro-settings`.

---

## B3. Which types get a macro call

The Java side of the generator collects the types that cross the wire: each operation's return type and body type.
Enums and types without JSON (`NO_JSON_CODEC_TYPES`) are left out:

```java
// modules/openapi-generator/src/main/java/org/openapitools/codegen/languages/ScalaSttp4JsoniterClientCodegen.java
            if (operation.bodyParam != null && !NO_JSON_CODEC_TYPES.contains(operation.bodyParam.dataType)
                    && !enumModels.contains(operation.bodyParam.dataType)) {
                String identifier = formatIdentifier(operation.bodyParam.dataType, false) + "Codec";
                String type = operation.bodyParam.dataType;

                jsonCodecNeedingTypes.put(identifier, type);
            }
```

and the template writes one `given` for each:

```mustache
{{#jsonCodecNeedingTypes}}
  given {{key}}: JsonValueCodec[{{value}}] = deriveJsonCodec
{{/jsonCodecNeedingTypes}}
```

A nested model (a `Pet`'s `Category`) gets no `given` of its own: jsoniter's macro walks into it and generates its
code inside the `Pet` codec, as lesson 11's encoder does. So the number of macro expansions is the number of
**endpoints' types**, not the number of models. That matters, because each expansion of a large model costs compile
time.

Smithy-playground makes the opposite choice: **every** structure gets its own `given codec`, and the Hearth rule
"a provided ShapeCodec" (A6) calls it instead of re-deriving. Both are valid. One big expansion per endpoint inlines
everything. One small expansion per type keeps each one small and shares the result.

---

## B4. `ParamEncoding`: a macro the generator ships

jsoniter handles request and response **bodies**. Parameters (path, query, header, cookie, form fields) follow
OpenAPI's own rules: `style` (`form`, `simple`, `label`, `matrix`, `spaceDelimited`, `pipeDelimited`, `deepObject`)
and `explode`. Some combinations have no defined layout. `paramEncoding.mustache` writes a quoted macro **into
every generated client** that derives a parameter's encoding from its Scala type, and checks it against the style,
at compile time.

### The call sites

`api.mustache` writes one call per parameter, with the style and `explode` as literals from the spec:

```mustache
{{! api.mustache }}
    val {{#fnEnumLeaf}}{{paramName}}PathParam{{/fnEnumLeaf}} = ... ParamEncoding.path("{{baseName}}", {{{paramName}}}{{#style}}, PathStyleFormat.{{style.toUpperCase}}{{/style}}{{^style}}, PathStyleFormat.SIMPLE{{/style}}, {{isExplode}}) ...
```

In openapi-generator's petstore sample, that gives:

```scala
// samples/client/petstore/scala-sttp4-jsoniter/src/main/scala/org/openapitools/client/api/PetApi.scala
    val petIdPathParam = ParamEncoding.path("petId", petId, PathStyleFormat.SIMPLE, false)
        .addQuerySegments(ParamEncoding.query("status", status, FormStyleFormat.FORM, false))
        .addQuerySegments(ParamEncoding.query("statusList", statusList, FormStyleFormat.FORM, true))
```

Note where the macro lives: `core/ParamEncoding.scala`, in the **same** sbt project as `PetApi.scala` (the sample's
`build.sbt` defines one project). This course puts macros and their callers in separate projects (README, "Where
the code lives"), which is the simplest setup. Scala 3 also accepts a macro used from **another file** of the same
project: the compiler suspends the files that call it, compiles the macro first, and then resumes them. A call from
the file that defines the macro is still an error (lesson 12). A generator that must produce one self-contained
project relies on this.

The entry points declare which arguments the macro must see as code:

```scala
// paramEncoding.mustache
/** Serializes operation parameters. The encoding is derived at compile time from the
  * parameter's type and checked against its location and style; every problem is
  * reported at once, with the path to the field that has it. Styles and `explode`
  * must be literals, as the generated code passes them.
  */
object ParamEncoding:
  inline def query[T](
      inline name: String, value: T, inline format: FormStyleFormat, inline explode: Boolean,
      inline allowReserved: Boolean = false): Seq[QuerySegment] =
    ${ ParamDerivation.queryImpl[T]('name, 'value, 'format, 'explode, 'allowReserved) }
  ...
  inline def path[T](inline name: String, value: T, inline style: PathStyleFormat, inline explode: Boolean): String =
    ${ ParamDerivation.pathImpl[T]('name, 'value, 'style, 'explode) }
```

`name`, `format`/`style` and `explode` are `inline`. `value` is not: it is only known at run time, and the macro
only needs its **type**, `T`. This split appears in every macro of this kind.

### Reading literals from the call

```scala
  def queryImpl[T: Type](name: Expr[String], value: Expr[T], format: Expr[FormStyleFormat], explode: Expr[Boolean],
      allowReserved: Expr[Boolean])(using Quotes): Expr[Seq[QuerySegment]] =
    val style    = enumConstantName(format)
    val exploded = explode.valueOrAbort
    ...

  private def enumConstantName(e: Expr[Any])(using Quotes): String =
    import quotes.reflect.*
    def loop(t: Term): String = t match
      case Inlined(_, _, e) => loop(e)
      case Typed(e, _)      => loop(e)
      case other            => other.symbol.name
    loop(e.asTerm)
```

Two ways to read a value from a tree. `explode.valueOrAbort` uses the built-in `FromExpr[Boolean]` (lesson 05).
`PathStyleFormat.SIMPLE` has no `FromExpr`, so `enumConstantName` strips the `Inlined`/`Typed` wrappers (as lesson
15's `fieldPath` does) and takes the **name of the symbol** the tree refers to: `"SIMPLE"`. B2 builds a full
`FromExpr` for a config. For a single enum constant, its symbol's name is enough.

### What the macro knows: a `Shape`

The derivation does not generate code straight away. It first computes a **static description** of the value:

```scala
  /** What derivation found, statically. `Custom` is a type sent by the user's ParamEncoder,
    * whose output is only known at run time. `Invalid` stands in for a part that failed, so
    * the style check can still run over the rest and report everything in one go.
    */
  enum Shape(name: TypeName):
    case Scalar(t: TypeName)                                extends Shape(t)
    case Items(t: TypeName)                                 extends Shape(t)
    case ObjectItems(t: TypeName, item: Shape)              extends Shape(t)
    case Custom(t: TypeName)                                extends Shape(t)
    case MapOf(t: TypeName, value: Shape)                   extends Shape(t)
    case Fields(t: TypeName, fields: List[(String, Shape)]) extends Shape(t)
    case Invalid                                            extends Shape(TypeName("?"))
```

Each rule returns a `DerivedEncoder`: the shape, plus the code that encodes a value (`Expr[Any] => Expr[ParamValue]`),
plus, for single values, the code that turns it into one `String`. The style rules then run on the **shape**, which
is plain data:

```scala
  private def checkFormStyle(shape: Shape, style: String, explode: Boolean, path: List[String]): List[DerivationError] =
    (style, shape) match
      case (_, Custom(_) | Invalid)                       => Nil
      case (_, ObjectItems(_, _))                         => noArrayOfObjects(shape, specStyleName(style), path)
      case ("FORM", Fields(_, _)) if explode              => Nil
      ...
      case ("DEEPOBJECT", _) if !explode                  => err(path, shape, "deepObject is only defined for explode=true")
      case ("DEEPOBJECT", Fields(_, _))                   => Nil
      case ("DEEPOBJECT", MapOf(_, v)) if isSingle(v)     => Nil
      case ("DEEPOBJECT", _)                              => err(path, shape, "deepObject applies to objects only")
```

This is the OpenAPI spec's style table, checked at compile time. `style: deepObject` with `explode: false` is not
defined by the spec, so a generated call like that does not compile. Separating "derive a shape" from "check the
shape" keeps the checks readable: they are an ordinary `match` on a small `enum`, with no quotes in them.

`Invalid` is the error-aggregation trick from lesson 16 in another form: a part that failed still gets a shape, so
the checks keep running and every problem is reported in one compile.

### The rule chain

```scala
  /** Derives the encoder of one parameter type: walks it once, node by node, through a fixed
    * chain of rules (named as in Hearth and Kindlings: useImplicitWhenAvailable, handleAs…).
    */
  private final class EncoderDerivation(using val q: Quotes):
  ...
    /** Fixed order: the first rule that applies decides. Built-in scalars and Option come
      * before user instances: the implicit search for a ParamEncoder is the costliest step,
      * and these are the most common nodes. Everything else can be given a ParamEncoder.
      */
    private val rules: List[Rule] =
      List(
        useBuiltInSupport,
        handleAsOption,
        useImplicitWhenAvailable,
        handleAsMap,
        handleAsCollection,
        handleAsEnum,
        handleAsCaseClass,
        handleAsSealed
      )

    private def deriveRecursively(tpe: TypeRepr, path: List[String], visiting: Set[Symbol]): DerivedEncoder =
      val t = tpe.dealias.widen
      rules.iterator.map(_(t, path, visiting)).collectFirst { case Some(d) => d }
        .getOrElse(fail(path, t, "no rule knows how to send this type as a parameter", s"give a ParamEncoder[${showType(t)}] in scope"))
```

The same design as smithy-playground's `firstRule` (A6), written in plain `quotes.reflect` without Hearth. The
comment says it copies Hearth's rule names. A rule is a function that returns `Some(encoder)` when it applies, and
`rules.iterator...collectFirst` stops at the first one. The order is chosen for **compile speed**: an implicit
search is the most expensive step of a macro, so the cheap, common cases (`String`, `Int`, `Option`) are decided
before the macro looks for a user's `ParamEncoder`.

The rules, one by one:

- **`useBuiltInSupport`**: a `Map` from the type's full name to the code that prints it.

  ```scala
      /** Built-in scalars, keyed by class name: a lookup by the type's symbol needs no TypeRepr.of. */
      private val builtInScalars: Map[String, Expr[Any] => Expr[String]] = Map(
        "java.lang.String"         -> (x => x.asExprOf[String]),
        "scala.Boolean"            -> (x => '{ ${ x.asExprOf[Boolean] }.toString }),
        ...
        "java.time.LocalDate"      ->
          (x => '{ java.time.format.DateTimeFormatter.ISO_LOCAL_DATE.format(${ x.asExprOf[java.time.LocalDate] }) }),
  ```

  Comparing `t.typeSymbol.fullName` against a `Map` is one hash lookup. Testing `t =:= TypeRepr.of[String]`, then
  `t =:= TypeRepr.of[Boolean]`, and so on, builds a `TypeRepr` and runs a type comparison for each candidate.
  `Array[Byte]` (OpenAPI's `format: byte`) is the one built-in that needs `=:=`, and it is sent as base64.
- **`handleAsOption`**: `t.derivesFrom(optionSym)` then recurse into the element. An empty `Option` encodes to
  `ParamValue.Absent`, so the parameter is left out. The comment on the class symbols says why it uses
  `derivesFrom`: "`derivesFrom` is a flag check, cheaper than `<:<`."
- **`useImplicitWhenAvailable`**: `Expr.summon[ParamEncoder[a]]` (lesson 06). If the user wrote a given, it wins
  for that type, at any depth (the parameter, a field, a list element). Its shape is `Custom`, because what it
  produces is only known at run time.
- **`handleAsMap`** and **`handleAsCollection`**: read the type argument with `t.baseType(of).typeArgs(i)`, which
  works for any subtype (`Vector[Int]` seen as an `Iterable`), and require single values inside. A collection of
  case classes becomes `ObjectItems`, indexed so that `deepObject` can write `name[0][field]`.
- **`handleAsEnum`**: an enum is sent as its JSON wire value, so it summons the enum's `JsonValueCodec` (written by
  B6's templates) and reuses it, instead of guessing the wire value from the Scala name.
- **`handleAsCaseClass`**: one entry per field, with the field's **wire** name, recursing with `path :+ wire`, so an
  error can say `filter.range.min`.
- **`handleAsSealed`**: a `oneOf`/`anyOf` model is sent as its JSON.

### Reading `@named` from the raw tree

```scala
    /** The wire name: jsoniter's @named if present, else the Scala field name. */
    private def fieldName(cls: Symbol, field: Symbol): String =
      val ctorParam = cls.primaryConstructor.paramSymss.flatten.find(_.name == field.name)
      (field.annotations ++ ctorParam.toList.flatMap(_.annotations)).collectFirst {
        case Apply(Select(New(tpt), _), List(Literal(StringConstant(n)))) if tpt.tpe.typeSymbol == namedAnnot => n
      }.getOrElse(field.name)
```

An annotation on a symbol is a **tree**: the constructor call that created it, `new named("first-name")`. The
pattern `Apply(Select(New(tpt), _), List(Literal(StringConstant(n))))` takes it apart: an `Apply` of the
constructor (`Select(New(...), "<init>")`) to one string literal. jsoniter's own macro (B1) filters by type instead
(`_.tpe =:= TypeRepr.of[named]`) and reads the argument afterwards.

Two details:

- `namedAnnot` is found with `Symbol.requiredClass("com.github.plokhotnyuk.jsoniter_scala.macros.named")`, by its
  full **name**, the same way the container rules find `scala.Option` and `scala.collection.Iterable`. The macro
  then compares symbols (`tpt.tpe.typeSymbol == namedAnnot`), which is cheaper than a type comparison.
- It checks the field **and** the constructor parameter. An annotation written on a case class parameter is kept on
  the parameter, the field or both, depending on meta-annotations such as `@field`. Checking both is the safe choice.

### Recursion is an error here

```scala
    private def handleAsCaseClass: Rule = (t, path, visiting) =>
      val cls = t.typeSymbol
      Option.when(cls.isClassDef && cls.flags.is(Flags.Case)) {
        if visiting(cls) then fail(path, t, "recursive type", s"give a ParamEncoder[${showType(t)}] in scope")
        else
          val fs = cls.caseFields.map { f =>
            val wire = fieldName(cls, f)
            (f, wire, deriveRecursively(t.memberType(f), path :+ wire, visiting + cls))
          }
```

Lesson 13 handles recursive types by generating a method that calls itself. A URL parameter cannot be recursive in
any useful way, so this macro only **detects** the cycle (a `Set[Symbol]` of the classes on the current path) and
reports it, with the way out: write a `ParamEncoder` for that type.

### Errors

Every rule appends to one list, and `expand` reports them once:

```scala
  private def expand[T: Type, R: Type](name: Expr[String], value: Expr[T], location: String, detail: String,
      check: (Shape, List[String]) => List[DerivationError])(serialize: Expr[ParamValue] => Expr[R])(using Quotes): Expr[R] =
    import quotes.reflect.*
    val paramName = name.value.getOrElse("<parameter>")
    val derivation = EncoderDerivation()
    val encoder    = derivation.deriveEncoder[T](paramName)
    val errs       = derivation.errors ++ check(encoder.shape, List(paramName))
    if errs.nonEmpty then report.errorAndAbort(describe(s"$location `$paramName` ($detail)", derivation.showType[T], errs))
    serialize(encoder.encode(value))

  private def describe(what: String, tpe: String, errs: List[DerivationError]): String =
    val lines = errs.map { e =>
      s"  - ${e.path.mkString(".")}: ${e.tpe}\n      ${e.message}" + e.hint.fold("")(h => s"\n      hint: $h")
    }
    s"Cannot serialize $what of type $tpe:\n${lines.mkString("\n")}"
```

The sample `scala-sttp4-jsoniter-style-examples` tests the exact messages. Its test types:

```scala
// samples/client/others/scala-sttp4-jsoniter-style-examples/src/test/scala/org/openapitools/client/ParamEncodingSuite.scala
case class Point(x: Int, y: Int)
case class Filter(
  name: Option[String] = None,
  tags: Seq[String] = Nil,
  point: Option[Point] = None,
  @named("max-size") maxSize: Option[Int] = None
)
case class Tree(label: String, child: Option[Tree])
case class Opaque(cells: Array[Int])
case class TwoBad(a: Point, b: Opaque)
```

and three of its tests, each with the full expected message:

```scala
  test("compile error: deepObject with explode=false") {
    assertNoDiff(errors(typeCheckErrors("""ParamEncoding.query("f", Filter(), FormStyleFormat.DEEPOBJECT, false)""")),
      """Cannot serialize query parameter `f` (style=deepObject, explode=false) of type Filter:
  - f: Filter
      deepObject is only defined for explode=true""")
  }

  test("compile error: recursive type") {
    assertNoDiff(errors(typeCheckErrors("""ParamEncoding.query("t", Tree("a", None), FormStyleFormat.DEEPOBJECT, true)""")),
      """Cannot serialize query parameter `t` (style=deepObject, explode=true) of type Tree:
  - t.child: Tree
      recursive type
      hint: give a ParamEncoder[Tree] in scope""")
  }

  test("compile error: every problem reported at once, with its field path") {
    assertNoDiff(errors(typeCheckErrors("""ParamEncoding.query("t", TwoBad(Point(1, 2), Opaque(Array[Int]())), FormStyleFormat.FORM, false)""")),
      """Cannot serialize query parameter `t` (style=form, explode=false) of type TwoBad:
  - t.b.cells: Array[Int]
      no rule knows how to send this type as a parameter
      hint: give a ParamEncoder[Array[Int]] in scope
  - t.a: Point
      style=form can only carry single-valued fields
      hint: use explode=true or style=deepObject, or give a ParamEncoder for this field's type
  - t.b: Opaque
      style=form can only carry single-valued fields
      hint: use explode=true or style=deepObject, or give a ParamEncoder for this field's type""")
  }
```

Read the last one with the code above. `t.b.cells` comes first: it was found while **deriving** (`fail` in a rule).
`t.a` and `t.b` come after: they were found by the **style check** that runs on the shape once derivation is done.
`t.b` is an `Opaque` whose field failed, but its shape still exists (with an `Invalid` inside), so the style check
can still report that a nested object cannot go in a `form`, `explode=false` query. Each problem has a **path**,
the **type** at that path, the **message**, and a **hint** that depends on the style (`use explode=true or
style=deepObject` only appears for `form`).

`assertNoDiff` compares the whole message, so any change in wording fails a test. For a macro, the error messages
are part of what is tested (lesson 12). The suite has 12 such tests, one per rule and location, plus 27 that
check the encoded output of values that do compile.

On the generator side, `ScalaSttp4JsoniterParametersTest.java` checks the generated **text** of the API files, in
tests such as `pathHeaderAndCookieParamsUseTheMacro` and `formAndMultipartFieldsUseTheMacro`: that every parameter
goes through `ParamEncoding`, with its style and `explode` passed as literals. One more detail is about
speed. Printing a type is not free, and most types are never printed, because most derivations succeed:

```scala
  /** A type's printed name, only needed for an error message: printed on first use. */
  final class TypeName(show: => String):
    lazy val value: String = show
```

### A macro that calls another macro

```scala
  /** The codec for `T`: one in scope (a model's companion, JsonSupport) or else derived here. */
  private def codecFor[T: Type](using Quotes): Expr[JsonValueCodec[T]] =
    Expr.summon[JsonValueCodec[T]].getOrElse('{ import JsonSupport.given; JsonSupport.deriveJsonCodec[T] })
```

For `content: application/json` parameters, the macro needs a JSON codec. If none is in scope, it returns code that
**calls jsoniter's macro**: `JsonSupport.deriveJsonCodec[T]`, with `import JsonSupport.given` so that B2's
`inline given CodecMakerConfig` is found. A macro's result is ordinary code, and any `inline` call in it is expanded
when the compiler reaches it. So one macro can delegate to another just by generating the call.

The `Option` case shows lesson 06's type patterns:

```scala
  private def jsonContent[T: Type](value: Expr[T], asciiOnly: Boolean)(using Quotes): Expr[Option[String]] =
    ...
    Type.of[T] match
      case '[Option[e]] => '{ ${ value.asExprOf[Option[e]] }.map(v => ${ write[e]('v) }) }
      case _            => '{ Some(${ write[T](value) }) }
```

---

## B5. `ParamEncoder`: the type class the macro looks for

The macro's `useImplicitWhenAvailable` rule summons this type class:

```scala
// paramValue.mustache
/** A parameter value after encoding, before a style lays it out on the wire. */
enum ParamValue:
  case Absent
  case Scalar(value: String)
  case Items(values: Seq[String])
  case Fields(fields: Seq[(String, ParamValue)])

/** Provide a given of this to control how a type is sent as a parameter. It is found
  * at every level: for the parameter itself, a field, or a collection element. Two kinds of
  * type are not looked up: the built-in scalars (String, Boolean, Byte, Short, Int, Long,
  * Float, Double, BigDecimal, UUID, LocalDate, OffsetDateTime, and Array[Byte] for
  * `format: byte`, sent as base64), whose wire format the spec's type and format fix, and
  * Option, which only says whether a value is sent.
  */
trait ParamEncoder[T]:
  def encode(value: T): ParamValue

object ParamEncoder:
  def scalar[T](f: T => String): ParamEncoder[T] = v => ParamValue.Scalar(f(v))
```

This is the usual division of work between a macro and the code it generates. The macro decides, at compile time,
**what** to call, and checks what it can. The runtime part (`ParamSerializer`, about 200 lines of plain Scala in
the same file) does the string work: percent-encoding and the layout of each style. Its comment states where the
line is:

```scala
/** The small runtime core: serializes an encoded value for one location, by its style and explode.
  * Shape/style mismatches are rejected at compile time; the throws below only fire
  * for a user ParamEncoder whose output does not fit the style.
  */
```

A user's `ParamEncoder` has the shape `Custom`: the macro cannot know what it will return, so the check for it is at
run time.

The same file calls jsoniter's macro once, with no configuration, for a plain `String` codec:

```scala
  private val stringCodec: JsonValueCodec[String] = JsonCodecMaker.make
```

`JsonCodecMaker.make[A]` with no argument uses jsoniter's default config, so no `inline given` is needed (B2).

---

## B6. Not everything should be a macro

String enums are not derived by jsoniter. The template uses one hand-written class for all of them:

```scala
// modules/openapi-generator/src/main/resources/scala-sttp4-jsoniter/enumCodec.mustache
/** The JSON codec of a string enum: its cases and their wire values, both in declaration order.
  * One shared class, rather than a codec written out per enum, keeps the generated code small,
  * which is what most of an API's compile time goes on.
  */
final class EnumCodec[A <: scala.reflect.Enum] private (values: Array[A], unknown: A | Null, wireValues: Seq[String])
    extends JsonValueCodec[A]:
  ...
  def encodeValue(x: A, out: JsonWriter): Unit = out.writeVal(wireValues(x.ordinal))
```

and each enum's codec is one call that passes the wire values in case order:

```mustache
  given {{#fnCodecName}}{{classname}}{{/fnCodecName}}: JsonValueCodec[{{classname}}] = {{invokerPackage}}.EnumCodec{{#enumUnknownDefaultCase}}.withUnknownCase{{/enumUnknownDefaultCase}}(
    {{classname}}.values,
    ...
    {{#fnStringLiteral}}{{{.}}}{{/fnStringLiteral}},
```

The codec uses what the Scala 3 compiler already generates for every `enum`: `values` (all cases, in order) and
`ordinal` (a case's position). So the wire value of a case is `wireValues(x.ordinal)`, with no macro and no map
lookup.

Numeric enums are the exception. Their codec is written out for each enum, by `model.mustache` for a top-level
enum and by `numericEnumProperty.mustache` for an enum property:

```mustache
    given {{#fnCodecName}}{{datatypeWithEnum}}{{/fnCodecName}}: JsonValueCodec[{{datatypeWithEnum}}] = new JsonValueCodec[{{datatypeWithEnum}}]:
      override val nullValue: {{datatypeWithEnum}} = null

      override def decodeValue(in: JsonReader, default: {{datatypeWithEnum}}): {{datatypeWithEnum}} =
        val x = {{#fnJsonRead}}...{{/fnJsonRead}}
        {{datatypeWithEnum}}.values.find(_.value == x).getOrElse(...)

      override def encodeValue(x: {{datatypeWithEnum}}, out: JsonWriter): Unit = out.writeVal(x.value)
```

The read call depends on the number type: `fnJsonRead` is a Java lambda that writes `in.read` + the type + `()`
(`in.readInt()`, `in.readLong()`, and `in.readBigDecimal(null)` for `BigDecimal`). A single shared class would have
to take that as a parameter. Neither version uses a macro.

**Take away:** generated code is compiled code. A per-enum codec written out by the template, or expanded by a
macro, is compiled again for every enum. A shared class is compiled once. smithy-playground's `HearthCodec.instance`
(A6) is the same idea for derived codecs.

---

## B7. The macro library is a compile-time dependency

```scala
// modules/openapi-generator/src/main/resources/scala-sttp4-jsoniter/build.sbt.mustache
  "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-core"   % "{{jsoniterVersion}}",
  "com.github.plokhotnyuk.jsoniter-scala" %% "jsoniter-scala-macros" % "{{jsoniterVersion}}" % "compile-internal",
```

`jsoniter-scala-macros` runs inside the compiler, and the code it generates only calls `jsoniter-scala-core`. The
`compile-internal` configuration puts the macros on the compile classpath but leaves them out of the published
dependencies, so users of the generated client do not download them. Chimney's notes make the same point about its
macro module (page 17, section 1): code "used only in macros" is not part of what the program links against.

---

## Summary

| | smithy-playground (Mirror) | smithy-playground (Hearth) | openapi-generator (jsoniter) |
|---|---|---|---|
| generator output | `given codec = rt.ShapeCodec.struct[T](schema)` | `given codec = HearthCodec.derived[T](schema)` | `given TCodec = deriveJsonCodec` |
| compile-time technique | `inline`, `erasedValue`, `summonInline`, `Mirror` | quotes, Hearth `CaseClass`/`Enum`, `MIO` | quotes, `FromExpr`, reflection |
| per-field facts from | the schema (runtime data) | the schema (runtime data) | annotations (`@named`) |
| configuration | none | `-Xmacro-settings`, an imported given | an `inline given` read from its tree |
| recursion | by-name givens and lazy thunks | one helper `def` per type | `withAllowRecursiveTypes(true)` |
| runtime shape | generic loop, `Array[Any]`, a codec per field | direct `writeX` calls, no boxing | direct calls |
| compile-time checks | `TypeRegistry.of` (errors extend `ServiceException`) | rules with reasons, collected errors | `ParamEncoding` (styles), with paths and hints |

**Exercises**

1. Add `withSkipUnknown(b: Boolean)` to lesson 18's `Config`. What happens if you add the method but forget its
   `case` in `FromExpr`? (Try `make(Config.withSkipUnknown(true))`.)
2. Combine A2 and A3: give lesson 03's `Show` derivation a `Defaults.of[A]`-style macro, and print `(default)` next
   to fields that still have their default value.
3. Write lesson 11's encoder a second time with `Mirror`s (A2's style), and use it as a test oracle for the Hearth
   one (A7).

**Back to the [course overview](README.md).**
