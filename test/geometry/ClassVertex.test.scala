package trivalibs.graphics.geometry

import munit.FunSuite
import trivalibs.graphics.buffers.*
import trivalibs.graphics.math.cpu.{*, given}
import trivalibs.graphics.painter.*
import trivalibs.graphics.shader.given
import trivalibs.utils.ClassFields
import trivalibs.utils.js.*

import scala.compiletime.testing.typeChecks

class ClassCorner(val position: Vec3, val uv: Vec2, val width: Double)
object ClassCorner:
  val fields = summon[ClassFields[ClassCorner]]
  type Attribs = fields.AsTuple

class FlatCorner(val uv: Vec2, val position: Vec2)
class NoPosition(val pos: Vec3)
class HiddenUv(val position: Vec3, uv: Vec2)
class TextField(val position: Vec3, val name: String)

/** Plain classes as vertices: the same as the named tuple of their fields. */
class ClassVertexTest extends FunSuite:

  type Attribs = (position: Vec3, uv: Vec2, width: Double)
  type AttribsNormal = (position: Vec3, uv: Vec2, width: Double, normal: Vec3)

  private def classQuad: Quad[ClassCorner] =
    Quad.fromDimensionsCenter(4.0, 3.0, Vec3.Z, Vec3(0.0, 1.5, 0.0)):
      (pos, uv) => ClassCorner(pos, uv, pos.x + pos.y)

  private def tupleQuad: Quad[Attribs] =
    Quad.fromDimensionsCenter(4.0, 3.0, Vec3.Z, Vec3(0.0, 1.5, 0.0)):
      (pos, uv) => (position = pos, uv = uv, width = pos.x + pos.y)

  private def assertSame[A](
      a: BufferedGeometry[A],
      b: BufferedGeometry[A],
  ): Unit =
    assertEquals(a.vertices.length, b.vertices.length)
    assert(a.vertices.length > 0)
    assertEquals(words(a.vertices.data), words(b.vertices.data))
    assertEquals(indices(a), indices(b))

  private def words(data: F32Array): Seq[Double] =
    (0 until data.length).map(i => data(i))

  private def indices(g: BufferedGeometry[?]): String =
    if g.indices == null then ""
    else g.indices.get.toString

  test("position, normal and all ways to divide a quad"):
    val q = classQuad
    val r = tupleQuad
    assertEqualsDouble(q.normal.z, 1.0, 0.0)
    val (bottom, top) = q.subdivideH
    val (rBottom, rTop) = r.subdivideH
    assertSame(
      facesToBufferedGeometry(Arr(bottom, top)),
      facesToBufferedGeometry(Arr(rBottom, rTop)),
    )
    val plane =
      Plane.fromPointNormal(Vec3(0.0, 1.0, 0.0), Vec3(1.0, 1.0, 0.0).normalize)
    assertSame(
      facesToBufferedGeometry(q.splitByPlane(plane)),
      facesToBufferedGeometry(r.splitByPlane(plane)),
    )

  test("a flat quad can be divided, with and without names"):
    def corner(x: Double, y: Double) =
      FlatCorner(uv = Vec2(x, y).flipY, position = Vec2(x, y))
    val q = Quad(corner(0, 1), corner(0, 0), corner(1, 0), corner(1, 1))
    val (left, right) = q.subdivideV
    assertEquals((left.br.position.x, right.tl.uv.y), (0.5, 0.0))
    val v = Quad(Vec2(0, 1), Vec2(0, 0), Vec2(1, 0), Vec2(1, 1))
    assertEquals(v.subdivideH._1.tl.y, 0.5)
    assertEquals(summon[Pos2d[FlatCorner]].pos(corner(3, 4)).y, 4.0)

  test("faces, a single face, faces with a normal"):
    val q = Arr(classQuad)
    val r = Arr(tupleQuad)
    val plain: BufferedGeometry[Attribs] = facesToBufferedGeometry(q)
    assertSame(plain, facesToBufferedGeometry(r))
    val one: BufferedGeometry[Attribs] = classQuad.toBufferedGeometry
    assertSame(one, tupleQuad.toBufferedGeometry)
    val normals: BufferedGeometry[AttribsNormal] =
      facesToBufferedGeometryWithNormal(q)
    assertSame(normals, facesToBufferedGeometryWithNormal(r))

  test("a mesh with every buffer type"):
    val m = sphereMesh(5, 6)((pos, uv) => ClassCorner(pos, uv, pos.x))
    val r =
      sphereMesh(5, 6)((pos, uv) => (position = pos, uv = uv, width = pos.x))
    import MeshBufferType.*
    val a: BufferedGeometry[Attribs] = toBufferedGeometry(m, FaceVertices)
    assertSame(a, toBufferedGeometry(r, FaceVertices))
    val b: BufferedGeometry[Attribs] = toBufferedGeometry(m, CompactVertices)
    assertSame(b, toBufferedGeometry(r, CompactVertices))
    val c: BufferedGeometry[AttribsNormal] =
      toBufferedGeometry(m, FaceVerticesWithFaceNormal)
    assertSame(c, toBufferedGeometry(r, FaceVerticesWithFaceNormal))
    val d: BufferedGeometry[AttribsNormal] =
      toBufferedGeometry(m, FaceVerticesWithVertexNormal)
    assertSame(d, toBufferedGeometry(r, FaceVerticesWithVertexNormal))
    val e: BufferedGeometry[AttribsNormal] =
      toBufferedGeometry(m, CompactVerticesWithNormal)
    assertSame(e, toBufferedGeometry(r, CompactVerticesWithNormal))

  test("grids and the data of a line"):
    val g = Grid.fromCols(
      Arr(
        Arr(
          ClassCorner(Vec3(0.0), Vec2(0.0), 0.0),
          ClassCorner(Vec3(0.0), Vec2(0.0), 2.0),
        ),
        Arr(
          ClassCorner(Vec3(0.0), Vec2(0.0), 4.0),
          ClassCorner(Vec3(0.0), Vec2(0.0), 6.0),
        ),
      ),
    )
    val d = g.subdivide(1, 1)
    assertEquals(d.get(1, 1).width, 3.0)

    def data(width: Double) = ClassCorner(Vec3(0.0), Vec2(0.0), width)
    val line = Line(1.0, 0.0, data(0.0))
    line.add(Vec2(0.0, 0.0), 1.0, data(0.0))
    line.add(Vec2(10.0, 0.0), 1.0, data(4.0))
    line.add(Vec2(10.0, 10.0), 1.0, data(8.0))
    val smoothed = line.smoothEdges(0.25, 1.0, 0.001)
    assertEquals(smoothed.get(1).data.width, 3.0)
    assertEquals(smoothed.get(2).data.width, 5.0)

  test("a vector is one value, not a class with fields"):
    val q = Quad(Vec4(1.0), Vec4(2.0), Vec4(3.0), Vec4(4.0))
    val g: BufferedGeometry[Vec4] = facesToBufferedGeometry(Arr(q))
    assertEquals(words(g.vertices.data).length, 16)

  test("a class names the tuple of its fields in its companion"):
    summon[ClassCorner.Attribs =:= Attribs]
    summon[WithNormal[ClassCorner.Attribs] =:= AttribsNormal]
    val g: BufferedGeometry[ClassCorner.Attribs] =
      facesToBufferedGeometry(Arr(classQuad))
    assertSame(g, facesToBufferedGeometry(Arr(tupleQuad)))

  test("a shade reads the fields of a class by name"):
    def p: Painter = ???
    def shade[A]: Shade[A, EmptyTuple, EmptyTuple] = ???
    val geometry = facesToBufferedGeometryWithNormal(Arr(classQuad))
    assert(
      typeChecks(
        "p.shape(p.form(geometry = geometry), shade[(uv: Vec2, position: Vec3)])",
      ),
    )
    assert(
      compileErrors(
        "p.shape(p.form(geometry = geometry), shade[(color: Vec3)])",
      ).contains("needs the attribute \"color\""),
    )

  test("what is not a vertex says why"):
    val hidden = compileErrors("facesToBufferedGeometry(Arr[Quad[HiddenUv]]())")
    assert(hidden.contains("HiddenUv cannot be a vertex"), hidden)
    assert(hidden.contains("\"uv\" has to be a public field"), hidden)
    val text = compileErrors("facesToBufferedGeometry(Arr[Quad[TextField]]())")
    assert(text.contains("no GPU buffer layout"), text)
    val pos = compileErrors("summon[Pos3d[NoPosition]]")
    assert(pos.contains("NoPosition has no 3D position"), pos)
