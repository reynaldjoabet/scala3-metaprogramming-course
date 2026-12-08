package lesson03

import scala.compiletime.*
import scala.deriving.Mirror

object MirrorBasics {

  // Steps 1 and 2: read what the compiler put inside a Mirror. Everything here is a TYPE member,
  // so we turn it into values with constValue / constValueTuple.
  inline def describe[A](using m: Mirror.Of[A]): String = {
    val label  = constValue[m.MirroredLabel]
    val labels = constValueTuple[m.MirroredElemLabels].toList.mkString(", ")
    inline m match {
      case _: Mirror.ProductOf[A] => s"$label is a PRODUCT with fields: $labels"
      case _: Mirror.SumOf[A]     => s"$label is a SUM with cases: $labels"
    }
  }

}

/**
  * Step 4: a type class we will derive automatically.
  */
trait Show[A] { def show(a: A): String }

object Show {

  given Show[Int]     = (a: Int) => a.toString
  given Show[Boolean] = (a: Boolean) => a.toString
  given Show[String]  = (a: String) => "\"" + a + "\""

  given [A](using s: Show[A]): Show[List[A]] = (as: List[A]) =>
    as.map(s.show).mkString("[", ", ", "]")

  /**
    * Called by `derives Show`. Runs at compile time once per type.
    */
  inline def derived[A](using m: Mirror.Of[A]): Show[A] = {
    // one Show per field (product) or per case (sum), found or derived at compile time
    lazy val instances: List[Show[?]] = summonInstances[m.MirroredElemTypes]
    inline m match {
      case _: Mirror.ProductOf[A] =>
        showProduct[A](
          constValue[m.MirroredLabel],
          constValueTuple[m.MirroredElemLabels].toList.map(_.toString),
          instances
        )
      case s: Mirror.SumOf[A] =>
        showSum[A](s, instances)
    }
  }

  /**
    * Unrolls at compile time into: instanceFor[T1] :: instanceFor[T2] :: ... :: Nil
    */
  inline def summonInstances[T <: Tuple]: List[Show[?]] = inline erasedValue[T] match {
    case _: EmptyTuple => Nil
    case _: (t *: ts)  => instanceFor[t] :: summonInstances[ts]
  }

  /**
    * Use an existing given if there is one, otherwise derive one (e.g. for enum cases).
    */
  inline def instanceFor[T]: Show[T] = summonFrom {
    case s: Show[T]      => s
    case m: Mirror.Of[T] => derived[T](using m)
  }

  // Plain runtime helpers: the compile-time part has already picked the instances.
  private def showProduct[A](
      label: String,
      names: List[String],
      instances: => List[Show[?]]
  ): Show[A] =
    (a: A) => {
      val values = a.asInstanceOf[Product].productIterator.toList
      if (values.isEmpty) label
      else
        names
          .lazyZip(values)
          .lazyZip(instances)
          .map((name, value, instance) =>
            s"$name = ${instance.asInstanceOf[Show[Any]].show(value)}"
          )
          .mkString(s"$label(", ", ", ")")
    }

  private def showSum[A](s: Mirror.SumOf[A], instances: => List[Show[?]]): Show[A] =
    (a: A) => instances(s.ordinal(a)).asInstanceOf[Show[Any]].show(a)

}
