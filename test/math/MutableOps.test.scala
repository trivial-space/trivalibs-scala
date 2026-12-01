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
