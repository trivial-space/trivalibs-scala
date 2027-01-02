# A geometry library in trivalibs, under the rooms

**Status: done, 2026-12-29.** Archived, not updated anymore. How to use and
extend the library is in [geometry.md](../../docs/guide/geometry.md), what may
come later in [independent-todos.md](../independent-todos.md).

One polygon family, built directly in trivalibs. The plan was written in the
sketch repo that uses trivalibs. The other plans it names
(`gallery-api-plan.md`, `room-passages-plan.md`, …), `src/utils/room/`,
`test/room/` and the sketches are there. "Today" means before this plan.

| Step (see _Steps_)                                         | Status           |
| ---------------------------------------------------------- | ---------------- |
| 1 types, regions, 2D builders, `docs/guide/geometry.md`    | done, 2026-12-29 |
| 2 face lists without a `Mesh`                              | done, 2026-12-29 |
| 3 the order of the points, `flip`, `flipVertical`, `quads` | done, 2026-12-29 |
| 4 guide complete, line in `trivalibs/CLAUDE.md`            | done, 2026-12-29 |

What was found and decided on the way is in the _Dev log_ at the end.

## Goal

The room code contains plain geometry that has nothing to do with rooms:
rectangles, segments, distances, clipping. This becomes a consistent library in
trivalibs, on top of its math types.

- **It reads like a DSL.** Complex models are built from simple primitives, in a
  chain of operations with principled names. The code describes the model.
- **Placement is visible.** A name says which point is anchored
  (`rectFromCenter`), and there are no defaults for position or size.
- **Plain data, type classes, extensions.** Types only hold data, operations are
  extensions. This is the default for all library design, see
  `trivalibs/CLAUDE.md`, _Conventions_.
- **Correct before compatible.** A mistake in the model is fixed where it is,
  not worked around. Breaking changes are fine.

### Scope: small, but built to last

**This plan builds only what `gallery-api-plan.md` uses.** What another plan
needs is described and built there. Everything else that came up is listed
roughly in _Later_. What is built now follows the rules here completely, so the
later parts can be added without changing it.

Exceptions, decided in the review, because they complete the types and cost
almost nothing: `region.invert`, `region.map`, and turning a face with `flip`,
`flipVertical` and `startAt`.

### Goals beyond this plan

1. **Seamless integration with the painter.** What the library builds goes into
   a `Form` without conversion, with any vertex type.
2. **One model for several uses:** building meshes, tracing rays, and physics,
   such as collisions. See _One geometry for all uses_.
3. **Distant: the same concepts in shaders.** See _One name on both sides_.

## Where it lives

`trivalibs/src/graphics/geometry/`, next to `Quad` and `Triangle`. They become
subtypes of `Polygon`, which is only possible in the same file.

- It does not import the `Painter`. Its results are quads and triangles, which
  trivalibs already turns into geometry for a `Form`.
- It knows no room words: no wall, floor, room side or height above ground.

## Living documentation

`trivalibs/docs/guide/geometry.md`, kept current in the same change as the code.

One document in two parts. The rooms guide links to it and explains only what is
about rooms.

**Using it:** the types and the operations by topic, each with a short example.
What exists in trivalibs already is part of it. Only what exists is described.

**Extending it:** the design guidelines. This plan is archived after the last
step, the guide stays, so every later addition starts from there. Only what
helps to decide about something new is a guideline. How the existing types work
is not: that is in the first part and in the doc comments.

| Guideline                                                                                                                                                                                                                                   | From                                  |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------- |
| the goals, and what the library is not: no painter, no room words                                                                                                                                                                           | _Goal_, _Where it lives_              |
| both ways of thinking are supported: the intuitive one, with operations named after what one would do with a real shape (`flipVertical`), and the precise one, by index (`startAt(2)`). The intuitive ones are composed of the precise ones | _Turning a face_                      |
| few primitives, everything else is composed of them                                                                                                                                                                                         | _What is built now_                   |
| an operation belongs to the type that knows enough to answer it, without a shortcut on another one. What depends on a side is on a region, not on a polygon                                                                                 | _What is built now_, _Regions_        |
| an operation asks a vertex only for what it needs: nothing, a 2D or a 3D position. All other fields are kept                                                                                                                                | _The vertex decides what is possible_ |
| an operation returns the most specific type that is still true; a shared name means the same in 2D and 3D                                                                                                                                   | _Rules for names and results_         |
| a builder names its anchor, has no defaults for position and size, and states which vertex is where                                                                                                                                         | _Goal_, _Building_                    |
| everything with a face in 3D follows one rule for its front; in 2D the order of the points never decides a side                                                                                                                             | _The order of the points_             |
| geometry collects vectors instead of using them up, so every new function decides on which side of the line it is: `@noinline` around everything that builds geometry, `@inline` for small arithmetic, numbers instead of vectors in loops  | _Helping the linker_                  |
| the same geometry serves drawing, ray tracing and physics, so it stays plain data; a function that also exists in shaders has one name and one body per side                                                                                | _One geometry for all uses_           |

They move over as rules with their reasons, without measurements or references
to plans. The rest of this plan goes elsewhere:

| What                                                                                                                                           | Where                                                                 |
| ---------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------- |
| how a polygon relates to its array, what a region stores, the stable index of the edges, what a list of regions means, `keepInside` in corners | first part of the guide, doc comments                                 |
| how the linker replaces values and why it gives up, for any code                                                                               | `trivalibs/CLAUDE.md`, _Inlining has a budget_; the guide links to it |
| _Later_                                                                                                                                        | `trivalibs/documents/independent-todos.md`                            |

`trivalibs/CLAUDE.md` gets one line: read the second part before adding to the
library, and update it in the same change.

---

## The types

| Type                     | What it is                                                            |
| ------------------------ | --------------------------------------------------------------------- |
| `Segment[T]`             | two vertices, `a` and `b`                                             |
| `Polygon[T]`             | any number of vertices, a closed outline                              |
| `Triangle[T]`, `Quad[T]` | subtypes of `Polygon[T]`, with 3 and 4 vertices                       |
| `Region[T]`              | flat: everything on one side of an outline                            |
| `Arr[Region[T]]`         | what several regions have in common; a plain list, no type of its own |
| `Frame`                  | flat coordinates in space: an origin and two axes                     |

`T` is the vertex, as in `Quad` today: a vector, or a named tuple with more
fields.

The example of each type below shows all operations this plan builds for it.

### `Segment`: a line between two points

```scala
val segment = Segment(a, b)

segment.a         // the vertices, of any type
segment.b
segment.length    // the rest needs a 2D position
segment.direction // from a to b, with length 1
segment.normal    // points to the left of the way from a to b, with length 1
segment.at(0.5)   // the point in the middle; 0 is a, 1 is b

v.perp            // new on Vec2: turned 90° to the left, (-y, x)
v.cross(w)        // positive if w points to the left of v
```

### A polygon and its array

```scala
opaque type Polygon[T] = Arr[T] // no `<: Arr[T]`
opaque type Quad[T] <: Polygon[T] = Arr[T]

val outline = Polygon(points) // an existing Arr[Vec2]
outline(2)                    // the vertex at index 2
outline.map(f)                // a Polygon again; a Quad stays a Quad
outline.startAt(1)            // the same outline, vertex 1 is the new vertex 0
outline.vertices              // the Arr, with everything an array can do
outline.vertices.length

// with a 2D position
outline.inside                // the region inside
outline.outside               // the region around it
outline.bounds                // (min, max), the rectangle around it

// with a 3D position
face.flip                     // turned around, the back is the front now
quad.flipVertical             // turned around, top and bottom swap
```

What `Triangle` and `Quad` can do today stays: `quad.tl`, `normal`,
`splitByPlane`, `toBufferedGeometry`, ….

- **Today `Quad` and `Triangle` are visible as arrays.** Then the array's own
  `map` and `length` win over the ones of a polygon, and `quad.push` compiles.
  Without `<: Arr[T]` the names are free, and the array is one step away.
- **It costs nothing.** `Polygon(points)` and `vertices` are only type checks.
  In the linked JS nothing is left of them, and `outline(2)` is `a[2]`.
- **So both are the same array, not a copy.** Changing `points` changes the
  outline.
- **`facesToBufferedGeometry` takes `Arr[? <: Face[T]]`** instead of arrays of
  arrays. A polygon with more than 4 points does not compile there.
- **Inside `polygon.scala` a polygon still is an array.** An extension named
  `map` that calls `map` on it calls itself, so its body is a loop. And
  `quad.toBufferedGeometry` hands over the array, not a list of faces, because
  the inlined code does not see the types there.

### What is built now

**Primitives**

| On            | Operations                                                                                                 |
| ------------- | ---------------------------------------------------------------------------------------------------------- |
| `Segment`, 2D | `length`, `direction`, `normal`, `at(t)`                                                                   |
| `Polygon`     | `polygon(i)`, `vertices`, `map`, `startAt(i)`; in 2D also `inside`, `outside`, `bounds`; in 3D also `flip` |
| `Region`      | `invert`, `map`, `edges`, `isOuterCorner(i)`, `contains`, `closest`, `clipLine`                            |
| `Arr[Region]` | `contains`, `closest`, `clipLine`, `bounds`                                                                |
| `Frame`       | `at`, `coordsOf`, `normal`                                                                                 |
| `Vec2`        | `perp`, `cross`                                                                                            |

**Composed from them**

| Operation                           | Composed of                            | On                      |
| ----------------------------------- | -------------------------------------- | ----------------------- |
| `keepInside(p, margin)`             | `contains`, `closest`                  | `Region`, `Arr[Region]` |
| `hatchLines(dir, spacing, through)` | `clipLine` for a set of parallel lines | `Region`, `Arr[Region]` |
| `flipVertical`                      | `flip`, `startAt(2)`                   | `Quad`, 3D              |

**No short forms on a polygon.** It is only an outline and has no side. `inside`
and `outside` make a region of it, and everything that depends on the side is
asked there: `polygon.inside.contains(p)`,
`polygon.outside.keepInside(p, margin)`. A region that is used more than once is
kept in a `val`.

- `closest` returns the nearest point on the outline and its distance.
- `clipLine(through, dir)` and `hatchLines` return `Arr[Segment[Vec2]]`.
  `hatchLines` puts one line through the point `through`.
- `bounds` is `(min, max)`. For a list it is the rectangle that all its `inside`
  outlines share. Without one it is an error, because the space is open. If they
  share nothing it is an error too, because the plan has no points.

### Rules for names and results

- **Present tense returns something new:** `invert`, not `inverted`, see
  `trivalibs/CLAUDE.md`, _Conventions_. Nothing in this plan mutates, so there
  are no `…Self` or `…To(out)` forms.
- **The usual names**, because a polygon is not an array to the outside, see _A
  polygon and its array_: `polygon.map`, `region.contains`.
- **An operation keeps the type if it keeps the number of points.** `quad.map`
  returns a `Quad`, so it still fits into a `Form`.
- **A shared name means the same in 2D and 3D.** What only makes sense on a flat
  drawing exists in 2D only.

### The vertex decides what is possible

`polygon(i)`, `vertices`, `map` and `startAt` work with any vertex. Everything
else needs a position:

```scala
trait Pos2d[T]:
  extension (t: T) def pos: Vec2

trait Pos3d[T]:
  extension (t: T) def pos: Vec3
```

- **A vertex has one position, 2D or 3D.** It is the vertex itself (`Vec2`,
  `Vec3`, tuples of two or three numbers) or its field named `position`. Other
  fields never count, so `(position: Vec3, uv: Vec2)` is 3D.
- **Without a position** (`Vec4`, `(uv: Vec2)`) or with mixed ones
  (`Vec2 | Vec3`), operations that need one do not compile.
- **Generic code says what it needs:** `[T: Pos2d]` or `[T: Pos3d]`.
- Today's `Position[T]` always gives a `Vec3`. It becomes `Pos3d`, everywhere in
  trivalibs (`Mesh`, `buffers.scala`, `shapes.scala`, `splitByPlane`).

### Building

```scala
Quad.rectFromCenter(center = Vec2(0.0, 0.0), size = Vec2(6.5, 9.5))
Quad.rectFromCenterLine(start = Vec2(-1.3, -1.5), end = Vec2(1.3, -1.5), width = 0.25)
Polygon.regular(center = Vec2(0.0, 0.0), radius = 5.0, corners = 6)
Polygon(Vec2(0.0, 0.0), Vec2(6.0, 0.0), …) // any outline, point by point
```

`size` is a `Vec2`, along x and along y. "Width" and "height" would be wrong
words for a floor plan.

`rectFromCenterLine` puts a rectangle around a line: `start` and `end` lie in
the middle of its two short sides, `width` is its size across the line, half on
each side.

**Every builder states which vertex is where.** The index of a vertex is what
everything else refers to: `polygon(i)`, the fields of a vertex, the triangles
of a mesh. Edges follow from it: edge `i` runs from vertex `i` to the next one,
the last edge back to vertex 0.

| Builder              | Vertex 0        | 1                | 2              | 3             |
| -------------------- | --------------- | ---------------- | -------------- | ------------- |
| every `Quad`         | top left        | bottom left      | bottom right   | top right     |
| `rectFromCenter`     | min x, max y    | min x, min y     | max x, min y   | max x, max y  |
| `rectFromCenterLine` | left of `start` | right of `start` | right of `end` | left of `end` |

- **A `Quad` always has the same four corners**, so `tl`, `bl`, `br` and `tr`
  are names for the vertices 0 to 3. In 2D, x runs to the right and y up. In 3D
  it is the view from the front.
- **`rectFromCenterLine`:** left and right are seen walking from `start` to
  `end`. Turned so that this goes to the right, it is the same picture as for
  every quad:

  ```
  0 tl ┌──────────────────────┐ 3 tr
       │                      │
  start├─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─►┤end
       │                      │
  1 bl └──────────────────────┘ 2 br
  ```

- **`Polygon.regular`:** vertex 0 lies in the direction of +x from the center,
  the next ones follow towards +y.

### `Frame`: flat coordinates in space

```scala
val frame = Frame(origin = corner, xAxis = right, yAxis = up)

frame.at(Vec2(1.2, 1.55)) // the point in space
frame.coordsOf(point)     // back to 2D
frame.normal              // xAxis × yAxis, the front
```

A frame has unit axes at a right angle, so lengths stay in meters. It is plain
data, three vectors. The library offers no ready-made ones: which axes a floor
has is decided in the gallery.

`at` takes only a `Vec2`. Fields are added in the same step:
`outline.map(p => (position = frame.at(p), uv = …))`. Taking any `Pos2d` and
returning a `Vec3` would silently drop the other fields; how it could keep them
is in _Later_.

### The order of the points

**In 2D it means nothing.** A polygon is a closed path. It has no clockwise or
counterclockwise, no inside and no normal, and no operation on it asks for them.

- **A segment has a left and a right**, simply from walking from `a` to `b`.
  `segment.normal` points to the left.
- **Inside and outside belong to a region.** It looks at the order once, so that
  its edges can face it, and gives the same answer for either order.

**In 3D it decides the front.** A flat face in space has two sides, and only
there one of them has to be the front. One rule for all of trivalibs:

> Seen from the front, the points run counterclockwise. `normal` points to the
> front.

- **It holds for everything that has a face:** `Triangle`, `Quad`, `Mesh`, every
  builder, every function that calculates normals, `Plane.fromPoints` and
  `Frame.normal`. It is also the painter's default, so `CullMode.Back` hides the
  back.
- **Builders:** a closed shape faces outwards. A builder with a `normal`
  argument faces along it.
- **The front appears in the step from 2D to 3D.** With `map(frame.at)` the face
  looks along `frame.normal` if its points run counterclockwise in the frame.
  The builders above do. For any other outline that is left to a region, see
  `region.faces(frame)` in `room-passages-plan.md`.
- **Mirroring in 3D turns the front around**, because the order stays. `flip`
  turns it back.

**Turning a face.** Handled like a sheet of paper:

```scala
quad.flip         // turned like a page: the back is the front now, top stays top
quad.flipVertical // turned over the top edge: top and bottom swap
quad.startAt(1)   // the same face and front, vertex 1 is the new vertex 0
grid.quads.map(_.flip) // a whole surface, seen from the other side
```

| Operation      | Old vertices | Front  | On                             |
| -------------- | ------------ | ------ | ------------------------------ |
| `flip`         | `3, 2, 1, 0` | turned | every polygon in 3D            |
| `flipVertical` | `1, 0, 3, 2` | turned | `Quad` in 3D                   |
| `startAt(1)`   | `1, 2, 3, 0` | stays  | every polygon, with any vertex |
| `startAt(-1)`  | `3, 0, 1, 2` | stays  | the same                       |

- **The corners keep their meaning.** After `flip` and `flipVertical`, `tl` is
  the top left corner as seen from the new front.
- **`flipVertical` exists only on a `Quad`**, because only a quad has a top and
  a bottom.
- **`startAt` is not called `rotate`:** in the math types and in `Transform`
  that turns something in space.
- **There is no `flip` in 2D**, because there is no front. The other side of an
  outline is `region.invert`.
- **All fields move with their vertex.** So a texture is mirrored after a flip,
  as if seen through glass. To make it readable, `uv` is changed with `map`. A
  `normal` stored as a field is not turned either.
- **A quad that is not flat may change its shape.** It is drawn as two triangles
  that meet between vertex 0 and 2. `flip`, `flipVertical` and `startAt(1)` move
  that line to the other two corners. `flip.startAt(3)` keeps it, which matters
  for the back of a terrain.
- **The index of the edges changes**, so a region is built afterwards.

**Where trivalibs stands.** The rule exists, but only as a comment in
`polygon.scala`. `Triangle`, `Quad`, `Box`, `sphereMesh`, `splitByPlane`,
`Plane.fromPoints` and the painter follow it. This does not, or not clearly:

| Today                                                                                                                       | Change                                                                                                                                                                                                |
| --------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `Mesh.map` copies the stored normals, also if the function turns the faces. A quad turned from +z to +x keeps the normal +z | it does not copy them; they are calculated again when needed                                                                                                                                          |
| `Mesh.addFace(face, normal)` and `addFaces(faces, normal)` accept any normal, also one that contradicts the points          | stays as it is, a shortcut that saves the calculation if the normal is already known. The doc comment adds: it has to be the normal of the front, for `addFaces` of every face, and it is not checked |
| `Grid.ccwQuads` and `cwQuads` promise a front, but it depends on how the grid was filled                                    | only `quads`. Its doc comment says: seen from the front, columns run to the right and rows down. The other side is `grid.quads.map(_.flip)`; `cwQuads` was `flip.startAt(3)`, and nothing uses it     |
| the doc comments of `Quad` and `Triangle` speak of a front for any vertex                                                   | only for a 3D position; in 2D they name the corners                                                                                                                                                   |
| `normalOf` in `line2d.scala` points to the right, `segment.normal` to the left                                              | written as `-dir.perp`, with a name that says "right"; the result stays the same                                                                                                                      |

### Regions: one side of an outline

```scala
class Region[T](
    val outline: Polygon[T], // the polygon itself, not a copy
    val side: Side,          // Side.Inside, Side.Outside
    // walking along the outline, the region is on the left
    private[geometry] val onLeft: Boolean,
)

val room = outline.inside     // short for Region(outline, Side.Inside)
val aroundCore = core.outside // everything around the core

aroundCore.contains(p)                 // true around the core, false in it
aroundCore.closest(p)                  // nearest point on the outline, and its distance
aroundCore.keepInside(p, margin = 0.5) // stays around the core
aroundCore.edges                       // all face away from the core
aroundCore.isOuterCorner(0)            // true: the core's corner sticks out
aroundCore.invert                      // the core itself, the same as core.inside
aroundCore.map(_ + offset)             // everything around the moved core

room.clipLine(through, dir)            // the parts of a line that lie in the room
room.hatchLines(dir, spacing, through) // the same for many parallel lines
```

- **Everything a region offers refers to its side.**
- **The side is always written down, and it cannot be wrong.** It holds for
  points in either order, also after mirroring. Where a region is needed, a
  plain polygon does not compile.
- **The facing is decided once**, when the region is built:
  `Region(outline, side)` walks the outline once to see how its points run, and
  remembers only whether the region is on the left of that path. This is
  internal, from the outside there is only `side`. `invert` changes both without
  walking again.
- **`edges` builds the segments when it is called**, with `a` and `b` swapped if
  the region is on the right. That happens while building walls. `isOuterCorner`
  uses the same information.
- **What runs every frame creates no segments.** `contains` and `closest` read
  the points directly and do not need the facing. `keepInside` needs it only for
  a point outside the region or exactly on an edge: it is moved along the normal
  of the nearest edge.
- **Nothing has to be kept in sync if points are moved in place**, because the
  region refers to the outline. Only reversing or mirroring it in place would
  make the region wrong; `map` is the way to do that.
- **`region.map(f)` is `Region(outline.map(f), side)`.** The side stays, and the
  new outline is walked again, so a mirrored region is right too. A whole plan
  is moved with `plan.map(_.map(_ + offset))`. The result needs a 2D position.
- **The points are never reordered.** Edge `i` always runs between point `i` and
  the next one, exactly as written. So walls and the art on them can be
  addressed by index. If a room and its core are written in the same order, wall
  `i` of the core faces wall `i` of the room.
- **`edges` face the region:** `edge.normal` points into it. For that, `a` and
  `b` of an edge may be swapped, never its index. `normal` is `direction.perp`,
  `(-y, x)`.
- **`invert` is the other side of the same outline.** The points and the index
  of every edge stay, the edges face the other way. Every point belongs to
  exactly one of the two regions. So staying out of a region is
  `region.invert.keepInside(p, margin)`, without going back to the polygon.
- **What is left and right is not decided here.** It depends on the side from
  which one looks at the plane. The gallery decides it for walls.
- **`region.isOuterCorner(i)`** tells whether the corner at point `i` sticks out
  into the region, like the corner of a column. There the region covers more
  than 180° around the point. A rectangular room has none, an L-shaped one has
  one, and around a rectangular core all four are outer corners. For the
  inverted region it is the other way round. The gallery needs it because such
  corners fade differently from the corners of a room.
- **It is asked per region**, because only there the neighbors of an edge are
  known. For the same reason a list has no `edges`.
- **Flat only.** In space there is no inside without a side to look from.
  `Region(…)` needs a `Pos2d`. An outline moves to 3D as a polygon:
  `region.outline.map(frame.at)`.

**This keeps what was decided for the room code**
(`done/grid-ceiling-rooms-plan.md`, _CPU side_;
`done/room-templates-implementation.md`, _What A7 settled_; scaladoc of `Ring`
in `src/utils/room/Plan.scala`):

| Decided then                                                                  | Here                                                                                             |
| ----------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------ |
| the side is stored, and absolute, whichever way the points run                | the same; `Facing` becomes `Side`, because it says where the region is                           |
| the order of the points only decides the index of the walls, never the side   | the same; facing walls of an O-shaped room share an index                                        |
| edges come from closed rings only, never from a loose list                    | operations take regions, not edges                                                               |
| outer and inner corners are recognized while a ring is still a ring           | `isOuterCorner` on a region                                                                      |
| `confine` and `clearOf` are complements, not one function with a switch       | **changed:** only `keepInside`; the region already says which side, so there is still no switch  |
| a point belongs to the plan if a ray crosses its edges an odd number of times | **changed:** it has to be in every region, see _Several regions_, so that partitions may overlap |
| it is called `Ring`                                                           | **changed:** a ring is only the line, a region is the side of it                                 |

### Several regions

A floor plan is a list, `Arr[Region[T]]`. **It means what all its regions have
in common:** a point belongs to it if every region contains it.

```scala
val plan = Arr(outline.inside, core.outside) // in the room and not in the core
val walkable = plan.concat(Arr(partition.outside))
val open = Arr(columnA.outside, columnB.outside) // open space with two columns

plan.contains(p)                       // in every region
plan.closest(p)                        // nearest point on any outline, and its distance
plan.keepInside(p, margin = 0.5)       // in the room and away from the core
plan.clipLine(through, dir)            // the parts of a line that lie in the plan
plan.hatchLines(dir, spacing, through) // the same for many parallel lines
plan.bounds                            // (min, max) of the room
```

- **The outlines have no restrictions.** They may touch, overlap, cross, or
  stick out of each other.
- **`closest` is right for every point of the plan.** Hidden parts of an edge
  lie outside the plan, so a visible edge is always nearer.
- **A list has no `invert`.** Its opposite is every point that is missing from
  _at least one_ region, and a list cannot say that. Inverting each region gives
  something else: what is outside all of them. `closest` would not help either:
  outside the plan, the nearest edge can be a hidden one.
- **To stay away from several objects**, list their `outside` regions and use
  `keepInside`.
- **Two separate rooms are two plans**, because they have nothing in common.
  Connected rooms become one outline, see `room-passages-plan.md`.
- **Where two outlines cross, there is no corner point.** Whatever depends on
  corners, such as an edge fade, does not notice it. If that matters, the
  outline is drawn with the corner.

### `keepInside` in corners

It works like today's `confine`: move the point away from the nearest edge,
twice. That is cheap, and it runs every frame.

- **Exact in corners of 90° and more.**
- **Not exact in sharper ones:** in a corner of 60° the margin gets smaller, in
  one of 30° the point can end up outside. This was tested with points that
  start anywhere near the outline. A camera moves in small steps from a valid
  place.
- The doc comment says so. No room today has such a corner in its outline. An
  exact version is listed in _Later_.

---

## What goes where

| Today in the room code            | In the library                                                                                   |
| --------------------------------- | ------------------------------------------------------------------------------------------------ |
| `Ring.rect`                       | `Quad.rectFromCenterLine`, `Quad.rectFromCenter`                                                 |
| points of the hexagon             | `Polygon.regular`                                                                                |
| `Ring`, `Facing`                  | `Region`, `Side`; heights belong to the gallery                                                  |
| `Footprint`, `Boundary`           | `Arr[Region]`                                                                                    |
| `Edge`                            | `Segment` with `normal`, and `region.isOuterCorner(i)`                                           |
| `perp`                            | `v.perp`, `v.cross(w)` in the math types                                                         |
| `signedArea2`                     | internal: only building a region needs it                                                        |
| `nearest`, `contains`, `clipLine` | `closest`, `contains`, `clipLine`                                                                |
| `confine`, `clearOf`              | `keepInside` of an `inside` or `outside` region; the gallery adds versions for a camera position |
| `familyBeams`, the line part      | `hatchLines`                                                                                     |
| `Wall.quad`, `Wall.pointAt`       | `Frame`, and `Quad.fromDimensionsCenter` with a tangent                                          |
| `planeQuad`                       | `Quad.fromDimensionsCenter`                                                                      |
| `form(faces)` in every template   | `facesToBufferedGeometryWithNormal`                                                              |

**Stays above the library:** everything with a height, a material or a look:
walls, beams, atlases, edge fades, hung art. That is `gallery-api-plan.md`.
`perimeterRing` stays in `columns`. The distances for shaders (`edgeDist`,
`signedEdgeDist`) are built in the gallery for now, see _Later_.

---

## Face lists without a `Mesh`

This takes over the to-do _Face-list geometry with face normals, without a
`Mesh`_ from `trivalibs/documents/independent-todos.md`, completely.

**Problem.** Rooms are lists of faces. To get face normals, they are wrapped in
a `Mesh` today, which looks up every corner to find shared positions. Nothing
uses the result. `facesToBufferedGeometry(faces)` skips the `Mesh`, but cannot
write normals.

**Change in trivalibs**

- A second function, `facesToBufferedGeometryWithNormal(faces)`: the same, plus
  a `normal` per vertex, calculated from the corners of each face. The vertex
  type needs a 3D position.
- A separate function instead of a flag, because the result has a different
  vertex type.
- The data is the same as from `MeshBufferType.FaceVerticesWithFaceNormal`.
- **Docs:** face lists become the default for plain faces. `Mesh` is for shared
  positions: smooth normals, compact vertices, `map` / `flatMap`, sections. This
  concerns the comments in `buffers.scala`,
  `docs/guide/sketch-authoring-guide.md` and
  `docs/skills/write-sketch/SKILL.md`.
- The boxes in `examples/geometry3d_scene` use the new function.

**Every `Mesh(faces)` around a plain list is replaced**, not only in the rooms.
Sketches on the room library lose it when they move to the gallery library, the
others afterwards (`gallery-api-plan.md`, _Steps_):

| Layout            | Where                                                                                         |
| ----------------- | --------------------------------------------------------------------------------------------- |
| with face normals | the four templates, `columns` (2×), `gradients`, `canvases`, `base`, `texture-bake`           |
| without normals   | `Hanging`, `columns` (painting), `PillarsPng.node.scala`, `canvases` (pieces), `grid-ceiling` |

The comment in `Bake.scala` that recommends a `Mesh` changes too. Afterwards the
to-do moves to _Completed_ in trivalibs. `FaceWriter`, the to-do after it, is
not part of this plan.

---

## Later

Roughly noted, not designed. Each is built when something needs it, in the plan
that needs it.

| Addition                                                                                                | What is known already                                                                                                                                                                                | Waits for                                |
| ------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------- |
| a polygon divided into triangles, faces of a region in a frame, `Lerp` for vertices with several fields | in `room-passages-plan.md`. Until then a polygon with more than 4 points cannot go into a `Form`                                                                                                     | passages                                 |
| `normal` for any polygon in 3D, `edges` for any polygon                                                 | `normal` follows _The order of the points_. `edges` of a polygon only follow the path and face nothing                                                                                               | faces that are not built in place        |
| operations for 2D and 3D: center, perimeter, 3D `bounds`                                                | one body per dimension; a `transparent inline` extension picks one, as in `graphics/lib`. "Center" has to say of what: the points or the area                                                        | a model that needs them                  |
| nearest point on a surface in 3D                                                                        | not the same as `closest` on an outline, so it needs its own name                                                                                                                                    | physics                                  |
| `signedDist(p)` for regions, on the CPU and in shaders                                                  | positive inside, like `Plane.signedDist` on the front side; for a list the smallest value. Then `edgeDist` and `signedEdgeDist` move here                                                            | a second use besides the gallery         |
| `clip(segment)` for regions and lists                                                                   | the parts of a line with a start and an end. Always complete, also in open space, where `clipLine` leaves out the parts without an end. Start and end are two more limits on the walk along the line | a line in open space                     |
| an exact `keepInside` for sharp corners                                                                 | only calculated where the two passes were not enough, so the usual case costs the same                                                                                                               | such a corner, or physics                |
| 2D builders with a vertex function (`uv`), like the 3D ones                                             | then also one naming scheme for both                                                                                                                                                                 | flat drawings                            |
| `rectFromDiagonal(min, max)`                                                                            |                                                                                                                                                                                                      | a use                                    |
| `clean`: without repeated points and points on a straight side                                          | never called automatically                                                                                                                                                                           | generated or imported outlines           |
| the methods of `Plane` as extensions                                                                    | to follow the conventions                                                                                                                                                                            | the next change to `Plane`               |
| `frame.at` for any 2D vertex, keeping its other fields                                                  | see below                                                                                                                                                                                            | outlines whose vertices have more fields |

**`frame.at` for any 2D vertex.** The type class knows the 3D version of its
vertex, so `quad.map(frame.at)` turns a `Quad[(position: Vec2, uv: Vec2)]` into
a `Quad[(position: Vec3, uv: Vec2)]`:

```scala
trait Pos2d[T]:
  type In3d // the same vertex with a 3D position
  extension (t: T)
    def pos: Vec2
    def withPos(p: Vec3): In3d

def at[T](v: T)(using t: Pos2d[T]): t.In3d
```

- **A prototype works**, with a type class of its own next to `Pos2d`: the
  result type is inferred, also in generic code, and names and order of the
  fields stay. A 3D vertex or one without a position does not compile.
- **`In3d` has to be a type member.** As a second type parameter, `Pos2d[T, R]`,
  it is inferred as `Nothing` in `quad.map(frame.at)`.
- **It copies the tuple of every vertex**, with one case per number of fields.
  Fine for building geometry, not for per-frame code. More fields than there are
  cases must not compile.
- **It breaks nothing:** `frame.at(Vec2)` still returns a `Vec3`.

---

## Helping the linker: `@noinline` and `@inline`

The Scala.js linker tries to replace every `Vec2`, tuple and `Arr` literal by
plain local variables. If the value has to exist after all, because it is stored
or returned, the linker rolls back and starts that part again. After 256
rollbacks in one method it gives up: the whole method is linked without these
optimizations. That method is often the one large setup function of a sketch. A
function with a vector, tuple or lambda as argument is inlined into its caller
and spends the caller's rollbacks, unless it is `@noinline`. trivalibs' polygon
builders are marked for this reason (`polygon.scala`).

**Geometry is the typical case.** In most code a `Vec2` or `Vec3` is used up at
once and disappears. Here most of them end up in a polygon, a region or a mesh,
so they have to exist. Where such code is inlined, it only spends the caller's
rollbacks.

So one question decides for every function here: **is the result kept, or used
up at once?**

| Kind of function                                                | Annotation  | Which ones                                                                                                                |
| --------------------------------------------------------------- | ----------- | ------------------------------------------------------------------------------------------------------------------------- |
| builds something that is kept                                   | `@noinline` | the builders, `map`, `flip`, `flipVertical`, `startAt`, `inside`, `outside`, `invert`, `bounds`, `clipLine`, `hatchLines` |
| small arithmetic, result used at once, or only a change of type | `@inline`   | `Polygon(points)`, `vertices`, `polygon(i)`, `perp`, `cross`, `frame.at`, the operations of `Segment`                     |
| loops over many elements                                        | `@noinline` | `closest`, `contains`, `keepInside`. One call costs little, a copy at every call site is only size                        |

- **The boundary goes around the whole builder**, not only around the innermost
  `Quad(…)`. Otherwise its arithmetic is still copied into the caller.
- **`@inline` is not `inline`.** `@inline` is a request to the linker and costs
  no compile time. Scala's `inline` copies the code during compilation and is
  only for what needs it, such as vertex layouts.
- **Inside loops, remember numbers, not vectors.** A `Vec2` in a `var` that is
  replaced on the way is created as an object in every round. Keep the index and
  the position `t`, and build the point once at the end.
- **`Segment` is a class, not a trait.** With a trait, every `s.a` in a loop
  becomes a method call; with a class it is a plain field.

**Checked** in a `full` link, wrapping with numbers, the rest with `Vec2`:

- `Polygon(Polygon(a).vertices).vertices` links to `return a`, and a loop over
  `polygon(i)` to the same loop as over the array.
- Without the annotation, three calls of a rectangle builder copy its whole body
  into the caller three times. With it, the caller contains three calls.
- `closest` with the best point in a `Vec2` variable was the slowest version on
  Node. With numbers it was about 1.5 times as fast. On Bun the difference was
  smaller.
- Trait or class: the class was about 1.3 times as fast on Node, but up to 1.25
  times slower on Bun. The emitted code is simpler with the class.
- All versions are in the range of today's `nearest`: 0.1 to 0.4 µs for 24
  edges. For one camera per frame this does not matter, for physics with many
  objects it would.

**Not checked: the cost of reading a position.** It is one more call per vertex,
and today's instance for vectors creates a copy each time. Step 1 measures this
first. Instances for `Vec2` and `Vec3` that return the vertex itself would avoid
the copy; then no operation may change the vector it reads.

---

## One geometry for all uses

> The same geometry can be drawn, traced by rays and used for physics. It is
> built once, and no use needs a model of its own.

So the model is a list of faces made of plain data, numbers and vectors. It
becomes a render buffer or the input of a ray tracer only at the end, and
nothing on the way depends on which of them it will be.

### One name on both sides

- **The same formula for CPU and shader is possible**, written with single
  numbers. But a shader expression is text, and every reuse of a value repeats
  its text. The shared distance to a segment came out about twelve times as long
  as the hand-written one.
- **Vector operators exist on both sides, with the same names**, but each side
  has its own. A call like `a + b * t` reads the same for `Vec2` and `Vec2Expr`.
  A function that is generic over both can only use what is in `Vec2BaseG`: `x`,
  `y`, `dot`, `length`, `distance`. The operators come from separate traits:
  `Vec2ImmutableOps` and `Vec2MutableOps` for the CPU vectors,
  `Vec2ImmutableOpsG` for the shader vectors.

So the library follows trivalibs' noise: **one name, one body per side, and a
test for both.** `signedDist` will be the first case.

---

## What the prototypes showed

**The types**, against trivalibs' real vectors:

- `Quad` as a subtype of `Polygon` compiles, shared operations work on both, and
  `quad.map` stays a `Quad`.
- With `Polygon` opaque and not an array, the geometry tests pass and all
  sketches compile without a change. `quad.push`, `quad.length` and a polygon
  with 5 points in a face list do not compile. `contains` on a region and on a
  list of regions is the one of the region, not the array's.
- 2D or 3D was decided correctly for `Vec2`, `Vec3`, a tuple of two numbers, and
  named tuples with a 2D or a 3D `position`. `Vec4`, `(uv: Vec2)`, `Vec2 | Vec3`
  and an unbounded `T` got neither.
- A plain polygon in a list of regions, and a region in 3D, do not compile.
- `rectFromCenter` and `rectFromCenterLine` have the vertices in the order
  stated above. For a room with a core, wall `i` faces wall `i`.
- Outer corners are right for an L in both orders and mirrored, and for a core.

**The operations**, on an L-shape in both windings, a hexagon and a room with a
rotated partition:

- `closest`, `contains` and `hatchLines` give the same results as today's code:
  80,000 random points, 48 beam grids.
- `Quad.fromDimensionsCenter` gives exactly today's walls, corners and `uv`.
- **Several regions:** in 200,000 random plans each, for one outline with three
  obstacles, obstacles only, and two crossing outlines, the nearest edge of a
  point in the plan was never a hidden one.

## Steps

Only trivalibs changes here. No sketch is touched, and all of them still compile
after every step. The room code follows in `gallery-api-plan.md`, whose _Steps_
give the order across all plans.

| #   | Step                                                                                                                                                          | Check                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |
| --- | ------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 1   | `Pos2d`, `Pos3d`, everything in _What is built now_ except turning a face, `docs/guide/geometry.md` with both parts. First the cost of reading a position     | unit tests, also for what must not compile; plans with outlines that touch, cross and stick out; the tests of `test/room/` for rings, corners, `confine` and `clipLine` carried over; the position of every vertex of every builder; the index of every edge for both orders of the points; `invert`: contains exactly the other points, same edge index, opposite normals; `region.map` moved, turned and mirrored: keeps the side, edges face the region, to 3D it does not compile; in a `full` link with `smallestmodules`, wrapping and `vertices` leave nothing, builders stay calls and loops create no objects per round |
| 2   | _Face lists without a `Mesh`_: the function, its docs and example                                                                                             | the same data as through a `Mesh`, for quads, triangles and both mixed; `bun run check` and `bun run test`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| 3   | _The order of the points_: the changes in its table, `flip`, `flipVertical` and `startAt`, the rule in `geometry.md`, the example and guides use `grid.quads` | one test per builder and per function that returns faces: `normal` points to the front, for `Box` and `sphereMesh` outwards; `Mesh.map` with a turned face; the vertices and the front after `flip`, `flipVertical` and `startAt`, also with a negative index; `flip` twice gives the same face; all examples look the same with `CullMode.Back`                                                                                                                                                                                                                                                                                 |
| 4   | Docs: `geometry.md` complete, one line in `trivalibs/CLAUDE.md`                                                                                               | snippets compile; everything in the two tables of _Living documentation_ is where it belongs, so nothing is lost when this plan is archived                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |

## Relation to other plans

- **`gallery-api-plan.md`** builds on this: rooms, surfaces, beams, hung art.
- **`room-passages-plan.md`** builds on this and adds what it needs. A wall with
  a door is an `Arr[Region]`, so its own quad operations need another look.
- **`view-dependent-arris-plan.md`** comes after the gallery plan, which builds
  on this.
- **`form-attributes-plan.md`** is independent.

---

## Dev log

### Step 1, 2026-12-29

**Where it is:** `polygon.scala` (polygon, 2D builders), `region.scala`,
`segment.scala`, `frame.scala`, `Pos2d` / `Pos3d` in `package.scala`, `perp` and
`cross` in `math/vec2.scala`. Tests: `Positions`, `Outline` and `Region` in
`trivalibs/test/geometry/`.

**The cost of reading a position**, measured first, nearest edge of 24, ns per
call, with several vertex types in one program:

| Instance for `Vec2`                               | Node | Bun |
| ------------------------------------------------- | ---- | --- |
| plain array access, for comparison                | 102  | 135 |
| a copy, both ends read per edge (like `Position`) | 125  | 532 |
| the vector itself, both ends read per edge        | 150  | 263 |
| a copy, every vertex read once                    | 114  | 308 |
| **the vector itself, every vertex read once**     | 128  | 170 |

So the instances for `Vec2` and `Vec3` return the vector itself, and every loop
keeps the last vertex as numbers. The rule that follows, never change a vector
that was read, is in the guide and in the doc comments.

**Decided while building**

- **`clipLine` walks along the line and counts the regions it is in**, instead
  of testing the middle of every part like today. A line exactly through a
  corner or along an edge has a defined result, and it agrees with `contains`.
- **A line that only touches an outline stays in one piece.** Today's code
  splits it there. Apart from that the results are the same.
- **Parts of a line without an end are left out**, as around an object in the
  open, because a segment cannot hold them. The plan did not say; confirmed
  afterwards. An error instead would also take away the parts between two
  objects. It is in the doc comment and the guide.
- **`bounds` of `inside` regions that share nothing is an error**, not a
  rectangle with `min` larger than `max`.
- **`hatchLines` with a spacing of 0 is an error**, it would never end.
- **`Polygon(a, b, …)` takes 3 to 12 points**, more go through an `Arr`. Varargs
  would pull in the Scala collections.
- **`perp` and `cross` are CPU only for now.** No shader needs them yet.
- **`Position` is gone**, without an alias.

**Checked**

- All tests of trivalibs, and those of `test/room/`. Four lines in
  `Raster.test.scala` read a face as an array and now use `vertices`. All
  sketches, examples and benchmarks compile without a change.
- Against today's room code, in a test that was not kept: 80,000 points for
  `closest`, `contains` and `keepInside`, 20,000 for `clearOf`, corners, normals
  and 48 beam grids are the same.
- `full` link with `smallestmodules`: wrapping links to `return a`, a loop over
  `polygon(i)` to the same loop as over the array, builders stay calls. The only
  objects created in a loop are the segments that are returned.
- With 24 edges, `closest` takes 0.1 to 0.2 µs, `keepInside` 0.5 to 0.7 µs.
- Every snippet of the guide compiles and runs.

**For the next steps**

- The guide describes only what exists. Step 3 adds turning a face and the
  guideline about the intuitive and the precise way of thinking, whose example
  is `flipVertical`.
- `subdivideH`, `subdivideV` and `splitByPlane` do not work for named tuples,
  because they have no `Lerp`. That is the entry in _Later_; the guide says so.

### Step 2, 2026-12-29

`facesToBufferedGeometryWithNormal` is in `buffers.scala`. The face normals of a
`Mesh` are written by the same loop now, with the normals the mesh already has.

- **The data is the same as through a `Mesh`** for quads, triangles and both
  mixed, with and without fields, and for a box whose mesh got its normals from
  the box.
- **Docs:** `geometry.md`, `sketch-authoring-guide.md`, the `write-sketch` skill
  and the doc comments name lists of faces as the default.
- **The to-do in trivalibs stays open.** It now lists only the `Mesh(faces)`
  that the sketches still contain. They, and the comment in `Bake.scala`, are
  changed in steps 5 and 7 of `gallery-api-plan.md`.

### Step 3, 2026-12-29

`flip` and `flipVertical` are in `polygon.scala`, the rule and turning a face in
`geometry.md`, _The front of a face_. The tests are in
`trivalibs/test/geometry/Front.test.scala`: one per builder and per function
that returns faces.

- **All builders and functions followed the rule already.** Only the places in
  the table of _The order of the points_ had to change.
- **`box.faces` returns only the quads now**, no longer pairs of a quad and its
  normal. The plan did not have this. Every use outside the tests threw the
  normal away, `face.normal` gives the same, and a normal next to a face can
  contradict its points. Changed with it: one line in
  `sketches/tests/texture-bake`.
- **Own normals** are a field of the vertex, set with `map`, or per face given
  to a `Mesh`. So `facesToBufferedGeometryWithNormal` has no variant that takes
  them. The normal of `addFace` may be another one than that of the front, other
  than the table says; the doc comments say that it is used as it is.
- **`mesh.map(_.flip)` works** for a mesh of quads and triangles mixed.
- **`normalOf` in `line2d.scala` is `rightOf`** now.

### Step 4, 2026-12-29

- **Guidelines:** all of the first table in _Living documentation_ are in
  `geometry.md`, _Extending it_. `trivalibs/CLAUDE.md` says to read it before
  adding to the library, and the README lists the guide.
- **_Later_** is in `independent-todos.md`, _Additions to the geometry library_.
- **The examples draw the same.** Only `geometry3d_scene` and `bevel_lines_2d`
  use code that changed. Their vertex data was compared with that of trivalibs
  before this plan, together with every kind of buffer a `Mesh` makes, a list of
  faces and `splitByPlane`: 400 geometries, 610,229 numbers, all identical. A
  look at the screen was not part of this.
