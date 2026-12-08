package lesson11

import scala.quoted.{Expr, Quotes, Type}

import hearth.fp.effect.*
import hearth.fp.instances.*
import hearth.fp.syntax.*
import hearth.MacroCommonsScala3

/**
  * Our own error type: one value per problem, so all problems can be reported together.
  */
sealed trait DerivationError extends scala.util.control.NoStackTrace
object DerivationError {

  final case class UnsupportedType(path: String, typeName: String) extends DerivationError {

    override def getMessage: String =
      s"$path: don't know how to encode $typeName (provide a given JsonEncoder for it)"

  }

}

class JsonEncoderMacros(q: Quotes) extends MacroCommonsScala3(using q) {

  // ---------------------------------------------------------------------------------------------
  // Step 1: entry points. Both end up in `deriveOrFail`, which produces the code that encodes `value`.
  // ---------------------------------------------------------------------------------------------

  /**
    * `new JsonEncoder[A] { def encode(value: A) = <generated code> }`
    */
  def deriveTypeClass[A: Type]: Expr[JsonEncoder[A]] = Expr.quote {
    new JsonEncoder[A] {
      def encode(value: A): String = Expr.splice {
        deriveOrFail[A](Expr.quote(value), s"JsonEncoder[${Type.plainPrint[A]}]")
      }
    }
  }

  /**
    * Just `<generated code>`, inlined where `JsonEncoder.encode(value)` was called.
    */
  def deriveEncode[A: Type](value: Expr[A]): Expr[String] =
    deriveOrFail[A](value, s"JsonEncoder.encode[${Type.plainPrint[A]}]")

  // ---------------------------------------------------------------------------------------------
  // Step 2: running the derivation. MIO collects logs and errors; runToExprOrFail turns the result
  //         into an Expr, or into ONE compile error listing every problem.
  // ---------------------------------------------------------------------------------------------

  private def deriveOrFail[A: Type](value: Expr[A], name: String): Expr[String] =
    Log
      .namedScope(s"Deriving $name") {
        attemptAllRules[A](value, Type.shortName[A])
      }
      .runToExprOrFail(
        name,
        infoRendering = if (shouldLogDerivation) RenderFrom(Log.Level.Info) else DontRender
      ) { (_, errors) =>
        errors.toVector
          .map {
            case e: DerivationError => s"  - ${e.getMessage}"
            case e                  => s"  - unexpected: ${e.getMessage}"
          }
          .mkString(s"Cannot derive $name:\n", "\n", "")
      }

  /**
    * Logging is on when `import JsonEncoder.debug.given` is in scope at the call site.
    */
  private def shouldLogDerivation: Boolean = {
    implicit val LogType: Type[JsonEncoder.LogDerivation] = Type.of[JsonEncoder.LogDerivation]
    Expr.summonImplicit[JsonEncoder.LogDerivation].isDefined
  }

  // ---------------------------------------------------------------------------------------------
  // Step 3: the rules. Each rule returns:
  //   MIO(Some(code)) - "I handled this type"
  //   MIO(None)       - "not my kind of type, try the next rule"
  //   failed MIO      - "my kind of type, but something inside is wrong"
  // ---------------------------------------------------------------------------------------------

  private type Attempt = MIO[Option[Expr[String]]]

  private def attemptAllRules[A: Type](value: Expr[A], path: String): MIO[Expr[String]] =
    MIO.scoped { runSafe =>
      runSafe(attemptUserInstance[A](value))
        .orElse(runSafe(attemptBuiltIn[A](value)))
        .orElse(runSafe(attemptOption[A](value, path)))
        .orElse(runSafe(attemptIterable[A](value, path)))
        .orElse(runSafe(attemptSingleton[A]))
        .orElse(runSafe(attemptCaseClass[A](value, path)))
        .orElse(runSafe(attemptEnum[A](value, path)))
        .getOrElse(runSafe(MIO.fail(DerivationError.UnsupportedType(path, Type.plainPrint[A]))))
    }

  /**
    * Our own `derived` must not be found here, or the macro would call itself instead of recursing
    * internally.
    */
  private lazy val ignoredImplicits =
    Type.of[JsonEncoder.type].asUntyped.methods.collect { case m if m.name == "derived" => m }.toSeq

  // Rule 1: a hand-written given always wins.
  private def attemptUserInstance[A: Type](value: Expr[A]): Attempt =
    Log.info(s"Looking for a user-provided JsonEncoder[${Type.plainPrint[A]}]") >> MIO {
      implicit val EncoderA: Type[JsonEncoder[A]] = Types.JsonEncoder[A]
      Expr.summonImplicitIgnoring[JsonEncoder[A]](ignoredImplicits*).toOption.map { encoder =>
        Expr.quote(Expr.splice(encoder).encode(Expr.splice(value)))
      }
    }.flatTap(r => Log.info(if (r.isDefined) "  found one, using it" else "  none"))

  // Rule 2: primitives and strings.
  private def attemptBuiltIn[A: Type](value: Expr[A]): Attempt = MIO {
    if (Type[A] <:< Type.of[String])
      Some(Expr.quote("\"" + Expr.splice(value).toString.replace("\"", "\\\"") + "\""))
    else if (
      Type[A] <:< Type.of[Int] || Type[A] <:< Type.of[Long] || Type[A] <:< Type.of[Double] ||
      Type[A] <:< Type.of[Boolean]
    )
      Some(Expr.quote(Expr.splice(value).toString))
    else None
  }.flatTap(r => if (r.isDefined) Log.info(s"${Type.plainPrint[A]} is built-in") else MIO.void)

  // Rule 3: Option[B] -> the encoded B, or null.
  private def attemptOption[A: Type](value: Expr[A], path: String): Attempt =
    Types.Option.unapply(Type[A]).traverse { inner =>
      import inner.Underlying as B
      implicit val OptionB: Type[Option[B]] = Types.Option[B]
      Log.namedScope(s"Option of ${Type.plainPrint[B]}") {
        MIO.scoped { runSafe =>
          Expr.quote {
            Expr.splice(value.upcast[Option[B]]) match {
              case Some(b) => Expr.splice(runSafe(attemptAllRules[B](Expr.quote(b), path)))
              case None    => "null"
            }
          }
        }
      }
    }

  // Rule 4: any Iterable[B] -> [b1,b2,...]
  private def attemptIterable[A: Type](value: Expr[A], path: String): Attempt =
    Types.Iterable.unapply(Type[A]).traverse { inner =>
      import inner.Underlying as B
      implicit val IterableB: Type[Iterable[B]] = Types.Iterable[B]
      Log.namedScope(s"Iterable of ${Type.plainPrint[B]}") {
        MIO.scoped { runSafe =>
          Expr.quote {
            Expr
              .splice(value.upcast[Iterable[B]])
              .map(item => Expr.splice(runSafe(attemptAllRules[B](Expr.quote(item), s"$path[]"))))
              .mkString("[", ",", "]")
          }
        }
      }
    }

  // Rule 5: case objects and parameterless enum cases -> "Name"
  private def attemptSingleton[A: Type]: Attempt = MIO {
    SingletonValue.parse[A].toOption.map(_ => Expr("\"" + Type.shortName[A] + "\""))
  }

  // Rule 6: case classes -> {"field":value,...}. Fields are derived with parTraverse, so EVERY bad
  //         field is reported, not only the first one.
  private def attemptCaseClass[A: Type](value: Expr[A], path: String): Attempt =
    CaseClass.parse[A].toOption.parTraverse { caseClass =>
      Log.namedScope(s"Case class ${Type.plainPrint[A]}") {
        caseClass
          .caseFieldValuesAt(value)
          .toList
          .parTraverse { case (name, fieldValue) =>
            import fieldValue.{Underlying as Field, value as fieldExpr}
            Log.namedScope(s"Field $name: ${Type.plainPrint[Field]}") {
              attemptAllRules[Field](fieldExpr, s"$path.$name").map { encoded =>
                Expr.quote("\"" + Expr.splice(Expr(name)) + "\":" + Expr.splice(encoded))
              }
            }
          }
          .map { fields =>
            val joined = fields
              .reduceOption((a, b) => Expr.quote(Expr.splice(a) + "," + Expr.splice(b)))
              .getOrElse(Expr(""))
            Expr.quote("{" + Expr.splice(joined) + "}")
          }
      }
    }

  // Rule 7: sealed traits / enums -> an exhaustive match; non-singleton cases become {"Case":{...}}
  private def attemptEnum[A: Type](value: Expr[A], path: String): Attempt =
    Enum
      .parse[A]
      .toOption
      .traverse { enumm =>
        implicit val StringType: Type[String] = Type.of[String]
        Log.namedScope(s"Enum ${Type.plainPrint[A]}") {
          enumm.parMatchOn(value) { matched =>
            import matched.{Underlying as Case, value as caseExpr}
            Log.namedScope(s"Case ${Type.plainPrint[Case]}") {
              attemptAllRules[Case](caseExpr, s"$path(${Type.shortName[Case]})").map { encoded =>
                if (SingletonValue.parse[Case].toOption.isDefined) encoded
                else
                  Expr.quote(
                    "{\"" + Expr.splice(Expr(Type.shortName[Case])) + "\":" + Expr
                      .splice(encoded) + "}"
                  )
              }
            }
          }
        }
      }
      .map(_.flatten)

  /**
    * Type constructors we need. Kept in an object (not top-level givens) so they never resolve to
    * themselves.
    */
  private object Types {

    val JsonEncoder: Type.Ctor1[JsonEncoder] = Type.Ctor1.of[JsonEncoder]
    val Option: Type.Ctor1[Option]           = Type.Ctor1.of[Option]
    val Iterable: Type.Ctor1[Iterable]       = Type.Ctor1.of[Iterable]

  }

}

object JsonEncoderMacros {

  def deriveTypeClass[A: Type](using q: Quotes): Expr[JsonEncoder[A]] =
    new JsonEncoderMacros(q).deriveTypeClass[A]

  def deriveEncode[A: Type](value: Expr[A])(using q: Quotes): Expr[String] =
    new JsonEncoderMacros(q).deriveEncode[A](value)

}
