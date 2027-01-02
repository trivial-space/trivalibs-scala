# Sketch Authoring Guide

How to build a sketch with the trivalibs painter — the end-to-end flow, the core
types, and the per-frame render model. For the exhaustive per-symbol reference,
hover in the IDE / query Metals MCP (`get-docs`, `inspect`) or browse the
generated Scaladoc (`bun run docs` → `docs/api/html/`). For the shader DSL op
catalog see [shader-dsl-guide.md](shader-dsl-guide.md); for traps see
[gotchas.md](gotchas.md).

> Naming note (vs the Rust painter): Rust `Layer` → Scala **`Panel`**; Rust
> `Effect` → Scala **`Layer`**; Rust `shade_effect` → **`layerShade`**.

## 1. Entry point

Everything a sketch does happens inside `Painter.init(canvas) { p => … }` —
resource creation, resize handling and the animation loop all live in that
closure. The `Painter` is the entry point to the library; how the enclosing
function is named, packaged and reached is up to the project using it.

```scala
import org.scalajs.dom.HTMLCanvasElement
import trivalibs.prelude.core.{*, given}
import trivalibs.prelude.painter.{*, given}

import scala.scalajs.js.annotation.JSExportTopLevel

@JSExportTopLevel("sketch")
def myShape(canvas: HTMLCanvasElement): Unit =
  Painter.init(canvas): p =>
    // 1. shade  2. form  3. shape/layer  4. panel  5. animate
    ...
```

Two pieces of advice, both easy to follow and awkward to retrofit:

- **Let the host call in, rather than running on import.** A `@JSExportTopLevel`
  function the page invokes gives the host control over _when_ the sketch
  starts; a `@main` def runs as a side effect of loading the module, which is
  harder to sequence and to reuse.
- **Take the canvas as a parameter.** Looking it up with
  `document.getElementById` ties the bundle to a browser DOM. Passing it in lets
  the same code run under a host that has none — e.g. NativeScript Canvas, where
  the canvas comes from the native view tree.

The export name, the module layout and the build command are **conventions of
the consuming project**, not of this library; a project that runs many sketches
will want to fix them so its host glue is identical everywhere. This repo's own
`examples/` use `@JSExportTopLevel("main", moduleID = "<example>")` and look the
canvas up from `document`, because they are bundled many-to-one and each owns
its page — a reasonable choice for that setup, and not a general recommendation.

### The preludes

Two imports cover essentially everything:

```scala
import trivalibs.prelude.core.{*, given}     // Arr / Dict / Maybe / Opt / Obj,
                                             // Pi, Tau, the NumExt + IntExt givens
import trivalibs.prelude.painter.{*, given}  // cpu + gpu math, Painter, shader
                                             // types + DSL, buffers, animate
```

`prelude.painter` replaces the seven-line block sketches used to open with
(`graphics.math.cpu`, `graphics.math.gpu`, `graphics.painter`,
`graphics.shader`, `graphics.shader.dsl`, `graphics.buffers`,
`utils.animation.animate`). Both are bundles, not replacements — the individual
packages keep working, and a file that wants only `Arr` still writes
`import trivalibs.utils.js.Arr`.

Two names differ from the raw imports, deliberately:

- `None` (the empty shader contract) is exported as **`GPUNone`**, so sketches
  keep Scala's `None`.
- `Vec2`…`Mat4` come from `graphics.math.cpu`; the `gpu` package re-exports the
  same six names for shader contracts, and exporting both would clash.

Angle constants are **`Pi`** and **`Tau`** (`Tau` = 2π, a full turn) —
capitalised, from `utils.numbers` via `prelude.core`.

## 2. The core pipeline

```
Shade   = compiled shader (vertex+fragment, or fragment-only for a Layer)
Form    = geometry (vertex buffer + topology)
Shape   = Form + Shade + bound uniforms   → drawn into a Panel
Layer   = full-screen fragment pass (post-processing) → attached to a Panel
Panel   = render target: clears, draws its shapes, then runs its layers
paint   = render panels off-screen;  show = present one to the canvas
```

### 2a. 3D geometry — lists of faces (the default path)

For anything beyond a single primitive, build a list of `Quad`/`Triangle` faces
and pack it into a `BufferedGeometry`, vertices and indices on the CPU. `p.form`
uploads it to the GPU. [geometry.md](geometry.md) has all types and builders.

| Geometry                                                          | Function                                       |
| ----------------------------------------------------------------- | ---------------------------------------------- |
| plain faces with hard edges and generated normals                 | **`facesToBufferedGeometryWithNormal(faces)`** |
| plain faces, any vertex type, also 2D                             | `facesToBufferedGeometry(faces)`               |
| shared positions: smooth normals, compact vertices, face sections | a **`Mesh`** and `toBufferedGeometry(mesh, …)` |

```scala
import trivalibs.graphics.geometry.{*, given}

type Attribs  = (position: Vec3, normal: Vec3)   // normal is generated (see below)
type Varyings = (normal: Vec3)
type Uniforms = (mvp: Mat4)

// The faces of a box: vertices are Vec3 positions.
val box = Box(Vec3.zero, 1.0, 1.0, 1.0)

// Adds the normal of its face to every vertex → matches Attribs:
val form = p.form(geometry = facesToBufferedGeometryWithNormal(box.faces))

val shade = p.shade[Attribs, Varyings, Uniforms]: program =>
  program.vert: ctx =>
    Block(
      ctx.out.position := ctx.bindings.mvp * vec4(ctx.in.position, 1.0),
      ctx.out.normal   := ctx.in.normal,
    )
  program.frag: ctx =>
    ctx.out.color := vec4(ctx.in.normal.normalize * 0.5 + 0.5, 1.0)

val mvp   = p.binding[Mat4]
val shape = p.shape(form, shade, cullMode = CullMode.Back).bind("mvp" := mvp)
val panel = p.panel(shape = shape, clearColor = (0.05, 0.06, 0.1, 1.0), depthTest = true)
```

- **The default names are `position`, `uv` and `normal`.** A vertex that is only
  a position, like the `Vec3` corners of the box above, becomes the field
  `position` in the form, a `Vec2` too.
- **A generated normal is the last field** of the vertex, `normal: Vec3`. For
  vertices of a type `V` like `(position: Vec3, uv: Vec2)`, the form has the
  vertex type `WithNormal[V]`.
- **With a `Mesh`**, `MeshBufferType` picks the vertices:
  `FaceVerticesWithVertexNormal` for smooth normals, `CompactVertices` /
  `CompactVerticesWithNormal` for shared vertices. `mesh.map` / `flatMap` change
  its faces.
  ```scala
  toBufferedGeometry(sphereMesh(14, 20)((pos, uv) => pos),
    MeshBufferType.FaceVerticesWithVertexNormal)
  ```
- **Builders**: `Box` — `.faces`, or per-face `.frontFace`/`.topFace`/…, both
  also with a `(corner, uvw) => vertex` fn for custom per-vertex attributes (UVs
  etc.); `sphereMesh(vSeg, hSeg)(f)`; `Grid` with its faces `grid.quads`. All
  three are in the `geometry3d_scene` example (box + sphere + terrain grid).

### 2a′. Simple primitives — `allocateAttribs` (raw vertices)

For a one-off primitive (a single triangle / quad, a handful of vertices) where
a list of faces is overkill, write raw vertices directly:

```scala
type Attribs = (position: Vec3, color: Vec3)
val verts = allocateAttribs[Attribs](3)
verts(0).set0(0.0, 0.5, 0.0)   // field 0 = position
verts(0).set1(1.0, 0.2, 0.2)   // field 1 = color
// … fill the other vertices …
val form = p.form(vertices = verts)
```

Each `setN` takes as many numbers as field `N` has components; a wrong count is
a compile error. Nothing is allocated: the vertex data is one `Float32Array` and
`verts(i)` is a ref the optimizer removes.

The same data can be simulated on the CPU in place — CPU particles uploaded as
vertices. `verts(i)(k)` is field `k` as a `Vec3Ref` (`Vec2Ref`, `Vec4Ref`) with
the vector operators, and `for v <- verts do …` is a plain loop:

```scala
type P = (pos: Vec3, vel: Vec3)
val ps = allocateAttribs[P](count)
for p <- ps do
  p(1) *= 0.99
  p(1) += gravity
  p(0) += p(1) * dt
form.set(vertices = ps)
```

Write it this way: operator expressions on vectors allocate nothing. `p(1) * dt`
is a `Vec3` that never escapes, so it links to three local numbers, and the loop
to loads and stores on the array — on refs as on `Vec3` values. Only a vector
that is stored (in a field, a collection, a reassigned `var`) is allocated.

The fastest form, for a loop over many elements every frame where it matters:
compute a value once and write it once. Reading an array element right after
writing it (`p(1)` after `p(1) *= 0.99`) costs up to 1.3× on Safari's engine;

```scala
for p <- ps do
  val vel = p(1) * 0.99 + gravity
  p(1) := vel
  p(0) += vel * dt
```

runs at the speed of a hand-written `Float32Array` loop on both engines.

Reach for lists of faces (2a) as soon as the geometry is non-trivial.

### 2a″. One form for many shades

A form holds all attributes of its geometry, and is uploaded once. Every shade
takes the ones it needs **by name**: the order does not matter, and further
attributes of the form are ignored. So a shade lists only what it reads.

```scala
type WallVertex = (position: Vec3, uv: Vec2, normal: Vec3)
val form = p.form(geometry = wallGeometry)   // Form[WallVertex], inferred

p.shape(form, bakeShade)   // attribs (position, uv, normal)
p.shape(form, wallShade)   // attribs (uv, position)
p.shape(form, colorShade)  // attribs (position, color): compile error
```

- **The same name means the same thing.** A second set of texture coordinates
  gets its own name, such as `wallUv`. `pos` and `position` are different
  attributes. `Float` and `Double` are the same type for a vertex.
- **Vertices without names are the exception**: they match by order, see
  [below](#vertices-without-names-match-by-order).
- **`form.set` keeps the vertex type.** An empty form, filled later, names it:
  `p.form[LineAttribs]()`.
- **The topology comes with the geometry**: a triangle list for faces, a strip
  for lines. A `topology = PrimitiveTopology.…` set on the form wins over it,
  also for geometry set later, until `form.set(topology = null)`. Raw vertices
  have none, they are drawn as a triangle list unless the form has its own.
- **The vertices can be a class** with all the data, while the shades name what
  they read. The form then has the named tuple of its fields, which
  [Named tuple or class](geometry.md#named-tuple-or-class) takes from the class
  as `Attribs`: `p.form[SurfaceVertex.Attribs]()` is an empty form for it.
- **Code for forms of any vertex type** is `inline` if it calls `p.shape`,
  because the check needs the type, or it takes the finished shape. Code that
  creates such forms takes `[A: VertexFields]`.

A new pair of shade and vertex type is one more pipeline for the driver to
prepare, at its first draw. See the `shared_form` example.

#### Vertices without names match by order

Between CPU and GPU everything goes by name: uniforms, panels and attributes.
Geometry built from faces or a mesh has names on its own, with `position` for a
bare vector. The one exception is data that is a plain tuple, such as faces of
`(Vec3, Vec2)`, or `allocateAttribs` with a type without names. It lacks what
names give:

|                                    | Named vertices | Without names                     |
| ---------------------------------- | -------------- | --------------------------------- |
| the shade reads fewer attributes   | fits           | compile error                     |
| the shade has another order        | fits           | compile error if the types differ |
| the same, with equal types         | fits           | **compiles and draws wrong**      |
| the shade calls an attribute `pos` | compile error  | fits, any name does               |

So the shade has to list all fields of the vertex, in the order of the data.
**Prefer names**, they cost nothing at runtime:

```scala
allocateAttribs[(Vec3, Vec3)](3)                     // by order
allocateAttribs[(position: Vec3, color: Vec3)](3)    // by name

// faces of plain tuples
faces.map(_.map(v => (position = v._1, uv = v._2)))
```

### 2a‴. Several buffers in one form, and per-frame updates

A form can hold **several geometry buffers**, drawn in sequence by one shape
with the same pipeline, bind groups, topology and front face. Use it when one
logical thing is made of many chunks — e.g. a `Line` that was split into
fragments at its sharp corners, see [lines.md](lines.md):

```scala
val form = p.form(geometries = fragments) // Arr[BufferedGeometry[LineAttribs]]
// raw-vertex sibling: p.form(verticesAll = arrOfVertexArrays)
```

Geometries with different topologies are an error, unless the form has its own
`topology`.

Reassigning geometry (`form.set(...)`, same params) is cheap enough to do per
frame: buffers are reused while the new data still fits and only reallocated
when it grows, and each draw binds only the live slice — so a **smaller** upload
never leaves stale vertices from a larger one behind. Buffers left over from a
longer previous upload simply go inactive. See the `random_lines` example.

### 2b. Full-screen layer (post-processing / procedural)

A `Layer` needs no `Form` — it's a fragment shader over a full-screen triangle,
with `ctx.in.uv` in `[0,1]`:

```scala
type U = (time: Float, res: Vec2)
val shade = p.layerShade[U]: program =>
  program.frag: ctx =>
    ctx.out.color := vec4(ctx.in.uv, 0.0, 1.0)

val time = p.binding(0.0f)
val res  = p.binding[Vec2]
val panel = p.panel(layer = p.layer(shade).bind("time" := time, "res" := res))
```

**`ctx.in.uv`'s origin is the TOP-LEFT.** The built-in vertex stage emits
`out.uv = vec2f(x * 0.5 + 0.5, 0.5 - y * 0.5)`, so `uv.y == 0` is the top row
and `uv.y == 1` the bottom — matching texture-coordinate convention, not clip
space. Worth knowing before writing any vertical ramp: a gradient that should
start dark at the top is `f(uv.y)` with `f(0) == 0`, not `1 - uv.y`.

A layer needs no uniforms at all if it has none — the zero-schema overload
resolves without a type argument:

```scala
val shade = p.layerShade: program =>
  program.frag: ctx =>
    ctx.out.color := vec4(vec3(ctx.in.uv.y), 1.0)   // black at top → white
```

### 2c. A panel as a static texture

A panel is a render target, so one can be rendered **once** and then bound
wherever a texture is wanted, instead of being repainted every frame:

```scala
val panel = p.panel(width = w, height = h, layer = p.layer(shade))
p.paint(panel)            // ← without this the panel is empty
shape.bind("tex" := panel)
```

**Don't forget the `paint`.** A panel only holds pixels once it has been
painted; one that never appears in the per-frame `paint` list and isn't painted
at construction stays blank, with no error anywhere.

### 2d. An image as a panel's source

A panel can start from an image instead of a render. `source` takes a
`PixelImage` (raw RGBA in a typed array) or a browser image (`ImageBitmap`,
`ImageData`, `<img>`, `<canvas>`, `OffscreenCanvas`, `<video>`, `VideoFrame`):

```scala
WebImages.load("assets/wall.png").map: bitmap =>
  val wall = p.panel(source = bitmap, mips = true)   // its size, rgba8unorm
  shape.bind("tex" := wall)

val noise = p.panel(source = PixelImage(256, 256, halfFloats))  // rgba16float
```

- **Upload only on `set`.** `p.panel(source = …)` and `panel.set(source = …)`
  upload once. After changing the image (rewritten `data`, a canvas drawn into,
  the next video frame), call `set(source = …)` again. `paint` never re-reads
  it.
- **Size and format come from the source** unless you pass `width` / `height` or
  `format`: a `PixelImage`'s own format, otherwise `rgba8unorm`. With
  `followSurface = true` the panel tracks the canvas size instead, and the image
  is stretched over it.
- **A source alone needs no `paint`.** With no shapes, layers, `sourceBlend` or
  `followSurface`, `set` is all it takes, at any `width` / `height` and
  `format`: the image is the panel's content, mips included, as soon as `set`
  returns, ready to bind into other panels. `paint` on such a panel does
  nothing. That is the opposite of a rendered static texture (2c). Any one of
  those options makes it a painted panel instead: like any rendered panel it
  stays blank until painted. A `followSurface` panel tracks the canvas, so paint
  it in `onResize`.
- **Shrinking a large image: give it its own panel.** A source drawn into a
  smaller panel is sampled at full resolution only, so it aliases below half its
  size. Load it into a source-only panel at its own size with `mips = true`, and
  sample that with `p.samplerLinear` (trilinear), which picks the matching mip:

  ```scala
  val photo = p.panel(source = bitmap, mips = true)   // no paint needed
  thumbShape.bind("tex" := photo, "samp" := p.samplerLinear)
  ```

- **Shapes and layers paint over it**, in this order: clear color, source,
  shapes, layers. The source is redrawn at the start of every paint, so pong
  layers process the untouched image and never compound. With `depthTest`,
  shapes always land on top of it. `sourceBlend = BlendState.Alpha` blends it
  over the clear color instead of replacing it.
- `WebImages.load` keeps the pixels bit-exact by default (no color-space
  conversion, straight alpha), as data textures need; pass `colorManaged = true`
  for a photo.
- Not on MRT panels: bind a source panel as a texture of the MRT shapes instead.
- `set(source = null)` removes the source and keeps the pixels already in the
  panel. Pin the size in the same call (`width = …, height = …`) if it came from
  the image.

## 3. Bindings

`p.binding[T]` (or `p.binding(initialValue)`) makes a uniform buffer; update it
with `b.set(v)` / `b := v`, or in place with `b.update(v => v.r = 0.5)` (`v` is
the current value as its own type). Attach values by **field name** with
`"name" := value`:

```scala
shape.bind("mvp" := mvp, "tint" := Vec3(1, 0.5, 0.2))   // raw value auto-boxes
```

Values may be a `BufferBinding`, a raw uniform value (auto-boxed), a
`GPUSampler` (`p.samplerLinear`), a `Panel`, or a `panel.binding(...)`.

`p.samplerLinear` clamps at the edges. For a texture deliberately sampled with
UV running past `[0,1]` — a tile repeated across a large surface — build one
explicitly:

```scala
val tileSampler = p.sampler(
  FilterMode.Linear, FilterMode.Linear, FilterMode.Linear, AddressMode.Repeat,
)
```

Without `AddressMode.Repeat` the out-of-range UV clamps into a smear at the edge
rather than tiling. `bind` matches only on the **field name** and a compatible
**value type** — it is stage-agnostic and never mentions visibility (which is
convenient: the same `bind` call works regardless of stage).

Shader-stage **visibility** is instead declared in the shade's uniform schema
(the `U` type parameter), by wrapping field types: `VertexUniform[T]` /
`FragmentUniform[T]` (bare `T` = both stages; in `layerShade` everything is
fragment, so no wrapper needed). See the
[shader DSL guide](shader-dsl-guide.md).

**Panel textures** are declared as a separate `P` schema of `FragmentPanel`
markers and read via `ctx.textures.<name>`:

```scala
type P = (tex: FragmentPanel)
val shade = p.layerShade[U, P]: program =>
  program.frag: ctx =>
    ctx.out.color := ctx.textures.tex.sample(ctx.in.uv, ctx.bindings.samp)
// bind a source panel:  layer.bind("tex" := sourcePanel, "samp" := p.samplerLinear)
```

**Instances** (one draw per entry, sharing the form/shade) via
`shape.instances.add("model" := m, …)`.

### Uniform arrays

`UniformArray[T, N]` is a fixed-capacity array uniform — `N` is part of the
type, so a shade's declaration and its binding cannot disagree. Element types:
`Float`/`Double`, `Vec2`, `Vec3`, `Vec4`, `Mat2`/`Mat3`/`Mat4`.

```scala
type MaxStops = 8
type U = (stops: FragmentUniform[UniformArray[Vec4, MaxStops]], count: FragmentUniform[Double])

val colors = Arr(Vec4(…), Vec4(…), Vec4(…))   // 3 values, capacity 8
shape.bind("stops" := colors, "count" := colors.length.toDouble)
```

The values travel as a plain `Arr` — the capacity comes from the schema field,
so it is never restated.

**A shorter `Arr` than `N` is explicitly supported**, and it is easy to miss:
normally you would expect the array to have exactly `N` elements, and binding 3
values into an `array<vec4, 8>` looks like a mistake. It is not. This is how one
shade serves a varying number of steps — the capacity is the maximum, a `count`
uniform says how many are live, and the shader loops to `count`:

```scala
loop(1, count.toI32)(i => col := col.mix(stops(i).rgb, …))
```

Elements past the ones written read as zero on a fresh binding. One caveat: **a
later, shorter `set` does not clear the tail** — bind 8 values, then 3, and
elements 3..7 still hold the old ones. That is exactly what `count` masks off,
so the pattern is safe as long as the shader honours it.

A held binding takes its capacity from its own type, so updates stay bare too:

```scala
val stops = p.binding[UniformArray[Vec4, MaxStops]]   // held, updated per frame
stops.set(colors)
```

Where there is no capacity anywhere — no schema field, no binding type — name it
with `asUniform`:

```scala
p.binding(colors.asUniform[MaxStops])              // created with initial values
panel.bind("stops" := colors.asUniform[MaxStops])  // to fill fewer than MaxStops
```

`panel.bind` also takes a bare `Arr`, but sizes the buffer from the values — so
there it must be the full length the shades declare. See
[gotchas](gotchas.md#a-panelbind-array-is-sized-by-the-values-you-pass).

**`N` counts elements, not GPU rows.** WGSL requires a uniform array's element
stride to be a multiple of 16 bytes, so scalars and `Vec2`s are packed four and
two to a `vec4` row — `UniformArray[Double, 8]` declares `array<vec4<f32>, 2>`.
That is invisible from both sides: you bind 8 doubles and index `0..7`. `N` need
not be a multiple of the lane count; `UniformArray[Double, 7]` just leaves the
last lane dead, and still rejects an eighth value.

## 4. The render model (important)

`p.paint(panel)` does, per panel:

1. **Shape pass** — clears to `clearColor` (or loads if none), draws all
   `shapes` into the panel's base texture (with depth/MSAA if enabled).
2. **Layers** — runs each layer in order. A layer reads the previous pass's
   output; the painter auto-injects it as the layer's first panel-texture slot
   **unless** you bind that slot to an external panel (then it reads that
   instead — how a threshold/composite pass reads a separate scene panel).

`p.show(panel)` blits a painted panel to the canvas. Typical frame:

```scala
animate: tpf =>            // tpf is milliseconds (Rust passes seconds — rescale)
  time += tpf
  mvp.set(cam.viewProjMat * model)
  p.paint(panel)
  p.show(panel)
```

Multi-pass: pass panels to `paint` in dependency order, then `show` the last:

```scala
p.paint(scenePanel, bloomPanel, canvasPanel)   // each may sample the earlier ones
p.show(canvasPanel)
```

`p.paintAndShow(panel)` is the one-panel shortcut; `p.draw(shape, clearColor)`
renders a single shape straight to the canvas with no panel (simple demos).

**Static renderings (no `animate` loop) paint in `onResize`** when the canvas
can be resized: a resize clears the canvas, and the callback also runs
immediately, so no separate paint in setup is needed:

```scala
p.onResize: (w, h) =>
  p.paintAndShow(panel)
```

With a fixed-size canvas, a plain `p.paintAndShow(panel)` in setup is enough.

### Mip chains

`p.panel(mips = true)` (or `mipLevels = N`) allocates a mip chain. By default
the painter auto-generates the chain from mip 0 after rendering. If you build
the chain by hand with mip-targeted layers
(`p.layer(shade, mipSource = i, mipTarget = i+1)`), the painter detects that and
**skips** auto-generation so your pyramid survives — this is how bloom
downsample/upsample works (see the `mipmaps` example).

## 5. Camera, transforms, resize

```scala
val cam = PerspectiveCamera(fov = 0.9, aspect = w/h, near = 0.1, far = 100.0, pos = Vec3(0, 1.7, 0))
p.onResize: (w, h) => cam(aspect = w.toDouble / h)   // runs now + on every resize
// per frame:  mvp.set(cam.viewProjMat * obj.modelMat)
```

`Transform` is a mutable TRS (`translation`/`rotation`/`scale`); `SceneObject`
gives `.modelMat` / `.modelViewProjMat(cam)`. For first-person controls, pair
`p.input()` with `BasicFirstPersonCameraController` from
`trivalibs.graphics.scene` — construct it with the camera and the input state,
then call `controller.update(tpf)` each frame before reading `cam.viewProjMat`.
Space and Shift move it up and down; with `fly = false` they do nothing and the
camera keeps its height.

`panel.width` / `panel.height` are the size of a panel at its next `paint`, also
before the first one, for example to give a second panel the same size:
`p.panel(width = base.width, height = base.height)`. They are `Int`s, so convert
one before dividing them.

## 6. Events

Only `onResize` is wired. For pointer/keyboard, either use `p.input()`
([InputState]) or attach DOM listeners to `p.canvas`. Keep event handling out of
the `animate` body.

## 7. The tuning loop — `trivalibs.dev`

Authoring a sketch means editing a constant, rebuilding, and looking. Vite
hot-reloads the new module, which by default drops you back at the camera's
start position — so every rebuild costs a walk back to whatever you were looking
at. `import trivalibs.dev.*` fixes that:

```scala
val cam = PerspectiveCamera(fov = 0.85, near = 0.1, far = 150.0, pos = …)
devPreserve(cam)          // pos + rotH/rotV survive the reload, restored in place
```

- **`devPreserve(cam, label = "camera")`** — round-trips a `PerspectiveCamera`'s
  `pos` / `rotH` / `rotV` through `sessionStorage`, keyed by module URL so
  sketches don't collide. `fov` / `near` / `far` stay from the sketch config and
  `aspect` is left to `onResize`. Returns a handle whose `.reset` wipes it.
- **`devPreserve(key, init)`** — the same for any value with a `DevCodec`,
  returning a `DevVar[T]`; read and write `.value` and the latest is saved on
  the next reload.
- **`devMode`** — `true` under the Vite dev server, `false` in a built sketch
  (it tests `import.meta.hot`, which Vite strips in production, so the branch is
  tree-shaken out). Gate any **development affordance that must not ship** on it
  — a free-flying camera, a debug overlay, a bypass of a constraint the finished
  piece depends on:

  ```scala
  val controller =
    BasicFirstPersonCameraController(cam, input, fly = devMode) // fly in dev, walk in prod
  ```

  Better than a hand-rolled `val Debug = true`, which can be committed in the
  wrong state.

Outside dev mode every one of these is inert, so they cost nothing to leave in.

To see the WGSL the shader DSL generates, set **`p.logShaders = true`** on the
painter: every shade created afterwards prints its module to the console. Put it
at the top of the setup for all shades, or around the one shade to inspect. It
is off by default.

## Where to look next

- Op catalog & shader patterns → [shader-dsl-guide.md](shader-dsl-guide.md)
- Pitfalls (Double-on-left, mip clobber, F32 vs Double) →
  [gotchas.md](gotchas.md)
- Offscreen rendering, readback to pixels, screenshots, GPU selection →
  [painter-setup-guide.md](painter-setup-guide.md)
- Per-symbol API → Metals `get-docs`/`inspect`, or the Scaladoc site
- Canonical code → `examples/*`, one per feature
