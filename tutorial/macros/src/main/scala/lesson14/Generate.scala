package lesson14

import scala.quoted.*

object Generate {

  // Step 1: Symbol.newVal: a variable number of local vals. Each argument is evaluated exactly once, in
  //         order, and printed with its source code. A quote can only contain a FIXED number of vals.
  inline def traced(inline args: Any*): List[Any] = ${ tracedImpl('args) }

  def tracedImpl(args: Expr[Seq[Any]])(using Quotes): Expr[List[Any]] = {
    import quotes.reflect.*
    val exprs: List[Expr[Any]] = args match {
      case Varargs(es) => es.toList
      case _           =>
        report.errorAndAbort("traced needs its arguments written out, not a Seq passed with *")
    }
    val vals: List[ValDef] = exprs.zipWithIndex.map { case (arg, i) =>
      val term = arg.asTerm
      val sym  = Symbol.newVal(
        Symbol.spliceOwner,
        s"arg$i",
        term.tpe.widen,
        Flags.EmptyFlags,
        Symbol.noSymbol
      )
      ValDef(sym, Some(term.changeOwner(sym))) // val argN: T = <the argument>
    }
    val prints: List[Term] = vals.zip(exprs).map { case (v, arg) =>
      val label = arg.asTerm.pos.sourceCode.getOrElse(arg.show) + " = "
      '{ println(${ Expr(label) } + ${ Ref(v.symbol).asExpr }) }.asTerm
    }
    val result = '{ List(${ Varargs(vals.map(v => Ref(v.symbol).asExpr)) }*) }
    Block(vals ++ prints, result.asTerm).asExprOf[List[Any]]
  }

  // Step 2: Symbol.newClass: generate a whole class at compile time. `stub[T]` implements every abstract
  //         method of the trait T; each implementation returns its name and arguments as a String.
  inline def stub[T]: T = ${ stubImpl[T] }

  def stubImpl[T: Type](using Quotes): Expr[T] = {
    import quotes.reflect.*
    val traitTpe = TypeRepr.of[T]
    val traitSym = traitTpe.typeSymbol
    if (!traitSym.flags.is(Flags.Trait)) report.errorAndAbort(s"${traitTpe.show} is not a trait")

    def resultOf(t: TypeRepr): TypeRepr = t match {
      case MethodType(_, _, res) => resultOf(res) // (a: A)(b: B): R -> R
      case ByNameType(res)       => res           // def x: R has the type `=> R`
      case other                 => other
    }
    val abstractMethods = traitSym.methodMembers.filter(_.flags.is(Flags.Deferred))
    abstractMethods
      .filterNot(m => resultOf(traitTpe.memberType(m)) <:< TypeRepr.of[String])
      .foreach { m =>
        report.errorAndAbort(s"stub only implements methods returning String, but ${m.name} returns ${resultOf(traitTpe.memberType(m)).show}")
      }

    // 1. DECLARE the class: its name, parents, and the signatures of its members
    def decls(cls: Symbol): List[Symbol] = abstractMethods.map { m =>
      Symbol.newMethod(cls, m.name, traitTpe.memberType(m), Flags.Override, Symbol.noSymbol)
    }
    val cls = Symbol.newClass(
      Symbol.spliceOwner,
      s"${traitSym.name}Stub",
      List(TypeRepr.of[Object], traitTpe),
      decls,
      selfType = None
    )

    // 2. DEFINE the members: one DefDef per declared method, its body built from the parameters
    val body: List[DefDef] = cls.declaredMethods.map { method =>
      DefDef(
        method,
        paramss => {
          val args: List[Expr[Any]] = paramss.flatten.collect { case arg: Term => arg.asExpr }
          Some('{
            ${ Expr(method.name) } + List(${ Varargs(args) }*).mkString("(", ", ", ")")
          }.asTerm.changeOwner(method))
        }
      )
    }
    val classDef = ClassDef(cls, List(TypeTree.of[Object], TypeTree.of[T]), body)

    // 3. USE it: { class GreeterStub extends Object with Greeter { ... }; new GreeterStub(): Greeter }
    val instance =
      Typed(Apply(Select(New(TypeIdent(cls)), cls.primaryConstructor), Nil), TypeTree.of[T])
    Block(List(classDef), instance).asExprOf[T]
  }

  // Step 3: Refinement: compute a TYPE with members. `Record("name" -> "Ada", "age" -> 36)` has the type
  //         `Record { val name: String; val age: Int }`, so `.name` and `.age` are checked by the compiler.
  inline transparent def record(inline fields: (String, Any)*): Record = ${ recordImpl('fields) }

  def recordImpl(fields: Expr[Seq[(String, Any)]])(using Quotes): Expr[Record] = {
    import quotes.reflect.*
    val parsed: List[(String, TypeRepr, Expr[Any])] = fields match {
      case Varargs(pairs) =>
        pairs.toList.map {
          case '{ ($name: String) -> ($value: v) } =>
            (name.valueOrAbort, TypeRepr.of[v].widen, value)
          case other => report.errorAndAbort("expected \"name\" -> value", other)
        }
      case _ => report.errorAndAbort("record needs its fields written out")
    }
    parsed.groupBy(_._1).collectFirst { case (name, list) if list.size > 1 => name }.foreach { dup =>
      report.errorAndAbort(s"field '$dup' is defined twice")
    }
    // Record  ->  Record { val name: String }  ->  Record { val name: String; val age: Int }
    val refined = parsed.foldLeft(TypeRepr.of[Record]) { case (acc, (name, tpe, _)) =>
      Refinement(acc, name, tpe)
    }
    val pairs = Varargs(parsed.map { case (name, _, value) => '{ (${ Expr(name) }, $value) } })
    refined.asType match {
      case '[r] => '{ new Record(Map($pairs*)).asInstanceOf[r & Record] }
    }
  }

}

/**
  * The run-time side of Step 3: a map of values. `selectDynamic` is what `record.name` compiles to.
  */
final class Record(fields: Map[String, Any]) extends Selectable {

  def selectDynamic(name: String): Any = fields(name)

  override def toString: String =
    fields.map { case (k, v) => s"$k = $v" }.mkString("Record(", ", ", ")")

}
