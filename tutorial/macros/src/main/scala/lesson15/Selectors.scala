package lesson15

import scala.quoted.*

/**
  * A lens: a getter and a setter for one part `A` of a bigger value `S`. Plain data, no macro.
  * Optics libraries (Monocle, eo) have many more kinds of optics, but a lens is the one most code
  * needs.
  */
final case class Lens[S, A](get: S => A, replace: (S, A) => S) {

  def modify(f: A => A)(s: S): S = replace(s, f(get(s)))

  def andThen[B](next: Lens[A, B]): Lens[S, B] =
    Lens(s => next.get(get(s)), (s, b) => replace(s, next.replace(get(s), b)))

}

object Selectors {

  // Step 1: read a selector lambda such as `_.address.street` into the list of fields it visits.
  inline def path[S](inline selector: S => Any): List[String] = ${ pathImpl('selector) }

  def pathImpl[S: Type](selector: Expr[S => Any])(using Quotes): Expr[List[String]] = {
    import quotes.reflect.*
    Expr(fieldPath(selector.asTerm).map(_.name))
  }

  /**
    * The parser shared by every macro in lessons 15 and 16. It accepts only
    * `param => param.f1.f2...` where every `fN` is a case class field, and reports anything else at
    * the exact position of the offending part of the lambda.
    */
  def fieldPath(using q: Quotes)(selector: q.reflect.Term): List[q.reflect.Symbol] = {
    import q.reflect.*

    // An inline argument arrives wrapped in `Inlined`, `Typed` and `Block` nodes: peel them off.
    def strip(t: Term): Term = t match {
      case Inlined(_, Nil, inner) => strip(inner)
      case Typed(inner, _)        => strip(inner)
      case Block(Nil, inner)      => strip(inner)
      case other                  => other
    }

    strip(selector) match {
      case Lambda(List(param), body) =>
        def loop(t: Term): List[Symbol] = strip(t) match {
          case id: Ident if id.symbol == param.symbol => Nil // reached the lambda's own parameter
          case id: Ident                              =>
            report.errorAndAbort(
              s"a selector must start at its parameter `${param.name}`, not at `${id.name}`",
              id.pos
            )
          case sel @ Select(qualifier, name) =>
            val owner = qualifier.tpe.widen.dealias.typeSymbol
            if (owner.caseFields.exists(_.name == name)) loop(qualifier) :+ sel.symbol
            else
              report.errorAndAbort(
                s"`$name` is not a case class field of ${qualifier.tpe.widen.show}",
                sel.pos
              )
          case other =>
            report.errorAndAbort(
              s"a selector may only read fields, like `_.a.b`, but found: ${other.show}",
              other.pos
            )
        }
        loop(body)
      case other =>
        report.errorAndAbort(s"expected a lambda like `_.field`, found: ${other.show}", other.pos)
    }
  }

  // Step 2: `lens[S](_.a.b)` builds a Lens[S, A] whose setter rebuilds every level with `copy`.
  //         Two steps (`lens[S]` then `(selector)`) let the user write S and have A inferred.
  inline def lens[S]: LensFor[S] = new LensFor[S]

  final class LensFor[S] {
    inline def apply[A](inline selector: S => A): Lens[S, A] = ${ lensImpl[S, A]('selector) }
  }

  def lensImpl[S: Type, A: Type](selector: Expr[S => A])(using Quotes): Expr[Lens[S, A]] = {
    import quotes.reflect.*
    val fields = fieldPath(selector.asTerm)
    if (fields.isEmpty)
      report.errorAndAbort("the selector selects nothing: write a field, like `_.name`", selector)

    // s.f1.f2...fn
    def get(s: Term): Term = fields.foldLeft(s)((term, field) => Select(term, field))

    // s.copy(f1 = s.f1.copy(f2 = ... v)), with EVERY argument written out: reflection does not
    // fill in default arguments, so `copy(f1 = x)` alone would be missing the other parameters.
    def set(s: Term, path: List[Symbol], v: Term): Term = path match {
      case Nil           => v
      case field :: rest =>
        val tpe  = s.tpe.widen.dealias
        val args = tpe.typeSymbol.caseFields.map { f =>
          if (f.name == field.name) set(Select(s, f), rest, v) else Select(s, f)
        }
        Select.overloaded(s, "copy", tpe.typeArgs, args)
    }

    '{
      Lens[S, A](
        (s: S) => ${ get('s.asTerm).asExprOf[A] },
        (s: S, a: A) => ${ set('s.asTerm, fields, 'a.asTerm).asExprOf[S] }
      )
    }
  }

}
