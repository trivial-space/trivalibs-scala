# TODOs that don't require full feature documents.

## Panel / Textures

### 🔄 MRT: a generative layer as an alternative to shapes

**Goal:** an MRT panel (several `formats`) can be filled by **one generative
layer** instead of shapes. A layer has a fragment shader with no geometry and no
vertex shader of its own, which is the natural fit for an SDF render or a
raymarcher that writes color, normal and position to separate targets. It must
work alongside the current shape rendering on MRT panels, and must not replace
it.

**Rule:** an MRT panel has **either shapes or exactly one generative layer**.
The layer writes every target in a single pass that does not ping-pong. Nothing
else is supported: no layer stacks, no blending of several layers, no shapes
combined with layers, no layer reading the panel's previous output (ping-pong is
forbidden already), and no static source (forbidden by the texture-sources plan,
§4.2). Inputs come in as explicitly bound panels.

**Current bug (code reading, unverified at runtime):** a non-ping-pong layer on
an MRT panel fails today. The shared layer pass in `paintPanel`
(`painter.scala`) attaches only slot 0, but `renderLayerOnPass` builds the
pipeline with all of `panel.effectiveFormats`. WebGPU requires a pipeline's
targets to match the pass's color attachments, so `setPipeline` fails
validation. The mip-target layer pass has the same mismatch.

**Required changes:**

- In `Panel.set` (the validation choke point): on an MRT panel, throw for shapes
  plus layers, for more than one layer, and for a layer with `mipTarget`.
- In `paintPanel`: when an MRT panel has its one layer, render it in a pass that
  attaches **all** targets, with the same clear or load and MSAA handling as the
  shape pass. Either reuse the shape-pass attachment setup or factor it out.
- Layer shades on MRT must declare one fragment output per target. Check that
  the shader DSL can express multiple outputs in a `layerShade`, as it already
  does for shapes.
- An example: an SDF scene rendered by a single MRT layer into a G-buffer, then
  lit by a single-format panel, the counterpart of `examples/deferred` without
  geometry.

**Doc follow-up:** `docs/guide/gotchas.md` (MRT paragraph, "A layer that
manually binds its first slot is _not_ auto-pong and is fine on an MRT panel")
is untested and, by the bug above, wrong. Rewrite it to the rule above.

**Priority:** Medium. Until then, the working MRT pattern is shapes writing the
G-buffer, read by a separate single-format panel.

---

## GPU resources

### 🔄 Explicit GPU resource freeing across the painter

Independent, tangential workstream — a generally useful library capability for
any sketch that allocates transient GPU resources (e.g. the texture baker's
per-bake `model` binding). trivalibs is still work-in-progress, so filling this
gap is fair game. **Not scheduled** — prebaking will not free its binding for
now; capture the design here until it's worth doing.

Add a public `destroy(): Unit` to the painter classes that own GPU resources:

- **`Form`** (`form.scala`) — destroy the `vertexBuffer` / `indexBuffer` of
  every entry in `buffers`. The teardown already exists internally (it runs on
  `set` when an upload outgrows its allocation); expose it as a public sweep
  over all buffers.
- **`BufferBinding`** (`buffers/…`) — destroy the underlying `GPUBuffer` (the
  WebGPU facade already has `GPUBuffer.destroy()`, `webgpu.scala:139`). This is
  the one the baker would actually use (free the transient `model` binding after
  `p.paint`).
- **`Panel`** (`panel.scala`) — destroy color / pong / msaa / depth textures;
  reuse the existing texture-teardown logic (`panel.scala:133-134, 450-458`). It
  must call `viewsChanged()`, like every other texture or view change: bind
  groups cached on shapes and layers that sample the panel check its `bindEpoch`
  (see the `bindEpoch` contract and
  [binding-resolution-plan.md](done/binding-resolution-plan.md)).
- **`Painter`** — `destroy()` → `device.destroy()`, plus a pending-work drain
  (`queue.onSubmittedWorkDone()`) before it. Deferred out of
  [headless-painter-and-texture-sources-plan.md](done/headless-painter-and-texture-sources-plan.md):
  render-and-exit scripts end with `process.exit(0)` and let the OS reclaim
  everything. Needed once a **long-running** process renders repeatedly — e.g. a
  server rendering images on demand, where each request's painter (or its
  panels) must be freed, and where node-webgpu's keep-alive must be released
  without exiting. A whole-painter `destroy()` sidesteps the ownership question
  below (everything goes), so it can land before per-resource freeing.

  **Browser: destroy + re-init on the same canvas** (in-place hot reload that
  re-runs `sketch(canvas)` without a page reload; recovery from device loss).
  WebGPU allows it, but `device.destroy()` alone leaves page-level hooks behind,
  so `Painter.destroy()` must also tear down what the painter attached:
  - stop the `p.animate` loop(s) — the free `animate` is not painter-owned and
    must be stopped by the caller; one more reason for `p.animate`;
  - `surface.dispose()`: `CanvasSurface` disconnects its `ResizeObserver` and
    calls `context.unconfigure()`;
  - remove `CanvasInput` DOM listeners if `p.input` created one;
  - then `device.destroy()`.

  Re-init needs nothing new: `canvas.getContext("webgpu")` returns the same
  context and accepts a fresh `configure` with the new device, and
  `Painter.init` already requests a **fresh adapter** each time (an adapter can
  create only one device). Recovery = `device.lost` → `destroy()` →
  `Painter.init(canvas)(setup)` again; add `p.onDeviceLost(cb)` exposing the
  lost reason (`"destroyed"` vs a real loss). Today's dev loop doesn't need any
  of this: a rebuilt `main.js` triggers a full page reload, and `trivalibs.dev`
  preserves state across it via `sessionStorage`.

Each class carries a `private var destroyed = false` flag:

- `destroy()` is **idempotent** (no-op if already destroyed) and sets the flag.
- Use-after-destroy **throws** `throw jsError("<Resource>: use after destroy")`
  (plain JS `Error`, per the trivalibs no-Scala-exceptions rule) from the public
  use/mutation entry points — `Form` render/buffer access, `BufferBinding`
  `set`/`update`/bind, `Panel` paint/bind/show/`binding`. The guard is a single
  boolean branch.

**Needs deeper thought — who owns which bindings:** the simple "destroy what I
hold" rule above is only correct for resources the object allocated itself. The
painter has several cases where ownership is conditional:

- **`Shape` / instances** allocate and manage their **own** bindings when handed
  a **raw value** instead of a pre-existing `BufferBinding`. Those
  self-allocated bindings are owned by the shape/instance and are candidates to
  destroy on its teardown; a binding **passed in** by the caller is not —
  destroying it would pull the rug out from under the owner. So `destroy()` must
  track provenance (allocated-here vs. supplied) and only free the former.
- **`Panel` bindings** (not only its textures) fall under the same rule — a
  panel similarly owns bindings it created from raw values but not ones it was
  given.

So the full design needs an ownership/provenance flag per binding before any
class can safely cascade `destroy()` into its bindings. Until that's worked out,
keep `destroy()` scoped to unambiguously-owned resources.

Feasibility / cost notes:

- Guarding only the **public** entry points (not every internal access) keeps it
  cheap and avoids per-inner-loop checks. If a guard would land on a genuine hot
  path, limit it to the outermost call.
- Bundle-size discipline applies (library code): boolean field +
  `throw jsError(...)`, no Scala exception types, no stdlib.
- A small test can assert `destroy()` is idempotent and that a guarded call
  after destroy throws.

**Priority:** Low — transient resources are negligible for the handful-of-bakes
scale; revisit when a sketch churns GPU resources at runtime.

---

## Painter

### 🔄 Sampled depth reads 0 in the headless painter

Found while testing
[binding-resolution-plan.md](done/binding-resolution-plan.md) step 2; present
before that work too. A layer sampling a depth panel
(`(depth: FragmentDepthPanel)`, bound as `scene.binding(depth = true)`, read
with `ctx.textures.depth.load(ivec2(ctx.fragCoord.xy))`) gets 0, where the
scene's full-screen shape writes depth 0.5. Order tried: paint the scene, paint
the reader (lazy depth upgrade), paint the scene again, paint the reader. Not
investigated: whether the depth pass writes into the upgraded texture, whether
`load` on `depth24plus` behaves on node-webgpu's backend, or whether the test
setup is wrong. Check against a browser sketch that samples depth
(`experiments/grid-ceiling`, `src/utils/mirror`).

### 🔄 Type `Form` by its vertex attribute schema

**Gap:** nothing checks that a shape's form and shade agree on the vertex
layout. `p.form[A](…)` checks `A` against its geometry and `p.shade[A, V, U]`
derives the vertex buffer layout (stride, offsets) from its own `A`, but both
drop `A` from their result types (`Form`, `Shade[U, P]`), so
`p.shape(form, shade)` takes any pair. On a mismatch the pipeline reads the
buffer with the shade's stride: a smaller one gives silently garbled vertices, a
larger one garbage or a WebGPU validation error once the reads run past the
buffer. No runtime check compares them.

**Shape:** `Form[A]` and `Shade[A, U, P]`, and `shape` requires matching schemas
— a compile error at the `p.shape(...)` call.

- Compare layouts, not named tuples: a geometry helper's
  `(position: Vec3, uv: Vec2)` against a shade's `(pos: Vec3, uv: Vec2)` is the
  same layout. Compare element types without names (`DropNames`), or offer an
  explicit conversion.
- Layer shades have no vertex input: `EmptyTuple` in that slot.
- User code rarely names these types (`Shade[U, P]` in a few `src/` helpers and
  sketches, `Form` nowhere); most of it is inferred.
- Compile time: one type comparison per `shape` call, small next to `shade` /
  `bind`.

No runtime or bundle-size effect; a type-safety feature only. Came up in
[runtime-performance-plan.md](done/runtime-performance-plan.md) phase 5.

**Priority:** Low — a form and its shade usually sit side by side in a sketch.
Revisit when forms and shades get mixed across files, e.g. once shared `src/`
utils take forms from outside.

### 🔄 Precompute the invariant parts of the pipeline cache key

**Gap:** `Painter.getPipeline` builds its `Dict` lookup key from scratch on
**every draw call** — a nested `blendKeyStr(...)` string, a `formats.join(",")`,
then a nine-part interpolation into a ~60-char string that then gets hashed. Two
of those three allocations are recomputable-once values:

- `blendKeyStr(bs)` is a pure function of an immutable `BlendState` (a
  `js.Object` of `val`s). Compute it lazily on first use and cache it on the
  `BlendState` itself.
- the `formats.join(",")` is stable per render target — cache it on the `Panel`
  (or wherever the format `Arr` is owned) rather than re-joining per shape.

That leaves a single interpolation of ready-made pieces per draw call, with no
change to the cache's structure or semantics.

**Deliberately not doing (yet):** memoizing the resolved pipeline on the `Shape`
(all nine key inputs are stable per shape/target pair, so nine cheap identity
comparisons could skip the string entirely, with the `Dict` still the
authoritative fallback), and the endgame of a bit-packed integer key over a
`js.Map[Int, _]` — that one needs interned numeric ids for `BlendState` and for
format sets. Both are real wins only at thousands of draw calls per frame.

**Priority:** Low — at current draw-call counts (tens of shapes per frame) the
key building is far below measurable. Revisit if `getPipeline` ever shows up in
a profile, e.g. if a sketch moves a large paint loop from `init` into the frame
loop.

**Already done:** the lookup itself is a single `at` + undefined check, not the
`has` + `at` pair it used to be.

---

## Geometry

### 🔄 Face-list geometry with face normals, without a `Mesh`

**Gap:** `toBufferedGeometry(Mesh(faces), MeshBufferType.FaceVertices)` and
`…FaceVerticesWithFaceNormal` need nothing a `Mesh` adds: both write one vertex
per face corner, and a face normal comes from the face's own corners. The `Mesh`
still does its bookkeeping per vertex (a position-key string, a `Dict` lookup, a
`PositionFaceRef`), all setup time and garbage.

**Done:** `facesToBufferedGeometryWithNormal(faces)` next to
`facesToBufferedGeometry(faces)`, and the docs name both as the default.

**Left:**

- Consumer sweep: 5 `FaceVertices` and 10 `FaceVerticesWithFaceNormal` sites in
  the sketch repo wrap a face list in `Mesh(…)` (rooms, templates, experiments,
  `src/utils/room/Hanging.scala`).

**Priority:** Low — setup time only. Cheap, and a prerequisite for the
[`FaceWriter`](#-facewriter--vertices-written-straight-into-geometry) below to
cover the same cases.

### 🔄 `FaceWriter` — vertices written straight into geometry

**Gap:** a hand-written vertex (`(position = Vec3(…), uv = Vec2(…))`) is a tuple
of fresh vectors stored in a `Quad`, so it escapes. The Scala.js optimizer tries
to scalar-replace each level and rolls back each failure: about 24 rollbacks per
hand-written quad. Past 256 in one method (`MaxRollbacksPerMethod`) the method
is linked without closure inlining or scalar replacement. The `@noinline`
polygon builders keep inlined helpers off a caller's budget, but a method's own
vertex literals still count against it: one method with a dozen hand-written
quads crosses it. See
[runtime-performance-plan.md](done/runtime-performance-plan.md), phase 10
consumer findings.

**Shape:** a writer over a preallocated `VertexArray` plus indices, for the
one-vertex-per-corner layouts:

```scala
val g = FaceWriter[RoomVertex](quads = 6)
g.quad(
  (position = Vec3(-hw, hh, hd), uv = Vec2(mu, mv)),
  (position = Vec3(-hw, -hh, hd), uv = Vec2(mu, 1.0 - mv)),
  (position = Vec3(hw, -hh, hd), uv = Vec2(1.0 - mu, 1.0 - mv)),
  (position = Vec3(hw, hh, hd), uv = Vec2(1.0 - mu, mv)),
)
p.form(geometry = g.result)   // BufferedGeometry[RoomVertex]
```

- `quad` / `triangle` are `inline` with `inline` vertex parameters: each vertex
  expands into the compile-time `F32Layout.write` stores, indices appended. The
  tuple and its vectors never escape, so they should be replaced on the first
  attempt — no rollback, no allocation. Expected, not verified: check the
  emitted JS and the patched-linker rollback count.
- An optional face normal, computed at write time from the corners.
- Builds on `VertexArray`, `VertexRef :=` and `BufferedGeometry`; vertex schemas
  stay named tuples.
- Not covered, `Mesh` stays the tool: shared positions, vertex normals, compact
  vertices, `map` / `flatMap`, sections.
- Cost: about 20 stores plus index writes per `quad` call site, roughly the
  replacement boilerplate the optimizer emits today; and a second way to build
  geometry, which the docs must place.

Rejected: an `@inline` class per vertex schema (needs a macro, diverges from
named-tuple schemas); vertices as JS objects (still allocates, removes only the
tuple level).

**Priority:** Low — no sketch crosses the budget today. Revisit when one does,
or when geometry is regenerated per frame.

### 🔄 Additions to the geometry library

Roughly noted, not designed. Each is built when something needs it, by the
guidelines in [geometry.md](../docs/guide/geometry.md), _Extending it_. The
background is in [geometry-core-plan.md](done/geometry-core-plan.md).

- **A polygon divided into triangles**, faces of a region in a frame, `Lerp` for
  vertices with several fields. Until then a polygon with more than 4 points
  cannot go into a `Form`, and `subdivideH` / `subdivideV` / `splitByPlane` need
  a hand-written `Lerp` for named tuples. Designed in the sketch repo's
  `room-passages-plan.md`, `Lerp` in its `vertex-lerp-plan.md`. _Waits for:_
  passages between rooms.
- **`normal` for any polygon in 3D, `edges` for any polygon.** `normal` follows
  the front rule. `edges` of a polygon only follow the path and face nothing.
  _Waits for:_ faces that are not built in place.
- **Operations for 2D and 3D:** center, perimeter, 3D `bounds`. One body per
  dimension; a `transparent inline` extension picks one, as in `graphics/lib`.
  "Center" has to say of what: the points or the area. _Waits for:_ a model that
  needs them.
- **Nearest point on a surface in 3D.** Not the same as `closest` on an outline,
  so it needs its own name. _Waits for:_ physics.
- **`signedDist(p)` for regions, on the CPU and in shaders.** Positive inside,
  like `Plane.signedDist` on the front side; for a list the smallest value.
  _Waits for:_ a second use besides the sketch repo's gallery.
- **`clip(segment)` for regions and lists:** the parts of a line with a start
  and an end. Always complete, also in open space, where `clipLine` leaves out
  the parts without an end. Start and end are two more limits on the walk along
  the line. _Waits for:_ a line in open space.
- **An exact `keepInside` for sharp corners**, only calculated where the two
  passes were not enough, so the usual case costs the same. _Waits for:_ such a
  corner, or physics.
- **2D builders with a vertex function (`uv`)**, like the 3D ones, then also one
  naming scheme for both. _Waits for:_ flat drawings.
- **`rectFromDiagonal(min, max)`.** _Waits for:_ a use.
- **`clean`:** an outline without repeated points and points on a straight side.
  Never called automatically. _Waits for:_ generated or imported outlines.
- **The methods of `Plane` as extensions**, to follow the conventions. _Waits
  for:_ the next change to `Plane`.
- **`mesh.map(f, keepNormals = true)`**, for own normals that stay valid. _Waits
  for:_ a mesh with own normals that is mapped.
- **`frame.at` for any 2D vertex, keeping its other fields**, so
  `quad.map(frame.at)` turns a `Quad[(position: Vec2, uv: Vec2)]` into a
  `Quad[(position: Vec3, uv: Vec2)]`. A prototype works, see _Later_ in the
  plan. _Waits for:_ outlines whose vertices have more fields.

**Priority:** Low — nothing depends on them today.

---

## Uniforms

### 🔄 Integer uniforms — `Int` / `UInt` / `IVec*` / `UVec*` cannot be bound

**Note only, no plan.** All eight integer types have a `WGSLType`
([shader/types.scala:260-323](../src/graphics/shader/types.scala#L260-L323)), so
they can be written in a uniform schema — but none has a `UniformValue`
([buffers/binding.scala:46-104](../src/graphics/buffers/binding.scala#L46-L104)
covers `Float`, `Double`, `Vec2-4`, `Mat2-4` only), so nothing can actually bind
one. Counts and indices therefore travel as `Double`/f32 and get `.toI32`'d in
the shader, which is what every consumer does today.

If a sketch ever needs a genuine integer uniform, **add all forms at once** —
scalar and vector, signed and unsigned — rather than the one shape that happened
to be needed; a half-covered set is worse than none. `UniformArray` of them then
follows from one `UniformArrayElem` instance each, under the lane rule in
[done/uniform-scalar-arrays-plan.md](done/uniform-scalar-arrays-plan.md) (4
lanes for the scalars, 2 for `IVec2`/`UVec2`, 1 for the rest).

**Priority:** Low — no consumer, and the f32 route works.

---

## Shader DSL

### 🔄 Local arrays — indexable `var` inside a shader body

Lifted out of [uniform-arrays-plan.md](done/uniform-arrays-plan.md) as its
milestone 3 when milestones 1 (`UniformArray[T, N]`) and 2 (loop primitives)
shipped. **Deferred, and not committed to** — the API shape below is decided,
the decision to build it is not.

**Gap:** there is no way to declare an indexable `var` inside a shader body.
`UniformArray` is a binding — CPU-written, read-only in the shader — and a local
is a single scalar/vector/matrix. So anything needing _indexed mutable scratch_
is unreachable: sorting a small set, gather-then-scan, a running history of the
last N taps, any loop whose accumulator is per-slot rather than a single value.
It is also what stops `sketches/textures/lines/` from being loop-shaped at all:
its three lines are three separate `VarVec4` locals because `lines[i]` does not
exist.

**Shape.** WGSL wants `var lines: array<vec4<f32>, 3>;` at function scope
(zero-initialised by default). The DSL pieces line up:

```scala
val lines = VarArray[Vec4, 3]("lines")   // ad-hoc, like LetVec4("cur")

Block(
  lines.decl,                            // var lines: array<vec4<f32>, 3>;
  lines.set(0, vec4(…)),                 // element write
  …,
  loop(0, 3): i =>
    col := col.mix(lines(i).xyz, …),
)
```

**Required changes:**

- **Reads reuse `ArrayExpr[E]`** — the indexing surface milestone 1 shipped,
  constant and `IntExpr` forms both. That type is already
  address-space-agnostic, which was the one thing milestone 2 had to preserve;
  it did.
- **Writes are new.** `a(i)` returns the element expression `E`, which carries
  no `:=`. Either a method (`a.set(i, value): Stmt`) or an assignable accessor
  (`a.at(i) := value`, returning an `AssignTarget`). The second matches how
  `ctx.out.color := …` already reads; the first is one fewer concept.
- **`Var` only, not `Let`/`Const`.** Whether WGSL permits a runtime index into a
  _value_ (non-reference) array is to be verified with `naga` rather than
  assumed; restricting local arrays to `var` sidesteps it.
- The local marker's name (`VarArray` / `LocalArray[T, N]`) and whether it is a
  second marker or one array type with an address-space parameter can be settled
  when it is built.

**What it costs, honestly:** an **explicit declaration statement**, which no
other local needs. Every local today declares itself on first `:=`
(`expr.scala:64-68`); an array has no single first assignment, so
`var lines: array<vec4<f32>, 3>;` has to be emitted on its own — one extra
statement in the `Block` and nothing else, and the only local that needs one,
worth a line in the docs. Plus one thing to document rather than discover:
**dynamically indexing a function-local array is a known performance cliff** —
it can push the array out of registers into scratch memory on some GPUs.
Constant indices are free; a loop-variable index is not always.

**Priority:** Low — nothing depends on it, and a capability waits for a real
consumer here. The two `sketches/textures/` bodies are not it (they should stay
unrolled). Revisit when a shader genuinely needs indexed mutable scratch.

---

## JS helpers

### 🔄 `Arr.++=` delegating to native `push`

`Arr` has an inline `+=` that compiles to `push` (`src/utils/js.scala`), but no
`++=`. So `arr ++= x` silently falls back to Scala.js's `Growable.++=`, which
goes through collection machinery, and on an `Arr[String]` appends a string
argument **character by character**. Add inline overloads on `Arr`: one
appending another `Arr` (native `push(...other)` / a push loop), and one for a
single element as a `+=` alias, so the natural builder spelling
(`sb ++= "line"`) is safe and allocation-free. Noticed while writing the WGSL
generators in `shader/lib/noise/worley.scala`, which use `push` for now.

**Priority:** Low — convenience; `push` / `+=` work today.

---

## ✅ Completed

### ✅ CPU noise and CPU / GPU mirrored lib helpers

Done in [`done/cpu-gpu-lib-plan.md`](done/cpu-gpu-lib-plan.md): simplex (2D–4D,
fbm, torus), extended (psrdnoise, 2D / 3D, tiling / rotation / gradient, fbm)
and worley (2D / 3D) on CPU and GPU, one hashed optional `seed`, normalized
fbms, `graphics/lib` (CPU + shared `transparent inline` extensions) mirroring
`graphics/shader/lib`, and the C1–C14 lib conventions.

---

### ✅ Random — missing `Random` helpers from `trivalibs_core`

[trivalibs/src/utils/random.scala](../src/utils/random.scala) now carries
`randInt` / `randIntInRange`, `randBool`, `randSign`, `randNormal01` /
`randNormal11`, `randVec2/3/4()` plus scalar- and per-component-bounded
`randVec*InRange`, and the `Arr` extensions `.pick()`, `.shuffle()` (in place,
Fisher–Yates) and `.shuffled()` (copying). Rust's `rand_in_unit_sphere` /
`rand_vec3_unit` are not ported — no consumer yet.

### ✅ CPU color / coordinate conversions mirroring the shader lib

[math/cpu/color.scala](../src/graphics/math/cpu/color.scala) and
[math/cpu/coords.scala](../src/graphics/math/cpu/coords.scala) — CPU `hsv2rgb`
(+ `Smooth` / `Smoother`), `hsl2rgb`, `rgb2hsv`, `rgb2hsl`, `polarToCart`,
`cartToPolar`, same IQ formulation as the WGSL versions. Both sides are receiver
extensions with identical names (see the CPU/GPU mirroring note above); the
shader lib gained matching `Vec3Expr` / `Vec2Expr` extensions.

### ✅ Math — `quadraticBezier` / `cubicBezier` on Vec2 / Vec3

Ported from Rust `math/interpolation` as statics on the CPU immutable-ops
traits: `Vec2.cubicBezier(t, a, c1, c2, b)`, matching Rust's
`Vec2::cubic_bezier` argument order. Available on `Vec2`/`Vec3` and their
`*Tuple` siblings.

---

### ✅ Form — multiple geometry buffers + grow-only buffer reuse

`Form` now holds an `Arr[FormBuffers]`, each record tracking
`vertexBuffer/indexBuffer` with separate `maxSize` (allocated) and `currentSize`
(in use). Uploads reuse the existing `GPUBuffer` while the new data fits and
only reallocate when it grows; the draw binds the live slice, so a smaller
upload can't leak stale geometry. `form(geometries = …)` /
`form.set(verticesAll = …)` take an `Arr` of buffers, drawn in sequence by one
shape sharing pipeline, bind groups, topology and front face (Rust
`Form::update_all` / `currently_active_buffers`). Verified by
`examples/random_lines`.

### ✅ Documentation — `painter.shape` arg order in docs

Doc note about the arg-order flip has been removed now that the API and all
examples are updated to `painter.shape(form, shade)`.

---

### ✅ API Design — `painter.shape(shade, form)` arg order should match Rust

Swapped to `painter.shape(form, shade)` in `painter.scala` and `shape.scala`.
All example call sites updated.

---

### ✅ Examples — `painter.form().set()` / `.panel().set()` / `.layer().set()`

Collapsed chained `.set()` calls into the factory constructor across all example
files. Pattern: `painter.form().set(vertices = v)` →
`painter.form(vertices = v)`.

---

### ✅ API Design — singular param shortcuts for plural `Arr` params

Added `shape`, `layer`, `format` singular params to `Panel.set()` and
`painter.panel()`. Plural wins when both are supplied. All single-item `Arr(x)`
call sites in examples simplified to use the singular form.

---

### ✅ Math — `IntExt` dedicated Int extension trait

Added `trait IntExt[P]` with `min`, `max`, `clamp`, and step predicates to
`trivalibs/src/utils/numbers.scala`. `given IntExt[Int]` provides the CPU
instance. Standalone `Int` extensions for `abs` and `sign` co-located.

---

### ✅ Math — vector overloads for `fit0111` / `fit1101`

Added `fit0111` / `fit1101` to `Vec2/3/4ImmutableOpsG` (shared trait), CPU
`Vec2/3/4ImmutableOps` (componentwise scalar delegation), and all three GPU
`Vec_Expr` given instances (direct WGSL `v * 2.0 - 1.0` / `v * 0.5 + 0.5`).
Port-comparison doc updated.
