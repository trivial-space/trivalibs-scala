package trivalibs.graphics.math

import munit.FunSuite
import trivalibs.graphics.math.cpu.{*, given}

class VecConstructorsTest extends FunSuite:

  private val a = Vec2(1.0, 2.0)
  private val b = Vec2(3.0, 4.0)

  private def parts(v: Vec3) = (v.x, v.y, v.z)
  private def parts(v: Vec4) = (v.x, v.y, v.z, v.w)

  test("Vec3 takes scalars and a Vec2 in any order"):
    assertEquals(parts(Vec3(a, 3.0)), (1.0, 2.0, 3.0))
    assertEquals(parts(Vec3(0.0, a)), (0.0, 1.0, 2.0))

  test("Vec4 takes scalars and shorter vectors in any split"):
    val v = Vec3(1.0, 2.0, 3.0)
    assertEquals(parts(Vec4(v, 4.0)), (1.0, 2.0, 3.0, 4.0))
    assertEquals(parts(Vec4(0.0, v)), (0.0, 1.0, 2.0, 3.0))
    assertEquals(parts(Vec4(a, b)), (1.0, 2.0, 3.0, 4.0))
    assertEquals(parts(Vec4(a, 3.0, 4.0)), (1.0, 2.0, 3.0, 4.0))
    assertEquals(parts(Vec4(0.0, a, 4.0)), (0.0, 1.0, 2.0, 4.0))
    assertEquals(parts(Vec4(0.0, 1.0, b)), (0.0, 1.0, 3.0, 4.0))
