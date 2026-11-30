package trivalibs.graphics.geometry

import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.Mat4
import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.given
import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given

import scala.NamedTuple.AnyNamedTuple
import scala.NamedTuple.Elem
import scala.NamedTuple.Names
import scala.compiletime.constValue
import scala.compiletime.ops.int.S
import scala.scalajs.js

// position type class and givens

/** Extracts a `Vec3` position from a vertex `T`. Given automatically for any
  * `Vec3`-like type and for any named tuple / case class with a
  * `position: Vec3` field (so `(position: Vec3, uv: Vec2)` just works).
  * Required by [[Mesh]], [[toBufferedGeometry]], and the polygon ops.
  */
trait Position[T]:
  extension (t: T) def pos: Vec3

given [V] => Vec3Base[V] => Position[V]:
  extension (v: V) def pos: Vec3 = Vec3(v.x, v.y, v.z)

// Index of the literal "position" field within a named tuple's names. The
// match stays stuck (a compile error) for tuples lacking such a field, so the
// derived given below only applies to vertex types that actually carry one.
type PositionIndex[N <: Tuple] <: Int = N match
  case "position" *: _ => 0
  case _ *: rest       => S[PositionIndex[rest]]

// Bakes the resolved field index into a runtime instance so the abstract `.pos`
// used inside `Mesh[T]` reads the right slot without per-call inlining.
private def positionAtIndex[T](idx: Int): Position[T] =
  new Position[T]:
    extension (t: T)
      def pos: Vec3 =
        t.asInstanceOf[Product].productElement(idx).asInstanceOf[Vec3]

// Generic Position for any named tuple / case class with a `position: Vec3`
// field — derives the index at the (concrete) summon site via `constValue`.
inline given [T <: AnyNamedTuple]
  => (Elem[T, PositionIndex[Names[T]]] =:= Vec3) => Position[T] =
  positionAtIndex[T](constValue[PositionIndex[Names[T]]])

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
  /** The ground plane `y = 0`, normal `(0, 1, 0)`. The default mirror plane. */
  val ground: Plane = Plane(Vec3(0.0, 1.0, 0.0), 0.0)

  /** Plane through point `p` with the given `normal` (normalized here). */
  def fromPointNormal(p: Vec3, normal: Vec3): Plane =
    val n = normal.normalize
    Plane(n, n.dot(p))

  /** Plane through three points; normal is `(b - a) × (c - a)` normalized
    * (right-hand rule), `d = normal · a`.
    */
  def fromPoints(a: Vec3, b: Vec3, c: Vec3): Plane =
    val n = (b - a).cross(c - a).normalize
    Plane(n, n.dot(a))

// float equality helpers

private inline val ROUNDING = 10000.0
private inline val DELTA = 1.0 / ROUNDING

def posKey(v: Vec3): String =
  s"${(v.x * ROUNDING).toInt},${(v.y * ROUNDING).toInt},${(v.z * ROUNDING).toInt}"

// math extensions

extension (v: Vec3)
  def approxEq(w: Vec3): Boolean =
    (v.x * ROUNDING).toInt == (w.x * ROUNDING).toInt &&
      (v.y * ROUNDING).toInt == (w.y * ROUNDING).toInt &&
      (v.z * ROUNDING).toInt == (w.z * ROUNDING).toInt
  def onPlane(p: Plane): Boolean = p.signedDist(v).abs < DELTA
  def inFront(p: Plane): Boolean = p.signedDist(v) > DELTA
  def behind(p: Plane): Boolean = p.signedDist(v) < -DELTA
