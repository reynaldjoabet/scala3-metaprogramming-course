package lesson18

import scala.quoted.*

/**
  * A configuration in the style of jsoniter-scala's `CodecMakerConfig`: the companion object IS the
  * default value, and every option is set with a `withX` method that returns a new config.
  */
class Config(val recursive: Boolean, val transientNone: Boolean) {

  def withRecursive(b: Boolean): Config     = new Config(b, transientNone)
  def withTransientNone(b: Boolean): Config = new Config(recursive, b)

}

object Config extends Config(recursive = false, transientNone = true)

object ConfigFromTree {

  // Step 1: a FromExpr rebuilds the config from the TREE of the expression that created it. It runs
  //         the same `withX` calls inside the compiler. jsoniter's FromExpr[CodecMakerConfig] has one
  //         `case` per `withX` method.
  given FromExpr[Config] with {

    override def toString: String = "FromExpr[Config]" // it is named in valueOrAbort's error

    def unapply(x: Expr[Config])(using Quotes): Option[Config] = x match {
      case '{ Config }                             => Some(Config)
      case '{ ($c: Config).withRecursive($v) }     => Some(c.valueOrAbort.withRecursive(v.valueOrAbort))
      case '{ ($c: Config).withTransientNone($v) } =>
        Some(c.valueOrAbort.withTransientNone(v.valueOrAbort))
      case _ => None
    }

  }

  // Step 2: the macro reads the config while compiling, and can generate different code for each.
  inline def make(inline config: Config): String = ${ makeImpl('config) }

  def makeImpl(config: Expr[Config])(using Quotes): Expr[String] = {
    val cfg = config.valueOrAbort // compile error if the tree is not a chain of `withX` calls
    Expr(s"generated with recursive=${cfg.recursive}, transientNone=${cfg.transientNone}")
  }

  // Step 3: the openapi-generator pattern. The config comes from a given, and BOTH the given and
  //         the parameter must be `inline`, so that the macro still sees the `withX` chain.
  inline def derive(using inline config: Config): String = make(config)

}
