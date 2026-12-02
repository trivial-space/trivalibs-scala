package trivalibs.graphics.math

import munit.FunSuite
import trivalibs.graphics.math.cpu.{*, given}

/** Tuple representations under the full `cpu.{*, given}` import. The tuple ⇄
  * class conversions are kept out of identifier scope (`cpu/package.scala`);
  * there, a conversion to `Vec3` made `t.y` on a `Vec3Tuple` ambiguous with the
  * tuple's own extension. This file compiling is most of the test.
  */
class TupleAccessTest extends FunSuite:

  private def takesVec3(v: Vec3): Double = v.x + v.y + v.z
  private def takesTuple(t: Vec3Tuple): Double = t.x + t.y + t.z

  test("component accessors on Vec2/3/4 tuples"):
    val t2: Vec2Tuple = (1.0, 2.0)
    val t3: Vec3Tuple = (1.0, 2.0, 3.0)
    val t4: Vec4Tuple = (1.0, 2.0, 3.0, 4.0)
    assertEquals(t2.x + t2.y, 3.0)
    assertEquals(t3.x + t3.y + t3.z, 6.0)
    assertEquals(t4.x + t4.y + t4.z + t4.w, 10.0)
    assertEquals((t3 + t3).y, 4.0)

  test("tuples and classes still convert where the other is expected"):
    val t3: Vec3Tuple = (1.0, 2.0, 3.0)
    val v3: Vec3 = t3
    assertEquals(takesVec3((1.0, 2.0, 3.0)), 6.0)
    assertEquals(takesVec3(t3), 6.0)
    assertEquals(takesTuple(Vec3(1.0, 2.0, 3.0)), 6.0)
    assertEquals(v3.y, 2.0)
