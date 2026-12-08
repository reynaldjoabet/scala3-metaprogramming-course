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

The generator writes what it knows from the API description: names, fields, wire names, schemas. Then it writes
**one line** per type, a `given codec = <macro>[T]`, and lets the compiler do the rest. The reason: the codec for a
type depends on the codecs of all its fields, their fields, and so on. The compiler already knows every type, and a
macro can ask it. A template only has strings.

The first half of this page is about smithy-playground, and the second half about openapi-generator. Snippets are
copied from the projects, with their paths. The one runnable example (Part B, step 2) is in this repository:

- macro: [tutorial/macros/src/main/scala/lesson18/ConfigFromTree.scala](../../tutorial/macros/src/main/scala/lesson18/ConfigFromTree.scala)
- program: [tutorial/examples/src/main/scala/lesson18/Main.scala](../../tutorial/examples/src/main/scala/lesson18/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson18.lesson18"`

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
   writing a macro. The Hearth derivation (A4) removes it.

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

## A4. The Hearth derivation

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
  type." Fewer classes mean smaller output and faster compiles (Part B, step 4 makes the same choice).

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

## A5. Two derivations, one test suite

The build comment on the root project:

```scala
// build.sbt (smithy-playground)
// derived with Hearth (the generator's default), and tests that run them against a local HTTP server. Mirror-derived
// copies in its tests check that both derivations agree.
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
"a provided ShapeCodec" (A4) calls it instead of re-deriving. Both are valid. One big expansion per endpoint inlines
everything. One small expansion per type keeps each one small and shares the result.

---

## B4. Not everything should be a macro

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

**Take away:** generated code is compiled code. A per-enum codec written out by the template, or expanded by a
macro, is compiled again for every enum. A shared class is compiled once. smithy-playground's `HearthCodec.instance`
(A4) is the same idea for derived codecs.

---

## B5. The macro library is a compile-time dependency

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

**Exercises**

1. Add `withSkipUnknown(b: Boolean)` to lesson 18's `Config`. What happens if you add the method but forget its
   `case` in `FromExpr`? (Try `make(Config.withSkipUnknown(true))`.)
2. Combine A2 and A3: give lesson 03's `Show` derivation a `Defaults.of[A]`-style macro, and print `(default)` next
   to fields that still have their default value.
3. Write lesson 11's encoder a second time with `Mirror`s (A2's style), and use it as a test oracle for the Hearth
   one (A5).

**Back to the [course overview](README.md).**
