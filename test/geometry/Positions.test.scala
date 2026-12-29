package trivalibs.graphics.geometry

import munit.FunSuite
import trivalibs.graphics.math.cpu.*
import trivalibs.graphics.math.cpu.given
import trivalibs.utils.js.*

class PositionsTest extends FunSuite:

  test("a vector is its own position, not a copy"):
    val v2 = Vec2(1.0, 2.0)
    val v3 = Vec3(1.0, 2.0, 3.0)
    assert(summon[Pos2d[Vec2]].pos(v2) eq v2)
    assert(summon[Pos3d[Vec3]].pos(v3) eq v3)

  test("tuples of numbers"):
    val p2 = summon[Pos2d[Vec2Tuple]].pos((1.0, 2.0))
    val p3 = summon[Pos3d[Vec3Tuple]].pos((1.0, 2.0, 3.0))
    assertEquals((p2.x, p2.y), (1.0, 2.0))
    assertEquals((p3.x, p3.y, p3.z), (1.0, 2.0, 3.0))

  test("the field named position decides, wherever it stands"):
    type Flat = (uv: Vec2, color: Vec3, position: Vec2)
    type Space = (uv: Vec2, position: Vec3)
    val flat: Flat = (Vec2(9.0, 9.0), Vec3(8.0, 8.0, 8.0), Vec2(1.0, 2.0))
    val space: Space = (Vec2(9.0, 9.0), Vec3(1.0, 2.0, 3.0))
    assertEqualsDouble(summon[Pos2d[Flat]].pos(flat).y, 2.0, 0.0)
    assertEqualsDouble(summon[Pos3d[Space]].pos(space).z, 3.0, 0.0)

  test("a vertex has one position, 2D or 3D"):
    assert(compileErrors("summon[Pos2d[Vec3]]").nonEmpty)
    assert(compileErrors("summon[Pos3d[Vec2]]").nonEmpty)
    assert(compileErrors("summon[Pos2d[(position: Vec3, uv: Vec2)]]").nonEmpty)
    assert(compileErrors("summon[Pos3d[(position: Vec2, uv: Vec3)]]").nonEmpty)
    // the counterparts that must compile, so that the errors above mean something
    assertEquals(
      compileErrors("summon[Pos3d[(position: Vec3, uv: Vec2)]]"),
      "",
    )
    assertEquals(
      compileErrors("summon[Pos2d[(position: Vec2, uv: Vec3)]]"),
      "",
    )

  test("no position, or a mixed one"):
    assert(compileErrors("summon[Pos2d[Vec4]]").nonEmpty)
    assert(compileErrors("summon[Pos3d[Vec4]]").nonEmpty)
    assert(compileErrors("summon[Pos2d[(uv: Vec2)]]").nonEmpty)
    assert(compileErrors("summon[Pos2d[Vec2 | Vec3]]").nonEmpty)
    assert(compileErrors("summon[Pos3d[Vec2 | Vec3]]").nonEmpty)
    assert(compileErrors("def f[T] = summon[Pos2d[T]]").nonEmpty)
    assert(compileErrors("def f[T] = summon[Pos3d[T]]").nonEmpty)

  test("perp turns to the left, cross is positive to the left"):
    val v = Vec2(3.0, 1.0)
    assertEquals((v.perp.x, v.perp.y), (-1.0, 3.0))
    assertEqualsDouble(v.dot(v.perp), 0.0, 0.0)
    assert(v.cross(v.perp) > 0.0)
    assert(v.cross(-v.perp) < 0.0)
    assertEqualsDouble(v.cross(v * 2.0), 0.0, 0.0)
    assertEquals((1.0, 0.0).perp, (-0.0, 1.0))
