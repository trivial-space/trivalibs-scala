# Geometry Guide

Points, outlines, regions and faces, on top of the math types. Models are built
from simple primitives in a chain of operations. At the end they are packed into
a [`BufferedGeometry`](#packing-bufferedgeometry): all vertices and indices in
typed arrays on the CPU, ready to be drawn or used elsewhere.

- [Using it](#using-it): the types and operations by topic.
- [Extending it](#extending-it): the guidelines for every addition.

```scala
import trivalibs.graphics.geometry.{*, given}
import trivalibs.graphics.math.cpu.{*, given}
```

# Using it

| Type                     | What it is                                                   |
| ------------------------ | ------------------------------------------------------------ |
| `Segment[T]`             | two vertices, `a` and `b`                                    |
| `Polygon[T]`             | any number of vertices, a closed outline                     |
| `Triangle[T]`, `Quad[T]` | polygons with 3 and 4 vertices, the faces of a mesh          |
| `Region[T]`              | flat: everything on one side of an outline                   |
| `Arr[Region[T]]`         | what several regions have in common, e.g. a plate with holes |
| `Frame`                  | flat coordinates in space: an origin and two axes            |
| `Mesh[T]`                | faces that share positions                                   |
| `Box`, `Plane`           | a box along the axes, an endless plane                       |
| `Grid[T]`                | rows and columns of vertices, for a bent surface             |
| `Line[T]`                | a flat stroke with a width, see [lines.md](lines.md)         |
| `BufferedGeometry[A]`    | packed vertices and indices, the output                      |

All are plain data. Operations return something new and never change what they
are called on. Only a `Mesh`, a `Grid` and a `Line` can also be filled step by
step.

## Vertices

`T` is the vertex: a vector, or a named tuple or class with more fields. What a
polygon can do depends on it.

| Vertex                                                            | Position | Offers                                     |
| ----------------------------------------------------------------- | -------- | ------------------------------------------ |
| `Vec2`, a tuple of two numbers, `(position: Vec2, …)`             | 2D       | regions, lengths, `bounds`                 |
| `Vec3`, a tuple of three numbers, `(position: Vec3, …)`           | 3D       | `normal`, `Mesh`                           |
| anything else, such as `Vec4`, `(uv: Vec2)` or a mix of 2D and 3D | none     | `polygon(i)`, `vertices`, `map`, `startAt` |

Only the vertex itself or its field named `position` counts, so
`(position: Vec3, uv: Vec2)` is 3D. Code that is generic in the vertex says what
it needs, `[T: Pos2d]` or `[T: Pos3d]`:

```scala
def middle[T: Pos2d](segment: Segment[T]): Vec2 =
  (segment.a.pos + segment.b.pos) * 0.5
```

`pos` may return the vertex itself, not a copy, so it is only for reading.

### Named tuple or class

Both work everywhere, and nothing has to be declared:

```scala
type Corner = (position: Vec3, uv: Vec2)

class SurfaceVertex(val position: Vec3, val uv: Vec2, val color: Vec4)
```

| Vertex                                                                           | Take          |
| -------------------------------------------------------------------------------- | ------------- |
| built and used in one place, few fields                                          | a named tuple |
| all data of a model: many fields, built in several places, passed to other files | a class       |
| written by hand into a `VertexArray` (`allocateAttribs`)                         | a named tuple |

- **A class** takes its fields in any order,
  `SurfaceVertex(uv = …, position = …)`, and can have default values and
  methods. All parameters of its constructor have to be public fields, `val` or
  `var`.
- **A class is a vertex only until it is packed.** The result has the named
  tuple of its fields,
  `BufferedGeometry[(position: Vec3, uv: Vec2, color: Vec4)]`. Whatever reads it
  never sees the difference.
- **One geometry has one vertex type.** Quads of a class and quads of a named
  tuple are two geometries.

Where the tuple has to be written, as in the result type of a function or for an
empty `Form` of the `Painter`, write it out, or take it from the class:

```scala
import trivalibs.utils.ClassFields

object SurfaceVertex:
  val fields = summon[ClassFields[SurfaceVertex]]
  type Attribs = fields.AsTuple // (position: Vec3, uv: Vec2, color: Vec4)

def pack(faces: Arr[Quad[SurfaceVertex]]): BufferedGeometry[SurfaceVertex.Attribs] =
  facesToBufferedGeometry(faces)

val form = painter.form[SurfaceVertex.Attribs]() // filled later: form.set(geometry = …)
```

With a generated normal it is `WithNormal[SurfaceVertex.Attribs]`.

### Interpolating vertices

`subdivideH`, `subdivideV`, `splitByPlane`, `grid.subdivide` and the data of a
`Line` calculate new vertices between others. They need a `Lerp` for the vertex.
Named tuples with up to 8 fields and classes have one if all their fields have
one: numbers, vectors, `Quat`, and named tuples and classes themselves.

**Every field is interpolated on its own, in a straight line.** So a `normal`
between two different ones is shorter than 1. Where that is wrong, or for a
field that cannot be interpolated, write an instance. It wins over the automatic
one. `LerpBy` is in `trivalibs.graphics.interpolation`, and in the prelude
`trivalibs.prelude.painter`:

```scala
class Tagged(val position: Vec3, val name: String)

object Tagged:
  given LerpBy[Tagged, Double]:
    extension (a: Tagged)
      def lerp(b: Tagged, t: Double): Tagged =
        Tagged(a.position.lerp(b.position, t), if t < 0.5 then a.name else b.name)
```

**A vertex with an own instance should be a class.** In its companion the
instance is found everywhere. A named tuple has no companion, so its instance
has to be imported where it is used. If the import is missing, the automatic one
is taken, without a warning.

Matrices, `Frame` and `Plane` have no `Lerp`: halfway between two of them is no
valid one. For matrices interpolate a `Transform`. An own class is excluded the
same way, with `given NoLerp[MyClass]()` in its companion.

## Segments

```scala
val segment = Segment(Vec2(0.0, 0.0), Vec2(4.0, 0.0))

segment.length    // 4
segment.direction // from a to b, with length 1
segment.normal    // points to the left of the way from a to b, with length 1
segment.at(0.5)   // the point in the middle; 0 is a, 1 is b
```

On vectors, `v.perp` is `v` turned 90° to the left, and `v.cross(w)` is positive
if `w` points to the left of `v`. Left is meant with x to the right and y up.

## Outlines

```scala
Quad.rectFromCenter(center = Vec2(0.0, 0.0), size = Vec2(6.5, 9.5))
Quad.rectFromCenterLine(start = Vec2(-1.3, -1.5), end = Vec2(1.3, -1.5), width = 0.25)
Polygon.regular(center = Vec2(0.0, 0.0), radius = 5.0, corners = 6)
Polygon(Vec2(0.0, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 4.0)) // up to 12 points
Polygon(Arr(Vec2(0.0, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 4.0))) // any number
```

`rectFromCenterLine` puts a rectangle around a line in any direction: `start`
and `end` lie in the middle of its two short sides.

The index of a vertex is what everything else refers to:

| Builder              | Vertex 0        | 1                | 2              | 3             |
| -------------------- | --------------- | ---------------- | -------------- | ------------- |
| every `Quad`         | top left        | bottom left      | bottom right   | top right     |
| `rectFromCenter`     | min x, max y    | min x, min y     | max x, min y   | max x, max y  |
| `rectFromCenterLine` | left of `start` | right of `start` | right of `end` | left of `end` |

`Polygon.regular` starts in the direction of +x from the center and goes on
towards +y. Edge `i` runs from vertex `i` to the next one, the last edge back to
vertex 0.

```scala
val outline = Polygon.regular(center = Vec2(0.0, 0.0), radius = 5.0, corners = 6)

outline(2)                         // the vertex at index 2
outline.map(_ + Vec2(1.0, 0.0))    // a polygon again; a Quad stays a Quad
outline.startAt(1)                 // the same outline, vertex 1 is the new vertex 0
outline.bounds                     // (min, max), the rectangle around it
outline.vertices.length            // everything an array can do
```

**A polygon and its array are the same object.** `Polygon(points)` and
`vertices` copy nothing: changing one changes the other.

## Regions

A polygon is only an outline and has no side. `inside` and `outside` make a
region of it, and everything that depends on the side is asked there:

```scala
val outline = Quad.rectFromCenter(center = Vec2(0.0, 0.0), size = Vec2(12.0, 8.0))
val hole = Quad.rectFromCenter(center = Vec2(0.0, 0.0), size = Vec2(3.0, 2.0))
val p = Vec2(1.7, 0.2)

val inOutline = outline.inside
val aroundHole = hole.outside

aroundHole.contains(p)                 // true around the hole, false in it
aroundHole.closest(p)                  // (point, distance), nearest on the outline
aroundHole.keepInside(p, margin = 0.5) // moved so that it stays around the hole
aroundHole.edges                       // segments, their normals point into the region
aroundHole.isOuterCorner(0)            // true: the hole's corner sticks out into it
aroundHole.invert                      // the hole itself, the same as hole.inside
aroundHole.map(_ + Vec2(1.0, 0.0))     // everything around the moved hole

// the parts of a line that lie in the region, and the same for parallel lines
inOutline.clipLine(through = p, dir = Vec2(1.0, 0.0))
inOutline.hatchLines(dir = Vec2(1.0, 0.0), spacing = 0.5, through = p)
```

- **The order of the points never decides the side.** It only decides the index:
  edge `i` always lies between point `i` and the next one. Two outlines written
  in the same order have edges that face each other at the same index.
- **`invert`** keeps the points and the index of the edges. Every point belongs
  to exactly one of the two regions, so staying out of a region is
  `region.invert.keepInside(p, margin)`.
- **`isOuterCorner(i)`**: the region covers more than 180° around point `i`. The
  inside of a rectangle has no such corner, the inside of an L-shape has one.
- **`keepInside`** is made for every frame. A point that moves against an edge
  slides along it. It is exact in corners of 90° and more. In sharper ones the
  margin gets smaller, and in very sharp ones, about 30°, the point can end up
  outside.
- **`clipLine` and `hatchLines`** leave out parts without an end, as they occur
  in an `outside` region.
- **Points may be moved in place**, the region follows its outline. To mirror it
  or to reverse the points, use `map` or build a new region.
- An outline must not cross itself.

## Several regions

A list of regions, `Arr[Region[T]]`, means what all of them have in common. That
describes a shape with holes and notches, such as this plate:

```scala
val outline = Quad.rectFromCenter(center = Vec2(0.0, 0.0), size = Vec2(12.0, 8.0))
val hole = Quad.rectFromCenter(center = Vec2(0.0, 0.0), size = Vec2(3.0, 2.0))
val notch = // cut into the plate from its right edge
  Quad.rectFromCenterLine(start = Vec2(2.0, 2.5), end = Vec2(7.0, 2.5), width = 0.2)
val p = Vec2(1.7, 0.2)

val plate = Arr(outline.inside, hole.outside, notch.outside)

plate.contains(p)                 // in every region
plate.closest(p)                  // nearest point on any outline, and its distance
plate.keepInside(p, margin = 0.5) // on the plate, away from the hole and the notch
plate.clipLine(through = p, dir = Vec2(1.0, 0.0))
plate.hatchLines(dir = Vec2(1.0, 0.0), spacing = 0.5, through = p)
plate.bounds                      // (min, max) of the plate
```

- **The outlines have no restrictions among each other.** They may touch,
  overlap, cross, or stick out of each other, like the notch above.
- **Everything around a few shapes** is a list of their `outside` regions. It
  has no `bounds`, asking for them is an error. The same goes for `inside`
  regions that have nothing in common.
- **`closest` is meant for points in all of the regions.** For a point outside,
  the nearest edge can be one that another region hides.
- **A list has no `invert` and no `edges`.** What a list leaves out is not a
  list again, and edges have neighbors only within their region.
- **Two separate shapes are two lists**, because they have nothing in common.
- Where two outlines cross, there is no corner point.

## From flat to space

A `Frame` holds an origin and two axes of length 1 at a right angle, so lengths
stay the same:

```scala
val frame = Frame(origin = Vec3(0.0, 0.0, 4.0), xAxis = Vec3.X, yAxis = Vec3.Y)
val rect = Quad.rectFromCenter(center = Vec2(1.0, 1.5), size = Vec2(0.8, 1.2))

frame.at(Vec2(1.2, 1.55))            // the point in space
frame.coordsOf(Vec3(1.2, 1.55, 4.0)) // back to 2D
frame.normal                         // xAxis × yAxis

val face = rect.map(frame.at)        // a Quad[Vec3]
val extended =                       // more fields, in the same step
  rect.map(p => (position = frame.at(p), flat = p))
```

The faces of the 2D builders look along `frame.normal`, see the next section.

## The front of a face

A flat face in space has two sides, and one of them is the front. One rule holds
for every triangle, quad, mesh and builder, and for `Plane.fromPoints`:

> Seen from the front, the points run counterclockwise. `normal` points to the
> front.

It is also the default in WebGPU and the rule in glTF, so culling back faces
(`CullMode.Back` in the `Painter`) hides the back. A closed shape like `Box` or
`sphereMesh` faces outwards, a builder with a `normal` argument along it. In 2D
there is no front.

A face is turned like a sheet of paper:

```scala
val quad = Quad.fromDimensionsCenter(w = 4.0, h = 3.0, n = Vec3.Z, center = Vec3.zero):
  (pos, uv) => (position = pos, uv = uv)
val grid = Grid.fromCols(Arr(
  Arr(Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 0.0)),
  Arr(Vec3(1.0, 1.0, 0.0), Vec3(1.0, 0.0, 0.0)),
))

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

- **The corners keep their meaning:** `tl` is the top left corner as seen from
  the new front.
- **All fields move with their vertex.** So a texture is mirrored after a flip,
  as if seen through glass; change `uv` with `map` to make it readable. A
  `normal` stored as a field is not turned.
- **Mirroring turns the front around**, because the order of the points stays.
  `flip` turns it back.
- **A quad that is not flat may change its shape.** It is drawn as two triangles
  that meet between vertex 0 and 2. `flip`, `flipVertical` and `startAt(1)` move
  that line to the other two corners. `quad.flip.startAt(3)` keeps it, which
  matters for the back of a terrain.

## Faces in space

### Quads and triangles

Quads and triangles are also built directly in space. `f` makes the vertex from
a position and its `uv`, which runs from the top left to the bottom right:

```scala
val plane = Plane.fromPointNormal(Vec3(0.0, 1.0, 0.0), Vec3.Y)
val quad = Quad.fromDimensionsCenter(w = 4.0, h = 3.0, n = Vec3.Z, center = Vec3(0.0, 1.5, 0.0)):
  (pos, uv) => (position = pos, uv = uv)

quad.tl.uv       // (0, 0); the others are bl, br and tr
quad.normal      // +z
quad.toTriangles // two, they meet between tl and br

val (bottom, top) = quad.subdivideH // position and uv are interpolated
val (left, right) = quad.subdivideV
quad.splitByPlane(plane)            // the part in front of the plane, as faces

val triangle = Triangle(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))

triangle.a                   // then b and c
triangle.normal              // +z
triangle.splitByPlane(plane) // none, one or two triangles
```

| Builder                                                        | Starts from                                         |
| -------------------------------------------------------------- | --------------------------------------------------- |
| `Quad.fromDimensionsCenter(w, h, n, center)`                   | its center                                          |
| `Quad.fromDimensionsTopLeft(w, h, n, tl)`                      | its top left corner                                 |
| `Quad.fromDimensions(width, height, normal, pivot, uvAtPivot)` | any point, `uvAtPivot` says where in the quad it is |
| `Quad.fromCorners(tl, bl, br, tr)`                             | its four corners                                    |
| `Quad.fromThreeCorners(a, b, c, missing)`                      | three corners, `missing` is one of `QuadCorner`     |

- **The direction of `u`** is chosen so that the quad stands upright. Where it
  matters, `fromDimensions` and `fromDimensionsCenter` take a `tangent` for it.
- **`subdivideH`, `subdivideV` and `splitByPlane`** calculate new vertices, see
  [Interpolating vertices](#interpolating-vertices). The first two work for flat
  quads too.

### Box and sphere

```scala
val box = Box(center = Vec3.zero, width = 2.0, height = 1.0, depth = 1.0)
Box.unit         // all sides 1, around the origin

box.faces        // six quads: front, back, left, right, top, bottom
box.topFace      // only one, the same for frontFace, leftFace, …
box.frontTopLeft // a corner, the same for the other seven
box.size         // (width, height, depth)

// with own vertices, for all faces or one
box.faces((corner, uvw) => (position = corner, uvw = uvw))
box.topFace((corner, uvw) => (position = corner, uv = Vec2(uvw.x, uvw.z)))

// a finished mesh with radius 1
sphereMesh(verticalSegments = 14, horizontalSegments = 20): (pos, uv) =>
  (position = pos * 2.0, uv = uv)
```

- **The front of a box looks to +z.** `uvw` runs from 0 to 1 along each side,
  from the front top left corner to the back bottom right one.
- **On the sphere, `uv.y` runs from the bottom to the top**, other than on a
  quad.

### Planes

```scala
val plane = Plane.fromPointNormal(Vec3(0.0, 1.0, 0.0), Vec3.Y)
Plane.fromPoints(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))
Plane.ground // y = 0, the front looks up

val p = Vec3(2.0, 3.0, 0.0)

plane.signedDist(p) // 2, negative behind the plane
plane.flip          // the same plane, seen from the other side
plane.reflectionMat // a matrix that mirrors at the plane

p.inFront(plane)    // true
p.behind(plane)
p.onPlane(plane)    // closer than 0.0001
```

### Grids

A `Grid` holds rows and columns of vertices, for a terrain or a bent surface.
`x` counts the columns and `y` the rows:

```scala
val grid = Grid.fromCols(Arr(
  Arr(Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 0.0)),
  Arr(Vec3(1.0, 1.0, 0.0), Vec3(1.0, 0.0, 0.0)),
))
Grid.fromRows(Arr(
  Arr(Vec3(0.0, 1.0, 0.0), Vec3(1.0, 1.0, 0.0)),
  Arr(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 0.0, 0.0)),
))                    // the same grid

grid.addCol(Arr(Vec3(2.0, 1.0, 0.0), Vec3(2.0, 0.0, 0.0))) // or addRow
grid.width            // 3 columns
grid.height           // 2 rows

grid.get(0, 1)        // the vertex in column 0, row 1
grid.set(0, 1, Vec3(0.0, 0.0, 1.0))
grid.row(0)           // also col(0), firstRow, lastRow, firstCol, lastCol

grid.quads            // its faces
grid.subdivide(3, 1)  // 3 new columns and 1 new row between every two

// new vertices, knowing their place and their neighbors
grid.map: v =>
  val right = v.right // null at the edge; also left, top and bottom
  if right == null then v.value else (v.value + right.value) * 0.5

// none, one or several columns in place of each; the same with flatMapRows
grid.flatMapCols(col => if col(0).x == 1 then Arr() else Arr(col.map(_.value)))
```

- **The front depends on how the grid was filled:** seen from there, columns run
  to the right and rows down.
- **A closed surface**, such as a tube, wraps around:
  `Grid.fromCols(cols, CoordOps.CircleCols)` joins the last column with the
  first. `CircleRows` does it for the rows, `CircleAll` for both.

### Meshes

A `Mesh` knows which faces share a position. It is needed for smooth normals and
compact vertices, see [Packing](#packing-bufferedgeometry):

```scala
val box = Box.unit
val mesh = Mesh(box.faces) // also with a normal and a section for all faces
mesh.addFace(box.topFace.map(_ + Vec3.Y), section = 1)
mesh.addFaces(Arr(box.leftFace, box.rightFace), section = 1)
mesh.removeFace(0)         // the last face moves to index 0

mesh.faces                 // all faces
mesh.adjacentFaces(box.frontTopLeft) // all faces that share this position
mesh.newFromSection(1)     // a mesh of the faces in this section

// new faces: one for each, or none or several
mesh.map(_.map(_ * 2.0))
mesh.flatMap(face => if face.vertices.length == 3 then Arr() else Arr(face))
```

**A section** is a number that groups faces. Smooth normals are only calculated
within one, so the border between two sections stays a hard edge.

## Packing: `BufferedGeometry`

A `BufferedGeometry[A]` is the output of this library and its boundary: packed
data on the CPU, without any GPU state.

| Field      | What it is                                                                        |
| ---------- | --------------------------------------------------------------------------------- |
| `vertices` | a `VertexArray[A]`: one `Float32Array`, vertex after vertex, in the layout of `A` |
| `indices`  | the order in which the vertices are used, or `null` if it is the order they have  |
| `topology` | what they form: `TriangleList`, `TriangleStrip`, …, or `null` if it is left open  |

All builders set the `topology`: faces and meshes are a triangle list, a `Line`
is a triangle strip. It is optional for a `BufferedGeometry` built by hand. The
values are in `trivalibs.graphics.geometry.PrimitiveTopology`, also part of the
painter prelude.

It is the exchange format with everything outside. The `Painter` takes it and
uploads it into a `Form`, its object for geometry on the GPU. Code that reads or
writes model files, or passes geometry to another library, connects at the same
place.

```scala
val drawing = Arr(
  Quad.rectFromCenter(center = Vec2(0.0, 0.0), size = Vec2(1.0, 1.0)),
  Quad.rectFromCenter(center = Vec2(2.0, 0.0), size = Vec2(1.0, 1.0)),
)
facesToBufferedGeometry(drawing) // the vertices of any type, a Vec2 as `position`
drawing(0).toBufferedGeometry    // a single face

val box = Box(Vec3.zero, 1.0, 1.0, 1.0)
facesToBufferedGeometryWithNormal(box.faces) // plus the normal of each face

val sphere = sphereMesh(14, 20)((pos, uv) => (position = pos, uv = uv))
toBufferedGeometry(sphere, MeshBufferType.FaceVerticesWithVertexNormal)
```

**A list of faces is the default.** A `Mesh` finds out which faces share a
position, which takes time and is only needed for smooth normals, compact
vertices, `mesh.map` / `flatMap` and sections. A generated normal is added to
the vertex as its last field, `normal: Vec3`, see `WithNormal`.

**The packed fields have names**, and whatever reads them, such as a shader,
finds them by name. A vertex that is only a position, such as `Vec2` or the
`Vec3` corners of `box.faces`, becomes the field `position`, so with a normal it
is `(position: Vec3, normal: Vec3)`. Only a plain tuple of several fields stays
without names. Then only the order is left to go by, for shaders see
[Vertices without names](sketch-authoring-guide.md#vertices-without-names-match-by-order).

**Own normals** instead of the calculated ones are given in one of two ways:

- **per vertex**, as a field set with `map`, through `facesToBufferedGeometry`
- **per face**, to a `Mesh`: `mesh.addFace(face, normal)`, or
  `Mesh(faces, normal)` with one for all. Smooth normals are calculated from
  them too. `mesh.map` and `flatMap` drop them, because they would be wrong
  after a rotation, a flip or a change of shape. So change the faces first and
  give the normals last: `Mesh(faces.map(…), normal)`.

Only quads and triangles can be packed; a polygon with more points does not
compile there.

To draw the result with the `Painter`, pass it to `painter.form(geometry = …)`,
see [sketch-authoring-guide.md](sketch-authoring-guide.md).

# Extending it

Read this before adding to the library, and update it in the same change.

**What it is for**

- **Complex models from simple primitives**, in a chain of operations. The code
  describes the model.
- **The same geometry serves drawing, ray tracing and physics.** So it stays
  plain data, numbers and vectors, and is packed only at the end.
- **The boundary is `BufferedGeometry`.** Nothing here imports the `Painter` or
  knows its `Form`, and nothing outside needs to know faces or meshes to use the
  result. What reads or writes packed geometry takes or returns this type.
- **It knows no application.** Names, examples and this guide use the words of
  geometry. Words like wall, floor or height above ground belong to the code
  that uses it.

**Which operations there are**

- **Few primitives, everything else is composed of them.** `keepInside` is made
  of `contains` and `closest`, `hatchLines` of `clipLine`.
- **An operation belongs to the type that knows enough to answer it**, without a
  shortcut on another one. What depends on a side is on a region, not on a
  polygon.
- **An operation asks a vertex only for what it needs:** nothing, a 2D or a 3D
  position. All other fields are kept.
- **An operation returns the most specific type that is still true.** One that
  keeps the number of points keeps the type, so a quad stays a quad and can
  still be packed.

**Names**

- **A shared name means the same in 2D and 3D.** What only makes sense on a flat
  drawing exists in 2D only.
- **A builder names its anchor** (`rectFromCenter`), has no defaults for
  position and size, and states which vertex is where.
- **A function that also exists in shaders has one name and one body per side**,
  with a test for both. Sharing one formula makes the shader text far too long.

**The order of the points**

- **In 2D it never decides a side**, only the index of the vertices and edges.
  Nobody has to think about clockwise or counterclockwise in a drawing.
- **In 3D it decides the front**, by the one rule in
  [The front of a face](#the-front-of-a-face). Everything new that has a face
  follows it and gets a test for it. A normal is not returned next to a face,
  because it could contradict the points.
- **Both ways of thinking are supported:** the intuitive one, named after what
  one would do with a real shape (`flipVertical`), and the precise one, by index
  (`startAt(2)`). The intuitive ones are composed of the precise ones:
  `flipVertical` is `flip.startAt(2)`.

**What it costs**

The linker replaces vectors and tuples by plain variables, but gives up on a
whole method if too many of them have to exist after all (`trivalibs/CLAUDE.md`,
_Inlining has a budget_). Geometry is the typical case, because its vectors end
up in polygons, regions and meshes. So one question decides for every new
function: is the result kept, or used up at once?

| Kind of function                                         | Annotation  | Examples                             |
| -------------------------------------------------------- | ----------- | ------------------------------------ |
| builds something that is kept                            | `@noinline` | the builders, `map`, `flip`, `edges` |
| small arithmetic, used at once, or only a change of type | `@inline`   | `segment.at`, `frame.at`, `vertices` |
| loops over many elements                                 | `@noinline` | `closest`, `contains`, `keepInside`  |

- **The boundary goes around the whole builder**, not only around the
  constructor inside it. Otherwise its arithmetic is copied into every caller.
- **Loops keep numbers, not vectors.** A vector in a `var` that is replaced on
  the way is a new object in every round. Remember the index and the position on
  the edge, and build the point once at the end.
- **A loop reads the position of a vertex once.** It is a call per vertex. For
  the edges of an outline, the last vertex is kept as numbers.
- **An instance of `Pos2d` or `Pos3d` returns the stored vector, not a copy.**
  So no operation may change a vector it reads.
