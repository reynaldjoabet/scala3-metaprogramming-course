# 13 · Recursive and mutually recursive types

Every derivation so far generated code by going **down** the type: a `User` contains an `Address`, which contains
`String`s, and so on until the leaves. That works because the tree of types ends. Now try:

```scala
final case class Tree(label: String, children: List[Tree])
```

The code for `Tree` needs the code for `List[Tree]`, which needs the code for `Tree`, which needs... The expansion
never ends. Lesson 11 ended with this as an open problem. This lesson solves it in two ways:

- in plain Scala 3: generate a **local method** per type with `Symbol.newMethod`, and call it, including from its own
  body;
- with Hearth: the same idea with `ValDefBuilder` and `ValDefsCache`.

Production libraries (jsoniter-scala, chimney, circe's Scala 3 derivation) all handle recursive types with some
version of this technique.

**Files**

- plain Scala 3 macro: [tutorial/macros/src/main/scala/lesson13/RecursiveEncode.scala](../../tutorial/macros/src/main/scala/lesson13/RecursiveEncode.scala)
- Hearth macro: [tutorial/hearth/src/main/scala/lesson13/CachedEncoder.scala](../../tutorial/hearth/src/main/scala/lesson13/CachedEncoder.scala)
- program: [tutorial/examples/src/main/scala/lesson13/Main.scala](../../tutorial/examples/src/main/scala/lesson13/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson13.lesson13"`

The test data covers three shapes of recursion, plus a type that is not recursive at all:

```scala
// tutorial/examples/src/main/scala/lesson13/Main.scala
final case class Point(x: Int, y: Int)
final case class Line(from: Point, to: Point)

// directly recursive: a Tree contains Trees
final case class Tree(label: String, children: List[Tree])

// recursive through an enum: Add and Neg contain Calc
enum Calc {
  case Zero
  case Num(value: Int)
  case Add(left: Calc, right: Calc)
  case Neg(inner: Calc)
}

// mutually recursive: a Dept has Employees, an Employee may have a Dept
final case class Dept(name: String, staff: List[Employee])
final case class Employee(name: String, manages: Option[Dept])
```

---

## Step 1: the rules, written once

Both versions in this lesson use the same encoding rules (the same JSON format as lesson 11). The rules are written
with plain reflection (lesson 07) and quotes (lessons 04–06). The one new idea is the `nested` parameter:

```scala
// tutorial/macros/src/main/scala/lesson13/RecursiveEncode.scala
  // Step 1: the encoding RULES, shared by both versions below. `nested` is called for every value of a
  //         nested type (a field, a list element, an enum case). The two versions differ only in what
  //         `nested` does: generate the code in place, or call a generated method.
  private def rules(using q: Quotes)(
      tpe: q.reflect.TypeRepr,
      value: q.reflect.Term,
      nested: (q.reflect.TypeRepr, q.reflect.Term) => q.reflect.Term
  ): q.reflect.Term = {
    import q.reflect.*
    def encodeNested(t: TypeRepr, v: Term): Expr[String] = nested(t, v).asExprOf[String]
    tpe.asType match {
      case '[String]  => '{ "\"" + ${ value.asExprOf[String] } + "\"" }.asTerm
      case '[Int]     => '{ ${ value.asExprOf[Int] }.toString }.asTerm
      case '[Boolean] => '{ ${ value.asExprOf[Boolean] }.toString }.asTerm
      case '[List[t]] =>
        '{ ${ value.asExprOf[List[t]] }.map(item => ${ encodeNested(TypeRepr.of[t], 'item.asTerm) }).mkString("[", ",", "]") }.asTerm
      case '[Option[t]] =>
        '{ ${ value.asExprOf[Option[t]] }.fold("null")(item => ${ encodeNested(TypeRepr.of[t], 'item.asTerm) }) }.asTerm
      case _ if isCaseClass(tpe) =>
        val fields: List[Expr[String]] = tpe.typeSymbol.caseFields.map { field =>
          val encoded = encodeNested(tpe.memberType(field), Select(value, field)) // value.field
          '{ ${ Expr("\"" + field.name + "\":") } + $encoded }
        }
        val joined = fields.reduceOption((a, b) => '{ $a + "," + $b }).getOrElse(Expr(""))
        '{ "{" + $joined + "}" }.asTerm
      case _ if isSealed(tpe) =>
        // if (value == Case1) ... else if (value.isInstanceOf[Case2]) ... else throw
        val noMatch: Expr[String] = '{ throw new MatchError(${ value.asExpr }) }
        tpe.typeSymbol.children.foldRight(noMatch) { (child, otherwise) =>
          if (child.isTerm) // a case without fields (`case Zero`) is a value, not a class
            '{ if (${ value.asExpr } == ${ Ref(child).asExpr }) ${ Expr("\"" + child.name + "\"") } else $otherwise }
          else
            child.typeRef.asType match {
              case '[c] =>
                val asChild = '{ ${ value.asExpr }.asInstanceOf[c] }.asTerm
                val encoded = encodeNested(TypeRepr.of[c], asChild)
                '{ if (${ value.asExpr }.isInstanceOf[c]) ${ Expr("{\"" + child.name + "\":") } + $encoded + "}" else $otherwise }
            }
        }.asTerm
      case _ => report.errorAndAbort(s"don't know how to encode ${tpe.show}")
    }
  }
```

**How to read it.**

1. The rules work on `TypeRepr` and `Term` (reflection), not on `Type[A]` and `Expr[A]`. The reason: when you go down
   a type you meet types you only know at compile time (the field types), and a `TypeRepr` is the easiest way to
   carry "some type" around. `tpe.asType match { case '[t] => ... }` turns it back into a `Type` when a quote needs
   one.
2. `(using q: Quotes)` with `q.reflect.TypeRepr` in the signature is how a helper outside a macro method takes
   reflection types: they are **path-dependent** on the `Quotes` instance.
3. Each rule calls `encodeNested` for the types **inside** it: the element type of a `List`, the content of an
   `Option`, each field of a case class, each case of an enum. **It never calls itself directly.** What happens for a
   nested type is decided by the caller. This is the key to the whole lesson.
4. Enums and sealed traits become an `if / else if` chain on `isInstanceOf`. A case without fields (`case Zero`) is a
   **value**, not a class (`child.isTerm`), so it is compared with `==`. This is the hand-written version of Hearth's
   `matchOn` from lesson 10.

---

## Step 2: the naive way: generate everything in place

The first version passes a `nested` that **expands the rules again, in place**. It also keeps the list of types it is
currently inside of, so it can detect the cycle and stop with a clear error instead of running forever:

```scala
// tutorial/macros/src/main/scala/lesson13/RecursiveEncode.scala
  // Step 2: the NAIVE version: every nested type is expanded in place. It keeps a stack of the types
  //         it is inside of; seeing one of them again means the expansion would never end.
  inline def naive[A](inline a: A): String = ${ naiveImpl('a) }

  def naiveImpl[A: Type](a: Expr[A])(using Quotes): Expr[String] = {
    import quotes.reflect.*
    def expand(inside: List[TypeRepr])(tpe: TypeRepr, value: Term): Term = {
      if (inside.exists(_ =:= tpe)) {
        val cycle = (inside :+ tpe).map(_.show(using Printer.TypeReprShortCode)).mkString(" -> ")
        report.errorAndAbort(s"cannot inline a recursive type: $cycle")
      }
      rules(tpe, value, expand(inside :+ tpe))
    }
    expand(Nil)(TypeRepr.of[A], a.asTerm).asExprOf[String]
  }
```

```scala
// tutorial/examples/src/main/scala/lesson13/Main.scala
  println(naive(Line(Point(0, 0), Point(3, 4))))
  typeCheckErrors("naive(Tree(\"root\", Nil))").foreach(e => println(s"compile error: ${e.message}"))
  typeCheckErrors("naive(Dept(\"R&D\", Nil))").foreach(e => println(s"compile error: ${e.message}"))
```

**Program output**

```text
{"from":{"x":0,"y":0},"to":{"x":3,"y":4}}
compile error: cannot inline a recursive type: Tree -> List[Tree] -> Tree
compile error: cannot inline a recursive type: Dept -> List[Employee] -> Employee -> Option[Dept] -> Dept
```

**What happened.**

1. `Line` is not recursive, so the naive version works. It is what lessons 03 and 11 did.
2. For `Tree`, the stack went `Tree → List[Tree] → Tree`. Seeing `Tree` again means the expansion would repeat forever.
   Without the check, the macro would keep recursing until the **compiler** ran out of stack.
3. For `Dept` the cycle is longer, `Dept → List[Employee] → Employee → Option[Dept] → Dept`, and goes through
   **two** case classes. This is mutual recursion. A check that only compared a type with its direct fields would
   miss it.
4. `=:=` (type equivalence) is used instead of `==`. Two `TypeRepr` objects for the same type are not always equal
   objects, for example when one of them is written through a type alias.

Note that the values are not the problem. `Tree("root", Nil)` is a small finite value. The problem is the **code**:
code that is written out in full must be as deep as the **type** allows, and a recursive type allows infinite depth.

---

## Step 3: one generated method per type

The fix: instead of writing out the code for a nested type, **call a method** that encodes it. Generate that method
once per type. Inside its body, a recursive use of the same type is just another call to it, so the code stays
finite and the recursion happens **at run time**, as deep as the value needs.

```scala
// tutorial/macros/src/main/scala/lesson13/RecursiveEncode.scala
  // Step 3: the RECURSIVE version: one local `def` per case class / sealed type, generated once and
  //         called wherever that type appears, including inside its own body.
  inline def encode[A](inline a: A): String = ${ encodeImpl('a) }

  def encodeImpl[A: Type](a: Expr[A])(using Quotes): Expr[String] = {
    import quotes.reflect.*
    val declared = ListBuffer.empty[(TypeRepr, Symbol)] // type -> the method that encodes it
    val defined  = ListBuffer.empty[DefDef]             // the methods' definitions, with bodies

    def methodFor(tpe: TypeRepr): Symbol =
      declared.collectFirst { case (t, method) if t =:= tpe => method }.getOrElse {
        // 1. DECLARE the method: a symbol with a name and a signature, `def encodeN_Tree(value: Tree): String`
        val method = Symbol.newMethod(
          Symbol.spliceOwner,
          s"encode${declared.size}_${tpe.typeSymbol.name}",
          MethodType(List("value"))(_ => List(tpe), _ => TypeRepr.of[String])
        )
        // 2. REMEMBER it before building the body, so a recursive use of `tpe` finds it instead of looping
        declared += tpe -> method
        // 3. DEFINE it: the body is built from the rules; it may declare more methods (or call this one)
        defined += DefDef(
          method,
          {
            case List(List(param: Term)) => Some(rules(tpe, param, encodeWith).changeOwner(method))
            case _                       => None
          }
        )
        method
      }

    // nested values: call the type's method if it may be recursive, otherwise generate the code in place
    def encodeWith(tpe: TypeRepr, value: Term): Term =
      if (isCaseClass(tpe) || isSealed(tpe)) Apply(Ref(methodFor(tpe)), List(value))
      else rules(tpe, value, encodeWith)

    val result = encodeWith(TypeRepr.of[A], a.asTerm)
    Block(defined.toList, result).asExprOf[String] // { def encode0_...; def encode1_...; encode0_...(a) }
  }
```

```scala
// tutorial/examples/src/main/scala/lesson13/Main.scala
  println(peek(encode(Line(Point(0, 0), Point(3, 4)))))
  val tree = Tree("root", List(Tree("a", Nil), Tree("b", List(Tree("b1", Nil)))))
  println(peek(encode(tree)))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson13/Main.scala:32:14 
32 |  println(peek(encode(Line(Point(0, 0), Point(3, 4)))))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |expanded to:
   |({
   |  def encode1_Point(value: Point): String = "{".+("\"x\":".+(value.x.toString()).+(",").+("\"y\":".+(value.y.toString()))).+("}")
   |  def encode0_Line(`value₂`: Line): String = "{".+("\"from\":".+(encode1_Point(`value₂`.from)).+(",").+("\"to\":".+(encode1_Point(`value₂`.to)))).+("}")
   |  encode0_Line(Line.apply(Point.apply(0, 0), Point.apply(3, 4)))
   |}: String)
```

```text
-- Info: tutorial/examples/src/main/scala/lesson13/Main.scala:34:14 
34 |  println(peek(encode(tree)))
   |          ^^^^^^^^^^^^^^^^^^
   |expanded to:
   |({
   |  def encode1_List(value: List[Tree]): String = value.map[String](((item: Tree) => encode0_Tree(item))).mkString("[", ",", "]")
   |  def encode0_Tree(`value₂`: Tree): String = "{".+("\"label\":".+("\"".+(`value₂`.label).+("\"")).+(",").+("\"children\":".+(encode1_List(`value₂`.children)))).+("}")
   |  encode0_Tree(tree)
   |}: String)
```

**Program output**

```text
{"from":{"x":0,"y":0},"to":{"x":3,"y":4}}
{"label":"root","children":[{"label":"a","children":[]},{"label":"b","children":[{"label":"b1","children":[]}]}]}
```

**What happened, piece by piece.**

1. **`Symbol.newMethod(owner, name, type)` declares a method.** It creates the method's *symbol*: its name and its
   signature, built with `MethodType(paramNames)(paramTypes, resultType)`. It has no body yet, and is not yet in
   any tree. The owner is `Symbol.spliceOwner`, the definition that contains the macro call, because these methods
   will be local definitions at the call site.
2. **`declared += tpe -> method` happens before the body is built.** This is the most important line of the lesson.
   While the body of `encode0_Tree` is built, the rules reach `children: List[Tree]` and then `Tree` again.
   `methodFor(Tree)` now finds the method in `declared` and returns it, instead of starting a new one. The result is
   a **call** to a method whose body is still being built. That is fine, because a call only needs the signature.
   Programmers call this a *forward declaration*.
3. **`DefDef(method, paramss => Some(body))` defines the method.** The function receives the parameters as trees
   (`param` is a reference to `value`) and returns the body. `.changeOwner(method)` is needed because the quotes in
   `rules` created their definitions (such as the lambda's `item` parameter) owned by `Symbol.spliceOwner`. Inside
   the method they must be owned by the method. Forgetting it is a classic error that `-Xcheck-macros` reports.
4. **`Block(defs, result)` puts everything together:** `{ def encode1_...; def encode0_...; encode0_...(tree) }`.
   Local `def`s in a block may call each other in any order, even when they are written later. That is what makes
   mutual recursion possible.
5. In the `Line` output, `Point` appears twice in the type (`from` and `to`), but `encode1_Point` is generated
   **once** and called twice. Caching methods by type also makes the generated code **smaller** for big,
   non-recursive types. Libraries do it for that reason too.
6. `List[Tree]` also got its own method (`encode1_List`). `List` and `Option` are `sealed` classes in the standard
   library, so `isSealed` is true for them. The `'[List[t]]` rule comes first in `rules`, so their bodies are still
   the list and option code. It is harmless: one more small method.
7. Names such as `` `value₂` `` are how the printer shows **different** parameters that have the same name (each
   method has its own `value`). They are separate symbols, so there is no clash.
8. The counter in the names (`encode0_`, `encode1_`) keeps names unique, for example for `List[Tree]` and
   `List[Employee]`. Two local methods with the same name in one block would not compile.

---

## Step 4: recursion through an enum, and mutual recursion

```scala
// tutorial/examples/src/main/scala/lesson13/Main.scala
  val calc: Calc = Calc.Add(Calc.Num(1), Calc.Neg(Calc.Zero))
  println(encode(calc))
  val rnd = Dept("R&D", List(Employee("Ada", None), Employee("Alan", Some(Dept("AI", List(Employee("Grace", None)))))))
  println(peek(encode(rnd)))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson13/Main.scala:40:14 
40 |  println(peek(encode(rnd)))
   |          ^^^^^^^^^^^^^^^^^
   |expanded to:
   |({
   |  def encode3_Option(value: Option[Dept]): String = value.fold[String]("null")(((item: Dept) => encode0_Dept(item)))
   |  def encode2_Employee(`value₂`: Employee): String = "{".+("\"name\":".+("\"".+(`value₂`.name).+("\"")).+(",").+("\"manages\":".+(encode3_Option(`value₂`.manages)))).+("}")
   |  def encode1_List(`value₃`: List[Employee]): String = `value₃`.map[String](((`item₂`: Employee) => encode2_Employee(`item₂`))).mkString("[", ",", "]")
   |  def encode0_Dept(`value₄`: Dept): String = "{".+("\"name\":".+("\"".+(`value₄`.name).+("\"")).+(",").+("\"staff\":".+(encode1_List(`value₄`.staff)))).+("}")
   |  encode0_Dept(rnd)
   |}: String)
```

**Program output**

```text
{"Add":{"left":{"Num":{"value":1}},"right":{"Neg":{"inner":"Zero"}}}}
{"name":"R&D","staff":[{"name":"Ada","manages":null},{"name":"Alan","manages":{"name":"AI","staff":[{"name":"Grace","manages":null}]}}]}
```

**What happened.**

1. `Calc` is recursive through its **cases**: `Add` contains two `Calc`s. The enum rule generates a method for `Calc`,
   which calls the method for `Add`, which calls the method for `Calc` again. Nothing new was needed: any type that
   gets a method can be recursive.
2. `Dept` and `Employee` call each other's methods: `encode0_Dept → encode1_List → encode2_Employee →
   encode3_Option → encode0_Dept`. The cycle that stopped the naive version in Step 2 is now a cycle of **calls**,
   which ends at run time when the data ends (`None`, `Nil`).
3. The order of the methods in the block is the order in which their bodies were **finished**, inner ones first. As
   point 4 of Step 3 explained, the order does not matter for local `def`s.

---

## Step 5: the same with Hearth's `ValDefsCache`

Hearth has the same three operations (declare, define, look up), without symbols and owners:

- `ValDefBuilder.ofDef1[A, R]("name", "param")` describes a `def name(param: A): R`;
- `builder.forwardDeclare(cache, key)` stores the declaration, so it can be called before its body exists;
- `builder.map { case (self, param) => body }` builds the body;
- `.buildCached(cache, key)` stores the finished definition;
- `cache.get1Ary[A, R](key)` gives a function `Expr[A] => Expr[R]` that **calls** it;
- `cache.toValDefs.use(_ => finalExpr)` puts all cached definitions in front of the final expression.

```scala
// tutorial/hearth/src/main/scala/lesson13/CachedEncoder.scala
// Step 5: the same idea with Hearth. ValDefBuilder declares a def, ValDefsCache remembers the defs of one
//         expansion (by a key we choose), and toValDefs.use puts them all in front of the final code.
class CachedEncoder(q: Quotes) extends MacroCommonsScala3(using q) {

  private implicit val StringType: Type[String] = Type.of[String]

  // A new CachedEncoder is created for every macro call, so this cache holds the defs of ONE expansion.
  private var cache = ValDefsCache.empty

  def encode[A: Type](value: Expr[A]): Expr[String] = {
    val call = encodeNested[A](value) // fills the cache as a side effect
    cache.toValDefs.use(_ => call)    // { def encodeTree(...) = ...; ...; call }
  }

  // Case classes get a cached def; everything else is generated in place.
  private def encodeNested[A: Type](value: Expr[A]): Expr[String] = CaseClass.parse[A].toOption match {
    case None => encodeInPlace[A](value)
    case Some(caseClass) =>
      val key = Type[A].plainPrint
      cache.get1Ary[A, String](key) match {
        case Some(callDef) => callDef(value) // already declared (maybe still being built): just call it
        case None =>
          val builder = ValDefBuilder.ofDef1[A, String](s"encode${Type[A].shortName}", "value")
          cache = builder.forwardDeclare(cache, key)                          // 1. declare, so recursion finds it
          val withBody = builder.map { case (_, param) => encodeFields(caseClass, param) } // 2. build the body
          cache = withBody.buildCached(cache, key)                            // 3. store the finished def
          cache.get1Ary[A, String](key) match {
            case Some(callDef) => callDef(value)
            case None          => Environment.reportErrorAndAbort(s"def for $key was not cached")
          }
      }
  }
```

The field encoding and the in-place rules (`String`, `Int`, `List`, `Option`) are as in lessons 10 and 11:

```scala
// tutorial/hearth/src/main/scala/lesson13/CachedEncoder.scala
  private def encodeInPlace[A: Type](value: Expr[A]): Expr[String] = Type[A] match {
    case '[String] => Expr.quote("\"" + Expr.splice(value.upcast[String]) + "\"")
    case '[Int]    => Expr.quote(Expr.splice(value.upcast[Int]).toString)
    case '[List[t]] =>
      Expr.quote(Expr.splice(value.upcast[List[t]]).map(item => Expr.splice(encodeNested[t](Expr.quote(item)))).mkString("[", ",", "]"))
    case '[Option[t]] =>
      Expr.quote(Expr.splice(value.upcast[Option[t]]).fold("null")(item => Expr.splice(encodeNested[t](Expr.quote(item)))))
    case _ => Environment.reportErrorAndAbort(s"don't know how to encode ${Type[A].plainPrint}")
  }
```

```scala
// tutorial/examples/src/main/scala/lesson13/Main.scala
  println(peek(Cached.encode(tree)))
  println(Cached.encode(rnd))
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson13/Main.scala:43:14 
43 |  println(peek(Cached.encode(tree)))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^
   |expanded to:
   |({
   |  def encodeTree$macro$1(value$macro$1: Tree): String = {
   |    val value$macro$2: Tree = value$macro$1
   |    (value$macro$2: Tree @unchecked) match {
   |      case _ =>
   |        ()
   |    }
   |    "{".+("\"label\":".+("\"".+(value$macro$2.label).+("\"")).+(",").+("\"children\":".+(value$macro$2.children.map[String](((item: Tree) => encodeTree$macro$1(item))).mkString("[", ",", "]")))).+("}")
   |  }
   |  encodeTree$macro$1(tree)
   |}: String)
```

**Program output**

```text
{"label":"root","children":[{"label":"a","children":[]},{"label":"b","children":[{"label":"b1","children":[]}]}]}
{"name":"R&D","staff":[{"name":"Ada","manages":null},{"name":"Alan","manages":{"name":"AI","staff":[{"name":"Grace","manages":null}]}}]}
```

**What happened.**

1. The structure is the same as Step 3: **declare** (`forwardDeclare`), **build** (`map`), **store**
   (`buildCached`), and **look up** first (`get1Ary`). The key is a string we choose. The full type name
   (`Type[A].plainPrint`) is a good key, because it tells `List[Tree]` and `List[Employee]` apart.
2. Hearth handles what Step 3 did by hand: fresh names (`encodeTree$macro$1`), owners (no `changeOwner`), and the
   final block (`toValDefs.use`).
3. **One subtle point.** Building the body changes `cache`: it can add definitions for
   nested types. That is why the body is built **first**, into `withBody`, and only then stored with
   `withBody.buildCached(cache, key)`. In that call `cache` is read **after** the nested definitions were added. A
   single expression such as `builder.buildCachedWith(cache, key)(body)` reads `cache` **before** running `body`,
   and would drop every definition the body added.
4. The extra `val value$macro$2 = value$macro$1` and empty `match` in the output come from `caseFieldValuesAt`.
   Hearth binds the value to a `val`, so that every field read uses the same value. The `match` with a single
   `case _` does nothing; it is part of how Hearth checks the value's type, and it is harmless.
5. Only case classes get a definition here, so `List[Tree]` is encoded in place inside `encodeTree`, and the method
   calls itself directly.

For a derivation that uses `MIO` (lesson 11), Hearth offers `ValDefsCache.mlocal`: the cache becomes an `MLocal`
value inside the `MIO` program, instead of a `var`, and works with `parTraverse`. Adding recursive types to lesson
11's `JsonEncoder` is a good exercise: the rule for case classes and enums would go through a cached `def`, keyed by
type.

---

## Summary

| Idea | Plain Scala 3 | Hearth |
|---|---|---|
| declare a method (signature only) | `Symbol.newMethod(Symbol.spliceOwner, name, MethodType(...)(...))` | `ValDefBuilder.ofDef1[A, R](name, param)` |
| remember it **before** building the body | `declared += tpe -> method` | `builder.forwardDeclare(cache, key)` |
| build the body | `DefDef(method, params => Some(body.changeOwner(method)))` | `builder.map { case (_, param) => body }` |
| store it | `defined += defDef` | `withBody.buildCached(cache, key)` |
| call it | `Apply(Ref(method), List(arg))` | `cache.get1Ary[A, R](key).map(_(arg))` |
| emit all definitions | `Block(defined.toList, result)` | `cache.toValDefs.use(_ => result)` |

The rule to remember: **a type that may be recursive gets a method, and the method is registered before its body is
built.** Then every recursive reference becomes a call, and the generated code stays finite.

**Next: [14 · Generating definitions](14-generating-definitions.md)**: local vals, whole classes, and types computed
by the macro.
