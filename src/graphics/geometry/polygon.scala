package trivalibs.graphics.geometry

import trivalibs.graphics.interpolation.Lerp
import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.given
import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given
import trivalibs.utils.numbers.Tau

// The front, one rule for everything that has a face in 3D: seen from the front,
// the points run counterclockwise, and `normal` points to the front. In 2D there
// is no front.

// Inside this file a polygon, a triangle and a quad ARE arrays. The array's own
// members win over the extensions here, so an extension named like one of them
// (`map`) must not call it on a polygon: it would call itself.

/** A closed outline of any number of vertices `T`, without a repeated last one.
  * [[Triangle]] and [[Quad]] are polygons with 3 and 4 vertices.
  *
  * Edge `i` runs from vertex `i` to the next one, the last edge back to vertex
  * 0. In 2D the order of the points decides nothing else: a polygon has no
  * inside, `polygon.inside` and `polygon.outside` make a [[Region]] of it, and
  * everything that depends on a side is asked there.
  *
  * It is the array it was made from, not a copy, and `vertices` gives that array
  * back: changing one changes the other.
  *
  * In 3D the order decides the front: seen from there, the points run
  * counterclockwise.
  *
  * Ops for any `T`: `polygon(i)`, `.vertices`, `.map`, `.startAt`; with a
  * [[Pos2d]]: `.inside`, `.outside`, `.bounds`; with a [[Pos3d]]: `.flip`.
  */
opaque type Polygon[T] = Arr[T]

object Polygon:
  /** The points as an outline. The same array, not a copy. */
  @inline def apply[T](points: Arr[T]): Polygon[T] = points

  // Point by point. Concrete arities instead of varargs, see `Arr.apply`. More
  // points go through an `Arr`.
  @noinline def apply[T](a: T, b: T, c: T): Polygon[T] =
    Arr(a, b, c)

  @noinline def apply[T](a: T, b: T, c: T, d: T): Polygon[T] =
    Arr(a, b, c, d)

  @noinline def apply[T](a: T, b: T, c: T, d: T, e: T): Polygon[T] =
    Arr(a, b, c, d, e)

  @noinline def apply[T](a: T, b: T, c: T, d: T, e: T, f: T): Polygon[T] =
    Arr(a, b, c, d, e, f)

  @noinline def apply[T](
      a: T,
      b: T,
      c: T,
      d: T,
      e: T,
      f: T,
      g: T,
  ): Polygon[T] =
    Arr(a, b, c, d, e, f, g)

  @noinline def apply[T](
      a: T,
      b: T,
      c: T,
      d: T,
      e: T,
      f: T,
      g: T,
      h: T,
  ): Polygon[T] =
    Arr(a, b, c, d, e, f, g, h)

  @noinline def apply[T](
      a: T,
      b: T,
      c: T,
      d: T,
      e: T,
      f: T,
      g: T,
      h: T,
      i: T,
  ): Polygon[T] =
    Arr(a, b, c, d, e, f, g, h, i)

  @noinline def apply[T](
      a: T,
      b: T,
      c: T,
      d: T,
      e: T,
      f: T,
      g: T,
      h: T,
      i: T,
      j: T,
  ): Polygon[T] =
    Arr(a, b, c, d, e, f, g, h, i, j)

  @noinline def apply[T](
      a: T,
      b: T,
      c: T,
      d: T,
      e: T,
      f: T,
      g: T,
      h: T,
      i: T,
      j: T,
      k: T,
  ): Polygon[T] =
    Arr(a, b, c, d, e, f, g, h, i, j, k)

  @noinline def apply[T](
      a: T,
      b: T,
      c: T,
      d: T,
      e: T,
      f: T,
      g: T,
      h: T,
      i: T,
      j: T,
      k: T,
      l: T,
  ): Polygon[T] =
    Arr(a, b, c, d, e, f, g, h, i, j, k, l)

  /** A regular polygon. Vertex 0 lies in the direction of +x from the center,
    * the next ones follow towards +y. `radius` is the distance of the corners
    * from the center.
    */
  @noinline def regular(
      center: Vec2,
      radius: Double,
      corners: Int,
  ): Polygon[Vec2] =
    val out = Arr[Vec2]()
    var i = 0
    while i < corners do
      val angle = Tau * i / corners
      out.push(
        Vec2(center.x + angle.cos * radius, center.y + angle.sin * radius),
      )
      i += 1
    out

  extension [T](p: Polygon[T])
    /** The vertex at index `i`. */
    @inline def apply(i: Int): T = p.asInstanceOf[Arr[T]](i)

    /** The vertices as an array. The same array, not a copy. */
    @inline def vertices: Arr[T] = p

  extension [P[X] <: Polygon[X], T](p: P[T])
    /** Every vertex changed by `f`. The number of vertices stays, so the type
      * does too: a quad stays a quad.
      */
    @noinline def map[U](f: T => U): P[U] =
      val ps: Arr[T] = p
      val out = Arr[U]()
      var i = 0
      while i < ps.length do
        out.push(f(ps(i)))
        i += 1
      out.asInstanceOf[P[U]]

    /** The same outline, vertex `i` is the new vertex 0. `i` may be negative or
      * larger than the number of vertices, it goes around. In 3D the front
      * stays.
      */
    @noinline def startAt(i: Int): P[T] =
      val ps: Arr[T] = p
      val n = ps.length
      val out = Arr[T]()
      var k = 0
      while k < n do
        out.push(ps(((i + k) % n + n) % n))
        k += 1
      out.asInstanceOf[P[T]]

  extension [P[X] <: Polygon[X], T: Pos3d](p: P[T])
    /** The same face, turned around like a page: the back is the front now, and
      * the top of a quad stays the top. All vertices in reverse order, `3, 2, 1,
      * 0` for a quad.
      *
      * All fields move with their vertex. So a texture is mirrored, as if seen
      * through glass, and a normal stored as a field is not turned.
      *
      * A quad is drawn as two triangles that meet between vertex 0 and 2. If it
      * is not flat, turning it changes its shape, because that line moves to the
      * other two corners. `quad.flip.startAt(3)` keeps it.
      */
    @noinline def flip: P[T] =
      val ps: Arr[T] = p
      val out = Arr[T]()
      var i = ps.length - 1
      while i >= 0 do
        out.push(ps(i))
        i -= 1
      out.asInstanceOf[P[T]]

  extension [T: Pos2d](p: Polygon[T])
    /** The region inside this outline. */
    @noinline def inside: Region[T] = Region(p, Side.Inside)

    /** The region around this outline. */
    @noinline def outside: Region[T] = Region(p, Side.Outside)

    /** The smallest rectangle around the outline, along x and y. */
    @noinline def bounds: (min: Vec2, max: Vec2) =
      val ps: Arr[T] = p
      var minX = Double.PositiveInfinity
      var minY = Double.PositiveInfinity
      var maxX = Double.NegativeInfinity
      var maxY = Double.NegativeInfinity
      var i = 0
      while i < ps.length do
        val v = ps(i).pos
        minX = minX.min(v.x)
        minY = minY.min(v.y)
        maxX = maxX.max(v.x)
        maxY = maxY.max(v.y)
        i += 1
      (min = Vec2(minX, minY), max = Vec2(maxX, maxY))

/** A triangle of three vertices `T`, a [[Polygon]]. With a 3D position it is a
  * [[Face]]: seen from the front, `a, b, c` run counterclockwise. Ops for any
  * `T`: `.a`/`.b`/`.c`, `.toBufferedGeometry`; with a [[Pos3d]]: `.normal`,
  * `.flip`, `.splitByPlane`.
  */
opaque type Triangle[T] <: Polygon[T] = Arr[T]

object Triangle:
  // Polygon constructors and builders (`Quad.fromDimensions`, `Box` faces, …)
  // are @noinline. The optimizer tries to replace every `Vec*`, tuple and
  // `Arr` literal by locals and rolls back when the value escapes, re-running
  // the literals nested inside it; past a fixed number of rollbacks per method
  // it links the whole method without closure inlining or scalar replacement.
  // A call with a vector, tuple or lambda argument is inlined unless
  // @noinline, and a polygon always escapes into a mesh, so inlining these
  // would only spend the caller's budget on vertex data.
  /** A triangle from three vertices. In 3D they run counterclockwise seen from
    * the front.
    */
  @noinline def apply[T](a: T, b: T, c: T): Triangle[T] = Arr(a, b, c)

  extension [T](tri: Triangle[T])
    def a: T = tri(0)
    def b: T = tri(1)
    def c: T = tri(2)

    /** This triangle alone as a [[BufferedGeometry]] (3 vertices, no index
      * buffer) — see [[facesToBufferedGeometry]]. Needs no [[Pos3d]], so
      * a `Triangle[Vec2]` works for 2D drawing.
      */
    transparent inline def toBufferedGeometry: Any =
      cornersToBufferedGeometry[T](tri)

  extension [T: Pos3d](tri: Triangle[T])
    /** The direction the front looks to, with length 1. */
    def normal: Vec3 =
      val pa = tri.a.pos
      val pb = tri.b.pos
      val pc = tri.c.pos
      val e1 = Vec3(pb.x - pa.x, pb.y - pa.y, pb.z - pa.z)
      val e2 = Vec3(pc.x - pa.x, pc.y - pa.y, pc.z - pa.z)
      e1.cross(e2).normalize

  extension [T: {Pos3d, Lerp}](tri: Triangle[T])
    // Returns 0-2 triangles (clipped away, or split into 1 or 2 triangles).
    def splitByPlane(
        plane: Plane,
    ): Arr[Triangle[T]] =
      val out = clipPolygon(tri, 3, plane)
      fanTriangulate(out)

/** A quad of four vertices `T`, a [[Polygon]]. Their order is top left, bottom
  * left, bottom right, top right: `.tl`, `.bl`, `.br`, `.tr`. With a 3D position
  * it is a [[Face]], and the corners are named as seen from its front, where
  * they run counterclockwise.
  *
  * Ops for any `T`: the four corners, `.toTriangles`, `.toBufferedGeometry`;
  * with a [[trivalibs.graphics.interpolation.Lerp]], which every vertex with
  * fields that can be interpolated has: `.subdivideH`/`.subdivideV`; with a
  * [[Pos3d]]: `.normal`, `.flip`, `.flipVertical`, and with both
  * `.splitByPlane`. Build with [[Quad.apply]], `rectFromCenter` or
  * `rectFromCenterLine` in 2D, or the `fromDimensions`/`fromCorners` helpers.
  */
opaque type Quad[T] <: Polygon[T] = Arr[T]

/** A corner index of a [[Quad]] (`TopLeft`/`BottomLeft`/`BottomRight`/`TopRight`). */
opaque type QuadCorner = Int

object QuadCorner:
  val TopLeft: QuadCorner = 0
  val BottomLeft: QuadCorner = 1
  val BottomRight: QuadCorner = 2
  val TopRight: QuadCorner = 3

object Quad:
  /** A quad from its four corners: top left, bottom left, bottom right, top
    * right. In 3D as seen from the front.
    */
  @noinline def apply[T](tl: T, bl: T, br: T, tr: T): Quad[T] =
    Arr(tl, bl, br, tr)

  /** A rectangle along x and y around `center`. `size` is measured along x and
    * along y.
    *
    * Vertices: `(min x, max y)`, `(min x, min y)`, `(max x, min y)`,
    * `(max x, max y)`.
    */
  @noinline def rectFromCenter(center: Vec2, size: Vec2): Quad[Vec2] =
    val hx = size.x * 0.5
    val hy = size.y * 0.5
    Quad(
      Vec2(center.x - hx, center.y + hy),
      Vec2(center.x - hx, center.y - hy),
      Vec2(center.x + hx, center.y - hy),
      Vec2(center.x + hx, center.y + hy),
    )

  /** A rectangle around a line, in any direction. `start` and `end` lie in the
    * middle of its two short sides, `width` is its size across the line, half on
    * each side.
    *
    * Vertices, left and right seen walking from `start` to `end`: left of
    * `start`, right of `start`, right of `end`, left of `end`.
    */
  @noinline def rectFromCenterLine(
      start: Vec2,
      end: Vec2,
      width: Double,
  ): Quad[Vec2] =
    val left = (end - start).normalize.perp * (width * 0.5)
    Quad(start + left, start - left, end - left, end + left)

  /** Dimensioned construction with the in-plane orientation **inferred** from
    * world up (swapping the reference to `-Z` when the normal is near-vertical
    * and `Y` would be degenerate). Good for floor / ceiling / wall quads, where
    * nothing about the quad picks out a direction of its own.
    *
    * When it does — a ceiling beam's soffit, an atlas band that must run along
    * the beam — use the `tangent` overload instead, which this delegates to.
    *
    * `uvAtPivot`: `(0,0)` = top-left, `(0.5,0.5)` = center, `(1,1)` =
    * bottom-right.
    */
  @noinline def fromDimensions[T](
      width: Double,
      height: Double,
      normal: Vec3,
      pivot: Vec3,
      uvAtPivot: Vec2 = Vec2(0.5, 0.5),
  )(f: (Vec3, Vec2) => T): Quad[T] =
    val n = normal.normalize
    val up = if n.y.abs > 0.999 then -Vec3.Z else Vec3.Y
    fromDimensions(width, height, n, up.cross(n), pivot, uvAtPivot)(f)

  /** Dimensioned construction with the in-plane orientation **given**:
    * `tangent` is the direction `u` runs, projected into the plane of `normal`.
    *
    * This is the primitive; the inferring overload is this one with
    * `tangent = up.cross(normal)`.
    *
    * Note the delegation also fixes a scaling bug the inferring form had while
    * it was written out separately: it used `up.cross(n)` unnormalized as its
    * `u` direction, and `|up × n|` is 1 only when the two are perpendicular. A
    * 45°-tilted normal therefore shrank the quad to 0.71 × its requested width
    * AND height. Every call site passed an axis-aligned normal, so it never
    * showed.
    */
  @noinline def fromDimensions[T](
      width: Double,
      height: Double,
      normal: Vec3,
      tangent: Vec3,
      pivot: Vec3,
      uvAtPivot: Vec2,
  )(f: (Vec3, Vec2) => T): Quad[T] =
    val n = normal.normalize
    // Gram-Schmidt: drop any component of `tangent` along `n`, so a caller may
    // pass a convenient direction without pre-projecting it.
    val uDir = (tangent - n * n.dot(tangent)).normalize
    val uVec = uDir * width
    val vVec = -(n.cross(uDir)) * height
    val tlPos = pivot - uVec * uvAtPivot.x - vVec * uvAtPivot.y
    val trPos = tlPos + uVec
    val blPos = tlPos + vVec
    val brPos = blPos + uVec
    Quad(
      f(tlPos, Vec2(0.0, 0.0)),
      f(blPos, Vec2(0.0, 1.0)),
      f(brPos, Vec2(1.0, 1.0)),
      f(trPos, Vec2(1.0, 0.0)),
    )

  /** [[fromDimensions]] with an explicit `tangent`, pivoted at the center. */
  inline def fromDimensionsCenter[T](
      w: Double,
      h: Double,
      n: Vec3,
      tangent: Vec3,
      center: Vec3,
  )(f: (Vec3, Vec2) => T): Quad[T] =
    fromDimensions(w, h, n, tangent, center, Vec2(0.5, 0.5))(f)

  inline def fromDimensionsCenter[T](
      w: Double,
      h: Double,
      n: Vec3,
      center: Vec3,
  )(f: (Vec3, Vec2) => T): Quad[T] =
    fromDimensions(w, h, n, center, Vec2(0.5, 0.5))(f)

  inline def fromDimensionsTopLeft[T](
      w: Double,
      h: Double,
      n: Vec3,
      tl: Vec3,
  )(f: (Vec3, Vec2) => T): Quad[T] =
    fromDimensions(w, h, n, tl, Vec2(0.0, 0.0))(f)

  // From 4 explicit corner positions.  Normal is readable via Quad.normal on the result.
  @noinline def fromCorners[T](
      tl: Vec3,
      bl: Vec3,
      br: Vec3,
      tr: Vec3,
  )(f: (Vec3, Vec2) => T): Quad[T] =
    Quad(
      f(tl, Vec2(0.0, 0.0)),
      f(bl, Vec2(0.0, 1.0)),
      f(br, Vec2(1.0, 1.0)),
      f(tr, Vec2(1.0, 0.0)),
    )

  // Infer missing 4th corner from 3 adjacent corners (parallelogram rule).
  // a, b, c are the three known corners in the order tl(0) bl(1) br(2) tr(3),
  // skipping the missing slot.
  @noinline def fromThreeCorners[T](
      a: Vec3,
      b: Vec3,
      c: Vec3,
      missing: QuadCorner,
  )(f: (Vec3, Vec2) => T): Quad[T] =
    import QuadCorner.*
    val (tl, bl, br, tr) = missing match
      case TopLeft     => (a + c - b, a, b, c) // a=bl b=br c=tr
      case BottomLeft  => (a, a + b - c, b, c) // a=tl b=br c=tr
      case BottomRight => (a, b, b + c - a, c) // a=tl b=bl c=tr
      case _           => (a, b, c, a + c - b) // TopRight: a=tl b=bl c=br
    fromCorners(tl, bl, br, tr)(f)

  extension [T](q: Quad[T])
    def tl: T = q(0)
    def bl: T = q(1)
    def br: T = q(2)
    def tr: T = q(3)

    def toTriangles: (Triangle[T], Triangle[T]) =
      (Triangle(q.tl, q.bl, q.br), Triangle(q.tl, q.br, q.tr))

    /** This quad alone as a [[BufferedGeometry]] (4 vertices, indexed as two
      * triangles) — see [[facesToBufferedGeometry]]. Needs no [[Pos3d]],
      * so a `Quad[Vec2]` works for 2D drawing:
      * {{{
      * painter.form(geometry = quad.toBufferedGeometry)
      * }}}
      */
    transparent inline def toBufferedGeometry: Any =
      cornersToBufferedGeometry[T](q)

  extension [T: Pos3d](q: Quad[T])
    /** The same face, turned around over its top edge: the back is the front
      * now, top and bottom swap. The old vertices `1, 0, 3, 2`, the same as
      * `flip.startAt(2)`. Fields and quads that are not flat: see
      * [[Polygon.flip]].
      */
    @noinline def flipVertical: Quad[T] =
      Quad(q.bl, q.tl, q.tr, q.br)

    /** The direction the front looks to, with length 1. */
    // Both-diagonals cross product handles non-planar quads.
    def normal: Vec3 =
      val a = q.tl.pos
      val b = q.bl.pos
      val c = q.br.pos
      val d = q.tr.pos
      val d1 = Vec3(c.x - a.x, c.y - a.y, c.z - a.z) // tl→br
      val d2 = Vec3(d.x - b.x, d.y - b.y, d.z - b.z) // bl→tr
      d1.cross(d2).normalize

  extension [T: Lerp](q: Quad[T])
    // Horizontal split: bottom half and top half.
    def subdivideH: (Quad[T], Quad[T]) =
      val ml = q.tl.lerp(q.bl, 0.5)
      val mr = q.tr.lerp(q.br, 0.5)
      (Quad(ml, q.bl, q.br, mr), Quad(q.tl, ml, mr, q.tr))

    // Vertical split: left half and right half.
    def subdivideV: (Quad[T], Quad[T]) =
      val mb = q.bl.lerp(q.br, 0.5)
      val mt = q.tl.lerp(q.tr, 0.5)
      (Quad(q.tl, q.bl, mb, mt), Quad(mt, mb, q.br, q.tr))

  extension [T: {Pos3d, Lerp}](q: Quad[T])
    // Returns 0, 1 Triangle, 1 Quad, or 1 Quad + 1 Triangle (5-vert clip output).
    def splitByPlane(
        plane: Plane,
    ): Arr[Triangle[T] | Quad[T]] =
      val out = clipPolygon(q, 4, plane)
      val n = out.length
      if n == 0 then Arr()
      else if n == 3 then Arr(Triangle(out(0), out(1), out(2)))
      else if n == 4 then Arr(Quad(out(0), out(1), out(2), out(3)))
      else
        // n == 5: fan into Quad(0..3) + Triangle(0, 3, 4)
        Arr(
          Quad(out(0), out(1), out(2), out(3)),
          Triangle(out(0), out(3), out(4)),
        )

// ---------------------------------------------------------------------------
// Shared Sutherland-Hodgman clipping core
// ---------------------------------------------------------------------------

private def clipPolygon[T: {Pos3d, Lerp}](
    verts: Arr[T],
    n: Int,
    plane: Plane,
): Arr[T] =
  val out = Arr[T]()
  var i = 0
  while i < n do
    val curr = verts(i)
    val next = verts((i + 1) % n)
    val currIn = !curr.pos.behind(plane)
    val nextIn = !next.pos.behind(plane)
    if currIn then out.push(curr)
    if currIn != nextIn then
      val dc = plane.signedDist(curr.pos)
      val dn = plane.signedDist(next.pos)
      val t = dc / (dc - dn)
      out.push(curr.lerp(next, t))
    i += 1
  out

// Fan-triangulate a convex polygon (3+ verts) — returns triangles.
private def fanTriangulate[T](out: Arr[T]): Arr[Triangle[T]] =
  val n = out.length
  if n < 3 then Arr()
  else
    val tris = Arr[Triangle[T]]()
    var i = 1
    while i < n - 1 do
      tris.push(Triangle(out(0), out(i), out(i + 1)))
      i += 1
    tris
