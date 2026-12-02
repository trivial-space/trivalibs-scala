package trivalibs.graphics.buffers

import munit.FunSuite
import trivalibs.graphics.math.cpu.{*, given}
import trivalibs.graphics.shader.*
import trivalibs.graphics.shader.given

import scala.compiletime.testing.typeChecks

class F32LayoutTest extends FunSuite:

  // ---------------------------------------------------------------------------
  // F32Type: sizes and padding, one given per value type
  // ---------------------------------------------------------------------------

  private def sizes[T](using ft: F32Type[T]) =
    (ft.floats, ft.uniformFloats, ft.lanes)

  test("packed and uniform sizes of every value type"):
    assertEquals(sizes[Float], (1, 1, 4))
    assertEquals(sizes[Double], (1, 1, 4))
    assertEquals(sizes[Vec2], (2, 2, 2))
    assertEquals(sizes[Vec3], (3, 4, 1))
    assertEquals(sizes[Vec4], (4, 4, 1))
    assertEquals(sizes[Mat2], (4, 4, 1))
    // mat3x3<f32> in the uniform address space: three columns padded to vec4
    assertEquals(sizes[Mat3], (9, 12, 1))
    assertEquals(sizes[Mat4], (16, 16, 1))

  test("vertex formats and WGSL names come from the same givens"):
    assertEquals(WGSLType[Vec3].wgslName, "vec3<f32>")
    assertEquals(F32Type[Vec3].vertexFormat, "float32x3")
    assertEquals(F32Type[Double].vertexFormat, "float32")
    assertEquals(F32Type[Mat4].vertexFormat, "")

  test("matrices are written column-major, packed and padded"):
    val m = Mat4(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
    val a = new F32Array(16)
    F32Type[Mat4].writeUniform(a, 0, m)
    assertEquals((a(0), a(4), a(15)), (1.0, 5.0, 16.0))
    assertEquals(F32Type[Mat4].readUniform(a, 0).m31, 14.0)

    val m3 = Mat3(1, 2, 3, 4, 5, 6, 7, 8, 9)
    val packed = new F32Array(9)
    F32Type[Mat3].write(packed, 0, m3)
    assertEquals((packed(3), packed(8)), (4.0, 9.0))

  test("values are rounded to f32 on store"):
    val a = new F32Array(1)
    F32Type[Double].write(a, 0, 0.1)
    assertNotEquals(a(0), 0.1)
    assertEqualsDouble(a(0), 0.1, 1e-7)

  // ---------------------------------------------------------------------------
  // F32Layout: compile-time offsets of a vertex schema
  // ---------------------------------------------------------------------------

  type Attribs = (position: Vec3, width: Double, uv: Vec2, color: Vec4)

  test("stride and field offsets are packed sums"):
    assertEquals(F32Layout.stride[Attribs], 10)
    assertEquals(F32Layout.offset[Attribs](0), 0)
    assertEquals(F32Layout.offset[Attribs](1), 3)
    assertEquals(F32Layout.offset[Attribs](2), 4)
    assertEquals(F32Layout.offset[Attribs](3), 6)
    assertEquals(F32Layout.stride[Vec2], 2)
    assertEquals(F32Layout.stride[(Vec2, Vec3)], 5)

  test("the vertex buffer layout uses the same offsets"):
    val l = layouts.vertexBufferLayout[Attribs]
    assertEquals(l.arrayStride.asInstanceOf[Int], 40)
    val attrs = l.attributes.asInstanceOf[scala.scalajs.js.Array[scala.scalajs.js.Dynamic]]
    assertEquals(attrs.length, 4)
    assertEquals(attrs(2).offset.asInstanceOf[Int], 16)
    assertEquals(attrs(2).format.asInstanceOf[String], "float32x2")

  test("a whole vertex value is written field by field"):
    val v = VertexArray.allocate[Attribs](2)
    val vertex = (
      position = Vec3(1, 2, 3),
      width = 0.5,
      uv = Vec2(6, 7),
      color = Vec4(8, 9, 10, 11),
    )
    v(1) := vertex
    val d = v.data
    assertEquals((d(10), d(12), d(13), d(14), d(16), d(19)), (1.0, 3.0, 0.5, 6.0, 8.0, 11.0))

  // ---------------------------------------------------------------------------
  // VertexArray / VertexRef
  // ---------------------------------------------------------------------------

  test("setters take one value per component of their field"):
    val v = allocateAttribs[Attribs](3)
    assertEquals(v.length, 3)
    v(2).set0(1, 2, 3)
    v(2).set1(0.25)
    v(2).set2(4, 5)
    v(2).set3(6, 7, 8, 9)
    val d = v.data
    assertEquals((d(20), d(22), d(23), d(24), d(29)), (1.0, 3.0, 0.25, 4.0, 9.0))

  test("a setter with the wrong number of values does not compile"):
    assert(typeChecks("allocateAttribs[Attribs](1)(0).set0(1, 2, 3)"))
    assert(!typeChecks("allocateAttribs[Attribs](1)(0).set0(1, 2)"))
    assert(!typeChecks("allocateAttribs[Attribs](1)(0).set1(1, 2)"))
    assert(!typeChecks("allocateAttribs[Attribs](1)(0).set4(1)"))

  test("field refs carry the mutable vector ops"):
    val v = allocateAttribs[Attribs](1)
    val pos = v(0)(0)
    pos := Vec3(1, 2, 3)
    pos += 1.0
    pos *= 2.0
    assertEquals((pos.x, pos.y, pos.z), (4.0, 6.0, 8.0))
    val vel = v(0)(0)
    pos += vel * 0.5 - 1
    assertEquals((pos.x, pos.y, pos.z), (5.0, 8.0, 11.0))
    v(0)(3).b = 0.5
    assertEquals(v.data(8), 0.5)
    val w = v(0)(1)
    w := 3.0
    assertEquals(w.value, 3.0)
    assertEquals(v(0).get(2).y, 0.0)

  test("foreach visits every vertex in order"):
    type P = (pos: Vec2, vel: Vec2)
    val ps = allocateAttribs[P](3)
    var i = 0
    while i < 3 do
      ps(i).set1(1, i)
      i += 1
    for p <- ps do p(0) += p(1)
    assertEquals((ps(2)(0).x, ps(2)(0).y), (1.0, 2.0))
