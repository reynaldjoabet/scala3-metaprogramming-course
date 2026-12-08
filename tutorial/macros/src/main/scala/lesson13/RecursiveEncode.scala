package lesson13

import scala.collection.mutable.ListBuffer
import scala.quoted.*

object RecursiveEncode {

  // Step 1: the encoding RULES, shared by both versions below. `nested` is called for every value of a
  //         nested type (a field, a list element, an enum case). The two versions differ only in what
  //         `nested` does: generate the code in place, or call a generated method.
  private def rules(using
      q: Quotes
  )(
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
        '{
          ${ value.asExprOf[List[t]] }
            .map(item => ${ encodeNested(TypeRepr.of[t], 'item.asTerm) })
            .mkString("[", ",", "]")
        }.asTerm
      case '[Option[t]] =>
        '{
          ${ value.asExprOf[Option[t]] }.fold("null")(item =>
            ${ encodeNested(TypeRepr.of[t], 'item.asTerm) }
          )
        }.asTerm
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
        tpe.typeSymbol.children
          .foldRight(noMatch) { (child, otherwise) =>
            if (child.isTerm) // a case without fields (`case Zero`) is a value, not a class
              '{
                if (${ value.asExpr } == ${ Ref(child).asExpr }) ${ Expr("\"" + child.name + "\"") }
                else $otherwise
              }
            else
              child.typeRef.asType match {
                case '[c] =>
                  val asChild = '{ ${ value.asExpr }.asInstanceOf[c] }.asTerm
                  val encoded = encodeNested(TypeRepr.of[c], asChild)
                  '{
                    if (${ value.asExpr }.isInstanceOf[c]) ${
                      Expr("{\"" + child.name + "\":")
                    } + $encoded + "}"
                    else $otherwise
                  }
              }
          }
          .asTerm
      case _ => report.errorAndAbort(s"don't know how to encode ${tpe.show}")
    }
  }

  private def isCaseClass(using q: Quotes)(tpe: q.reflect.TypeRepr): Boolean = {
    import q.reflect.*
    tpe.typeSymbol.isClassDef && tpe.typeSymbol.flags.is(Flags.Case)
  }

  private def isSealed(using q: Quotes)(tpe: q.reflect.TypeRepr): Boolean = {
    import q.reflect.*
    tpe.typeSymbol.flags.is(Flags.Sealed)
  }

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

}
