package trivalibs.graphics.geometry

import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.given

/** A line between two vertices, from `a` to `b`.
  *
  * With a [[Pos2d]]: `.length`, `.direction`, `.normal`, `.at(t)`.
  */
class Segment[T](val a: T, val b: T)

object Segment:
  extension [T: Pos2d](s: Segment[T])
    @inline def length: Double = s.a.pos.distance(s.b.pos)

    /** From `a` to `b`, with length 1. */
    @inline def direction: Vec2 = (s.b.pos - s.a.pos).normalize

    /** Points to the left of the way from `a` to `b`, with length 1. */
    @inline def normal: Vec2 = s.direction.perp

    /** The point at `t` along the segment: 0 is `a`, 1 is `b`. */
    @inline def at(t: Double): Vec2 = s.a.pos.mix(s.b.pos, t)
