package lesson13

import scala.quoted.{Expr, Quotes, Type}

import hearth.fp.instances.*
import hearth.fp.syntax.*
import hearth.MacroCommonsScala3

// Step 5: the same idea with Hearth. ValDefBuilder declares a def, ValDefsCache remembers the defs of one
//         expansion (by a key we choose), and toValDefs.use puts them all in front of the final code.
class CachedEncoder(q: Quotes) extends MacroCommonsScala3(using q) {

  private implicit val StringType: Type[String] = Type.of[String]

  // A new CachedEncoder is created for every macro call, so this cache holds the defs of ONE expansion.
  private var cache = ValDefsCache.empty

  def encode[A: Type](value: Expr[A]): Expr[String] = {
    val call = encodeNested[A](value) // fills the cache as a side effect
    cache.toValDefs.use(_ => call) // { def encodeTree(...) = ...; ...; call }
  }

  // Case classes get a cached def; everything else is generated in place.
  private def encodeNested[A: Type](value: Expr[A]): Expr[String] =
    CaseClass.parse[A].toOption match {
      case None            => encodeInPlace[A](value)
      case Some(caseClass) =>
        val key = Type[A].plainPrint
        cache.get1Ary[A, String](key) match {
          case Some(callDef) => callDef(value) // already declared (maybe still being built): just call it
          case None          =>
            val builder = ValDefBuilder.ofDef1[A, String](s"encode${Type[A].shortName}", "value")
            cache = builder.forwardDeclare(cache, key) // 1. declare, so recursion finds it
            val withBody = builder.map { case (_, param) => encodeFields(caseClass, param) } // 2. build the body
            cache = withBody.buildCached(cache, key) // 3. store the finished def
            cache.get1Ary[A, String](key) match {
              case Some(callDef) => callDef(value)
              case None          => Environment.reportErrorAndAbort(s"def for $key was not cached")
            }
        }
    }

  private def encodeFields[A: Type](caseClass: CaseClass[A], value: Expr[A]): Expr[String] = {
    val fields = caseClass.caseFieldValuesAt(value).toList.map { case (name, fieldValue) =>
      import fieldValue.{Underlying as F, value as fieldExpr}
      val encoded = encodeNested[F](fieldExpr)
      Expr.quote("\"" + Expr.splice(Expr(name)) + "\":" + Expr.splice(encoded))
    }
    val joined = fields
      .reduceOption((a, b) => Expr.quote(Expr.splice(a) + "," + Expr.splice(b)))
      .getOrElse(Expr(""))
    Expr.quote("{" + Expr.splice(joined) + "}")
  }

  private def encodeInPlace[A: Type](value: Expr[A]): Expr[String] = Type[A] match {
    case '[String]  => Expr.quote("\"" + Expr.splice(value.upcast[String]) + "\"")
    case '[Int]     => Expr.quote(Expr.splice(value.upcast[Int]).toString)
    case '[List[t]] =>
      Expr.quote(
        Expr
          .splice(value.upcast[List[t]])
          .map(item => Expr.splice(encodeNested[t](Expr.quote(item))))
          .mkString("[", ",", "]")
      )
    case '[Option[t]] =>
      Expr.quote(
        Expr
          .splice(value.upcast[Option[t]])
          .fold("null")(item => Expr.splice(encodeNested[t](Expr.quote(item))))
      )
    case _ => Environment.reportErrorAndAbort(s"don't know how to encode ${Type[A].plainPrint}")
  }

}

object CachedEncoder {

  def encode[A: Type](value: Expr[A])(using q: Quotes): Expr[String] =
    new CachedEncoder(q).encode[A](value)

}

object Cached {
  inline def encode[A](inline value: A): String = ${ CachedEncoder.encode[A]('value) }
}
