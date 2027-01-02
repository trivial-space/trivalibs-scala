package trivalibs.graphics.interpolation

import munit.FunSuite
import trivalibs.graphics.geometry.{Frame, Plane}
import trivalibs.graphics.math.cpu.{*, given}
import trivalibs.graphics.scene.Transform

class Corner(val position: Vec3, var uv: Vec2)
case class CaseCorner(position: Vec3, uv: Vec2)
class WithData[T](val position: Vec3, val data: T)
class Nested(val inner: Corner, val row: (width: Double, uv: Vec2))

class OwnLerp(val position: Vec3, val name: String)
object OwnLerp:
  given LerpBy[OwnLerp, Double]:
    extension (a: OwnLerp)
      def lerp(b: OwnLerp, t: Double): OwnLerp =
        OwnLerp(
          a.position.lerp(b.position, t),
          if t < 0.5 then a.name else b.name,
        )

class HiddenField(val position: Vec3, uv: Vec2)
class PrivateField(val position: Vec3, private val uv: Vec2)
class NamedCorner(val position: Vec3, val name: String)
class TwoLists(val position: Vec3)(val uv: Vec2)
class NoFields
trait OnlyTrait:
  val position: Vec3

/** The automatic [[Lerp]] of named tuples and plain classes. */
class VertexLerpTest extends FunSuite:

  private def mix[T: Lerp](a: T, b: T, t: Double): T = a.lerp(b, t)

  // ---- named tuples ----

  test("a named tuple is interpolated field by field"):
    type V = (position: Vec3, uv: Vec2)
    val a: V = (Vec3(0.0, 0.0, 0.0), Vec2(1.0, 0.0))
    val b: V = (Vec3(4.0, 8.0, 12.0), Vec2(0.0, 1.0))
    val c = mix(a, b, 0.25)
    assertEquals((c.position.x, c.position.y, c.position.z), (1.0, 2.0, 3.0))
    assertEquals((c.uv.x, c.uv.y), (0.75, 0.25))

  test("1 to 8 fields"):
    val v1 = mix[(a: Double)](Tuple1(0.0), Tuple1(2.0), 0.5)
    assertEquals(v1.a, 1.0)
    type V3 = (a: Double, b: Double, c: Double)
    assertEquals(mix[V3]((0, 0, 0), (2, 4, 6), 0.5).toTuple, (1.0, 2.0, 3.0))
    type V4 = (a: Double, b: Double, c: Double, d: Double)
    assertEquals(
      mix[V4]((0, 0, 0, 0), (2, 4, 6, 8), 0.5).toTuple,
      (1.0, 2.0, 3.0, 4.0),
    )
    type V5 = (a: Double, b: Double, c: Double, d: Double, e: Double)
    assertEquals(
      mix[V5]((0, 0, 0, 0, 0), (2, 4, 6, 8, 10), 0.5).toTuple,
      (1.0, 2.0, 3.0, 4.0, 5.0),
    )
    type V6 = (a: Double, b: Double, c: Double, d: Double, e: Double, f: Double)
    assertEquals(
      mix[V6]((0, 0, 0, 0, 0, 0), (2, 4, 6, 8, 10, 12), 0.5).toTuple,
      (1.0, 2.0, 3.0, 4.0, 5.0, 6.0),
    )
    type V7 = (
        a: Double,
        b: Double,
        c: Double,
        d: Double,
        e: Double,
        f: Double,
        g: Double,
    )
    assertEquals(
      mix[V7]((0, 0, 0, 0, 0, 0, 0), (2, 4, 6, 8, 10, 12, 14), 0.5).toTuple,
      (1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0),
    )
    type V8 = (
        a: Double,
        b: Double,
        c: Double,
        d: Double,
        e: Double,
        f: Double,
        g: Double,
        h: Double,
    )
    assertEquals(
      mix[V8](
        (0, 0, 0, 0, 0, 0, 0, 0),
        (2, 4, 6, 8, 10, 12, 14, 16),
        0.5,
      ).toTuple,
      (1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0),
    )

  test("more than 8 fields do not compile"):
    val errs = compileErrors("""
      summon[Lerp[(a: Vec2, b: Vec2, c: Vec2, d: Vec2, e: Vec2, f: Vec2, g: Vec2, h: Vec2, i: Vec2)]]
    """)
    assert(errs.contains("1 to 8 fields"), errs)

  test("named tuples in named tuples, plain tuples as fields"):
    type V = (uv: Vec2, inner: (width: Double, color: Vec3Tuple))
    val a: V = (Vec2(0.0, 0.0), (0.0, (0.0, 0.0, 0.0)))
    val b: V = (Vec2(2.0, 2.0), (4.0, (2.0, 4.0, 6.0)))
    val c = mix(a, b, 0.5)
    assertEquals(c.inner.width, 2.0)
    assertEquals(c.inner.color, (1.0, 2.0, 3.0))

  test("an own instance in scope wins for a named tuple"):
    type V = (position: Vec3, id: Int)
    given LerpBy[V, Double]:
      extension (a: V)
        def lerp(b: V, t: Double): V = (a.position.mix(b.position, t), a.id)
    val c = mix[V]((Vec3(0.0), 7), (Vec3(2.0), 9), 0.5)
    assertEquals((c.position.x, c.id), (1.0, 7))

  // ---- classes ----

  test("a plain class is interpolated field by field"):
    val a = Corner(Vec3(0.0, 0.0, 0.0), Vec2(1.0, 0.0))
    val b = Corner(Vec3(4.0, 8.0, 12.0), Vec2(0.0, 1.0))
    val c = mix(a, b, 0.25)
    assertEquals((c.position.x, c.position.y, c.position.z), (1.0, 2.0, 3.0))
    assertEquals((c.uv.x, c.uv.y), (0.75, 0.25))
    assertEquals((a.position.x, b.position.x), (0.0, 4.0))

  test("case classes, type parameters, nested classes, local classes"):
    val a = CaseCorner(Vec3(0.0), Vec2(0.0))
    assertEquals(mix(a, CaseCorner(Vec3(2.0), Vec2(4.0)), 0.5).uv.x, 2.0)

    val d = mix(WithData(Vec3(0.0), 1.0), WithData(Vec3(2.0), 3.0), 0.5)
    assertEquals((d.position.x, d.data), (1.0, 2.0))

    def nested(x: Double) =
      Nested(Corner(Vec3(x), Vec2(x)), (width = x, uv = Vec2(x)))
    val n = mix(nested(0.0), nested(2.0), 0.5)
    assertEquals((n.inner.uv.y, n.row.width, n.row.uv.x), (1.0, 1.0, 1.0))

    class Local(val width: Double)
    assertEquals(mix(Local(0.0), Local(2.0), 0.5).width, 1.0)

  test("an own instance in the companion wins"):
    val a = OwnLerp(Vec3(0.0), "a")
    val b = OwnLerp(Vec3(2.0), "b")
    val c = mix(a, b, 0.5)
    assertEquals((c.position.x, c.name), (1.0, "b"))
    // also as a field, although `name` alone has no Lerp
    assertEquals(
      mix(WithData(Vec3(0.0), a), WithData(Vec3(0.0), b), 0.2).data.name,
      "a",
    )

  test("a rotation interpolates along the sphere"):
    val q = mix(Quat.identity, Quat.fromRotationY(1.0), 0.5)
    val half = Quat.fromRotationY(0.5)
    assertEqualsDouble(q.y, half.y, 1e-9)
    assertEqualsDouble(q.w, half.w, 1e-9)

  test("a Transform interpolates its parts, the rotation along the sphere"):
    val a = Transform.identity
    val b = Transform(Vec3(2.0), Quat.fromRotationY(1.0), Vec3(3.0))
    val c = mix(a, b, 0.5)
    assertEquals((c.translation.x, c.scale.x), (1.0, 2.0))
    assertEqualsDouble(c.rotation.y, Quat.fromRotationY(0.5).y, 1e-9)

  // ---- what does not compile, with the reason ----

  test("matrices, frames and planes have no Lerp"):
    val m4 = compileErrors("summon[Lerp[Mat4]]")
    assert(m4.contains("Mat4 cannot be interpolated: its values only"), m4)
    val m3 = compileErrors("0.5.lerpIn(Mat3(), Mat3())")
    assert(m3.contains("Mat3 cannot be interpolated"), m3)
    assert(compileErrors("summon[Lerp[Mat2]]").contains("Mat2 cannot"))
    val frame = compileErrors("summon[Lerp[Frame]]")
    assert(frame.contains("Frame cannot be interpolated"), frame)
    assert(compileErrors("summon[Lerp[Plane]]").contains("Plane cannot"))
    val field = compileErrors("summon[Lerp[(uv: Vec2, model: Mat4)]]")
    assert(field.contains("Mat4 cannot be interpolated: its values"), field)

  test("an own instance works for an excluded class"):
    given LerpBy[Mat2, Double]:
      extension (a: Mat2) def lerp(b: Mat2, t: Double): Mat2 = b
    assertEquals(mix(Mat2(), Mat2(5.0, 0.0, 0.0, 5.0), 0.5).m00, 5.0)

  test("fields that are not public"):
    val hidden = compileErrors("summon[Lerp[HiddenField]]")
    assert(hidden.contains("HiddenField cannot be interpolated"), hidden)
    assert(hidden.contains("\"uv\" has to be a public field, `val uv`"), hidden)
    val priv = compileErrors("summon[Lerp[PrivateField]]")
    assert(priv.contains("\"uv\" has to be a public field"), priv)

  test("fields without a Lerp"):
    val cls = compileErrors("summon[Lerp[NamedCorner]]")
    assert(cls.contains("String cannot be interpolated"), cls)
    val tuple = compileErrors("summon[Lerp[(position: Vec3, id: Int)]]")
    assert(tuple.contains("Int cannot be interpolated"), tuple)

  test("types without fields, or not known"):
    val lists = compileErrors("summon[Lerp[TwoLists]]")
    assert(lists.contains("one list of fields"), lists)
    val none = compileErrors("summon[Lerp[NoFields]]")
    assert(none.contains("one list of fields"), none)
    val only = compileErrors("summon[Lerp[OnlyTrait]]")
    assert(only.contains("not a plain class"), only)
    val open = compileErrors("def f[T] = summon[Lerp[T]]")
    assert(open.contains("its type is not known here"), open)
