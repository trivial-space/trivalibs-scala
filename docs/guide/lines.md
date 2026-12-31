# Lines Guide

> **Work in progress.** The API of `Line` is not final. Names, parameters and
> defaults are expected to change.

`Line` is a flat line with a width that can change along the way. It is made for
brush and pen strokes: thick and thin parts, sharp turns, a texture that follows
the stroke. Everything else that is a line with a width works too, such as
curves, borders or diagrams.

It belongs to the geometry library, see [geometry.md](geometry.md), and is
packed into a `BufferedGeometry` like everything there. It is 2D only.

```scala
import trivalibs.graphics.geometry.{*, given}
import trivalibs.graphics.math.cpu.{*, given}
```

- [From points to a stroke](#from-points-to-a-stroke)
- [Building a line](#building-a-line)
- [Changing a line](#changing-a-line)
- [Packing](#packing)
- [Tight turns](#tight-turns)
- [In a shader](#in-a-shader)
- [A stroke that is still growing](#a-stroke-that-is-still-growing)

## From points to a stroke

```scala
val line = Line(20.0) // 20 wide where nothing else is given
line.add(Vec2(0.0, 0.0))
line.add(Vec2(200.0, 50.0), width = 40.0)
line.add(Vec2(300.0, 300.0), width = 10.0)

val fragments = line
  .smoothEdges(ratio = 0.25, minDist = 5.0) // round the corners
  .cleanup(0.25, 0.1, 0.1)                  // drop points that add nothing
  .splitAtAngle(Pi * 0.75)                  // cut where the line turns back

val geometries = fragments.toBufferedGeometries(smoothDepth = 2)
```

To draw them with the `Painter`, one form takes all fragments:
`painter.form(geometries = geometries)`. See the `bevel_lines_2d` example.

**`width` is always the full width**, in the units of the points. The outline
lies half of it to each side.

## Building a line

```scala
val line = Line(20.0)                  // the default width
Line.fromPoints(20.0, points)          // the same width everywhere

line.add(Vec2(0.0, 0.0))               // with the default width
line.add(Vec2(9.0, 0.0), width = 30.0)

line.verts       // all vertices
line.vertCount
line.get(0)
line.getOpt(5)   // null if there is none
line.first
line.last
line.totalLength // the sum of all segments
```

A vertex has a `pos` and a `width`, and knows the way to the next one: `len` is
the distance, `dir` the direction with length 1. The line calculates both, so
points are added with `add`, never pushed into `verts`.

**Own data per vertex**, such as the pressure of a pen, is the type `T` of a
`Line[T]`. A line without data is a `Line[Unit]`:

```scala
val pressed = Line(defaultWidth = 20.0, lenOffset = 0.0, defaultData = 1.0)
pressed.add(Vec2(0.0, 0.0), width = 20.0, data = 0.3)
pressed.last.data // 0.3
```

It is there for calculations on the CPU and is **not packed**. Where a new
vertex is calculated between two others, its data is interpolated, which needs a
`Lerp`, see [Interpolating vertices](geometry.md#interpolating-vertices).

## Changing a line

All of these return new lines and leave the old one as it is:

```scala
line.smoothEdges(ratio = 0.25, minDist = 5.0) // cut every corner into two
line.cleanup(minLenWidRatio = 0.25, widthThreshold = 0.1, angleThreshold = 0.1)
line.narrowAtTightTurns()                     // see "Tight turns"
line.splitAtAngle(Pi * 0.75)                  // several lines, cut at sharp turns

// any other change: what stands in place of each vertex, none or several
line.flatMapWithNeighbours: (prev, curr, next) => // null at the ends
  Arr(LineVertex(curr.pos, curr.width * 2.0))
```

- **`smoothEdges`** replaces a corner by two points, at `ratio` of the way to
  its neighbors. Corners next to a segment shorter than `minDist` stay. Applied
  several times, the corner gets rounder.
- **`cleanup`** drops two kinds of points. The first are too close together:
  closer than `minLenWidRatio` times the width, and at least `minLenFloor`. The
  second add nothing: direction and width are nearly the same as before and
  after. The two ends always stay.
- **`splitAtAngle`** cuts where the line turns by more than the angle. Both
  parts have the corner point. The parts know where they lie in the whole
  stroke, as `lenOffset`, so a texture runs on over the cuts.

**The order matters:** first change the shape, then `splitAtAngle`, then
`narrowAtTightTurns` on each part.

**Angles come in two forms:**

| Parameter                                              | Measures the turn as | Straight on | 90° | Back again |
| ------------------------------------------------------ | -------------------- | ----------- | --- | ---------- |
| `splitAtAngle(angleThreshold)`                         | radians              | 0           | π/2 | π          |
| `angleThreshold` elsewhere, and `smoothAngleThreshold` | `1 - cos(turn)`      | 0           | 1   | 2          |

**Some defaults are made for pixels:** `minLenFloor` of `cleanup` and
`smoothMinLength` when packing. With smaller units, such as a canvas from -1 to
1, pass own values. Otherwise `cleanup` drops too many points, and nothing is
smoothed.

## Packing

```scala
line.toBufferedGeometry()                    // one line
fragments.toBufferedGeometries()             // the parts of a stroke, one each
fragments.toBufferedGeometries(
  smoothDepth = 4,                           // how often the outline is smoothed
  smoothAngleThreshold = 0.001,              // from which turn on
  smoothMinLength = 5.0,                     // shorter segments stay as they are
  foldTreatment = FoldTreatment.ClampInner,  // see "Tight turns"
)
```

The result is a triangle strip. `smoothDepth` works on the outline, so it also
rounds the ends of the stroke. `smoothEdges` works on the line itself, before
the width is added.

`toBufferedGeometries` makes the parts fit together: they meet without a gap,
and share one length for `uv.x`. The remaining parameters of
`toBufferedGeometry` are for that, and only needed to do the same by hand.

The vertices are of type `LineAttribs`:

| Field       | What it is                                                             |
| ----------- | ---------------------------------------------------------------------- |
| `position`  | a point of the outline                                                 |
| `width`     | the full width at this point as it was built, not as it was asked for  |
| `length`    | the way along the stroke up to here, in the units of the points        |
| `uv.x`      | 0 to 1 along the whole stroke, over all parts                          |
| `localUv.x` | 0 to 1 along this part alone                                           |
| `uv.y`      | 0 on one edge, 1 on the other, 0.5 at the two tips; same for `localUv` |

`uv.y` is 0 on the right of the way, seen with y up. `toBufferedGeometries`
swaps the two sides in every second part.

## Tight turns

Where a line turns tighter than its width allows, the inner edge runs back
through the corner and covers it several times. With a transparent or textured
stroke this can be seen as spikes. There are three ways to deal with it:

|                             | The stroke             | A pattern across the stroke        |
| --------------------------- | ---------------------- | ---------------------------------- |
| nothing, the default        | overlaps in the corner | is drawn several times             |
| `line.narrowAtTightTurns()` | gets thinner           | stays complete, gets narrower      |
| `FoldTreatment.ClampInner`  | keeps its width        | keeps its scale, is cut off inside |

- **`narrowAtTightTurns` comes after `splitAtAngle`**, on each part. Before, a
  sharp corner would take away the whole width.
- **`factor`** scales the allowed width: below 1 it leaves some room, above 1 it
  allows some overlap.
- **`proximity = true`** also looks at other parts of the line that come close,
  as in a narrow V. It is a rough estimate and suppresses overlaps that may be
  wanted. It does not exist for `ClampInner`.
- **A stroke that crosses itself somewhere else** is never changed.

## In a shader

**Do not use `uv.y` directly if the width changes.** A pattern would bend in
every quad of the strip. `LineCross` calculates the exact value. It packs two
numbers in the vertex shader and takes them apart in the fragment shader:

```scala
import trivalibs.graphics.shader.lib.line.*

type Varyings = (uv: Vec2, cross: Vec2)

val shade = p.shade[LineAttribs, Varyings, EmptyTuple]: program =>
  program.vert: ctx =>
    Block(
      ctx.out.uv := ctx.in.uv,
      ctx.out.cross := LineCross.pack(ctx.in.uv.y, ctx.in.width),
      ctx.out.position := vec4(ctx.in.position, 0.0, 1.0),
    )
  program.frag: ctx =>
    ctx.out.color := vec4(ctx.in.uv.x, ctx.in.cross.lineV, 0.0, 1.0)
```

| Value              | What it is                                                         | Where the stroke gets wider                 |
| ------------------ | ------------------------------------------------------------------ | ------------------------------------------- |
| `cross.lineV`      | 0 to 1 across the stroke                                           | a pattern is stretched                      |
| `cross.lineOffset` | the distance from the center line, negative on the `uv.y = 0` side | a pattern keeps its scale, more of it shows |

`uv.x` and `localUv.x` are used as they are. `uv.x` suits a texture that runs
through the whole stroke, `localUv.x` whatever belongs to each part, such as
fading out at its ends.

## A stroke that is still growing

When a stroke is drawn step by step, its length grows, and everything that
depends on `uv.x` or `localUv.x` would slide. So the final lengths are given in
advance:

```scala
line.plannedLength = 480.0                            // of this part, for localUv.x
Arr(line).toBufferedGeometries(totalLength = 1200.0)  // of the whole stroke, for uv.x
```

Both then end where the stroke ends so far, and reach 1 when it is complete.
