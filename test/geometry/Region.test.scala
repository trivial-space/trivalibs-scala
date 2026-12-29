package trivalibs.graphics.geometry

import munit.FunSuite
import trivalibs.graphics.math.cpu.*
import trivalibs.graphics.math.cpu.given
import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given

class RegionTest extends FunSuite:

  val Margin = 0.5

  def at(p: Vec2, x: Double, y: Double, eps: Double = 1e-9)(using
      munit.Location,
  ): Unit =
    assertEqualsDouble(p.x, x, eps)
    assertEqualsDouble(p.y, y, eps)

  /** Reproducible random numbers in `[0, 1)`. */
  class Rnd(var seed: Double):
    def next(): Double =
      seed = (seed * 16807.0) % 2147483647.0
      seed / 2147483647.0
    def in(lo: Double, hi: Double): Double = lo + (hi - lo) * next()
    def point(half: Double): Vec2 = Vec2(in(-half, half), in(-half, half))

  def reverse[T](p: Polygon[T]): Polygon[T] =
    val out = Arr[T]()
    val ps = p.vertices
    var i = ps.length - 1
    while i >= 0 do
      out.push(ps(i))
      i -= 1
    Polygon(out)

  //   (0,4) ── (2,4)
  //     │        │
  //     │      (2,2) ── (4,2)
  //     │                 │
  //   (0,0) ─────────── (4,0)
  val l = Polygon(
    Vec2(0.0, 0.0),
    Vec2(4.0, 0.0),
    Vec2(4.0, 2.0),
    Vec2(2.0, 2.0),
    Vec2(2.0, 4.0),
    Vec2(0.0, 4.0),
  )
  val u = Polygon(
    Vec2(0.0, 0.0),
    Vec2(6.0, 0.0),
    Vec2(6.0, 6.0),
    Vec2(4.0, 6.0),
    Vec2(4.0, 2.0),
    Vec2(2.0, 2.0),
    Vec2(2.0, 6.0),
    Vec2(0.0, 6.0),
  )
  val box = Quad.rectFromCenter(Vec2(5.0, 5.0), Vec2(10.0, 10.0))
  val core = Quad.rectFromCenter(Vec2(5.0, 5.0), Vec2(2.0, 2.0))
  val hexagon = Polygon.regular(Vec2(0.0, 0.0), 4.0, 6)

  val regions: Arr[Region[Vec2]] = Arr(
    l.inside,
    l.outside,
    reverse(l).inside,
    reverse(l).outside,
    u.inside,
    reverse(u).outside,
    box.inside,
    core.outside,
    hexagon.inside,
    reverse(hexagon).inside,
  )

  // --------------------------------------------------------------------------
  // the side
  // --------------------------------------------------------------------------

  test("the side holds for both orders of the points"):
    val a = Vec2(1.0, 1.0)
    val b = Vec2(3.0, 3.0)
    for o <- Arr(l, reverse(l)) do
      assert(o.inside.contains(a))
      assert(!o.inside.contains(b))
      assert(!o.outside.contains(a))
      assert(o.outside.contains(b))

  test("inside and outside are short for Region(outline, side)"):
    assertEquals(l.inside.side, Side.Inside)
    assertEquals(l.outside.side, Side.Outside)
    assert(l.inside.outline.vertices eq l.vertices)

  test("the normal of every edge points into the region"):
    regions.foreach: r =>
      r.edges.foreach: e =>
        val mid = e.at(0.5)
        assert(r.contains(mid + e.normal * 0.01))
        assert(!r.contains(mid - e.normal * 0.01))

  test("edge i is always between point i and the next one"):
    regions.foreach: r =>
      val ps = r.outline.vertices
      val es = r.edges
      assertEquals(es.length, ps.length)
      var i = 0
      while i < es.length do
        val p = ps(i)
        val next = ps((i + 1) % ps.length)
        val e = es(i)
        assert((e.a eq p) && (e.b eq next) || (e.a eq next) && (e.b eq p))
        i += 1

  test("invert: exactly the other points, same edges, opposite normals"):
    val rnd = Rnd(1.0)
    regions.foreach: r =>
      val inv = r.invert
      assert(inv.side != r.side)
      assert(inv.outline.vertices eq r.outline.vertices)
      var i = 0
      while i < 500 do
        val p = rnd.point(8.0)
        assert(inv.contains(p) != r.contains(p))
        i += 1
      // On a corner and on an edge too, a point belongs to one of the two.
      r.outline.vertices.foreach(p => assert(inv.contains(p) != r.contains(p)))
      r.edges.foreach: e =>
        assert(inv.contains(e.at(0.5)) != r.contains(e.at(0.5)))
      i = 0
      while i < r.edges.length do
        val a = r.edges(i)
        val b = inv.edges(i)
        assert((a.a eq b.b) && (a.b eq b.a))
        at(a.normal + b.normal, 0.0, 0.0)
        assert(!(r.isOuterCorner(i) && inv.isOuterCorner(i)))
        assert(r.isOuterCorner(i) || inv.isOuterCorner(i))
        i += 1

  test("region.map moved, turned and mirrored: keeps the side"):
    val c = 0.6
    val s = 0.8
    val changes: Arr[Vec2 => Vec2] = Arr(
      p => p + Vec2(3.0, -2.0),
      p => Vec2(p.x * c - p.y * s, p.x * s + p.y * c),
      p => Vec2(-p.x, p.y),
    )
    val rnd = Rnd(2.0)
    changes.foreach: f =>
      regions.foreach: r =>
        val m = r.map(f)
        assertEquals(m.side, r.side)
        m.edges.foreach: e =>
          assert(m.contains(e.at(0.5) + e.normal * 0.01))
          assert(!m.contains(e.at(0.5) - e.normal * 0.01))
        var i = 0
        while i < 200 do
          val p = rnd.point(8.0)
          assertEquals(m.contains(f(p)), r.contains(p))
          i += 1
        i = 0
        while i < r.outline.vertices.length do
          assertEquals(m.isOuterCorner(i), r.isOuterCorner(i))
          i += 1

  test("a region is flat"):
    val frame = Frame(Vec3.zero, Vec3.X, Vec3.Y)
    val room = l.inside
    at(room.map(p => p).outline(1), 4.0, 0.0)
    assertEquals(compileErrors("room.outline.map(frame.at)"), "")
    assert(compileErrors("room.map(frame.at)").nonEmpty)
    assert(compileErrors("l.map(frame.at).inside").nonEmpty)
    assert(
      compileErrors("Region(l.map(frame.at), Side.Inside)").nonEmpty,
    )

  test("a plan takes regions, not polygons"):
    assertEquals(
      compileErrors("val p: Arr[Region[Vec2]] = Arr(l.inside, core.outside)"),
      "",
    )
    assert(
      compileErrors("val p: Arr[Region[Vec2]] = Arr(l.inside, core)").nonEmpty,
    )
    assert(compileErrors("Arr(l.inside).edges").nonEmpty)
    assert(compileErrors("Arr(l.inside).invert").nonEmpty)

  test("vertices with more fields"):
    val r = l.map(p => (position = p, id = p.x)).inside
    assert(r.contains(Vec2(1.0, 1.0)))
    assertEqualsDouble(r.edges(0).b.id, 4.0, 0.0)
    val plan = Arr(r)
    at(plan.keepInside(Vec2(0.1, 1.0), Margin), 0.5, 1.0)

  // --------------------------------------------------------------------------
  // corners
  // --------------------------------------------------------------------------

  def outerCorners(r: Region[Vec2]): String =
    val out = Arr[String]()
    var i = 0
    while i < r.outline.vertices.length do
      val p = r.outline(i)
      if r.isOuterCorner(i) then out.push(s"${p.x},${p.y}")
      i += 1
    out.join(" ")

  test("outer corners: none in a rectangle, one in an L"):
    assertEquals(outerCorners(box.inside), "")
    assertEquals(outerCorners(hexagon.inside), "")
    assertEquals(outerCorners(l.inside), "2,2")
    assertEquals(outerCorners(reverse(l).inside), "2,2")
    assertEquals(outerCorners(l.map(p => Vec2(-p.x, p.y)).inside), "-2,2")

  test("outer corners: all around a core"):
    assertEquals(outerCorners(core.outside).split(" ").length, 4)
    assertEquals(outerCorners(reverse(core).outside).split(" ").length, 4)

  // --------------------------------------------------------------------------
  // closest, contains
  // --------------------------------------------------------------------------

  test("closest"):
    val c = box.inside.closest(Vec2(1.0, 4.0))
    at(c.point, 0.0, 4.0)
    assertEqualsDouble(c.distance, 1.0, 1e-12)
    val corner = box.outside.closest(Vec2(13.0, 14.0))
    at(corner.point, 10.0, 10.0)
    assertEqualsDouble(corner.distance, 5.0, 1e-12)

  test("closest agrees with sampling every edge"):
    val rnd = Rnd(3.0)
    var i = 0
    while i < 200 do
      val p = rnd.point(6.0)
      var best = Double.PositiveInfinity
      l.inside.edges.foreach: e =>
        var k = 0
        while k <= 400 do
          best = best.min(e.at(k / 400.0).distance(p))
          k += 1
      val c = l.inside.closest(p)
      assert(c.distance <= best + 1e-12)
      assert(c.distance > best - 0.02)
      assertEqualsDouble(c.point.distance(p), c.distance, 1e-12)
      i += 1

  test("repeated points do no harm"):
    val doubled =
      Polygon(box(0), box(0), box(1), box(2), box(2), box(3), box(0))
    val r = doubled.inside
    assert(r.contains(Vec2(5.0, 5.0)))
    at(r.closest(Vec2(-3.0, 14.0)).point, 0.0, 10.0)
    at(r.keepInside(Vec2(0.0, 5.0), Margin), 0.5, 5.0)
    assertEquals(r.clipLine(Vec2(5.0, 5.0), Vec2(1.0, 0.0)).length, 1)

  // --------------------------------------------------------------------------
  // several regions
  // --------------------------------------------------------------------------

  test("a plan is what all regions have in common"):
    val plan = Arr(box.inside, core.outside)
    assert(plan.contains(Vec2(2.0, 2.0)), "in the room")
    assert(!plan.contains(Vec2(5.0, 5.0)), "in the core")
    assert(!plan.contains(Vec2(-1.0, 5.0)), "outside")
    val c = plan.closest(Vec2(3.5, 5.0))
    at(c.point, 4.0, 5.0)
    assertEqualsDouble(c.distance, 0.5, 1e-12)

  test("outlines that touch, cross, overlap and stick out"):
    // reaches through the left wall, one crosses it, one touches the right wall
    val through = Quad.rectFromCenterLine(Vec2(-2.0, 5.0), Vec2(4.0, 5.0), 1.0)
    val across = Quad.rectFromCenterLine(Vec2(3.0, 2.0), Vec2(3.0, 8.0), 1.0)
    val touching = Quad.rectFromCenter(Vec2(9.0, 5.0), Vec2(2.0, 2.0))
    val plan =
      Arr(box.inside, through.outside, across.outside, touching.outside)
    assert(!plan.contains(Vec2(3.0, 5.0)), "where two blocks overlap")
    assert(!plan.contains(Vec2(1.0, 5.0)))
    assert(!plan.contains(Vec2(-1.0, 5.0)), "sticks out, still not the room")
    assert(!plan.contains(Vec2(9.0, 5.0)))
    assert(plan.contains(Vec2(6.0, 5.0)))
    val parts = plan.clipLine(Vec2(0.0, 5.0), Vec2(1.0, 0.0))
    assertEquals(parts.length, 1)
    at(parts(0).a, 4.0, 5.0)
    at(parts(0).b, 8.0, 5.0)

  test("the nearest edge of a point in the plan is never a hidden one"):
    val rnd = Rnd(4.0)
    var plans = 0
    var points = 0
    while plans < 400 do
      val plan = Arr(box.inside)
      var k = 0
      while k < 3 do
        val a = Vec2(rnd.in(-1.0, 11.0), rnd.in(-1.0, 11.0))
        val b = Vec2(rnd.in(-1.0, 11.0), rnd.in(-1.0, 11.0))
        plan.push(Quad.rectFromCenterLine(a, b, rnd.in(0.2, 3.0)).outside)
        k += 1
      k = 0
      while k < 25 do
        val p = Vec2(rnd.in(0.0, 10.0), rnd.in(0.0, 10.0))
        if plan.contains(p) then
          points += 1
          // Everything on the way to the nearest point still is in the plan.
          val q = plan.closest(p).point
          assert(plan.contains(p.mix(q, 0.999999)))
        k += 1
      plans += 1
    assert(points > 1000)

  test("bounds of a plan: what its inside outlines share"):
    val b = Arr(box.inside, core.outside).bounds
    at(b.min, 0.0, 0.0)
    at(b.max, 10.0, 10.0)
    val other = Quad.rectFromCenter(Vec2(9.0, 5.0), Vec2(6.0, 4.0))
    val shared = Arr(box.inside, other.inside).bounds
    at(shared.min, 6.0, 3.0)
    at(shared.max, 10.0, 7.0)

  test("bounds of regions that have nothing in common is an error"):
    val far = Quad.rectFromCenter(Vec2(30.0, 5.0), Vec2(4.0, 4.0))
    val above = Quad.rectFromCenter(Vec2(5.0, 30.0), Vec2(4.0, 4.0))
    val touching = Quad.rectFromCenter(Vec2(12.0, 5.0), Vec2(4.0, 4.0))
    intercept[Throwable](Arr(box.inside, far.inside).bounds)
    intercept[Throwable](Arr(box.inside, above.inside).bounds)
    intercept[Throwable](Arr(box.inside, touching.inside).bounds)

  test("bounds of open space is an error"):
    intercept[Throwable](Arr(core.outside).bounds)
    intercept[Throwable](Arr[Region[Vec2]]().bounds)

  // --------------------------------------------------------------------------
  // clipLine, hatchLines
  // --------------------------------------------------------------------------

  test("a line across the notch of a U has two parts, in the line's order"):
    val parts = u.inside.clipLine(Vec2(0.0, 4.0), Vec2(1.0, 0.0))
    assertEquals(parts.length, 2)
    at(parts(0).a, 0.0, 4.0)
    at(parts(0).b, 2.0, 4.0)
    at(parts(1).a, 4.0, 4.0)
    at(parts(1).b, 6.0, 4.0)
    val back = u.inside.clipLine(Vec2(0.0, 4.0), Vec2(-3.0, 0.0))
    at(back(0).a, 6.0, 4.0)
    at(back(1).b, 0.0, 4.0)

  test("a line that misses has no parts"):
    assertEquals(l.inside.clipLine(Vec2(0.0, 9.0), Vec2(1.0, 0.0)).length, 0)

  test("parts without an end are left out"):
    val open = Arr(
      Quad.rectFromCenter(Vec2(0.0, 0.0), Vec2(1.0, 1.0)).outside,
      Quad.rectFromCenter(Vec2(5.0, 0.0), Vec2(1.0, 1.0)).outside,
    )
    val parts = open.clipLine(Vec2(0.0, 0.0), Vec2(1.0, 0.0))
    assertEquals(parts.length, 1)
    at(parts(0).a, 0.5, 0.0)
    at(parts(0).b, 4.5, 0.0)
    assertEquals(core.outside.clipLine(core(0), Vec2(1.0, 0.0)).length, 0)

  test("a line that only touches a corner stays in one piece"):
    val diamond = Polygon.regular(Vec2(5.0, 5.0), 1.0, 4)
    val plan = Arr(box.inside, diamond.outside)
    val above = plan.clipLine(Vec2(0.0, 6.0), Vec2(1.0, 0.0))
    val below = plan.clipLine(Vec2(0.0, 4.0), Vec2(1.0, 0.0))
    assertEquals(above.length, 1)
    assertEquals(below.length, 1)
    assertEqualsDouble(above(0).length, 10.0, 1e-9)
    assertEqualsDouble(below(0).length, 10.0, 1e-9)

  test("a line along an edge agrees with contains, in both directions"):
    val dirs = Arr(
      Vec2(1.0, 0.0),
      Vec2(-1.0, 0.0),
      Vec2(0.0, 1.0),
      Vec2(0.0, -1.0),
    )
    regions.foreach: r =>
      r.outline.vertices.foreach: v =>
        dirs.foreach: d =>
          val parts = r.clipLine(v, d)
          parts.foreach: s =>
            assert(r.contains(s.at(0.37)), s"at ${v.x},${v.y}")

  test("clipLine agrees with contains on random lines"):
    val rnd = Rnd(5.0)
    val plan = Arr(
      u.inside,
      Quad.rectFromCenterLine(Vec2(-1.0, 1.0), Vec2(4.0, 3.0), 0.6).outside,
      Quad.rectFromCenterLine(Vec2(5.0, 1.0), Vec2(5.0, 9.0), 0.4).outside,
    )
    var i = 0
    while i < 500 do
      val o = Vec2(rnd.in(0.0, 6.0), rnd.in(0.0, 6.0))
      val angle = rnd.in(0.0, 6.28)
      val d = Vec2(angle.cos, angle.sin)
      val parts = plan.clipLine(o, d * rnd.in(0.1, 5.0))
      var k = 0
      while k < 40 do
        val t = rnd.in(-9.0, 9.0)
        var covered = false
        var nearEnd = false
        parts.foreach: s =>
          val from = (s.a - o).dot(d)
          val to = (s.b - o).dot(d)
          if t > from && t < to then covered = true
          if (t - from).abs < 1e-6 || (t - to).abs < 1e-6 then nearEnd = true
        if !nearEnd then assertEquals(covered, plan.contains(o + d * t))
        k += 1
      i += 1

  test("hatchLines: spacing, and one line through the given point"):
    val lines =
      box.inside.hatchLines(Vec2(2.0, 0.0), 3.0, through = Vec2(77.0, 5.5))
    // to the left of +x is +y
    assertEquals(lines.length, 3)
    at(lines(0).a, 0.0, 2.5)
    at(lines(1).a, 0.0, 5.5)
    at(lines(2).a, 0.0, 8.5)
    at(lines(2).b, 10.0, 8.5)

  test("hatchLines: a line is split by a core"):
    val plan = Arr(box.inside, core.outside)
    val lines = plan.hatchLines(Vec2(1.0, 0.0), 1.0, Vec2(0.0, 0.5))
    // 10 lines, the two at 4.5 and 5.5 meet the core
    assertEquals(lines.length, 12)
    lines.foreach(s => assert(plan.contains(s.at(0.5))))

  test("hatchLines at any angle: parallel, evenly spaced, in the region"):
    val dir = Vec2(0.5, 0.75.sqrt)
    val lines = hexagon.inside.hatchLines(dir, 0.5, Vec2(0.0, 0.0))
    assert(lines.length > 10)
    var i = 0
    while i < lines.length do
      at(lines(i).direction, dir.x, dir.y)
      assert(hexagon.inside.contains(lines(i).at(0.5)))
      val offset = lines(i).a.dot(dir.perp) / 0.5
      assertEqualsDouble(offset, offset.round, 1e-9)
      i += 1

  test("hatchLines without spacing is an error, not an endless loop"):
    intercept[Throwable](
      box.inside.hatchLines(Vec2(1.0, 0.0), 0.0, Vec2(0.0, 0.0)),
    )

  // --------------------------------------------------------------------------
  // keepInside
  // --------------------------------------------------------------------------

  val room = box.inside

  test("a point far enough inside is not moved, and never the same object"):
    val p = Vec2(5.0, 5.0)
    val out = room.keepInside(p, Margin)
    assertEquals((out.x, out.y), (5.0, 5.0))
    assert(!(out eq p))

  test("at a wall it stops at the margin and slides along it"):
    at(room.keepInside(Vec2(0.1, 5.0), Margin), 0.5, 5.0)
    at(room.keepInside(Vec2(0.2, 6.3), Margin), 0.5, 6.3)

  test("a corner needs the second pass, a third one changes nothing"):
    val once = room.keepInside(Vec2(0.05, 0.05), Margin)
    assert(room.closest(once).distance >= Margin - 1e-9)
    val again = room.keepInside(once, Margin)
    at(again, once.x, once.y, 1e-12)

  test("a point outside or exactly on an edge is brought back in"):
    at(room.keepInside(Vec2(-5.0, 5.0), Margin), 0.5, 5.0)
    at(room.keepInside(Vec2(0.0, 5.0), Margin), 0.5, 5.0)
    at(room.keepInside(Vec2(10.0, 5.0), Margin), 9.5, 5.0)

  val bigL = l.map(_ * 2.5)

  def lap(r: Region[Vec2], off: Double): Unit =
    r.edges.foreach: e =>
      var t = 0.0
      while t <= 1.0 do
        val out = r.keepInside(e.at(t) + e.normal * off, Margin)
        assert(r.contains(out), s"left the region at $t")
        assert(r.closest(out).distance >= Margin - 1e-9, s"too close at $t")
        t += 0.05

  test("a lap along every edge keeps the margin, corners included"):
    lap(bigL.inside, 0.01)
    lap(reverse(bigL).inside, 0.01)
    lap(hexagon.inside, 0.01)

  test("the L's outer corner holds the margin from every side"):
    val r = bigL.inside
    Arr(
      Vec2(4.95, 4.95),
      Vec2(4.8, 4.9),
      Vec2(4.9, 4.8),
      Vec2(4.6, 4.6),
      Vec2(5.1, 5.1),
    ).foreach: p =>
      val out = r.keepInside(p, Margin)
      assert(r.contains(out))
      assert(r.closest(out).distance >= Margin - 1e-9)

  val slab = Quad.rectFromCenter(Vec2(0.0, 0.0), Vec2(12.0, 0.4))

  test("around an object: open space is left alone"):
    at(slab.outside.keepInside(Vec2(0.0, 30.0), Margin), 0.0, 30.0)

  test("around an object: the margin on both sides, and out of it"):
    val r = slab.outside
    at(r.keepInside(Vec2(0.0, 0.25), Margin), 0.0, 0.7)
    at(r.keepInside(Vec2(2.4, 0.3), Margin), 2.4, 0.7)
    at(r.keepInside(Vec2(0.0, -0.25), Margin), 0.0, -0.7)
    val out = r.keepInside(Vec2(0.0, 0.05), Margin)
    assert(r.contains(out))
    assert(r.closest(out).distance >= Margin - 1e-9)
    lap(r, 0.05)

  test("staying out of a region is its invert"):
    val p = Vec2(0.0, 0.25)
    val a = slab.inside.invert.keepInside(p, Margin)
    val b = slab.outside.keepInside(p, Margin)
    at(a, b.x, b.y, 0.0)

  test("a plan keeps the point in the room and away from the core"):
    val plan = Arr(box.inside, core.outside)
    at(plan.keepInside(Vec2(3.8, 5.0), Margin), 3.5, 5.0)
    at(plan.keepInside(Vec2(0.2, 5.0), Margin), 0.5, 5.0)
    val out = plan.keepInside(Vec2(4.1, 5.0), Margin)
    assert(plan.contains(out))
    assert(plan.closest(out).distance >= Margin - 1e-9)

  test("the wedge between two objects needs the second pass"):
    val ell = Arr(
      Quad.rectFromCenter(Vec2(2.0, 0.5), Vec2(4.0, 1.0)).outside,
      Quad.rectFromCenter(Vec2(0.5, 2.0), Vec2(1.0, 4.0)).outside,
    )
    val out = ell.keepInside(Vec2(1.05, 1.05), Margin)
    assert(ell.closest(out).distance >= Margin - 1e-9)

  test("an empty list holds nothing back"):
    val none = Arr[Region[Vec2]]()
    assert(none.contains(Vec2(1.0, 1.0)))
    at(none.keepInside(Vec2(1.0, 1.0), Margin), 1.0, 1.0)
    assertEquals(none.closest(Vec2(1.0, 1.0)).distance, Double.PositiveInfinity)
