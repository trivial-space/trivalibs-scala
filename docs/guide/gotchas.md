# Gotchas

Non-obvious traps when writing sketches. Most aren't caught by an obvious error
message, so they're worth knowing up front.

## Shader DSL

### One statement per line in raw WGSL

In `WgslFn.raw` / raw-string shade bodies, never put two statements on one line
(project convention) — each gets its own line.

### Angle constants are `Pi` and `Tau`, capitalised

`trivalibs.utils.numbers` (re-exported by `trivalibs.prelude.core`) defines
`inline val Pi` and `inline val Tau` — not `PI` / `TAU`. `Tau` is 2π, one full
turn, and is the constant to reach for: `t * Tau` is one revolution.

### A `var` declares where its first assignment lands

`VarFloat("t")` and friends carry the declaration on their **first** `:=`, so
where that statement sits is where `var t = …;` is emitted — the Scala `val` can
live anywhere.

That matters around loops. A `var` first assigned inside a `loop` / `loopIf`
body is declared inside the loop's braces: re-initialised every iteration, and
gone afterwards (`no definition in scope for identifier` at shade build). Seed
an accumulator **before** the loop:

```scala
val col = VarVec3("col")
Block(
  col := vec3(0.0),          // declares here, in the enclosing scope
  loop(0, n)(i => col := col + f(i)),
)
```

Two corollaries: "first" means first _built_, so statements pre-built into vals
and emitted in a different order carry the declaration with them; and one Scala
`val` per WGSL name — two `VarVec3("col")` instances emit two declarations and
WGSL rejects the redefinition.

`unroll` is the exception that needs no care here: its iterations share one
scope, so a `var` first assigned in the body declares once and assigns after.
What _unroll_ needs instead is a plan for locals declared per iteration, since
they land in the shared scope and the second iteration would redeclare them.
Either give each a name carrying the index — `LetVec4(s"cur$i")` — or wrap the
body in `scope`, which gives every iteration its own WGSL block so plain
`LetVec4("cur")` is correct in all of them:

```scala
unroll(3): i =>
  scope:
    val cur = LetVec4("cur")   // a separate `cur` per iteration
    Block(cur := stops(i), col := col.mix(cur.rgb, w(i)))
```

The accumulator rule applies to `scope` exactly as to `loop`: `col` above is
seeded outside, so only its assignment is inside the braces.

### Sampling inside a loop

`textureSample` needs uniform control flow. A loop bound read from a uniform
keeps it (verified: a `textureSample` inside `for (… i < i32(taps) …)` passes
`naga`), but a bound or a `break` that depends on per-fragment data does not —
use `.sampleLevel(…)` or `.load(…)` there.

### `Let`-local names can shadow a WGSL builtin

A `LetFloat("mix")` / `VarVec3("step")` emits a WGSL `let mix = …`, which then
shadows the builtin of that name for the rest of the function — and a later
`.mix` / `lerp` in the same body fails to parse. It only bites when something
_after_ the local uses the builtin, so it can survive a long time before an
unrelated edit trips it. Avoid builtin names (`mix`, `step`, `clamp`, `fract`,
`length`, …) for locals.

## Panels, layers & mips

### A layer's first texture slot is auto-injected

A `Layer` with a panel schema `P` normally reads the previous pass's output,
auto-bound to its first panel slot. To read a **different** panel at that slot
(e.g. a threshold/composite pass reading a separate scene panel), bind it
explicitly: `layer.bind("scene" := scenePanel, …)`. Then the painter uses your
binding instead of the auto-injected one.

Leaving the first slot unbound makes the layer _auto-pong_: the painter
ping-pongs it against a scratch target so it can read the previous result and
write the next. Consequence: **an MRT panel (multiple `formats`) cannot host an
auto-pong layer** — ping-pong is single-target by design, so it can't
post-process multiple render targets. The panel throws at construction; compose
a chain of single-format panels instead (each panel does one thing, the next
reads the previous panel's output). A layer that manually binds its first slot
is _not_ auto-pong and is fine on an MRT panel.

The first slot also counts as bound when the panel binds it
(`panel.bind("scene" := …)`), or when **every** instance of the layer binds it.
So a layer whose instances each sample their own texture (one additive draw per
light, deferred-style) composites onto the live result instead of ponging. If at
least one draw leaves the slot empty, the whole layer pongs: it renders all its
instances into a cleared scratch target — the instances that bound the slot read
their texture, the others the previous result — and that composite replaces the
result. In short: **a layer that reads the previous output replaces it; a layer
that doesn't composites onto it.**

### Panel-level bindings fill a shape's _unbound_ slots — reuse a shape across panels

`panel.bind("name" := value)` supplies a uniform / sampler / texture to every
shape the panel draws, but only for slots the shape itself left unbound (shape
bindings always win; the panel only fills nulls). So one shape instance can live
in two panels and read a _different_ value for the same uniform from each — e.g.
a wall shape bound with just its texture, reading `vp` from
`scenePanel.bind("vp" := sceneVp)` in the normal pass and
`mirrorPanel.bind("vp" := mirrorVp)` in a reflection pass. No per-frame
rebinding, no duplicate shapes. (Works for group-0 uniforms, not just textures.)

### Depth textures: bind with `binding(depth = true)`, single-level, lazy-sampleable

Sample a panel's depth attachment by binding `panel.binding(depth = true)` to a
field declared with a `*DepthPanel` marker (`FragmentDepthPanel`, …); it reads
as a `DepthTexture2D`. Two traps: (1) the depth attachment is **single-level** —
the mip pyramid is built on the color texture, so there's no depth
`sampleLevel`; use `.load` (no sampler) or `.sample`. (2) The depth texture is
**lazily recreated as sampleable the first time it's sampled**, so the very
first frame reads an empty depth — a one-frame startup glitch, harmless in an
animation loop (each `paint(panel)` submits separately, so it's not a validation
error). Sampling the depth of a **`multisample = true`** panel works too: the
painter resolves the MSAA depth to a single-sample texture (an internal pass
after the shapes) and hands that back, so you still read a plain
`texture_depth_2d` — no special handling needed (it uses subsample 0, which is
fine for depth-driven effects like fog/DOF).

### Freeze one-shot panels: MSAA and scratch textures outlive the paint

A panel keeps every texture it paints with for as long as it lives: the 4× MSAA
buffer of a `multisample = true` panel (four times the size of its color
texture), the pong scratch, an unsampled depth. For a panel painted once — a
bake sampled for the rest of the run — that is dead weight, and with many such
panels it is what runs a mobile GPU out of memory. Call `panel.freeze()` right
after its `paint`: only the sampled color textures with their mips stay, plus
the depth if `binding(depth = true)` was bound **before** the freeze. A frozen
panel is final — `paint` and `set` throw, and it no longer follows the surface
size.

### `paint` order matters; `show` presents

`paint(a, b, c)` renders in order — list panels so a panel that samples another
comes after it. Nothing reaches the canvas until `show(panel)`. `paintAndShow`
is just `paint` then `show` for one panel.

### A source panel without shapes can still need `paint`

A panel whose only content is a `source` is filled by `set` alone, at any size
and format. Two options make it a painted panel even with no shapes or layers:

- `sourceBlend` (blending over the clear color)
- `followSurface = true` (its size comes from the canvas, so paint it in
  `onResize`)

A painted panel stays blank until painted — no error — and after each
`set(source = …)` it shows the new image only from its next `paint`. When in
doubt, put the panel in the `paint` list: on a source-only panel `paint` does
nothing, so it costs nothing.

### Panels are float, the canvas is not

A panel without a `format` is `Rgba16Float`: values above 1 and below 0 survive
from panel to panel (bloom, tone-mapping), and only `p.show` cuts them off. What
follows from it:

- A shader that relied on the cut has to `.clamp01` itself, mainly before
  `BlendState.Additive` or in a panel that keeps drawing over itself.
- NaN survives too, e.g. from `pow` of a negative number, and spreads through
  blending and mips.
- Float does not mean linear: shaders write finished display values, `p.show`
  copies them unchanged.
- It takes twice the memory of an 8-bit panel. **Give every texture that is
  painted once and kept `format = TextureFormat.Rgba8Unorm`**, unless it holds
  values above 1: many or large ones run a mobile GPU out of memory, which
  crashes the page, not always at the same point. The few panels painted per
  frame at canvas size can stay float.
- `Painter.init(canvas, panelFormat = TextureFormat.Surface)` makes all panels
  of a sketch 8-bit, the format of the canvas.

A panel with a `source` keeps the format of the source. MRT:
`formats = Arr(TextureFormat.Rgba8Unorm, TextureFormat.Rgba16Float, …)` matching
the shader's `FO` output schema. Formats are the typed `TextureFormat` constants
— not raw strings.

## CPU math & buffers

### GPU buffers are F32; CPU math is Double

Uniform bindings and vertex data are `Float32Array`s; the mutable `Vec3`/`Mat4`
classes and tuples are `Double`. Writing into a buffer rounds to f32, so what
comes back out — `binding.get`, the value `binding.update` hands you, a
`Vec3Ref` into vertex data — is f32-rounded. Keep simulation state that
accumulates frame over frame in `Double` classes when the rounding matters.
**WGSL has no f64 type** (render _or_ compute), so anything bound to a shader is
F32 — the `…dBuffer` (F64) struct layouts in `trivalibs.bufferdata.math` are
CPU-side only, never uploaded to the GPU.

### Vertices without names match a shade by order

A form gives a shade its attributes by name. Only vertices that are plain
tuples, such as `allocateAttribs[(Vec3, Vec3)]`, have no names, so the shade has
to list all fields in the order of the data. Two fields of the same type in the
wrong order compile and draw wrong. Name the fields to avoid it, see
[sketch-authoring-guide.md](sketch-authoring-guide.md#vertices-without-names-match-by-order).

### A `panel.bind` array is sized by the values you pass

`shape.bind` / `layer.bind` read the shade's schema, so a bare `Arr` takes the
declared capacity and may be **shorter** than it — bind 3 stops into an
`array<vec4, 8>` and the rest stay zero, masked by a `count` uniform.

`panel.bind` has no schema: it binds by name for whatever shades use the panel,
which is what lets one view matrix serve many pipelines. A bare `Arr` is legal
there too, but the buffer is sized **from the array itself**, so it has to be
the full length every consuming shade declares:

```scala
panel.bind("stops" := colors)                 // colors.length must equal the shades' N
panel.bind("stops" := colors.asUniform[8])    // …or name the capacity to fill fewer
```

Pass a short array and the buffer is too small for the shader's declared type —
a WebGPU validation error at draw time, not at the bind call. That is the same
trade `panel.bind` already makes for types: it accepts a `Vec3` where the shade
wants a `Mat4`, and fails at runtime too.

`p.binding(...)` with initial values has no field either, so it wants
`asUniform[N]`.

### No quaternion on the GPU

WGSL has no quaternion type. Do quaternion math on the CPU (`Quat`) and upload a
rotation `Mat3`/`Mat4` to the shader.

### Matrices are column-major

`Mat*` store column-major (WGSL convention) — relevant if you index raw buffer
data; the `*` operators and factories handle it for you.

## App loop

### `tpf` is milliseconds

`animate(tpf => …)` passes **milliseconds** since the last frame (the Rust
painter's `frame` gets seconds). Scale accordingly (`time += tpf * 0.001`).

### `tpf` has a maximum

After a pause, such as a background tab, `tpf` is at most 125 ms, so nothing
jumps. Below 8 frames per second the animation therefore runs slower than the
clock. `animate(maxFrameTime = 250.0): tpf => …` sets another limit, and
`Double.PositiveInfinity` none, for a time that must follow the clock.

A walking camera moves at most `speed * maxFrameTime` per frame and direction,
diagonally 1.4 times as far. Keep that below the distance it holds to walls, or
it can skip through a thin one.

### Resize callback runs immediately

`p.onResize(cb)` invokes `cb` once right away with the current size, then on
every resize — so initialise aspect-dependent uniforms there, don't duplicate
the setup before it.

### Events beyond resize are manual

Only `onResize` is wired. Use `p.input()` (`InputState`) or DOM listeners on
`p.canvas` for pointer/keyboard; keep them out of the `animate` body.

## Tooling

### One `@JSExportTopLevel` name per build input

The sketch build passes a whole sketch **directory** to scala-cli, so every
`.scala` under it is linked together. Two files exporting the same top-level
name — e.g. a sketch directory that ends up nested inside another one — fail at
link time with:

```
Conflicting top level exports for module ModuleID(main), name sketch involving
sketches.a.A$package$, sketches.b.B$package$
```

The message names the two packages but says nothing about directory nesting,
which is usually the actual cause. Check that no sketch directory sits inside
another.

### A fresh Metals MCP / session is needed after `.mcp.json` changes

The Metals MCP server is written to `.mcp.json` on first enable; a Claude Code
session started before it existed won't have the `metals` tools — start a new
session. `.mcp.json` is gitignored (dynamic per-machine port).
