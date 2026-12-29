# Completed independent TODOs

Finished entries of [independent-todos.md](../independent-todos.md). A new one
goes on top; entries are not updated afterwards.

## ✅ Type `Form` by its vertex attribute schema

Superseded by the sketch repo's `form-attributes-plan.md`, which also lets one
form serve many shades. `p.shape` checks at compile time that the form has the
attributes of the shade. Unlike planned here, names count: attributes are
matched by name, not by layout.

---

## ✅ CPU noise and CPU / GPU mirrored lib helpers

Done in [`cpu-gpu-lib-plan.md`](cpu-gpu-lib-plan.md): simplex (2D–4D, fbm,
torus), extended (psrdnoise, 2D / 3D, tiling / rotation / gradient, fbm) and
worley (2D / 3D) on CPU and GPU, one hashed optional `seed`, normalized fbms,
`graphics/lib` (CPU + shared `transparent inline` extensions) mirroring
`graphics/shader/lib`, and the C1–C14 lib conventions.

---

## ✅ Random — missing `Random` helpers from `trivalibs_core`

[trivalibs/src/utils/random.scala](../../src/utils/random.scala) now carries
`randInt` / `randIntInRange`, `randBool`, `randSign`, `randNormal01` /
`randNormal11`, `randVec2/3/4()` plus scalar- and per-component-bounded
`randVec*InRange`, and the `Arr` extensions `.pick()`, `.shuffle()` (in place,
Fisher–Yates) and `.shuffled()` (copying). Rust's `rand_in_unit_sphere` /
`rand_vec3_unit` are not ported — no consumer yet.

## ✅ CPU color / coordinate conversions mirroring the shader lib

[graphics/lib/color.scala](../../src/graphics/lib/color.scala) and
[graphics/lib/coords.scala](../../src/graphics/lib/coords.scala) — CPU `hsv2rgb`
(+ `Smooth` / `Smoother`), `hsl2rgb`, `rgb2hsv`, `rgb2hsl`, `polarToCart`,
`cartToPolar`, same IQ formulation as the WGSL versions. Both sides are receiver
extensions with identical names (see the CPU/GPU mirroring note above); the
shader lib gained matching `Vec3Expr` / `Vec2Expr` extensions.

## ✅ Math — `quadraticBezier` / `cubicBezier` on Vec2 / Vec3

Ported from Rust `math/interpolation` as statics on the CPU immutable-ops
traits: `Vec2.cubicBezier(t, a, c1, c2, b)`, matching Rust's
`Vec2::cubic_bezier` argument order. Available on `Vec2`/`Vec3` and their
`*Tuple` siblings.

---

## ✅ Form — multiple geometry buffers + grow-only buffer reuse

`Form` now holds an `Arr[FormBuffers]`, each record tracking
`vertexBuffer/indexBuffer` with separate `maxSize` (allocated) and `currentSize`
(in use). Uploads reuse the existing `GPUBuffer` while the new data fits and
only reallocate when it grows; the draw binds the live slice, so a smaller
upload can't leak stale geometry. `form(geometries = …)` /
`form.set(verticesAll = …)` take an `Arr` of buffers, drawn in sequence by one
shape sharing pipeline, bind groups, topology and front face (Rust
`Form::update_all` / `currently_active_buffers`). Verified by
`examples/random_lines`.

## ✅ Documentation — `painter.shape` arg order in docs

Doc note about the arg-order flip has been removed now that the API and all
examples are updated to `painter.shape(form, shade)`.

---

## ✅ API Design — `painter.shape(shade, form)` arg order should match Rust

Swapped to `painter.shape(form, shade)` in `painter.scala` and `shape.scala`.
All example call sites updated.

---

## ✅ Examples — `painter.form().set()` / `.panel().set()` / `.layer().set()`

Collapsed chained `.set()` calls into the factory constructor across all example
files. Pattern: `painter.form().set(vertices = v)` →
`painter.form(vertices = v)`.

---

## ✅ API Design — singular param shortcuts for plural `Arr` params

Added `shape`, `layer`, `format` singular params to `Panel.set()` and
`painter.panel()`. Plural wins when both are supplied. All single-item `Arr(x)`
call sites in examples simplified to use the singular form.

---

## ✅ Math — `IntExt` dedicated Int extension trait

Added `trait IntExt[P]` with `min`, `max`, `clamp`, and step predicates to
`trivalibs/src/utils/numbers.scala`. `given IntExt[Int]` provides the CPU
instance. Standalone `Int` extensions for `abs` and `sign` co-located.

---

## ✅ Math — vector overloads for `fit0111` / `fit1101`

Added `fit0111` / `fit1101` to `Vec2/3/4ImmutableOpsG` (shared trait), CPU
`Vec2/3/4ImmutableOps` (componentwise scalar delegation), and all three GPU
`Vec_Expr` given instances (direct WGSL `v * 2.0 - 1.0` / `v * 0.5 + 0.5`).
Port-comparison doc updated.
