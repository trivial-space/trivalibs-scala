# Solids from cells — extrude, mirror, split, inset

**Status: designed and prototyped, not scheduled.** Nothing needs it yet. The
prototype was mainly a test of the geometry library: can solids be added on top
without changing it? They can, see _What the prototype shows_. Its code is not
part of the library.

The model is [thi.ng/morphogen](https://github.com/thi-ng/morphogen), a small
Clojure library on top of thi.ng/geom. The rules it follows here are those in
[geometry.md](../docs/guide/geometry.md), _Extending it_.

## The idea

In morphogen every operation takes one solid with 8 corners and returns some of
the same kind. So the result of each operation is the input of the next one, and
a few operations are enough for complex models.

Morphogen describes a model as a tree of operations. Here it is plain code:

| morphogen                      | here                      |
| ------------------------------ | ------------------------- |
| operator `node => [node]`      | `Cell[T] => Arr[Cell[T]]` |
| tree, one child per result     | `flatMap`, or an index    |
| `nil`, a hole                  | leave the cell out        |
| `{}`, a leaf                   | keep the cell             |
| recursion helpers for the tree | functions, `iterate`      |

What gets lost: a model cannot be stored, inspected or edited as data. If that
is ever needed, a tree can be built on top of the same operations.

```scala
val ring = iterate(wedge, 5)(_.mirror(Top)) // 6 wedges, a closed hexagon
val model = ring.flatMap: c =>
  val parts = c.split(rows = 3)
  val (frame, _) = parts(1).inset(Front, 0.2) // without the core: a hole
  Arr(parts(0), parts(2), parts(1).extrude(Right, 0.25)) ++ frame
val geometry = facesToBufferedGeometryWithNormal(model.outerSides)
```

## The type

`opaque type Cell[T] = Arr[T]`: the front `tl, bl, br, tr`, then the back
corners behind them. Its six sides are `Quad[T]`, named like the faces of `Box`.

**Invariant: the front of every side points outwards, and every operation keeps
that.** Nobody has to turn faces around afterwards.

| Operation                   | Asks for           | Returns                       |
| --------------------------- | ------------------ | ----------------------------- |
| `Cell.between(back, front)` | nothing            | the cell between two quads    |
| `side(s)`, `sides`, `map`   | nothing            | `Quad[T]`, all six, `Cell[U]` |
| `split(cols, rows, slices)` | `Lerp`             | the parts                     |
| `inset(side, t)`            | `Lerp`             | four cells and the core       |
| `mirror(side)`              | `Pos3d`, `MovePos` | the neighbor behind that side |
| `extrude(side, depth)`      | `Pos3d`, `MovePos` | a new cell on that side       |
| `quad.extrude(depth)`       | `Pos3d`, `MovePos` | a cell                        |
| `quad.inset(t)`             | `Lerp`             | a smaller quad                |
| `cells.outerSides`          | `Pos3d`            | sides without a neighbor      |

- **`extrude` adds a cell**, whose `Front` is the end that grew, so
  `extrude(Front, …)` continues it. In morphogen it makes the cell itself
  longer. That is a different operation and gets its own name, `stretch`.
- **`outerSides` only finds sides that match exactly.** A side half covered by a
  smaller cell stays, hidden inside. Correct to look at, but not a closed
  surface.

### `MovePos`

`Pos3d` reads a position. `extrude` and `mirror` also have to replace it and
keep all other fields:

```scala
trait MovePos[T]:
  extension (t: T) def withPos(p: Vec3): T
```

It is derived for the same vertices as `Pos3d`: `Vec3`, named tuples and plain
classes. (Not for `Vec3Tuple`, left out in the prototype.)

## What the prototype shows

Written as an addition, with tests. All geometry tests pass, old and new.

**It fits.** No existing type or function had to change. The only additions to
existing types are `extrude` and `inset` on `Quad`.

| Part of the library        | What it had to do                                    | Result                                 |
| -------------------------- | ---------------------------------------------------- | -------------------------------------- |
| `Quad`, the front rule     | be the side of a solid                               | volume and direction right for all ops |
| derived `Lerp`             | divide cells of any vertex type                      | `uv` stays right after `split`         |
| `ClassFields.combine`      | replace one field of a class                         | enough for `MovePos`, no new macro     |
| `Frame`, `Polygon`, `Grid` | a tube along a path, or upright sides on any outline | about 20 lines, public API only        |
| face lists                 | go into a form                                       | directly, also with more fields        |

**Three weak spots:**

1. **`Box` is a second model of the same thing.** It is a class with ten fields,
   only for `Vec3`, with a method per face. With cells it would better be a
   builder that returns a `Cell`. That breaks its API, so decide it before more
   code uses `Box`.
2. **A corner is shared by three sides, so it has only one `uv`.** Fields that
   differ per side have to be set at the end, on the faces. Proposal: carry a
   `uvw: Vec3` through all operations and turn it into `uv` per side, the way
   `Box.faces(f)` works. This is a rule for the guide, not a missing feature.
3. **Mirroring means two things.** A mirrored face turns its front around (_The
   front of a face_ in the guide), a mirrored cell does not. Both are right, but
   the guide has to say it. `cell.map` with a mirroring matrix does turn the
   cell inside out.

**Also related:** `frame.at` for any 2D vertex (in
[independent-todos.md](independent-todos.md)) replaces a position too, but
changes its type from `Vec2` to `Vec3`. Design it together with `MovePos`.

**Not tested:** outlines with more than 4 points as end caps, rounding by
subdivision (Catmull-Clark), CSG, the size of the linked JS and the inlining
budget, and how it looks in the painter.

## Steps

Each one is useful without the next.

1. **`Cell` and `MovePos`** as in the prototype, plus the decision about `Box`,
   the guide section and a check of the linked output.
2. **Operations that change a cell:** `stretch`, `scaleSide`, `skew`.
3. **`sweep(profile, frames)` and `lathe`**, both returning a `Grid`. The
   prototype turns the frame as little as possible from point to point. Still
   open: sharp corners, where the tube gets thinner, and closed paths, where the
   last frame has to meet the first.
4. **`extrude` for any polygon.** The sides are a `sweep` with two frames. The
   caps wait for _A polygon divided into triangles_ in
   [independent-todos.md](independent-todos.md).
5. **Only if a model needs it:** Catmull-Clark on `Mesh`, CSG.

_Waits for:_ a sketch that needs solids.

## Open questions

- `Box`: a builder for cells, or both next to each other?
- `split` takes the number of parts, `Grid.subdivide` the number of lines added
  between two. One of them should change, or the names have to make it clear.
- Is `MovePos` its own type class, or should `Pos3d` be able to write as well?
  Separate is the proposal: most operations only read, and `Pos3d.fromFunction`
  can only read.
