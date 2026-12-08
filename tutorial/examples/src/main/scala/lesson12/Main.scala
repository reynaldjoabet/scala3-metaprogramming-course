package lesson12

import hearth.debug.Debug
import lesson11.JsonEncoder

final case class Point(x: Int, y: Int)

@main def lesson12(): Unit = {
  // Step 1: Hearth's Debug helpers report what the compiler produced (hover in the IDE, or read the build log).
  val json = Debug.withFinalCodeInIDE {
    JsonEncoder.encode(Point(1, 2))
  }
  println(json)

  // Step 2: which given does the compiler pick for a type, and what is its code?
  val encoder = Debug.withGivenCodeInIDE[JsonEncoder[Point]]
  println(encoder.encode(Point(5, 6)))

  // Step 3: what type does the compiler infer?
  val pairs = Debug.withInferredTypeInIDE {
    List(Point(1, 2), Point(3, 4)).map(p => p.x -> Option(p.y))
  }
  println(pairs)
}
