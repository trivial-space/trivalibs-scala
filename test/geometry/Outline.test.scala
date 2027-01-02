package trivalibs.graphics.geometry

import munit.FunSuite
import trivalibs.graphics.math.cpu.*
import trivalibs.graphics.math.cpu.given
import trivalibs.graphics.shader.given
import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given

/** Polygons as outlines, the 2D builders, [[Segment]] and [[Frame]]. */
class OutlineTest extends FunSuite:

  type V = (position: Vec2, id: Double)

  def at(p: Vec2, x: Double, y: Double)(using munit.Location): Unit =
    assertEqualsDouble(p.x, x, 1e-12)
    assertEqualsDouble(p.y, y, 1e-12)

  def at(p: Vec3, x: Double, y: Double, z: Double)(using
      munit.Location,
  ): Unit =
    assertEqualsDouble(p.x, x, 1e-12)
    assertEqualsDouble(p.y, y, 1e-12)
    assertEqualsDouble(p.z, z, 1e-12)

  val square = Quad.rectFromCenter(Vec2(0.0, 0.0), Vec2(2.0, 2.0))

  // --------------------------------------------------------------------------
  // a polygon and its array
  // --------------------------------------------------------------------------

  test("a polygon is the array it was made from"):
    val points = Arr(Vec2(0.0, 0.0), Vec2(1.0, 0.0), Vec2(1.0, 1.0))
    val outline = Polygon(points)
    assert(outline.vertices eq points)
    points(2) = Vec2(5.0, 5.0)
    at(outline(2), 5.0, 5.0)

  test("point by point, for every number of points"):
    val p = Vec2(0.0, 0.0)
    assertEquals(Polygon(p, p, p).vertices.length, 3)
    assertEquals(Polygon(p, p, p, p, p).vertices.length, 5)
    assertEquals(Polygon(p, p, p, p, p, p, p, p).vertices.length, 8)
    val twelve = Polygon(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
    assertEquals(twelve.vertices.length, 12)
    assertEquals(twelve(0), 1)
    assertEquals(twelve(11), 12)

  test("a polygon is not an array to the outside"):
    assert(compileErrors("square.push(Vec2(0.0, 0.0))").nonEmpty)
    assert(compileErrors("square.length").nonEmpty)
    assert(compileErrors("val a: Arr[Vec2] = square").nonEmpty)
    assertEquals(compileErrors("square.vertices.length"), "")

  test("map keeps the type, so a quad fits into a form"):
    val moved: Quad[Vec2] = square.map(_ + Vec2(1.0, 1.0))
    at(moved.tl, 0.0, 2.0)
    val tri: Triangle[Double] =
      Triangle(Vec2(1.0, 0.0), Vec2(2.0, 0.0), Vec2(3.0, 0.0)).map(_.x)
    assertEquals(tri.c, 3.0)
    val hexagon: Polygon[Double] =
      Polygon.regular(Vec2(0.0, 0.0), 1.0, 6).map(_.x)
    assertEquals(hexagon.vertices.length, 6)
    at(square.tl, -1.0, 1.0)

  test("map works with vertices that have no position"):
    val q: Quad[(uv: Vec2)] = square.map(p => (uv = p))
    at(q.br.uv, 1.0, -1.0)

  test("startAt goes around, in both directions, and keeps the type"):
    val q = Quad(0, 1, 2, 3)
    def order(p: Polygon[Int]): String = p.vertices.join(",")
    val one: Quad[Int] = q.startAt(1)
    assertEquals(order(one), "1,2,3,0")
    assertEquals(order(q.startAt(-1)), "3,0,1,2")
    assertEquals(order(q.startAt(0)), "0,1,2,3")
    assertEquals(order(q.startAt(6)), "2,3,0,1")
    assertEquals(order(q.startAt(-9)), "3,0,1,2")
    assertEquals(order(q), "0,1,2,3")

  test("bounds"):
    val b =
      Polygon(Vec2(1.0, 5.0), Vec2(-2.0, 0.5), Vec2(3.0, -1.0)).bounds
    at(b.min, -2.0, -1.0)
    at(b.max, 3.0, 5.0)

  test("a polygon has no side"):
    assert(compileErrors("square.contains(Vec2(0.0, 0.0))").nonEmpty)
    assert(compileErrors("square.closest(Vec2(0.0, 0.0))").nonEmpty)
    assert(compileErrors("square.edges").nonEmpty)
    assertEquals(compileErrors("square.inside.contains(Vec2(0.0, 0.0))"), "")

  test("a polygon with more than 4 points is not a face"):
    val quads = Arr(square)
    val polygons = Arr(Polygon.regular(Vec2(0.0, 0.0), 1.0, 5))
    assertEquals(quads.length + polygons.length, 2)
    assertEquals(compileErrors("facesToBufferedGeometry(quads)"), "")
    assert(compileErrors("facesToBufferedGeometry(polygons)").nonEmpty)

  // --------------------------------------------------------------------------
  // builders: which vertex is where
  // --------------------------------------------------------------------------

  test("rectFromCenter"):
    val q = Quad.rectFromCenter(center = Vec2(10.0, 20.0), size = Vec2(6.0, 2.0))
    at(q(0), 7.0, 21.0)
    at(q(1), 7.0, 19.0)
    at(q(2), 13.0, 19.0)
    at(q(3), 13.0, 21.0)
    at(q.tl, 7.0, 21.0)
    at(q.bl, 7.0, 19.0)
    at(q.br, 13.0, 19.0)
    at(q.tr, 13.0, 21.0)

  test("rectFromCenterLine, to the right: the same picture as every quad"):
    val q = Quad.rectFromCenterLine(Vec2(-3.0, 1.0), Vec2(3.0, 1.0), 0.5)
    at(q(0), -3.0, 1.25)
    at(q(1), -3.0, 0.75)
    at(q(2), 3.0, 0.75)
    at(q(3), 3.0, 1.25)

  test("rectFromCenterLine, upwards: left of start is at -x"):
    val q = Quad.rectFromCenterLine(Vec2(5.0, 0.0), Vec2(5.0, 4.0), 2.0)
    at(q(0), 4.0, 0.0)
    at(q(1), 6.0, 0.0)
    at(q(2), 6.0, 4.0)
    at(q(3), 4.0, 4.0)

  test("rectFromCenterLine, diagonal: ends and width"):
    val start = Vec2(1.0, 2.0)
    val end = Vec2(4.0, 6.0)
    val q = Quad.rectFromCenterLine(start, end, 0.7)
    val startMiddle = (q(0) + q(1)) * 0.5
    val endMiddle = (q(2) + q(3)) * 0.5
    at(startMiddle, 1.0, 2.0)
    at(endMiddle, 4.0, 6.0)
    assertEqualsDouble(q(0).distance(q(1)), 0.7, 1e-12)
    assertEqualsDouble(q(2).distance(q(3)), 0.7, 1e-12)
    assertEqualsDouble(q(1).distance(q(2)), 5.0, 1e-12)
    assert((end - start).cross(q(0) - start) > 0.0, "vertex 0 is on the left")

  test("Polygon.regular starts at +x and goes towards +y"):
    val p = Polygon.regular(Vec2(1.0, 2.0), 5.0, 4)
    at(p(0), 6.0, 2.0)
    at(p(1), 1.0, 7.0)
    at(p(2), -4.0, 2.0)
    at(p(3), 1.0, -3.0)
    assertEquals(Polygon.regular(Vec2(0.0, 0.0), 1.0, 7).vertices.length, 7)

  test("rectFromCenter and rectFromCenterLine run the same way"):
    val room = Quad.rectFromCenter(Vec2(0.0, 0.0), Vec2(10.0, 8.0))
    val core = Quad.rectFromCenterLine(Vec2(-2.0, 0.0), Vec2(2.0, 0.0), 2.0)
    val walls = room.inside.edges
    val coreWalls = core.outside.edges
    var i = 0
    while i < 4 do
      // Wall i of the core faces wall i of the room.
      assertEqualsDouble(walls(i).normal.dot(coreWalls(i).normal), -1.0, 1e-12)
      i += 1

  // --------------------------------------------------------------------------
  // Segment
  // --------------------------------------------------------------------------

  test("Segment"):
    val s = Segment(Vec2(1.0, 1.0), Vec2(4.0, 5.0))
    assertEqualsDouble(s.length, 5.0, 1e-12)
    at(s.direction, 0.6, 0.8)
    at(s.normal, -0.8, 0.6)
    at(s.at(0.0), 1.0, 1.0)
    at(s.at(0.5), 2.5, 3.0)
    at(s.at(1.0), 4.0, 5.0)

  test("a segment of vertices with fields, and one without a position"):
    val a: V = (position = Vec2(0.0, 0.0), id = 1.0)
    val b: V = (position = Vec2(2.0, 0.0), id = 2.0)
    val s = Segment(a, b)
    assertEqualsDouble(s.length, 2.0, 1e-12)
    assertEqualsDouble(s.b.id, 2.0, 0.0)
    val plain = Segment(1, 2)
    assertEquals(plain.a + plain.b, 3)
    assert(compileErrors("plain.length").nonEmpty)

  // --------------------------------------------------------------------------
  // Frame
  // --------------------------------------------------------------------------

  val wall = Frame(
    origin = Vec3(1.0, 2.0, 3.0),
    xAxis = Vec3(0.0, 0.0, -1.0),
    yAxis = Vec3(0.0, 1.0, 0.0),
  )

  test("Frame.at and coordsOf are the reverse of each other"):
    val p = wall.at(Vec2(1.5, 0.5))
    at(p, 1.0, 2.5, 1.5)
    at(wall.coordsOf(p), 1.5, 0.5)

  test("coordsOf drops the distance from the plane"):
    at(wall.coordsOf(Vec3(9.0, 2.5, 1.5)), 1.5, 0.5)

  test("Frame.normal is the front of a face made with map(frame.at)"):
    at(wall.normal, 1.0, 0.0, 0.0)
    val face: Quad[Vec3] = square.map(wall.at)
    at(face.normal, 1.0, 0.0, 0.0)
    val line = Quad.rectFromCenterLine(Vec2(0.0, 0.0), Vec2(1.0, 2.0), 0.5)
    at(line.map(wall.at).normal, 1.0, 0.0, 0.0)
    val five = Polygon.regular(Vec2(0.0, 0.0), 1.0, 5).map(wall.at)
    at(Triangle(five(0), five(1), five(2)).normal, 1.0, 0.0, 0.0)

  test("fields are added in the same step"):
    val face = square.map(p => (position = wall.at(p), uv = p.fit1101))
    at(face.normal, 1.0, 0.0, 0.0)
    at(face.tl.uv, 0.0, 1.0)
