package lesson08

import hearth.MacroCommonsScala3
import scala.quoted.*

// Step 1: the Hearth "cake". Extending MacroCommonsScala3 gives this class all of Hearth's utilities:
//         Type/Expr extension methods, CaseClass, Enum, Environment, MIO, ...
//         Inside it, Type[A] and Expr[A] ARE scala.quoted.Type[A] and scala.quoted.Expr[A].
class TypeInspector(q: Quotes) extends MacroCommonsScala3(using q) {

  // Step 2: printing types.
  def names[A: Type]: Expr[String] = Expr(
    List(
      s"plainPrint : ${Type[A].plainPrint}",
      s"shortName  : ${Type[A].shortName}",
      s"fqcn       : ${Type[A].fqcn}"
    ).mkString("\n")
  )

  // Step 3: asking questions about a type. Each answer is computed by the compiler, once.
  def facts[A: Type]: Expr[String] = {
    val yes = List(
      "isPrimitive"  -> Type[A].isPrimitive,
      "isCaseClass"  -> Type[A].isCaseClass,
      "isCaseObject" -> Type[A].isCaseObject,
      "isSealed"     -> Type[A].isSealed,
      "isAbstract"   -> Type[A].isAbstract,
      "isOpaqueType" -> Type[A].isOpaqueType,
      "isTuple"      -> Type[A].isTuple,
      "isNamedTuple" -> Type[A].isNamedTuple,
      "isUnionType"  -> Type[A].isUnionType,
      "isFunction"   -> Type[A].isFunction
    ).collect { case (name, true) => name }
    Expr(s"${Type[A].shortName}: ${if (yes.isEmpty) "(none of the checks)" else yes.mkString(", ")}")
  }

  // Step 4: navigating: type arguments, children of sealed types, the type behind an opaque type.
  def structure[A: Type]: Expr[String] = {
    val args     = Type.typeArguments[A].map(_.plainPrint)
    val children = Type[A].directChildren.map(_.keys.mkString(", "))
    val opaque   = Type[A].opaqueUnderlyingType.map(_.plainPrint)
    Expr(
      List(
        s"type     : ${Type[A].plainPrint}",
        s"type args: ${if (args.isEmpty) "-" else args.mkString(", ")}",
        s"children : ${children.getOrElse("-")}",
        s"opaque of: ${opaque.getOrElse("-")}"
      ).mkString("\n")
    )
  }

  // Step 5: comparing types.
  def relation[A: Type, B: Type]: Expr[String] = {
    val rel =
      if (Type[A] =:= Type[B]) "is the same type as"
      else if (Type[A] <:< Type[B]) "is a subtype of"
      else if (Type[B] <:< Type[A]) "is a supertype of"
      else "is unrelated to"
    Expr(s"${Type[A].shortName} $rel ${Type[B].shortName}")
  }
}

// Step 6: Scala 3 requires the macro implementation to be reachable from a static place,
//         so a small companion creates the cake and forwards to it.
object TypeInspector {
  def names[A: Type](using q: Quotes): Expr[String]              = new TypeInspector(q).names[A]
  def facts[A: Type](using q: Quotes): Expr[String]              = new TypeInspector(q).facts[A]
  def structure[A: Type](using q: Quotes): Expr[String]          = new TypeInspector(q).structure[A]
  def relation[A: Type, B: Type](using q: Quotes): Expr[String]  = new TypeInspector(q).relation[A, B]
}

object Inspect {
  inline def names[A]: String       = ${ TypeInspector.names[A] }
  inline def facts[A]: String       = ${ TypeInspector.facts[A] }
  inline def structure[A]: String   = ${ TypeInspector.structure[A] }
  inline def relation[A, B]: String = ${ TypeInspector.relation[A, B] }
}
