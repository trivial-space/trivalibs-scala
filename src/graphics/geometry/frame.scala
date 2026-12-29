package trivalibs.graphics.geometry

import trivalibs.graphics.interpolation.NoLerp
import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.given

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
