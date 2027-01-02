package trivalibs.utils.js

import munit.FunSuite

class ArrTest extends FunSuite:

  test("indexOf finds the first equal string, or -1"):
    val names = Arr("position", "uv", "uv")
    assertEquals(names.indexOf("uv"), 1)
    assertEquals(names.indexOf("normal"), -1)

  test("indexOf compares objects by reference"):
    class Point(val x: Double)
    val a = Point(1.0)
    val b = Point(1.0)
    assertEquals(Arr(a, b).indexOf(b), 1)
    assertEquals(Arr(a).indexOf(b), -1)

  test("throwError reaches a Scala catch as a JavaScriptException"):
    val error = intercept[scala.scalajs.js.JavaScriptException]:
      throwError("message")
    assert(error.getMessage.contains("message"))
