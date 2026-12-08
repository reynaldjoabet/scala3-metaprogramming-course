package lesson07

import scala.quoted.*

object Reflection {

  // Step 1: every Expr is a typed wrapper around a compiler TREE (a Term). `asTerm` unwraps it.
  inline def ast(inline expr: Any): String = ${ astImpl('expr) }

  def astImpl(expr: Expr[Any])(using Quotes): Expr[String] = {
    import quotes.reflect.*
    val term: Term = expr.asTerm.underlyingArgument // underlyingArgument drops the inline-parameter wrapper
    Expr(term.show(using Printer.TreeStructure))
  }

  // Step 2: TypeRepr is the reflection view of a type: it can be compared, dealiased, decomposed.
  inline def typeInfo[A, B]: String = ${ typeInfoImpl[A, B] }

  def typeInfoImpl[A: Type, B: Type](using Quotes): Expr[String] = {
    import quotes.reflect.*
    val a = TypeRepr.of[A]
    val b = TypeRepr.of[B]
    Expr(
      List(
        s"A as written : ${a.show}",
        s"A dealiased  : ${a.dealias.show}",
        s"A <:< B      : ${a <:< b}",
        s"A =:= B      : ${a =:= b}",
        s"A type args  : ${a.dealias.typeArgs.map(_.show).mkString(", ")}",
        s"A's class    : ${a.dealias.typeSymbol.fullName}",
        s"A is sealed  : ${a.dealias.typeSymbol.flags.is(Flags.Sealed)}"
      ).mkString("\n")
    )
  }

  // Step 3: Symbols describe definitions. A case class symbol knows its case fields,
  //         and `memberType` tells us each field's type as seen from A.
  inline def schema[A]: String = ${ schemaImpl[A] }

  def schemaImpl[A: Type](using Quotes): Expr[String] = {
    import quotes.reflect.*
    val tpe = TypeRepr.of[A]
    val cls = tpe.typeSymbol
    if (!cls.flags.is(Flags.Case)) report.errorAndAbort(s"${tpe.show} is not a case class")
    val fields = cls.caseFields.map(f => s"${f.name}: ${tpe.memberType(f).show}")
    Expr(fields.mkString(s"${cls.name}(", ", ", ")"))
  }

  // Step 4: building trees by hand. `Select(term, symbol)` is the tree for `term.field`.
  inline def toMap[A <: Product](inline a: A): Map[String, Any] = ${ toMapImpl('a) }

  def toMapImpl[A: Type](a: Expr[A])(using Quotes): Expr[Map[String, Any]] = {
    import quotes.reflect.*
    val pairs: List[Expr[(String, Any)]] = TypeRepr.of[A].typeSymbol.caseFields.map { field =>
      val value: Expr[Any] = Select(a.asTerm, field).asExpr
      '{ ${ Expr(field.name) } -> $value }
    }
    '{ Map(${ Varargs(pairs) }*) }
  }

  // Step 5: calling a method chosen by NAME. `transparent` so the caller gets the real result type.
  inline transparent def call(inline target: Any, inline method: String): Any = ${
    callImpl('target, 'method)
  }

  def callImpl(target: Expr[Any], method: Expr[String])(using Quotes): Expr[Any] = {
    import quotes.reflect.*
    val name       = method.valueOrAbort
    val term       = target.asTerm
    val owner      = term.tpe.widen.typeSymbol
    val candidates = owner.methodMember(name).filter(_.paramSymss.flatten.isEmpty)
    if (candidates.isEmpty) {
      val similar = owner.methodMembers
        .map(_.name)
        .filter(n => !n.contains("$") && n.toLowerCase.contains(name.toLowerCase.take(4)))
        .distinct
        .sorted
      report.errorAndAbort(
        s"${owner.name} has no parameterless method '$name'. Similar: ${similar.mkString(", ")}",
        method
      )
    }
    val chosen = candidates.head
    val select = Select(term, chosen) // the tree for `target.name`
    // `def reverse: List[A]` has NO parameter list, `def toUpperCase(): String` has ONE EMPTY list.
    if (chosen.paramSymss.isEmpty) select.asExpr // target.reverse
    else Apply(select, Nil).asExpr               // target.toUpperCase()
  }

  // Step 6: Positions and owners: where is the macro being expanded?
  inline def here: String = ${ hereImpl }

  def hereImpl(using Quotes): Expr[String] = {
    import quotes.reflect.*
    val pos = Position.ofMacroExpansion
    // walk outwards from the splice until we find the enclosing method (skipping compiler-made ones)
    def enclosingMethod(s: Symbol): Symbol =
      if (s.isDefDef && !s.flags.is(Flags.Synthetic) && !s.name.contains("$")) s
      else enclosingMethod(s.owner)
    Expr(
      s"${pos.sourceFile.name}:${pos.startLine + 1} in method ${enclosingMethod(Symbol.spliceOwner).name}"
    )
  }

}
