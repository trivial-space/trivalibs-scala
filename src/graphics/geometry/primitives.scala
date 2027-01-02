package trivalibs.graphics.geometry

import trivalibs.graphics.interpolation.NoLerp
import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.Mat4
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.given
import trivalibs.utils.numbers.NumExt.given

// Geometric objects and coordinates that a few numbers describe exactly, without
// vertices. What is built from faces is in `shapes.scala`.

// ---------------------------------------------------------------------------
// Plane
// ---------------------------------------------------------------------------

/** An infinite plane `normal · p = d`, used to clip/split polygons
  * ([[Triangle.splitByPlane]] / [[Quad.splitByPlane]]) and as a mirror plane
  * for reflections. `signedDist` is positive on the normal's side; `flip`
  * reverses the facing. `signedDist` and `reflectionMat` assume a **unit**
  * `normal` — the [[Plane.fromPointNormal]] / [[Plane.fromPoints]] factories
  * normalize for you.
  */
class Plane(val normal: Vec3, val d: Double)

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

  extension (plane: Plane)
    /** Distance of `p` from the plane, positive on the side of the normal. */
    @inline def signedDist(p: Vec3): Double = plane.normal.dot(p) - plane.d

    /** The same plane, facing the other way. */
    def flip: Plane = Plane(-plane.normal, -plane.d)

    /** Reflection matrix across this plane (assumes a unit `normal`): reflects
      * a point `p` to `p - 2·(n·p - d)·n`. Column-major, matching the
      * `Mat4 * Vec4` convention. For the ground plane `y = 0` it reduces to
      * `Mat4.fromScale(1, -1, 1)`.
      */
    def reflectionMat: Mat4 =
      val a = plane.normal.x
      val b = plane.normal.y
      val c = plane.normal.z
      val d = plane.d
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

extension (v: Vec3)
  def onPlane(p: Plane): Boolean = p.signedDist(v).abs < DELTA
  def inFront(p: Plane): Boolean = p.signedDist(v) > DELTA
  def behind(p: Plane): Boolean = p.signedDist(v) < -DELTA

// ---------------------------------------------------------------------------
// Frame
// ---------------------------------------------------------------------------

/** Flat coordinates in space: an origin and two axes. The axes must have length
  * 1 and be at a right angle, which is not checked. So lengths are the same in
  * both.
  * {{{
  * val frame = Frame(origin = corner, xAxis = right, yAxis = up)
  * val face = outline.map(frame.at)
  * }}}
  */
class Frame(val origin: Vec3, val xAxis: Vec3, val yAxis: Vec3)

object Frame:
  // The axes would lose their length and their right angle.
  given NoLerp[Frame]()

  extension (f: Frame)
    /** The point in space at the flat coordinates `p`. */
    @inline def at(p: Vec2): Vec3 =
      f.origin + f.xAxis * p.x + f.yAxis * p.y

    /** The flat coordinates of `p`. For a point off the plane, those of the
      * nearest point on it.
      */
    @inline def coordsOf(p: Vec3): Vec2 =
      val d = p - f.origin
      Vec2(d.dot(f.xAxis), d.dot(f.yAxis))

    /** The front: `xAxis × yAxis`, with length 1. */
    @inline def normal: Vec3 = f.xAxis.cross(f.yAxis)
