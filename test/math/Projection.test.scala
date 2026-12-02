package trivalibs.graphics.math

import munit.FunSuite
import trivalibs.graphics.math.cpu.{*, given}

class ProjectionTest extends FunSuite:

  def depthAt(proj: Mat4, z: Double): Double =
    val clip = proj * Vec4(0.0, 0.0, z, 1.0)
    clip.z / clip.w

  test("perspective maps near to depth 0 and far to depth 1"):
    val proj = Mat4.perspective(0.8, 1.5, 0.1, 100.0)
    assertEqualsDouble(depthAt(proj, -0.1), 0.0, 1e-12)
    assertEqualsDouble(depthAt(proj, -100.0), 1.0, 1e-12)

  test("perspective with an infinite far plane"):
    val proj = Mat4.perspective(0.8, 1.5, 0.1, Double.PositiveInfinity)
    assertEqualsDouble(depthAt(proj, -0.1), 0.0, 1e-12)
    assertEqualsDouble(depthAt(proj, -1e9), 1.0, 1e-9)
    val huge = Mat4.perspective(0.8, 1.5, 0.1, 1e15)
    assertEqualsDouble(proj.m22, huge.m22, 1e-12)
    assertEqualsDouble(proj.m32, huge.m32, 1e-12)
