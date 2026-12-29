# Vertices that interpolate by themselves

**Status: done, 2026-12-29.** A change to trivalibs, built as described here.
What differs from the first design is part of the text. The guide is
`trivalibs/docs/guide/geometry.md`, _Vertices_.

It takes over the open step of
`trivalibs/documents/done/lerp-typeclass-refactor.md`, which made `Lerp` what it
is today. The rules found there stay, except for the one named below.

## Goal

Everything that calculates a new vertex between two others works for every
vertex whose fields can be interpolated, without writing anything for it:

```scala
type WallVertex = (position: Vec3, uv: Vec2)
val wall: Quad[WallVertex] = …

val (bottom, top) = wall.subdivideH // position and uv are interpolated
wall.splitByPlane(plane)
grid.subdivide(3, 3)
line.smoothEdges(…)                 // the data of a line, too
```

Before, this only worked for bare vectors. For a named tuple, a `Lerp` had to be
written by hand, and a class could not be a vertex at all.

## The questions

| Question                                | Answer                                                                                                  |
| --------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| Can `Lerp` be derived for named tuples? | Yes, with plain Scala: no macro, no class, nothing to declare. Named tuples lose nothing here           |
| Does deriving it need case classes?     | No. They work, but have no advantage over plain classes                                                 |
| Can plain classes be vertices?          | Yes, with a macro of about 130 lines. trivalibs already has one macro, for Preact components            |
| Does the painter have to know classes?  | No. A class becomes a named tuple when its geometry goes into a buffer                                  |
| Is a library such as Magnolia needed?   | No. It adds 55 kB compressed for one vertex type, and it is made for case classes, not for named tuples |

## Class or named tuple

Before, the vertex and the shade had to have exactly the same attributes, so one
named tuple for both was the obvious choice. Now a shade names only what it
reads. **The full vertex and the attributes of a shade are two types anyway**,
and the vertex no longer has to be a named tuple.

| Type                                                                                      | Use                                      |
| ----------------------------------------------------------------------------------------- | ---------------------------------------- |
| All data of a model's vertex: many fields, built in several places, passed to other files | a class                                  |
| A small vertex, built and used in one place, such as `(position = pos, uv = uv)`          | a named tuple                            |
| What a shade reads                                                                        | always a named tuple, as for all schemas |

What a class adds:

- **Its fields can be given in any order**, `WallVertex(uv = …, position = …)`,
  and can have default values. In a named tuple the order is part of the type.
- **Its name** in error messages, its own methods, and fields that can be
  changed.

What it costs:

- **`val` in front of every field.**
- **The type of a form cannot be written with the class.** It is
  `Form[(position: Vec3, uv: Vec2)]`. Usually it is inferred.

## `Lerp` gets its own package

`trivalibs.graphics.interpolation`, next to `math` and `geometry`. Both use it,
and it is a basic part of the algorithms of the library.

| Moves                                                     | Stays                                                                |
| --------------------------------------------------------- | -------------------------------------------------------------------- |
| `LerpBy`, `Lerp`, `lerpIn` for a `Double`                 | `mix`, `lerp` and the Bézier functions of the vectors                |
| the instances for `Double`, `Unit` and plain tuples       | the instances of vectors and shader expressions, in their companions |
| the derived `Lerp`; later curves that work for any vertex | `NumExt.mix`, and `lerpIn` for a `FloatExpr`                         |

- **The dependencies run one way:** `utils` ← `interpolation` ← `math` ←
  `geometry`. Today `math` and `interpolation.scala` need each other, because
  the instances for plain tuples use the vector functions. Written with numbers,
  `(a._1.mix(b._1, t), …)`, they do not. The linked code stays the same.
- **Not a top-level `trivalibs.math`** together with `numbers`, as planned
  before. Everything that uses `Lerp` is in `graphics`, and moving `numbers`
  would change 63 files for nothing.
- **Sketches do not change**, they get `Lerp` from the painter prelude. In a
  file that imports both the prelude and `interpolation.*`, `lerpIn` is
  ambiguous and does not compile. One of the two is enough.
- **The instances stay out of the prelude**, as today. Imported, they would hide
  the `lerp` of the vectors.

## `Lerp` for named tuples

In the companion of `LerpBy`, so it is found without an import:

```scala
inline given namedTupleLerp: [T <: AnyNamedTuple] => LerpBy[T, Double] = …
```

It looks up the `Lerp` of every field while compiling and passes them to an
ordinary function, one per number of fields (`lerp2(l0, l1)`).

- **1 to 8 fields**, as many as a vertex has setters (`set0` to `set7`). More do
  not compile.
- **Fields can be named tuples themselves.**
- **A field without a `Lerp`**, such as a `String` or an `Int`, is a compile
  error. For such a vertex one writes an instance.
- **An own instance wins over the derived one**, for example to keep a normal at
  length 1. For a named tuple it has to be imported where it is used, because a
  type alias has no companion. **Without the import the derived one is taken,
  without a warning.** So a vertex with an own instance should be a class: in
  its companion it is found everywhere.
- **Every field is interpolated on its own, in a straight line.** So a `normal`
  gets shorter between two different ones. This goes into the guide.

**This changes a rule** of `lerp-typeclass-refactor.md`: instances must not have
type parameters, because each use then created its own class and an object per
call. The reason stays valid, the vectors and numbers keep their fixed
instances. A derived one cannot be fixed, but it avoids the problem: the inlined
part only collects the fields, and the class exists once per number of fields.
`Pos3d` already works that way. What is left is one small object per operation,
not per vertex.

## Types that must not be interpolated field by field

A derived `Lerp` also reaches classes that are no vertices. For some of them it
would compile and be wrong:

| Type             | Instance                                                                  |
| ---------------- | ------------------------------------------------------------------------- |
| `Quat`           | an own one, `slerp`                                                       |
| `Transform`      | derived: translation and scale in a straight line, the rotation by `Quat` |
| `Mat2` to `Mat4` | none. Halfway between two rotation matrices is not a rotation             |
| `Frame`, `Plane` | none. Axes and normals would lose their length                            |

`given NoLerp[Mat4]()` in the companion excludes a type. The compile error says
that its values only make sense together, and for matrices names `Transform`. An
own `LerpBy` still works.

## Operations ask only for what they need

`subdivideH` and `subdivideV` require a 3D position and never use it. So a flat
quad cannot be divided. They change to `[T: Lerp]`, which follows the guideline
in `geometry.md`. `splitByPlane` keeps the position, it needs it.

`quad.at`, `quad.gridAt` and `cutOut` stay in `room-passages-plan.md`. They work
for every vertex then.

## Classes as vertices

```scala
class WallVertex(val position: Vec3, val uv: Vec2, val edges: Vec4)

val wall = Quad.fromDimensionsCenter(…)((pos, uv) => WallVertex(pos, uv, edges))
val (bottom, top) = wall.subdivideH

val form = p.form(geometry = facesToBufferedGeometryWithNormal(Arr(bottom, top)))
// Form[(position: Vec3, uv: Vec2, edges: Vec4, normal: Vec3)]

p.shape(form, wallShade) // reads (uv: Vec2, position: Vec3)
```

**A class is a vertex only until it goes into a buffer.** From then on it is the
named tuple of its fields. Bare vectors already work that way: a `Vec3` becomes
`(position: Vec3)`. So `Form`, the check in `p.shape`, the painter, `F32Layout`
and `VertexArray` do not change.

`ClassFields[T]` stands for the fields of a class while compiling, with the type
`AsTuple <: AnyNamedTuple`, `(position: Vec3, uv: Vec2, edges: Vec4)`. Nothing
of it is left when the program runs. Its macros write plain code:

| Needs the fields                 | Gets                                                               |
| -------------------------------- | ------------------------------------------------------------------ |
| `Lerp`                           | a function `new WallVertex(l0.lerp(a.position)(b.position, t), …)` |
| `Pos2d`, `Pos3d`                 | a function that reads `v.position`                                 |
| the functions that fill a buffer | the layout of `AsTuple`, and `v.position` for every field          |
| the generated normal             | `WithNormal[AsTuple]`                                              |

- **It lives in `trivalibs.utils`.** `interpolation` and `geometry` both use it,
  and it knows nothing about graphics.
- **Which classes fit:** all parameters of the constructor are public fields
  (`val` or `var`), in one list. Type parameters, fields that are classes or
  named tuples, and case classes work too.
- **Nothing to declare**, no `derives`. `derives` would also lose the type
  `AsTuple`.
- **No class of its own per vertex type**, only one JS function for each use.
  Neither reading nor interpolating a vertex creates anything besides the new
  vertex. A first version with a general `get(vertex, i)` and `make(values)` was
  60 % slower for vertices with 2 fields.
- **The macro refuses tuples**, which are classes in Scala too, and everything
  with an `F32Type` is taken as a single value before. Otherwise a `Vec4` would
  become a vertex with `x`, `y`, `z` and `w`.
- **The type decides in one place each** what a vertex is in the buffer, how
  many numbers it has and how it is written, for faces and meshes alike.
- **Messages say what is wrong with a class**:
  `WallVertex cannot be a vertex: "uv" has to be a public field`. For this, the
  derived `Lerp` accepts every type and the macro reports the reason. Without a
  `Lerp` in reach, a generic function then gets this kind of message as well.
  `Pos2d` and `Pos3d` must keep their condition: it decides between the 2D and
  the 3D version of an extension.

Not part of it: `VertexArray[WallVertex]`. Vertices written by hand into a
buffer keep a named tuple.

## Checked

**Speed and size**, `full` link, run on Node. The program divides 8,500 quads
into three parts each, so 34,000 interpolated vertices, and writes 102,000
vertices with a normal. Median of three runs, all in one process.

| Vertex                | Bundle, compressed | Time  | `Lerp` written by hand |
| --------------------- | ------------------ | ----- | ---------------------- |
| 2 fields, named tuple | 15.5 kB            | 12 ms | 14 ms                  |
| 2 fields, class       | 15.6 kB            | 13 ms | 12 ms                  |
| 4 fields, named tuple | 16.0 kB            | 26 ms | 26 ms                  |
| 4 fields, class       | 16.0 kB            | 27 ms | 26 ms                  |

Differences of 1 or 2 ms are noise.

- **Same buffers** for a class and the named tuple of its fields: faces, a
  single face, with a normal, and all five kinds of mesh buffers.
- **On the GPU**, a headless test: a class vertex draws the same as the named
  tuple and shares its pipeline.
- **In the compiler**: 1 to 8 fields, nested, local, with a type parameter, case
  classes, own instances, and everything that must not compile, with its
  message.
- **All tests of trivalibs pass**, 900, also with the `dev` link that checks
  casts. All sketches, examples and benchmarks compile without a change.
- `lerpIn` with numbers, vectors and plain tuples links to no additional code.

**Compile time of sketches**, scalac in ms after an edit of one line. Median of
10 rounds, in which the three states take turns on one warm bloop. The sketches
are the ones of each state.

| Sketch           | `main` before the geometry library | Typed forms, before this plan | With this plan |
| ---------------- | ---------------------------------- | ----------------------------- | -------------- |
| `columns`        | 1362                               | 1342                          | 1346           |
| `hex-partitions` | 830                                | 1021 (scattered)              | 857            |
| `grid-ceiling`   | 765                                | 786                           | 796            |
| `study1`         | 447                                | 445                           | 462            |
| `tile-strokes`   | 423                                | 444                           | 446            |

- **At most 5 % slower than `main`, 0 to 30 ms.** That comes from the typed
  forms: 5 to 11 % more inline expansions, 3 to 6 % more implicit searches in
  these five sketches. This plan adds next to none of both, as no sketch
  interpolates a vertex with several fields yet.
- **A full rebuild** (sketch and `src/`) shows no difference that is larger than
  the scatter. It expands 2 to 5 % more inline calls than `main`.
- **What a use costs:** a vertex type with 4 fields, divided and written to a
  buffer with a normal, 46 ms as a named tuple, 76 ms as a class, 71 ms as a
  named tuple with a `Lerp` written by hand.

**From a prototype, before the start:**

- `lerp` on vectors with a different `t` per component still works. That is what
  exporting instances would break.
- **The move**, with `Lerp` for named tuples: `lerpIn` with plain tuples still
  links to plain arithmetic.
- **Other ways to use case classes** cost more: Scala's `Mirror` and `Tuple` 11
  kB compressed, Magnolia 1.4.0 55 kB.

## Steps

| #   | Step                                                                                                                                                                                  | Check                                                                                                                                                                                                                                                                                                                                                       |
| --- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 1   | The package `graphics.interpolation`: the move, the instances for plain tuples written with numbers, the prelude, the imports, _Source Layout_ in `trivalibs/CLAUDE.md`               | `bun run check`, `bun run test`; all sketches compile without a change; `lerpIn` with numbers, vectors and plain tuples links to the same code as before                                                                                                                                                                                                    |
| 2   | `Lerp` for named tuples; `subdivideH` / `V` without a position; the comments in `interpolation.scala`; `geometry.md`; the to-do in `independent-todos.md` loses its part about `Lerp` | tests: 1 to 8 fields, nested, more than 8, a field without `Lerp`, an own instance; `Quad` in 2D and 3D, `Triangle`, `Grid`, `Line` with data; vector `lerp` unchanged; in a `full` link one class per number of fields; `bun run bench:compile`                                                                                                            |
| 3   | Classes: `ClassFields` with its macro, used by `Lerp`, `Pos2d` / `Pos3d` and the functions that fill a buffer                                                                         | tests: plain and case class, with a type parameter, `var` fields, nested; the same buffers as the named tuple for faces, a single face and all kinds of mesh buffers; `Vec4` stays a single value; what must not compile, with a message that says why; `p.shape` with fewer attributes; a headless test that draws a class vertex; `bun run bench:compile` |
| 4   | `geometry.md`: classes as vertices, and when to use which; the guides for sketches and shaders, _Conventions_ in `trivalibs/CLAUDE.md`                                                | snippets compile                                                                                                                                                                                                                                                                                                                                            |

**Sketches do not change here.** Whether `RoomVertex`, `BakeVertex` and the
walls of `columns` become classes is a separate decision, best taken when the
sketches move to the gallery library.

## Relation to other plans

- **`room-passages-plan.md`**: its step 1 needs step 2 here, to cut walls with
  `position` and `uv`. Nothing else of it changes.
- **`gallery-api-plan.md`**: does not need it. `SurfaceAtlas` and walls with
  `edges` per vertex can be cut later without extra code. Values that are the
  same on all vertices of a wall stay the same.
- **`canvas-frames-plan.md`**: frames with up to six more attributes can be
  divided without extra code.
- **`form-attributes-plan.md`**: its steps 1 to 3 are done. Because a shade
  names only what it reads, the vertex can be a class.
