package lesson10

import hearth.MacroCommonsScala3
import hearth.fp.Id
import hearth.fp.effect.*
import hearth.fp.instances.*
import hearth.fp.syntax.*
import scala.quoted.*

class ClassTools(q: Quotes) extends MacroCommonsScala3(using q) {

  // Step 1: CaseClass.parse gives a "view" of A as a case class, or a reason why it is not one.
  def describe[A: Type]: Expr[String] = Expr(CaseClass.parse[A].toEither match {
    case Left(reason) => s"not a case class: ${reason.replaceAll("\u001b\\[[0-9;]*m", "")}" // drop ANSI colors
    case Right(cc) =>
      val params = cc.primaryConstructor.totalParameters.flatten.map { case (name, param) =>
        s"$name: ${param.tpe.plainPrint}${if (param.hasDefault) " (has default)" else ""}"
      }
      params.mkString(s"${Type[A].shortName}(", ", ", ")")
  })

  // Step 2: reading field values. Each value is an Expr_?? - an Expr together with its Type.
  //         The code is built with Expr.quote / Expr.splice (Cross Quotes, lesson 09), not '{ ... } / ${ ... }:
  //         with native quotes Hearth would run on the wrong Quotes context here (see the lesson text).
  def toMap[A: Type](a: Expr[A]): Expr[Map[String, Any]] = CaseClass.parse[A].toEither match {
    case Left(reason) => Environment.reportErrorAndAbort(reason)
    case Right(cc) =>
      val pairs: List[Expr[(String, Any)]] = cc.caseFieldValuesAt(a).toList.map { case (name, fieldValue) =>
        import fieldValue.{Underlying as F, value as fieldExpr} // name the unknown type F; Type[F] comes along
        Expr.quote((Expr.splice(Expr(name)), Expr.splice(fieldExpr): Any))
      }
      val all: Expr[Seq[(String, Any)]] = Varargs(pairs)
      Expr.quote(Map(Expr.splice(all)*))
  }

  // Step 3: BUILDING a value. Every field gets a "zero"; nested case classes recurse.
  //         MIO collects ALL the problems instead of stopping at the first one.
  def zero[A: Type]: Expr[A] =
    zeroOf[A](Type[A].shortName).runToExprOrFail("zero") { (_, errors) =>
      errors.toVector.map(_.getMessage).mkString(s"Cannot build zero[${Type[A].shortName}]:\n  - ", "\n  - ", "")
    }

  private def zeroOf[A: Type](path: String): MIO[Expr[A]] = {
    def ok(e: Expr[Any]): MIO[Expr[A]] = MIO.pure(e.asExprOf[A])
    Type[A] match {
      case '[Int]       => ok(Expr.quote(0))
      case '[Long]      => ok(Expr.quote(0L))
      case '[Double]    => ok(Expr.quote(0.0))
      case '[Boolean]   => ok(Expr.quote(false))
      case '[String]    => ok(Expr.quote(""))
      case '[List[t]]   => ok(Expr.quote(List.empty[t]))
      case '[Option[t]] => ok(Expr.quote(Option.empty[t]))
      case _ =>
        CaseClass.parse[A].toOption match {
          case Some(cc) =>
            // parConstruct: run the callback for every constructor parameter, keep going on failures
            cc.parConstruct[MIO] { param =>
              import param.tpe.Underlying as F
              zeroOf[F](s"$path.${param.name}").map(_.as_??)
            }.flatMap {
              case Some(built) => MIO.pure(built)
              case None        => MIO.fail(new Exception(s"$path: constructor is not accessible"))
            }
          case None => MIO.fail(new Exception(s"$path: no zero value for ${Type[A].plainPrint}"))
        }
    }
  }

  // Step 4: Enum.parse sees sealed traits and Scala 3 enums; matchOn writes an exhaustive `match`.
  def caseName[A: Type](value: Expr[A]): Expr[String] = Enum.parse[A].toEither match {
    case Left(reason) => Environment.reportErrorAndAbort(reason)
    case Right(enumm) =>
      implicit val StringType: Type[String] = Type.of[String]
      enumm
        .matchOn[Id, String](value) { matched =>
          import matched.Underlying as Subtype
          Expr(Type[Subtype].shortName) // one branch per subtype, decided at compile time
        }
        .getOrElse(Environment.reportErrorAndAbort(s"${Type[A].shortName} has no subtypes"))
  }

  // Step 5: SingletonValue / Expr.singletonOf: list every value of an enum made only of objects.
  def allValues[A: Type]: Expr[List[A]] = Enum.parse[A].toEither match {
    case Left(reason) => Environment.reportErrorAndAbort(reason)
    case Right(enumm) =>
      val values = enumm.directChildren.toList.map { case (name, child) =>
        import child.Underlying as S
        Expr.singletonOf[S] match {
          case Some(single) => single.upcast[A]
          case None         => Environment.reportErrorAndAbort(s"$name is not a singleton, it has fields")
        }
      }
      val all: Expr[Seq[A]] = Varargs(values)
      Expr.quote(List(Expr.splice(all)*))
  }
}

object ClassTools {
  def describe[A: Type](using q: Quotes): Expr[String]                     = new ClassTools(q).describe[A]
  def toMap[A: Type](a: Expr[A])(using q: Quotes): Expr[Map[String, Any]]   = new ClassTools(q).toMap(a)
  def zero[A: Type](using q: Quotes): Expr[A]                              = new ClassTools(q).zero[A]
  def caseName[A: Type](value: Expr[A])(using q: Quotes): Expr[String]      = new ClassTools(q).caseName(value)
  def allValues[A: Type](using q: Quotes): Expr[List[A]]                   = new ClassTools(q).allValues[A]
}

object Classes {
  inline def describe[A]: String                         = ${ ClassTools.describe[A] }
  inline def toMap[A](inline a: A): Map[String, Any]     = ${ ClassTools.toMap('a) }
  inline def zero[A]: A                                  = ${ ClassTools.zero[A] }
  inline def caseName[A](inline value: A): String        = ${ ClassTools.caseName('value) }
  inline def allValues[A]: List[A]                       = ${ ClassTools.allValues[A] }
}
