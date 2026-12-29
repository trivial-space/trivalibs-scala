package trivalibs.graphics.geometry

import munit.FunSuite
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.given
import trivalibs.graphics.shader.given
import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given

/** One rule for everything that has a face: seen from the front, the points run
  * counterclockwise, and `normal` points to the front.
  */
class FrontTest extends FunSuite:

  type V = (position: Vec3, index: Double)

  private def assertVec(actual: Vec3, expected: Vec3)(using
      munit.Location,
  ): Unit =
    assertEqualsDouble(actual.x, expected.x, 1e-9)
    assertEqualsDouble(actual.y, expected.y, 1e-9)
    assertEqualsDouble(actual.z, expected.z, 1e-9)

  private def order(p: Polygon[V]): String =
    p.vertices.map(_.index.toInt.toString).join(",")

  private val directions = Arr(
    Vec3.X,
    -Vec3.X,
    Vec3.Y,
    -Vec3.Y,
    Vec3.Z,
    -Vec3.Z,
    Vec3(1.0, 1.0, 0.0).normalize,
    Vec3(-0.3, 0.8, 0.5).normalize,
    Vec3(0.2, -0.9, -0.4).normalize,
  )

  private def facing(normal: Vec3): Quad[Vec3] =
    Quad.fromDimensionsCenter(4.0, 2.0, normal, Vec3(1.0, 2.0, 3.0)):
      (pos, _) => pos

  private def indexed(normal: Vec3): Quad[V] =
    val q = facing(normal)
    Quad(
      (position = q.tl, index = 0.0),
      (position = q.bl, index = 1.0),
      (position = q.br, index = 2.0),
      (position = q.tr, index = 3.0),
    )

  // ---- builders ----

  test("fromDimensions: the front looks along the normal"):
    directions.foreach: n =>
      assertVec(facing(n).normal, n)
      val turned = Quad.fromDimensionsCenter(
        4.0,
        2.0,
        n,
        Vec3(0.3, 0.5, -0.7),
        Vec3.zero,
      )((pos, _) => pos)
      assertVec(turned.normal, n)
      val pivoted =
        Quad.fromDimensionsTopLeft(4.0, 2.0, n, Vec3.zero)((pos, _) => pos)
      assertVec(pivoted.normal, n)

  test("sphereMesh: every front points outwards"):
    val mesh = sphereMesh(8, 12)((pos, _) => pos)
    mesh.faces.foreach: face =>
      var sum = Vec3.zero
      face.vertices.foreach(v => sum = sum + v)
      assert(faceNormal(face).dot(sum.normalize) > 0.9)

  test("Grid.quads: columns to the right and rows down, seen from the front"):
    val grid = new Grid[Vec3]()
    var x = 0
    while x < 3 do
      grid.addCol(
        Arr(Vec3(x, 2.0, 0.0), Vec3(x, 1.0, 0.0), Vec3(x, 0.0, 0.0)),
      )
      x += 1
    assertEquals(grid.quads.length, 4)
    grid.quads.foreach(q => assertVec(q.normal, Vec3.Z))
    grid.quads.map(_.flip).foreach(q => assertVec(q.normal, -Vec3.Z))

  test("Plane.fromPoints: the same front as the triangle"):
    directions.foreach: n =>
      val (tri, _) = facing(n).toTriangles
      assertVec(Plane.fromPoints(tri.a, tri.b, tri.c).normal, tri.normal)

  // ---- functions that return faces ----

  test("dividing a face keeps the front"):
    directions.foreach: n =>
      val q = facing(n)
      val (t1, t2) = q.toTriangles
      assertVec(t1.normal, n)
      assertVec(t2.normal, n)
      val (bottom, top) = q.subdivideH
      assertVec(bottom.normal, n)
      assertVec(top.normal, n)
      val (left, right) = q.subdivideV
      assertVec(left.normal, n)
      assertVec(right.normal, n)

  test("splitByPlane keeps the front, for every way to cut"):
    val center = Vec3(1.0, 2.0, 3.0)
    var parts = 0
    directions.foreach: n =>
      val q = facing(n)
      val (tri, _) = q.toTriangles
      directions.foreach: cut =>
        var offset = -1.5
        while offset <= 1.5 do
          val plane = Plane.fromPointNormal(center + cut * offset, cut)
          q.splitByPlane(plane)
            .foreach: part =>
              assertVec(faceNormal(part), n)
              parts += 1
          tri
            .splitByPlane(plane)
            .foreach: part =>
              assertVec(part.normal, n)
              parts += 1
          offset += 0.37
    assert(parts > 500)

  // ---- turning a face ----

  test("flip: the vertices in reverse order, the back is the front"):
    directions.foreach: n =>
      val q = indexed(n)
      val flipped: Quad[V] = q.flip
      assertEquals(order(flipped), "3,2,1,0")
      assertVec(flipped.normal, -n)

  test("flip: the top stays the top, seen from the new front"):
    val flipped = facing(Vec3.Z).flip
    assert(flipped.tl.y > flipped.bl.y)
    // from the back, the right side of the front is on the left
    assert(flipped.tl.x > flipped.tr.x)

  test("flip twice gives the same face"):
    assertEquals(order(indexed(Vec3.X).flip.flip), "0,1,2,3")

  test("flip works for triangles and polygons"):
    val (tri, _) = indexed(Vec3.Y).toTriangles
    val flipped: Triangle[V] = tri.flip
    assertEquals(order(flipped), "2,1,0")
    assertVec(flipped.normal, -Vec3.Y)
    val frame = Frame(Vec3.zero, Vec3.X, Vec3.Y)
    val hexagon =
      Polygon.regular(Vec2(0.0, 0.0), radius = 1.0, corners = 6).map(frame.at)
    val back: Polygon[Vec3] = hexagon.flip
    assertEquals(back.vertices.length, 6)
    assertVec(back(0), hexagon(5))
    assertVec(back(5), hexagon(0))

  test("flipVertical: top and bottom swap, the back is the front"):
    directions.foreach: n =>
      val q = indexed(n)
      val flipped: Quad[V] = q.flipVertical
      assertEquals(order(flipped), "1,0,3,2")
      assertEquals(order(q.flip.startAt(2)), "1,0,3,2")
      assertVec(flipped.normal, -n)

  test("startAt keeps the front, also with a negative index"):
    directions.foreach: n =>
      val q = indexed(n)
      assertVec(q.startAt(1).normal, n)
      assertVec(q.startAt(-1).normal, n)
      assertVec(q.startAt(6).normal, n)

  test("flip.startAt(3) keeps the line between the two triangles"):
    // drawn as 0-1-2 and 0-2-3, so vertex 0 and 2 have to be the same two
    assertEquals(order(indexed(Vec3.Z).flip.startAt(3)), "0,3,2,1")

  test("turning does not change the face itself"):
    val q = indexed(Vec3.Z)
    q.flip
    q.flipVertical
    q.startAt(1)
    assertEquals(order(q), "0,1,2,3")

  test("flip needs a 3D position, flipVertical a quad"):
    val flat = Quad.rectFromCenter(Vec2(0.0, 0.0), Vec2(1.0, 1.0))
    val quad = facing(Vec3.Z)
    val (tri, _) = quad.toTriangles
    assertEquals(flat.vertices.length, 4)
    assertEquals(tri.vertices.length, 3)
    assertEquals(compileErrors("quad.flip"), "")
    assertEquals(compileErrors("quad.flipVertical"), "")
    assertEquals(compileErrors("tri.flip"), "")
    assert(compileErrors("tri.flipVertical").nonEmpty)
    assert(compileErrors("flat.flip").nonEmpty)
    assert(compileErrors("flat.flipVertical").nonEmpty)

  // ---- mesh ----

  test("Mesh.map calculates the normals of turned faces again"):
    val mesh = Mesh(Arr(facing(Vec3.Z)), normal = Vec3.Z, section = 3)
    // z → x, x → y, y → z
    val turned = mesh.map: face =>
      val q = face.asInstanceOf[Quad[Vec3]]
      q.map(v => Vec3(v.z, v.x, v.y))
    assertEquals(turned.faceData(0).section, 3)
    turned.ensureFaceNormals()
    assertVec(turned.faceData(0).normal.get, Vec3.X)

  test("Mesh.map with flip, for quads and triangles"):
    val q = facing(Vec3.Z)
    val (tri, _) = q.toTriangles
    val mesh = Mesh(Arr[Face[Vec3]](q, tri), normal = Vec3.Z)
    val back = mesh.map(_.flip)
    assertEquals(back.faces(0).vertices.length, 4)
    assertEquals(back.faces(1).vertices.length, 3)
    back.ensureFaceNormals()
    assertVec(back.faceData(0).normal.get, -Vec3.Z)
    assertVec(back.faceData(1).normal.get, -Vec3.Z)
