package lesson12

import lesson04.FirstMacros
import lesson05.{Color, InspectingExprs}
import lesson11.JsonEncoder

/**
  * Step 4: macros are tested like any code: call them and check the result. Expected compile errors
  * are tested with `compileErrors`, which compiles a snippet and returns the error messages as a
  * String.
  */
class MacroSuite extends munit.FunSuite {

  test("power is unrolled and still correct") {
    assertEquals(FirstMacros.power(2.0, 10), 1024.0)
  }

  test("hex parses valid colors at compile time") {
    assertEquals(InspectingExprs.hex("#0a0b0c"), Color(10, 11, 12))
  }

  test("hex rejects invalid colors at compile time") {
    val errors = compileErrors("""lesson05.InspectingExprs.hex("#12")""")
    assert(errors.contains("'#12' is not a #rrggbb color"), errors)
  }

  test("JsonEncoder reports every unsupported field") {
    val errors = compileErrors("""
      final case class Bad(a: java.util.UUID, b: Thread)
      lesson11.JsonEncoder.encode(Bad(java.util.UUID.randomUUID(), Thread.currentThread()))
    """)
    assert(errors.contains("Bad.a: don't know how to encode java.util.UUID"), errors)
    assert(errors.contains("Bad.b: don't know how to encode java.lang.Thread"), errors)
  }

  test("JsonEncoder output") {
    assertEquals(JsonEncoder.encode(Point(1, 2)), """{"x":1,"y":2}""")
  }

}
