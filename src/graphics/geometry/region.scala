package trivalibs.graphics.geometry

import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.given
import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given

/** On which side of its outline a [[Region]] lies. */
opaque type Side = Boolean

object Side:
  val Inside: Side = true
  val Outside: Side = false

  extension (s: Side)
    @inline private[geometry] def isInside: Boolean = s
    @inline private[geometry] def opposite: Side = !s

/** Everything on one side of an outline: a room is `outline.inside`, the space
  * around a column is `column.outside`. Flat only, the vertices need a
  * [[Pos2d]].
  *
  * **The order of the points never decides the side.** They may run in either
  * direction. They only decide the index of the edges: edge `i` runs between
  * point `i` and the next one, for both sides.
  *
  * A floor plan is a list, `Arr[Region[T]]`. It means what all its regions have
  * in common. Their outlines may touch, overlap, cross, or stick out of each
  * other. A single outline must not cross itself.
  *
  * The region refers to the outline. Moving points in place is fine; reversing
  * or mirroring them in place is not, use `map` for that.
  */
class Region[T] private[geometry] (
    /** The polygon itself, not a copy. */
    val outline: Polygon[T],
    val side: Side,
    // Walking along the outline, the region is on the left.
    private[geometry] val onLeft: Boolean,
)

object Region:
  /** The region on the given side of `outline`, in short `outline.inside` or
    * `outline.outside`. Walks the outline once to see how its points run.
    */
  @noinline def apply[T: Pos2d](outline: Polygon[T], side: Side): Region[T] =
    new Region(outline, side, isCounterclockwise(outline) == side.isInside)

  extension [T](r: Region[T])
    /** The other side of the same outline. Every point belongs to exactly one of
      * the two. The index of every edge stays, the edges face the other way.
      */
    @noinline def invert: Region[T] =
      new Region(r.outline, r.side.opposite, !r.onLeft)

    /** The region on the same side of the outline changed by `f`, which may
      * also turn or mirror it.
      */
    @noinline def map[U: Pos2d](f: T => U): Region[U] =
      Region(r.outline.map(f), r.side)

    /** One segment per edge. All face the region: `edge.normal` points into it.
      * For that, `a` and `b` may be swapped, never the index: edge `i` is always
      * the one between point `i` and the next one.
      */
    @noinline def edges: Arr[Segment[T]] =
      val ps = r.outline.vertices
      val n = ps.length
      val out = Arr[Segment[T]]()
      var i = 0
      while i < n do
        val p = ps(i)
        val next = ps(if i + 1 == n then 0 else i + 1)
        out.push(if r.onLeft then Segment(p, next) else Segment(next, p))
        i += 1
      out

  extension [T: Pos2d](r: Region[T])
    /** Whether the corner at point `i` sticks out into the region, like the
      * corner of a column: the region covers more than 180° around it. A
      * rectangular room has none, around a rectangular column all four are.
      */
    @noinline def isOuterCorner(i: Int): Boolean =
      val ps = r.outline.vertices
      val n = ps.length
      val p = ps(i).pos
      val prev = ps(if i == 0 then n - 1 else i - 1).pos
      val next = ps(if i + 1 == n then 0 else i + 1).pos
      val turn = (p - prev).cross(next - p)
      if r.onLeft then turn < 0.0 else turn > 0.0

    /** Whether `p` lies in the region. */
    @noinline def contains(p: Vec2): Boolean = containsPoint(r, p.x, p.y)

    /** The nearest point on the outline and its distance. */
    @noinline def closest(p: Vec2): (point: Vec2, distance: Double) =
      Arr(r).closest(p)

    /** `p` moved so that it keeps the distance `margin` to the outline, on the
      * region's side of it. A point that is far enough inside is not moved, one
      * that is outside is moved in.
      *
      * Moving a point against an edge step by step, it slides along that edge.
      *
      * Exact in corners of 90° and more. In sharper ones the margin gets
      * smaller, and in very sharp ones, about 30°, the point can end up outside.
      */
    @noinline def keepInside(p: Vec2, margin: Double): Vec2 =
      Arr(r).keepInside(p, margin)

    /** The parts of a line that lie in the region. The line runs through the
      * point `through` along `dir`, the parts follow each other in that
      * direction. Parts without an end, as around an object, are left out.
      */
    @noinline def clipLine(through: Vec2, dir: Vec2): Arr[Segment[Vec2]] =
      Arr(r).clipLine(through, dir)

    /** [[clipLine]] for many lines along `dir`, `spacing` apart, one of them
      * through the point `through`. They follow each other to the left of `dir`.
      */
    @noinline def hatchLines(
        dir: Vec2,
        spacing: Double,
        through: Vec2,
    ): Arr[Segment[Vec2]] =
      Arr(r).hatchLines(dir, spacing, through)

  /** What several regions have in common. */
  extension [T: Pos2d](rs: Arr[Region[T]])
    /** Whether `p` lies in every region. */
    @noinline def contains(p: Vec2): Boolean =
      containsPoint(rs, p.x, p.y)

    /** The nearest point on any outline and its distance. For a point outside
      * the regions it may lie on a part of an outline that another region hides.
      * An empty list has no nearest point, its distance is infinite.
      */
    @noinline def closest(p: Vec2): (point: Vec2, distance: Double) =
      val nearest = Nearest()
      findNearest(rs, p.x, p.y, nearest)
      (point = Vec2(nearest.x, nearest.y), distance = nearest.distance)

    /** `p` moved so that it lies in every region and keeps the distance `margin`
      * to every outline. See `region.keepInside`.
      */
    @noinline def keepInside(p: Vec2, margin: Double): Vec2 =
      val nearest = Nearest()
      var x = p.x
      var y = p.y
      // One pass only satisfies the nearest edge. In a corner the second one
      // satisfies the other edge too.
      var pass = 0
      while pass < 2 do
        findNearest(rs, x, y, nearest)
        val d = nearest.distance
        if !containsPoint(rs, x, y) || d < OnEdge then
          val nx = nearest.normalX
          val ny = nearest.normalY
          val s = margin / (nx * nx + ny * ny).sqrt
          x = nearest.x + nx * s
          y = nearest.y + ny * s
        else if d < margin then
          val s = margin / d
          x = nearest.x + (x - nearest.x) * s
          y = nearest.y + (y - nearest.y) * s
        pass += 1
      Vec2(x, y)

    /** The parts of a line that lie in every region. See `region.clipLine`. */
    @noinline def clipLine(through: Vec2, dir: Vec2): Arr[Segment[Vec2]] =
      val out = Arr[Segment[Vec2]]()
      val d = dir.normalize
      clipLineInto(rs, through.x, through.y, d.x, d.y, out)
      out

    /** [[clipLine]] for many parallel lines. See `region.hatchLines`. */
    @noinline def hatchLines(
        dir: Vec2,
        spacing: Double,
        through: Vec2,
    ): Arr[Segment[Vec2]] =
      if !(spacing > 0.0) then
        throw jsError("hatchLines: spacing must be larger than 0")
      val d = dir.normalize
      val left = d.perp
      // How far the outlines reach to both sides of the line through `through`.
      var min = Double.PositiveInfinity
      var max = Double.NegativeInfinity
      var ri = 0
      while ri < rs.length do
        val ps = rs(ri).outline.vertices
        var i = 0
        while i < ps.length do
          val offset = (ps(i).pos - through).dot(left)
          min = min.min(offset)
          max = max.max(offset)
          i += 1
        ri += 1
      val out = Arr[Segment[Vec2]]()
      var k = (min / spacing).ceil
      val last = (max / spacing).floor
      while k <= last do
        val offset = k * spacing
        clipLineInto(
          rs,
          through.x + left.x * offset,
          through.y + left.y * offset,
          d.x,
          d.y,
          out,
        )
        k += 1.0
      out

    /** The rectangle that all outlines with an inside region share. An error
      * without such a region, because the space is open then, and if they share
      * none, because then no point lies in every region.
      */
    @noinline def bounds: (min: Vec2, max: Vec2) =
      var minX = Double.NegativeInfinity
      var minY = Double.NegativeInfinity
      var maxX = Double.PositiveInfinity
      var maxY = Double.PositiveInfinity
      var found = false
      var i = 0
      while i < rs.length do
        if rs(i).side.isInside then
          val b = rs(i).outline.bounds
          minX = minX.max(b.min.x)
          minY = minY.max(b.min.y)
          maxX = maxX.min(b.max.x)
          maxY = maxY.min(b.max.y)
          found = true
        i += 1
      if !found then
        throw jsError("bounds: the space is open, no region is an inside one")
      if minX >= maxX || minY >= maxY then
        throw jsError("bounds: the regions have nothing in common")
      (min = Vec2(minX, minY), max = Vec2(maxX, maxY))

// ---------------------------------------------------------------------------
// The loops. Each reads every vertex once and keeps numbers, not vectors, so
// that a round creates no objects.
// ---------------------------------------------------------------------------

/** Below this distance, in the unit of the outline, a point counts as on it. */
private inline val OnEdge = 1e-9

/** Whether the points of a flat outline run counterclockwise, from the sign of
  * its area (the shoelace formula).
  */
@noinline private def isCounterclockwise[T: Pos2d](
    outline: Polygon[T],
): Boolean =
  val ps = outline.vertices
  val n = ps.length
  if n == 0 then return true
  val end = ps(n - 1).pos
  var ax = end.x
  var ay = end.y
  var area = 0.0
  var i = 0
  while i < n do
    val b = ps(i).pos
    val bx = b.x
    val by = b.y
    area += ax * by - bx * ay
    ax = bx
    ay = by
    i += 1
  area >= 0.0

/** Counts how often a ray from the point crosses the outline. */
@noinline private def containsPoint[T: Pos2d](
    r: Region[T],
    x: Double,
    y: Double,
): Boolean =
  val ps = r.outline.vertices
  val n = ps.length
  var inside = false
  if n > 0 then
    val end = ps(n - 1).pos
    var ax = end.x
    var ay = end.y
    var i = 0
    while i < n do
      val b = ps(i).pos
      val bx = b.x
      val by = b.y
      if (ay > y) != (by > y) && x < ax + (y - ay) / (by - ay) * (bx - ax) then
        inside = !inside
      ax = bx
      ay = by
      i += 1
  inside == r.side.isInside

@noinline private def containsPoint[T: Pos2d](
    rs: Arr[Region[T]],
    x: Double,
    y: Double,
): Boolean =
  var i = 0
  while i < rs.length do
    if !containsPoint(rs(i), x, y) then return false
    i += 1
  true

/** The nearest point on some outlines, and the normal of its edge, which faces
  * the region. The normal is as long as the edge.
  */
private final class Nearest:
  var x = 0.0
  var y = 0.0
  var distance = Double.PositiveInfinity
  var normalX = 0.0
  var normalY = 0.0

@noinline private def findNearest[T: Pos2d](
    rs: Arr[Region[T]],
    px: Double,
    py: Double,
    out: Nearest,
): Unit =
  var best = Double.PositiveInfinity
  var ri = 0
  while ri < rs.length do
    val r = rs(ri)
    val ps = r.outline.vertices
    val n = ps.length
    if n > 0 then
      val end = ps(n - 1).pos
      var ax = end.x
      var ay = end.y
      var i = 0
      while i < n do
        val b = ps(i).pos
        val bx = b.x
        val by = b.y
        val ex = bx - ax
        val ey = by - ay
        val lengthSquared = ex * ex + ey * ey
        // Two equal points make no edge.
        if lengthSquared > 0.0 then
          val t = (((px - ax) * ex + (py - ay) * ey) / lengthSquared).clamp01
          val qx = ax + ex * t
          val qy = ay + ey * t
          val d = (px - qx) * (px - qx) + (py - qy) * (py - qy)
          if d < best then
            best = d
            out.x = qx
            out.y = qy
            out.normalX = if r.onLeft then -ey else ey
            out.normalY = if r.onLeft then ex else -ex
        ax = bx
        ay = by
        i += 1
    ri += 1
  out.distance = best.sqrt

/** Adds the parts of a line that lie in every region to `out`. `(dx, dy)` must
  * have length 1.
  *
  * Walks along the line and counts the regions it is in: at every edge it
  * crosses, it enters or leaves one. An edge is crossed if its two ends are on
  * different sides of the line. A point exactly on the line counts as being on
  * one fixed side, so neither a corner nor an edge along the line is counted
  * twice or missed. It is the side that makes the line agree with `contains`.
  */
@noinline private def clipLineInto[T: Pos2d](
    rs: Arr[Region[T]],
    ox: Double,
    oy: Double,
    dx: Double,
    dy: Double,
    out: Arr[Segment[Vec2]],
): Unit =
  // The normal of the line that points to +y, or to +x for a vertical line.
  val flip = dx < 0.0 || (dx == 0.0 && dy > 0.0)
  val nx = if flip then dy else -dy
  val ny = if flip then -dx else dx
  // The crossings, sorted along the line, and for each +1 for entering a region
  // or -1 for leaving it.
  val ts = Arr[Double]()
  val steps = Arr[Int]()
  var in = 0
  var ri = 0
  while ri < rs.length do
    val r = rs(ri)
    if !r.side.isInside then in += 1
    val ps = r.outline.vertices
    val n = ps.length
    if n > 0 then
      val end = ps(n - 1).pos
      var ax = end.x
      var ay = end.y
      var aSide = (ax - ox) * nx + (ay - oy) * ny
      var i = 0
      while i < n do
        val b = ps(i).pos
        val bx = b.x
        val by = b.y
        val bSide = (bx - ox) * nx + (by - oy) * ny
        if (aSide > 0.0) != (bSide > 0.0) then
          val s = aSide / (aSide - bSide)
          val t =
            (ax + (bx - ax) * s - ox) * dx + (ay + (by - ay) * s - oy) * dy
          // `dir` points to the left of the edge, where the region is or not.
          val toLeft = (bSide > 0.0) == flip
          insertSorted(ts, steps, t, if toLeft == r.onLeft then 1 else -1)
        ax = bx
        ay = by
        aSide = bSide
        i += 1
    ri += 1
  // Walk along the line. A part that begins where the last one ended belongs to
  // it: there the line only touches an outline.
  var from = 0.0
  var to = 0.0
  var open = false
  var j = 0
  while j < ts.length - 1 do
    in += steps(j)
    val t0 = ts(j)
    val t1 = ts(j + 1)
    if in == rs.length && t1 - t0 > OnEdge then
      if open && t0 - to <= OnEdge then to = t1
      else
        if open then
          out.push(
            Segment(
              Vec2(ox + dx * from, oy + dy * from),
              Vec2(ox + dx * to, oy + dy * to),
            ),
          )
        open = true
        from = t0
        to = t1
    j += 1
  if open then
    out.push(
      Segment(
        Vec2(ox + dx * from, oy + dy * from),
        Vec2(ox + dx * to, oy + dy * to),
      ),
    )

private def insertSorted(
    ts: Arr[Double],
    steps: Arr[Int],
    t: Double,
    step: Int,
): Unit =
  ts.push(t)
  steps.push(step)
  var i = ts.length - 1
  while i > 0 && ts(i - 1) > t do
    ts(i) = ts(i - 1)
    steps(i) = steps(i - 1)
    i -= 1
  ts(i) = t
  steps(i) = step
