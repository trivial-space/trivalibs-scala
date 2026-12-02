package trivalibs.graphics.math

import munit.FunSuite
import trivalibs.bufferdata.StructArray
import trivalibs.bufferdata.math.given
import trivalibs.bufferdata.math.Vec3Buffer
import trivalibs.graphics.buffers.{*, given}
import trivalibs.graphics.math.cpu.{*, given}
import trivalibs.graphics.shader.{*, given}

/** In-place operators, `…To(out, x)` forms and the ref operators, across the
  * vector representations.
  */
class MutableOpsTest extends FunSuite:

  def xyz[V: Vec3Base](v: V): (Double, Double, Double) = (v.x, v.y, v.z)

  test("compound operators with vector and scalar operands"):
    val a = Vec3(1, 2, 3)
    val b = Vec3(2, 4, 8)
    a += b
    assertEquals(xyz(a), (3.0, 6.0, 11.0))
    a -= 1
    assertEquals(xyz(a), (2.0, 5.0, 10.0))
    a *= 2
    assertEquals(xyz(a), (4.0, 10.0, 20.0))
    a /= b
    assertEquals(xyz(a), (2.0, 2.5, 2.5))
    a *= b
    a -= b
    assertEquals(xyz(a), (2.0, 6.0, 12.0))
    a /= 2.0
    assertEquals(xyz(a), (1.0, 3.0, 6.0))

  test("compound operators take a vector of any representation"):
    val a = Vec3(1, 1, 1)
    val t: Vec3Tuple = (1.0, 2.0, 3.0)
    a += t
    assertEquals(xyz(a), (2.0, 3.0, 4.0))
    val verts = allocateAttribs[(pos: Vec3, vel: Vec3)](1)
    val pos = verts(0)(0)
    val vel = verts(0)(1)
    vel := Vec3(1, 2, 3)
    a += vel
    assertEquals(xyz(a), (3.0, 5.0, 7.0))
    pos += a
    pos -= vel
    assertEquals(xyz(pos), (2.0, 3.0, 4.0))

  test("operator expressions on the right-hand side"):
    val a = Vec3(1, 2, 3)
    val b = Vec3(2, 4, 8)
    a += b * 0.5
    assertEquals(xyz(a), (2.0, 4.0, 7.0))
    a := a.mix(b, 0.5) + b * 0.25
    assertEquals(xyz(a), (2.5, 5.0, 9.5))

  test("…To forms write into out and return it"):
    val a = Vec3(1, 2, 3)
    val b = Vec3(2, 4, 8)
    val out = new Vec3()
    assert(a.addTo(out, b) eq out)
    assertEquals(xyz(out), (3.0, 6.0, 11.0))
    a.subTo(out, 1)
    assertEquals(xyz(out), (0.0, 1.0, 2.0))
    a.mulTo(out, b)
    assertEquals(xyz(out), (2.0, 8.0, 24.0))
    b.divTo(out, 2)
    assertEquals(xyz(out), (1.0, 2.0, 4.0))
    a.mulTo(b, b)
    assertEquals(xyz(b), (2.0, 8.0, 24.0))
    a.normalizeTo(out)
    assertEqualsDouble(out.length, 1.0, 1e-12)
    assertEquals(xyz(a), (1.0, 2.0, 3.0))

  test("ref operators return a Vec3"):
    val verts = allocateAttribs[(pos: Vec3, vel: Vec3)](2)
    for p <- verts do
      p(1) := Vec3(1, 2, 4)
    for p <- verts do
      val vel = p(1) * 0.5 + Vec3(0, 1, 0)
      p(1) := vel
      p(0) += vel * 2
    assertEquals(xyz(verts(1)(0)), (1.0, 4.0, 4.0))
    assertEquals(xyz(verts(1)(1)), (0.5, 2.0, 2.0))
    val v: Vec3 = -verts(0)(0) / 2 - verts(0)(1)
    assertEquals(xyz(v), (-1.0, -4.0, -4.0))
    assertEqualsDouble((Vec3.from(verts(0)(1)).normalize * 3).length, 3.0, 1e-12)

  test("Vec2 and Vec4 refs"):
    val verts = allocateAttribs[(uv: Vec2, color: Vec4)](1)
    val uv = verts(0)(0)
    val color = verts(0)(1)
    uv := Vec2(1, 2)
    uv += uv * 2
    assertEquals((uv.x, uv.y), (3.0, 6.0))
    color := Vec4(1, 1, 1, 1)
    color *= Vec4(0.5, 0.25, 1, 1) * 2
    assertEquals((color.x, color.y, color.z, color.w), (1.0, 0.5, 2.0, 2.0))
    val c = Vec4(0, 0, 0, 1)
    c += color / 2
    assertEquals((c.x, c.y, c.z, c.w), (0.5, 0.25, 1.0, 2.0))

  test("StructRef operators (opt-in givens)"):
    val arr = StructArray.allocate[Vec3Buffer](2)
    val a = arr(0)
    val b = arr(1)
    a := Vec3(1, 2, 3)
    b := Vec3(2, 4, 8)
    a += b * 0.5
    assertEquals(xyz(a), (2.0, 4.0, 7.0))
    val c: Vec3 = a - b
    assertEquals(xyz(c), (0.0, 0.0, -1.0))

  test("the removed names and a missing operand representation do not compile"):
    assert(!compileErrors("Vec3(1, 2, 3).mulS(2.0)").isEmpty)
    assert(!compileErrors("Vec3(1, 2, 3).add(Vec3(1, 2, 3))").isEmpty)
    assert(!compileErrors("Vec3(1, 2, 3) += Vec2(1, 2)").isEmpty)

  def elems4(m: Mat4): List[Double] = List(
    m.m00, m.m01, m.m02, m.m03,
    m.m10, m.m11, m.m12, m.m13,
    m.m20, m.m21, m.m22, m.m23,
    m.m30, m.m31, m.m32, m.m33,
  )

  def mat4(start: Double): Mat4 = Mat4.create(
    start, start + 1, start + 2, start + 3,
    start + 5, start + 7, start + 11, start + 13,
    start + 17, start + 19, start + 23, start + 29,
    start + 31, start + 37, start + 41, start + 43,
  )

  test("matrix product into a target and in place"):
    val a = mat4(1)
    val b = mat4(2)
    val expected = elems4(a * b)
    val out = new Mat4()
    assert(a.mulTo(out, b) eq out)
    assertEquals(elems4(out), expected)
    val bCopy = mat4(2)
    a.mulTo(bCopy, bCopy)
    assertEquals(elems4(bCopy), expected)
    val tuple: Mat4Tuple = (
      2.0, 3.0, 4.0, 5.0, 7.0, 9.0, 13.0, 15.0,
      19.0, 21.0, 25.0, 31.0, 33.0, 39.0, 43.0, 45.0,
    )
    a.mulTo(out, tuple)
    assertEquals(elems4(out), expected)
    a *= b
    assertEquals(elems4(a), expected)

  test("Mat2 and Mat3 products into a target and in place"):
    val a2 = Mat2.create(1, 2, 3, 4)
    val b2 = Mat2.create(5, 7, 11, 13)
    val p2 = a2 * b2
    a2 *= b2
    assertEquals(
      List(a2.m00, a2.m01, a2.m10, a2.m11),
      List(p2.m00, p2.m01, p2.m10, p2.m11),
    )
    val a3 = Mat3.create(1, 2, 3, 5, 7, 11, 13, 17, 19)
    val b3 = Mat3.create(2, 3, 5, 7, 11, 13, 17, 19, 23)
    val p3 = a3 * b3
    a3.mulTo(a3, Mat3.create(2, 3, 5, 7, 11, 13, 17, 19, 23))
    assertEquals(
      List(a3.m00, a3.m01, a3.m02, a3.m10, a3.m11, a3.m12, a3.m20, a3.m21, a3.m22),
      List(p3.m00, p3.m01, p3.m02, p3.m10, p3.m11, p3.m12, p3.m20, p3.m21, p3.m22),
    )

  test("set… resets return self for chaining"):
    val m = mat4(1)
    assert(m.setIdentity().rotateYSelf(0.5) eq m)
    assertClose(elems4(m), elems4(Mat4.fromRotationY(0.5)))
    val v = new Vec3()
    assert(v.set(Vec3(1, 2, 3)) eq v)
    val q = Quat.identity
    assert(q.setRotationY(0.5) eq q)
    val expected = Quat.fromRotationY(0.5)
    assertEquals((q.x, q.y, q.z, q.w), (expected.x, expected.y, expected.z, expected.w))

  def elems3(m: Mat3): List[Double] =
    List(m.m00, m.m01, m.m02, m.m10, m.m11, m.m12, m.m20, m.m21, m.m22)

  def assertClose(obtained: List[Double], expected: List[Double]): Unit =
    obtained.zip(expected).foreach: (a, b) =>
      assertEqualsDouble(a, b, 1e-12)

  test("rotations post-multiply by the fromRotation matrix"):
    val a = 0.7
    val m4 = mat4(1)
    assertClose(elems4(m4.rotateX(a)), elems4(m4 * Mat4.fromRotationX(a)))
    assertClose(elems4(m4.rotateY(a)), elems4(m4 * Mat4.fromRotationY(a)))
    assertClose(elems4(m4.rotateZ(a)), elems4(m4 * Mat4.fromRotationZ(a)))
    val out4 = new Mat4()
    assertClose(elems4(m4.rotateYTo(out4, a)), elems4(m4 * Mat4.fromRotationY(a)))
    val expected4 = elems4(m4 * Mat4.fromRotationZ(a))
    assertClose(elems4(m4.rotateZSelf(a)), expected4)
    val m3 = Mat3.create(1, 2, 3, 5, 7, 11, 13, 17, 19)
    assertClose(elems3(m3.rotateX(a)), elems3(m3 * Mat3.fromRotationX(a)))
    assertClose(elems3(m3.rotateY(a)), elems3(m3 * Mat3.fromRotationY(a)))
    assertClose(elems3(m3.rotateZ(a)), elems3(m3 * Mat3.fromRotationZ(a)))
    val expected3 = elems3(m3 * Mat3.fromRotationX(a))
    assertClose(elems3(m3.rotateXSelf(a)), expected3)
    val m2 = Mat2.create(1, 2, 3, 5)
    def elems2(m: Mat2) = List(m.m00, m.m01, m.m10, m.m11)
    assertClose(elems2(m2.rotate(a)), elems2(m2 * Mat2.fromRotation(a)))
    val expected2 = elems2(m2 * Mat2.fromRotation(a))
    assertClose(elems2(m2.rotateTo(new Mat2(), a)), expected2)
    assertClose(elems2(m2.rotateSelf(a)), expected2)
