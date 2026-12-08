# 03 · Mirrors and type class derivation

To generate code for *your* data types (print them, encode them as JSON, compare them), a program has to know their
**shape**: the fields of a case class, or the cases of an enum. Scala 3's compiler describes that shape in a
**`Mirror`**, entirely with types. With the tools from lesson 02 we can read a Mirror and derive a type class instance,
with no macros.

**Files**

- definitions: [tutorial/macros/src/main/scala/lesson03/Mirrors.scala](../../tutorial/macros/src/main/scala/lesson03/Mirrors.scala)
- program: [tutorial/examples/src/main/scala/lesson03/Main.scala](../../tutorial/examples/src/main/scala/lesson03/Main.scala)
- run: `sbt --client "tutorialExamples/runMain lesson03.lesson03"`

The data types used in this lesson:

```scala
// tutorial/examples/src/main/scala/lesson03/Main.scala
final case class Address(city: String, zip: Int) derives Show
final case class Person(name: String, age: Int, tags: List[String], address: Address) derives Show

enum Shape derives Show {
  case Circle(radius: Int)
  case Rect(width: Int, height: Int)
  case Empty
}
```

---

## Step 1: what is inside a Mirror?

For every case class, case object, enum and sealed trait, the compiler can produce a `Mirror` given. Its interesting
parts are **type members**:

| member | for `Person` |
|---|---|
| `MirroredLabel` | the literal type `"Person"` |
| `MirroredElemLabels` | `("name", "age", "tags", "address")` |
| `MirroredElemTypes` | `(String, Int, List[String], Address)` |

A `Mirror.ProductOf[A]` describes a case class (a *product* of fields). A `Mirror.SumOf[A]` describes an enum or a
sealed trait (a *sum* of cases). Because everything is a type, we read it with `constValue` / `constValueTuple`:

```scala
// tutorial/macros/src/main/scala/lesson03/Mirrors.scala
  inline def describe[A](using m: Mirror.Of[A]): String = {
    val label  = constValue[m.MirroredLabel]
    val labels = constValueTuple[m.MirroredElemLabels].toList.mkString(", ")
    inline m match {
      case _: Mirror.ProductOf[A] => s"$label is a PRODUCT with fields: $labels"
      case _: Mirror.SumOf[A]     => s"$label is a SUM with cases: $labels"
    }
  }
```

```scala
// tutorial/examples/src/main/scala/lesson03/Main.scala
  val m = summon[Mirror.Of[Person]]
  println(peek(scala.compiletime.constValue[m.MirroredLabel]))
  println(MirrorBasics.describe[Person])
  println(MirrorBasics.describe[Shape])
```

**Compiler output**

```text
-- Info: tutorial/examples/src/main/scala/lesson03/Main.scala:18:14 
18 |  println(peek(scala.compiletime.constValue[m.MirroredLabel]))
   |          ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
   |          expanded to:
   |          "Person"
```

**Program output**

```text
Person
Person is a PRODUCT with fields: name, age, tags, address
Shape is a SUM with cases: Circle, Rect, Empty
```

**What happened.** `constValue[m.MirroredLabel]` compiled to the literal `"Person"`: the name came from the type,
not from runtime reflection. `inline m match` checked, at compile time, whether the Mirror was a product or a sum.

---

## Step 2: `Mirror.SumOf.ordinal`: which case is this value?

```scala
// tutorial/examples/src/main/scala/lesson03/Main.scala
  val sum = summon[Mirror.SumOf[Shape]]
  List(Shape.Circle(1), Shape.Rect(2, 3), Shape.Empty).foreach { s =>
    println(s"$s has ordinal ${sum.ordinal(s)}")
  }
```

**Program output**

```text
Circle(1) has ordinal 0
Rect(2,3) has ordinal 1
Empty has ordinal 2
```

**What happened.** `ordinal` is the one *runtime* method of a sum Mirror. It returns the index of the case a value
belongs to, in declaration order. A derived instance uses it to pick the right case handler.

---

## Step 3: `Mirror.ProductOf.fromProduct`: build a value from a tuple

```scala
// tutorial/examples/src/main/scala/lesson03/Main.scala
  val product = summon[Mirror.ProductOf[Address]]
  println(product.fromProduct(("Lisbon", 1100)))
```

**Program output**

```text
Address(Lisbon,1100)
```

**What happened.** `fromProduct` is the runtime constructor of a product Mirror. Decoders (JSON → case class) use it.
Be aware that it ignores `private` constructors: lesson 10 shows how Hearth respects them.

---

## Step 4: deriving a type class

Now we put everything together. The goal: `derives Show` on our types, and a readable `show` for nested values.

```scala
// tutorial/macros/src/main/scala/lesson03/Mirrors.scala
/** Step 4: a type class we will derive automatically. */
trait Show[A] { def show(a: A): String }

object Show {
  given Show[Int]     = (a: Int) => a.toString
  given Show[Boolean] = (a: Boolean) => a.toString
  given Show[String]  = (a: String) => "\"" + a + "\""
  given [A](using s: Show[A]): Show[List[A]] = (as: List[A]) => as.map(s.show).mkString("[", ", ", "]")
```

The derivation itself has three parts.

**(a) `derived`: the method `derives Show` calls.** Writing `derives Show` on `Person` makes the compiler generate
`given Show[Person] = Show.derived` in `Person`'s companion. `derived` is inline, so it runs at compile time, once per
type:

```scala
// tutorial/macros/src/main/scala/lesson03/Mirrors.scala
  /** Called by `derives Show`. Runs at compile time once per type. */
  inline def derived[A](using m: Mirror.Of[A]): Show[A] = {
    // one Show per field (product) or per case (sum), found or derived at compile time
    lazy val instances: List[Show[?]] = summonInstances[m.MirroredElemTypes]
    inline m match {
      case _: Mirror.ProductOf[A] =>
        showProduct[A](constValue[m.MirroredLabel], constValueTuple[m.MirroredElemLabels].toList.map(_.toString), instances)
      case s: Mirror.SumOf[A] =>
        showSum[A](s, instances)
    }
  }
```

**(b) `summonInstances`: one instance per field or case.** This is the tuple recursion from lesson 02. For each
element type, `instanceFor` uses an existing given (`Show[Int]`, `Show[List[String]]`, `Show[Address]`), or, if there
is none, derives one on the spot (this is what happens for the enum cases `Circle` and `Rect`, which have no `derives`
clause of their own):

```scala
// tutorial/macros/src/main/scala/lesson03/Mirrors.scala
  /** Unrolls at compile time into: instanceFor[T1] :: instanceFor[T2] :: ... :: Nil */
  inline def summonInstances[T <: Tuple]: List[Show[?]] = inline erasedValue[T] match {
    case _: EmptyTuple => Nil
    case _: (t *: ts)  => instanceFor[t] :: summonInstances[ts]
  }

  /** Use an existing given if there is one, otherwise derive one (e.g. for enum cases). */
  inline def instanceFor[T]: Show[T] = summonFrom {
    case s: Show[T]      => s
    case m: Mirror.Of[T] => derived[T](using m)
  }
```

**(c) Runtime helpers.** The compile-time part chose the instances. What remains is ordinary runtime code that walks
the fields (`productIterator`) or picks the case (`ordinal`):

```scala
// tutorial/macros/src/main/scala/lesson03/Mirrors.scala
  private def showProduct[A](label: String, names: List[String], instances: => List[Show[?]]): Show[A] =
    (a: A) => {
      val values = a.asInstanceOf[Product].productIterator.toList
      if (values.isEmpty) label
      else
        names
          .lazyZip(values)
          .lazyZip(instances)
          .map((name, value, instance) => s"$name = ${instance.asInstanceOf[Show[Any]].show(value)}")
          .mkString(s"$label(", ", ", ")")
    }

  private def showSum[A](s: Mirror.SumOf[A], instances: => List[Show[?]]): Show[A] =
    (a: A) => instances(s.ordinal(a)).asInstanceOf[Show[Any]].show(a)
```

Using it:

```scala
// tutorial/examples/src/main/scala/lesson03/Main.scala
  val alice = Person("Alice", 31, List("admin", "dev"), Address("Lisbon", 1100))
  println(summon[Show[Person]].show(alice))
  List[Shape](Shape.Circle(5), Shape.Rect(2, 3), Shape.Empty).foreach { s =>
    println(summon[Show[Shape]].show(s))
  }
```

**Program output**

```text
Person(name = "Alice", age = 31, tags = ["admin", "dev"], address = Address(city = "Lisbon", zip = 1100))
Circle(radius = 5)
Rect(width = 2, height = 3)
Empty
```

**What happened.**

- `Show[Person]` was derived from its Mirror. For the `tags` field it found `Show[List[String]]` (from the generic
  `given` for lists). For `address` it found `Show[Address]` (from `Address`'s own `derives Show`).
- `Show[Shape]` is a sum: at runtime `ordinal` picks the case, and each case's instance was derived from that case's
  own product Mirror. `Empty` has no fields, so only its label is printed.

**Notice the costs of the Mirror approach.** These are the reasons macros (and Hearth) exist:

1. **Casts and `Any` at runtime.** `asInstanceOf[Product]`, `Show[Any]`, a `List` of instances: the compile-time part
   only *selects* the instances; the work is done by generic runtime code. A macro can generate code specialized to
   each type, with no casts (lesson 11 does exactly that).
2. **Error messages.** If a field has no `Show`, the user gets a generic "no given instance" message about some
   internal method, not about *their* field.
3. **Only what Mirrors describe.** No access to default values, annotations, Java beans, private constructors, and so
   on.

---

## Summary

| Piece | Role |
|---|---|
| `Mirror.ProductOf[A]` | case class: `MirroredElemLabels`, `MirroredElemTypes`, `fromProduct` |
| `Mirror.SumOf[A]` | enum / sealed trait: case types, `ordinal` |
| `derives TC` | generates `given TC[A] = TC.derived` in the companion |
| `inline def derived` | reads the Mirror at compile time, picks instances, returns a runtime instance |

Up to now the compiler did the work and we only steered it. Next we will **run our own code inside the compiler**:
**next: [04 · Quotes and splices](04-quotes-and-splices.md)**.
