package trivalibs.graphics.geometry

import trivalibs.graphics.interpolation.NoLerp
import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.Mat4
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.Vec2Tuple
import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.Vec3Tuple
import trivalibs.graphics.math.cpu.given
import trivalibs.utils.ClassFields
import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given

import scala.NamedTuple.AnyNamedTuple
import scala.NamedTuple.Elem
import scala.NamedTuple.Names
import scala.annotation.implicitNotFound
import scala.compiletime.constValue
import scala.compiletime.ops.int.S
import scala.scalajs.js

// position type classes and givens

/** The 2D position of a vertex `T`. A vertex has one position, 2D or 3D: it is
  * the vertex itself (`Vec2`, a tuple of two numbers) or its field named
  * `position`, in a named tuple or a plain class. Other fields never count, so
  * `(position: Vec3, uv: Vec2)` is 3D, see [[Pos3d]].
  *
  * `pos` may return the vertex itself or the vector stored in it, not a copy:
  * read it, never change it.
  */
@implicitNotFound(
  "${T} has no 2D position. It needs a field `position: Vec2`, or has to be a Vec2 or a tuple of two numbers.",
)
trait Pos2d[T]:
  extension (t: T) def pos: Vec2

/** The 3D position of a vertex `T`: the vertex itself (`Vec3`, a tuple of three
  * numbers) or its field named `position`, so `(position: Vec3, uv: Vec2)` just
  * works. Required by [[Mesh]], [[toBufferedGeometry]] and everything that
  * looks at a face in space. The 2D counterpart is [[Pos2d]].
  *
  * `pos` may return the vertex itself or the vector stored in it, not a copy:
  * read it, never change it.
  */
@implicitNotFound(
  "${T} has no 3D position. It needs a field `position: Vec3`, or has to be a Vec3 or a tuple of three numbers.",
)
trait Pos3d[T]:
  extension (t: T) def pos: Vec3

// The instances for vectors return the vector itself. A copy per read is slow
// in loops, above all once a program has several vertex types.

object Pos2d:
  given vec2: Pos2d[Vec2]:
    extension (v: Vec2) def pos: Vec2 = v

  given vec2Tuple: Pos2d[Vec2Tuple]:
    extension (v: Vec2Tuple) def pos: Vec2 = Vec2(v._1, v._2)

  inline given field: [T <: AnyNamedTuple]
    => (Elem[T, PositionIndex[Names[T]]] =:= Vec2) => Pos2d[T] =
    atIndex[T](constValue[PositionIndex[Names[T]]])

  inline given classField: [T] => (c: ClassFields[T])
    => (Elem[c.AsTuple, PositionIndex[Names[c.AsTuple]]] =:= Vec2) => Pos2d[T] =
    fromFunction[T](t =>
      ClassFields.read[T, Vec2](t, constValue[PositionIndex[Names[c.AsTuple]]]),
    )

  def fromFunction[T](f: js.Function1[T, Vec2]): Pos2d[T] =
    new Pos2d[T]:
      extension (t: T) def pos: Vec2 = f(t)

  def atIndex[T](idx: Int): Pos2d[T] =
    new Pos2d[T]:
      extension (t: T)
        def pos: Vec2 =
          t.asInstanceOf[Product].productElement(idx).asInstanceOf[Vec2]

object Pos3d:
  given vec3: Pos3d[Vec3]:
    extension (v: Vec3) def pos: Vec3 = v

  given vec3Tuple: Pos3d[Vec3Tuple]:
    extension (v: Vec3Tuple) def pos: Vec3 = Vec3(v._1, v._2, v._3)

  inline given field: [T <: AnyNamedTuple]
    => (Elem[T, PositionIndex[Names[T]]] =:= Vec3) => Pos3d[T] =
    atIndex[T](constValue[PositionIndex[Names[T]]])

  // The field index is resolved where the instance is summoned and baked in
  // here, so `pos` in generic code reads the right slot without inlining.
  inline given classField: [T] => (c: ClassFields[T])
    => (Elem[c.AsTuple, PositionIndex[Names[c.AsTuple]]] =:= Vec3) => Pos3d[T] =
    fromFunction[T](t =>
      ClassFields.read[T, Vec3](t, constValue[PositionIndex[Names[c.AsTuple]]]),
    )

  def fromFunction[T](f: js.Function1[T, Vec3]): Pos3d[T] =
    new Pos3d[T]:
      extension (t: T) def pos: Vec3 = f(t)

  def atIndex[T](idx: Int): Pos3d[T] =
    new Pos3d[T]:
      extension (t: T)
        def pos: Vec3 =
          t.asInstanceOf[Product].productElement(idx).asInstanceOf[Vec3]

/** Index of the field `position` within a named tuple's names. Stuck, so a
  * compile error, for a tuple without that field.
  */
type PositionIndex[N <: Tuple] <: Int = N match
  case "position" *: _ => 0
  case _ *: rest       => S[PositionIndex[rest]]

// geometry types

/** An infinite plane `normal · p = d`, used to clip/split polygons
  * ([[Triangle.splitByPlane]] / [[Quad.splitByPlane]]) and as a mirror plane
  * for reflections. `signedDist` is positive on the normal's side; `flip`
  * reverses the facing. `signedDist` and [[reflectionMat]] assume a **unit**
  * `normal` — the [[Plane.fromPointNormal]] / [[Plane.fromPoints]] factories
  * normalize for you.
  */
class Plane(val normal: Vec3, val d: Double):
  def signedDist(p: Vec3): Double = normal.dot(p) - d
  def flip: Plane = Plane(-normal, -d)

  /** Reflection matrix across this plane (assumes a unit `normal`): reflects a
    * point `p` to `p - 2·(n·p - d)·n`. Column-major, matching the `Mat4 * Vec4`
    * convention. For the ground plane `y = 0` it reduces to
    * `Mat4.fromScale(1, -1, 1)`.
    */
  def reflectionMat: Mat4 =
    val a = normal.x
    val b = normal.y
    val c = normal.z
    Mat4(
      1.0 - 2.0 * a * a,
      -2.0 * a * b,
      -2.0 * a * c,
      0.0,
      -2.0 * a * b,
      1.0 - 2.0 * b * b,
      -2.0 * b * c,
      0.0,
      -2.0 * a * c,
      -2.0 * b * c,
      1.0 - 2.0 * c * c,
      0.0,
      2.0 * a * d,
      2.0 * b * d,
      2.0 * c * d,
      1.0,
    )

object Plane:
  // The normal would lose its length.
  given NoLerp[Plane]()

  /** The ground plane `y = 0`, normal `(0, 1, 0)`. The default mirror plane. */
  val ground: Plane = Plane(Vec3(0.0, 1.0, 0.0), 0.0)

  /** Plane through point `p` with the given `normal` (normalized here). */
  def fromPointNormal(p: Vec3, normal: Vec3): Plane =
    val n = normal.normalize
    Plane(n, n.dot(p))

  /** Plane through three points; normal is `(b - a) × (c - a)` normalized
    * (right-hand rule), `d = normal · a`. The same front as a [[Triangle]] of
    * these points: seen from there, they run counterclockwise.
    */
  def fromPoints(a: Vec3, b: Vec3, c: Vec3): Plane =
    val n = (b - a).cross(c - a).normalize
    Plane(n, n.dot(a))

// float equality helpers

private inline val ROUNDING = 10000.0
private inline val DELTA = 1.0 / ROUNDING

// Where the border between two key steps lies. Calculated points must not sit on
// it, or a rounding error separates them. With 0 that happens at decimals (0.1),
// with 0.5 at halves of halves (1 / 32). The golden section is far from both.
private inline val KEY_OFFSET = 0.382

private inline def keyStep(d: Double): Double =
  (d * ROUNDING + KEY_OFFSET).floor

/** A key for finding points by position in a `Dict`, as [[Mesh]] does for faces
  * that share one. Coordinates count in steps of 0.0001, so the same point
  * calculated in two ways gets the same key, unless it lies right on the border
  * between two steps. To compare two points, use [[approxEq]]: close points can
  * have different keys.
  */
def posKey(v: Vec3): String =
  s"${keyStep(v.x)},${keyStep(v.y)},${keyStep(v.z)}"

// math extensions

extension (v: Vec3)
  /** Whether every coordinate differs by less than 0.0001. */
  def approxEq(w: Vec3): Boolean =
    (v.x - w.x).abs < DELTA &&
      (v.y - w.y).abs < DELTA &&
      (v.z - w.z).abs < DELTA
  def onPlane(p: Plane): Boolean = p.signedDist(v).abs < DELTA
  def inFront(p: Plane): Boolean = p.signedDist(v) > DELTA
  def behind(p: Plane): Boolean = p.signedDist(v) < -DELTA
