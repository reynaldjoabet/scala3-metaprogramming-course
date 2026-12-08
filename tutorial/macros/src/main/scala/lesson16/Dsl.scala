package lesson16

import scala.quoted.*

import lesson15.Selectors.fieldPath

// Step 1: the configuration lives in a TYPE. These classes are never instantiated: they are only
//         used as elements of the `Config` tuple, so the macro can read them back at compile time.
final class FieldConst[Name, Index]    // target field `Name` takes the value at `store(Index)`
final class FieldComputed[Name, Index] // target field `Name` = `store(Index)` applied to the source
final class FieldRenamed[From, To]     // target field `To` comes from source field `From`
final class DefaultValues              // missing fields may use their default value

/**
  * The builder. `Config` records every DSL call as a type; `store` holds the values those calls
  * need at run time (constants and functions). Chimney's TransformerInto is built the same way.
  */
final class Into[From, To, Config <: Tuple](val source: From, val store: Vector[Any])

object Dsl {

  extension [From](source: From) {
    def into[To]: Into[From, To, EmptyTuple] = new Into(source, Vector.empty)
  }

  extension [From, To, C <: Tuple](into: Into[From, To, C]) {

    // Step 2: each DSL method is a transparent macro. It checks the selector NOW, at the call,
    //         and returns a builder whose type has one more config entry.
    inline transparent def withFieldConst[A](inline selector: To => A, value: A): Any =
      ${ constImpl[From, To, C, A]('into, 'selector, 'value, computed = false) }

    inline transparent def withFieldComputed[A](inline selector: To => A, f: From => A): Any =
      ${ constImpl[From, To, C, A]('into, 'selector, 'f, computed = true) }

    inline transparent def withFieldRenamed[A, B](
        inline from: From => A,
        inline to: To => B
    ): Any = ${ renamedImpl[From, To, C, A, B]('into, 'from, 'to) }

    // A flag needs no macro: it only adds a type to the config.
    def enableDefaultValues: Into[From, To, DefaultValues *: C] = new Into(into.source, into.store)

    // Step 3: the one macro that generates the transformation, from the types alone.
    inline def transform: To = ${ transformImpl[From, To, C]('into) }

    inline def config: String = ${ configImpl[C] }

  }

  // ---------------------------------------------------------------------------------------------

  /**
    * The name of the single field a selector reads, or an error at the selector.
    */
  private def topLevelField(using q: Quotes)(selector: q.reflect.Term): String = {
    import q.reflect.*
    fieldPath(selector) match {
      case List(field) => field.name
      case _           =>
        report.errorAndAbort("only a top-level field like `_.name` can be configured", selector.pos)
    }
  }

  /**
    * The elements of a tuple type, e.g. `A *: B *: EmptyTuple` gives `List(A, B)`.
    */
  private def tupleElements(using q: Quotes)(t: Type[?]): List[q.reflect.TypeRepr] = {
    import q.reflect.*
    t match {
      case '[h *: tail] => TypeRepr.of[h] :: tupleElements(Type.of[tail])
      case _            => Nil
    }
  }

  /**
    * `scala.Long` prints as `Long`, `scala.*:[A, B]` as `*:[A, B]`.
    */
  private def short(using q: Quotes)(t: q.reflect.TypeRepr): String =
    t.show(using q.reflect.Printer.TypeReprShortCode)

  private def stored[C <: Tuple: Type](using Quotes): Int = tupleElements(Type.of[C]).count { t =>
    t.asType match {
      case '[FieldConst[?, ?]] | '[FieldComputed[?, ?]] => true
      case _                                            => false
    }
  }

  def constImpl[From: Type, To: Type, C <: Tuple: Type, A: Type](
      into: Expr[Into[From, To, C]],
      selector: Expr[To => A],
      value: Expr[Any],
      computed: Boolean
  )(using Quotes): Expr[Any] = {
    import quotes.reflect.*
    val name  = ConstantType(StringConstant(topLevelField(selector.asTerm))).asType
    val index = ConstantType(IntConstant(stored[C])).asType // the next free slot in `store`
    (name, index) match {
      case ('[n], '[i]) =>
        if (computed) '{
          new Into[From, To, FieldComputed[n, i] *: C]($into.source, $into.store :+ $value)
        }
        else '{ new Into[From, To, FieldConst[n, i] *: C]($into.source, $into.store :+ $value) }
      case _ => report.errorAndAbort("unreachable")
    }
  }

  def renamedImpl[From: Type, To: Type, C <: Tuple: Type, A: Type, B: Type](
      into: Expr[Into[From, To, C]],
      from: Expr[From => A],
      to: Expr[To => B]
  )(using Quotes): Expr[Any] = {
    import quotes.reflect.*
    if (!(TypeRepr.of[A] <:< TypeRepr.of[B])) {
      val (a, b) = (short(TypeRepr.of[A]), short(TypeRepr.of[B]))
      report.errorAndAbort(s"cannot rename: the source field has type $a, the target needs $b", to)
    }
    val fromName = ConstantType(StringConstant(topLevelField(from.asTerm))).asType
    val toName   = ConstantType(StringConstant(topLevelField(to.asTerm))).asType
    (fromName, toName) match {
      case ('[f], '[t]) =>
        '{ new Into[From, To, FieldRenamed[f, t] *: C]($into.source, $into.store) }
      case _ => report.errorAndAbort("unreachable")
    }
  }

  // ---------------------------------------------------------------------------------------------

  /**
    * One config entry, read back from the type.
    */
  private enum Rule {

    case Const(index: Int)
    case Computed(index: Int)
    case Renamed(sourceField: String)

  }

  private def readConfig[C <: Tuple: Type](using Quotes): (Map[String, Rule], Boolean) = {
    import quotes.reflect.*
    def str(t: TypeRepr): String = t match {
      case ConstantType(StringConstant(s)) => s
      case other                           => report.errorAndAbort(s"bad config: ${other.show}")
    }
    def int(t: TypeRepr): Int = t match {
      case ConstantType(IntConstant(i)) => i
      case other                        => report.errorAndAbort(s"bad config: ${other.show}")
    }
    val entries = tupleElements(Type.of[C])
    // the newest call is first in the tuple: reverse, so that later calls override earlier ones
    val rules = entries.reverse.flatMap { e =>
      e.asType match {
        case '[FieldConst[n, i]]    => List(str(TypeRepr.of[n]) -> Rule.Const(int(TypeRepr.of[i])))
        case '[FieldComputed[n, i]] =>
          List(str(TypeRepr.of[n]) -> Rule.Computed(int(TypeRepr.of[i])))
        case '[FieldRenamed[f, t]] => List(str(TypeRepr.of[t]) -> Rule.Renamed(str(TypeRepr.of[f])))
        case _                     => Nil
      }
    }
    val defaults = entries.exists(_ =:= TypeRepr.of[DefaultValues])
    (rules.toMap, defaults)
  }

  /**
    * The `-Xmacro-settings:...` options of the current compilation.
    * `CompilationInfo.XmacroSettings` is `@experimental`, and calling it directly would force every
    * caller to be experimental too. Calling it through Java reflection, as Hearth does, keeps that
    * out of the type checker's sight.
    */
  private def macroSettings(using Quotes): List[String] = {
    val info = quotes.reflect.CompilationInfo
    info.getClass.getMethod("XmacroSettings").invoke(info).asInstanceOf[List[String]]
  }

  def configImpl[C <: Tuple: Type](using Quotes): Expr[String] = {
    import quotes.reflect.*
    Expr(short(TypeRepr.of[C]))
  }

  def transformImpl[From: Type, To: Type, C <: Tuple: Type](
      into: Expr[Into[From, To, C]]
  )(using Quotes): Expr[To] = {
    import quotes.reflect.*
    val toTpe   = TypeRepr.of[To]
    val toCls   = toTpe.typeSymbol
    val fromTpe = TypeRepr.of[From]
    if (!toCls.flags.is(Flags.Case))
      report.errorAndAbort(s"${toTpe.show} is not a case class")
    val (rules, defaults) = readConfig[C]
    val sourceFields      = fromTpe.typeSymbol.caseFields.map(f => f.name -> f).toMap

    // `case class User(..., active: Boolean = true)`: the default of the 5th parameter is the
    // compiler-generated method `User.$lessinit$greater$default$5` (the encoded `<init>$default$5`).
    def defaultOf(position: Int): Option[Term] = toCls.companionModule
      .methodMember("$lessinit$greater$default$" + (position + 1))
      .headOption
      .map(m => Ref(toCls.companionModule).select(m))

    // Step 4: one argument per target field, or the reason why there is none.
    def argument(
        in: Expr[Into[From, To, C]],
        field: Symbol,
        position: Int
    ): Either[String, Term] = {
      val fieldTpe = toTpe.memberType(field)
      fieldTpe.asType match {
        case '[t] =>
          def fromSource(name: String): Either[String, Term] = sourceFields.get(name) match {
            case Some(src) if fromTpe.memberType(src) <:< fieldTpe =>
              Right(Select('{ $in.source }.asTerm, src))
            case Some(src) =>
              val (has, needs) = (short(fromTpe.memberType(src)), short(fieldTpe))
              Left(s"field `${field.name}`: source field `$name` has type $has, not $needs")
            case None => Left(s"field `${field.name}`: the source has no field `$name`")
          }
          val default = if (defaults) defaultOf(position) else None
          rules.get(field.name) match {
            case Some(Rule.Const(i))    => Right('{ $in.store(${ Expr(i) }).asInstanceOf[t] }.asTerm)
            case Some(Rule.Computed(i)) =>
              Right('{ $in.store(${ Expr(i) }).asInstanceOf[From => t].apply($in.source) }.asTerm)
            case Some(Rule.Renamed(src))                   => fromSource(src)
            case None if sourceFields.contains(field.name) => fromSource(field.name)
            case None                                      =>
              default.toRight(
                s"field `${field.name}: ${short(fieldTpe)}` has no source. Add one of:\n" +
                  s"    .withFieldConst(_.${field.name}, ...)\n" +
                  s"    .withFieldComputed(_.${field.name}, from => ...)\n" +
                  s"    .withFieldRenamed(_.someField, _.${field.name})" +
                  defaultOf(position).fold("")(_ => "\n    .enableDefaultValues")
              )
          }
      }
    }

    // Step 5: collect ALL errors before giving up, so the user can fix them in one go.
    def build(in: Expr[Into[From, To, C]]): Expr[To] = {
      val results = toCls.caseFields.zipWithIndex.map((f, i) => argument(in, f, i))
      val errors  = results.collect { case Left(e) => e }
      if (errors.nonEmpty)
        report.errorAndAbort(
          errors
            .mkString(s"cannot transform ${short(fromTpe)} into ${short(toTpe)}:\n  ", "\n  ", "")
        )
      val args = results.collect { case Right(t) => t }
      Apply(Select(New(TypeTree.of[To]), toCls.primaryConstructor), args).asExprOf[To]
    }

    // `{ val in = <builder>; new To(...) }`. The val is declared with Symbol.newVal (lesson 14), not
    // with `'{ val in = $into; ${ build('in) } }`: `build` uses THIS method's Quotes, and calling
    // it inside a nested splice fails with "Expression created in a splice was used outside of
    // that splice".
    val inSym = Symbol.newVal(
      Symbol.spliceOwner,
      "in",
      TypeRepr.of[Into[From, To, C]],
      Flags.EmptyFlags,
      Symbol.noSymbol
    )
    val body   = build(Ref(inSym).asExprOf[Into[From, To, C]])
    val result =
      Block(List(ValDef(inSym, Some(into.asTerm.changeOwner(inSym)))), body.asTerm).asExprOf[To]

    // Step 6: a project-wide switch, like Chimney's `-Xmacro-settings:chimney.logDerivation=true`.
    if (macroSettings.contains("lesson16.log=true"))
      report.info(s"transform generated:\n${result.asTerm.show(using Printer.TreeShortCode)}")
    result
  }

}
