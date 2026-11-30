# Runtime performance — inline math, F32 buffers, lean linked output

**Status: plan, not started. One phase-1 item landed ahead of it on 2026-11-29:
the dev-linker cast in `bufferdata`'s setters (§3.4). The consumer's build setup
it relies on is done (§2.0).** Takes over the roadmap from the ClojureScript
research repo (`documents/research/scala-math-buffer-analysis.md` there, with
its benchmark code under `experiments/scala-math/`) and extends it with a second
pass over the linked JS of a large program. The research measured against
trivalibs at `76ba5f1`; the numbers below are copied from it so this document
stands on its own.

Goal: the idiomatic forms of the CPU math and buffer API compile to the code one
would write by hand, in every program, whatever else that program links. Today
that holds only by accident of what a program uses. A second finding came out of
the same inspection and is planned here too: the library's `inline` derivations
are most of what a consumer waits for when a file recompiles (§2.5, phase 9).

## Companion documents

- [math-ops-specialization-analysis.md](math-ops-specialization-analysis.md) —
  inline traits vs. `@inline` vs. `inline`; its recommendation (2) is phase 2
  here.
- [f32-array-plan.md](f32-array-plan.md) — the earlier `FloatArray` / `FN` leaf
  type design. **Superseded by §3.2**: same motivation (Float32Array instead of
  DataView), but the layout knowledge moves onto `WGSLType` instead of a second
  set of leaf types. Move it to `done/` as a historical record when phase 3
  lands.
- [done/js-compiled-output-performance-analysis.md](done/js-compiled-output-performance-analysis.md)
  — the first pass over emitted JS (A1–A3, B1, B2 done). §2.4 below revisits
  what it left open.
- The consumer repo's `documents/sketch-dev-build-plan.md` — the build lanes
  this plan measures with: per-class dev output, the shared library jar, the
  checked-cast sweep. Done; what it hands over is §2.0. Its phase 5 (measuring a
  sketch split into files) waits for phase 9 here.

---

## 1. Context

Three mechanisms cost time on CPU paths today. All were measured (node / V8 and
bun / JSC, ns per iteration, full link):

| Workload                                    | Library today | Prototype with the fix | Hand-written |
| ------------------------------------------- | ------------: | ---------------------: | -----------: |
| vec3 `mix`, operators                       |   15.1 / 22.0 |              7.5 / 8.2 |    1.8 / 1.8 |
| vec3 `mix`, in-place on `StructRef` (F32)   |   37.7 / 28.1 |              7.4 / 4.3 |            — |
| particle step, in-place on the class        |   37.5 / 28.5 |             7.9 / 12.3 |    5.1 / 4.2 |
| particle step, packed GPU layout            |    1,300 / 67 |            18.4 / 10.1 |    6.7 / 5.0 |
| same layout, F32 through DataView vs. array |   14.9 / 21.2 |              6.7 / 5.0 |            — |
| `mat4 * vec4`, allocating                   |   17.9 / 23.2 |            — (phase 8) |            — |

1. **Ops traits are one shared function per op.** `Vec3ImmutableOps.+`,
   `Vec3MutableOps.mulS`, `Mat4MutableOps.set` each link as a single `$f_…`
   function taking the representation as `$thiz` and the accessors as a given.
   The Scala.js optimizer devirtualizes it only while one representation is
   reachable. One tuple op or one `StructRef` op anywhere in the program turns
   every call of that op into virtual `create` + accessor calls, and doubles
   crossing those calls get boxed.
2. **`StructArray` element access allocates `js.Object`s.**
   `BufferView extends js.Object` gets a constructor that runs
   `Object.defineProperty` per field; `arr(i)(k)` builds two. V8 does not
   optimize them away (1,300 ns per particle).
3. **DataView storage.** For 4-byte fields a `Float32Array` store is 2.2× (V8)
   to 4.2× (JSC) faster than `setFloat32`, and needs no `Math.fround`.

The per-frame cost in today's sketches is small (11 µs for 64 swaying
paintings). The changes matter for CPU particle and geometry work — geometry
building is setup time, which is also reload time in a live session — and for
making the library's own rule ("no typeclass / given dispatch on CPU hot paths",
`CLAUDE.md`) true in every program.

---

## 2. Findings in the linked output

§2.1–2.3 are the research's findings, re-checked on a current link. §2.4 is new:
a `jsMode full` + `smallestmodules` link of a large consumer program
(`rooms/columns` in the sketches repo: 290 modules, 1.58 MB unminified), read
module by module. §2.0 says how to reproduce such links now, and which compile
they must come from.

### 2.0 Measuring setup (from the consumer's build work, 2026-11-28 to 11-30)

**Tools.**

| Link                                            | Command                                                     | Library compiled          |
| ----------------------------------------------- | ----------------------------------------------------------- | ------------------------- |
| a sketch, `full` + one module per class         | `bun run sketch:dev <path> --full` (sketches repo)          | alone, as the shared jar  |
| a sketch, dev linker (checked casts), per class | `bun run sketch:dev <path>`; all: `bun run sketches:dev -k` | alone, as the shared jar  |
| a sketch as shipped (`full`, one file)          | `bun run sketch <path>`                                     | alone, as the shared jar  |
| the examples, `full` + one module per class     | `bun run examples:inspect` (here)                           | together with `examples/` |
| the examples, dev linker                        | `bun run examples:inspect --js-mode dev`                    | together with `examples/` |

The sketch output lands in `dev-out/<path>/` and is pruned after each build to
exactly the modules `main.js` reaches, so a module listing is a reachability
listing. `examples:build` wipes `examples/out` first, so an inspect build never
leaks into a deploy.

**Measure on separately compiled library output.** The same library sources give
different IR depending on what they are compiled with. In a combined compile
(library + consumer in one scalac run) scalac emits trait-initializer calls
(`$init$`) it cannot yet prove empty, e.g. in `Quat$given_Vec4Mutable_Quat$`.
Compiled alone, as the jar, they are absent, and the optimizer then inlines the
`Vec4Base` accessors: `quatMul` became `q.w * p.x + …` instead of
`x$2.P(q) * x$2.Q(p) + …`, and `Quat`'s fields kept their names. Of 22 sketches
built both ways, 2 were ~430 bytes smaller on the jar, 16 identical, 4 differed
in naming only (sketches-repo plan, phase 4). Since every sketch build now uses
the jar, **jar-compiled output is what ships**. Consequences here:

- §2.1's given dispatch (`Vec4MutableOps.set` through two givens) and §2.4's
  link came from a combined compile. Phase 0 re-checks them on a jar-compiled
  `rooms/columns` link before anything is built on them; some of that dispatch
  may be this artifact rather than library design.
- `examples:inspect` is a combined compile too (`src` + `examples` in one
  project). Good for attribution, but exit criteria about dispatch and size are
  judged on jar-compiled consumer output, or the examples are linked against a
  separately compiled `src` (phase 0 decides).

**Loop times this plan works against** (host, warm bloop): a `Columns.scala`
edit (1031 lines, seven shades) rebuilds in 2.8–3.45 s, dev link included —
confirms §3.1's "about 3 s of a 3.5 s rebuild". A trivalibs save during a
consumer `sketch:watch` costs ~11–12 s to the reloaded sketch: jar rebuild (3–4
s), watch restart, full recompile of the sketch against the new jar (~8 s). For
long stretches of library work, `sketch:watch <path> --lib-src` compiles
trivalibs as source instead (incremental, slower link). The jar is named by a
content hash and never rewritten in place: a change to a `private inline` helper
in a jar rewritten under the same path is not seen by zinc, and the consumer
keeps the old inlined code.

### 2.1 Ops dispatch in a real program

- `Vec3ImmutableOps.addVec` / `mulScalar`: monomorphic
  (`new Vec3(v.w + other.w, …)`), because only the `Vec3` class is linked.
- `Vec4MutableOps.set`, `Mat4MutableOps.set` — the uniform writes behind
  `binding.set(…)` / `:=` — dispatch every component through two givens:

  ```js
  function $f_…Vec4MutableOps__set…($thiz, v, x$2, other, x$4) {
    x$2.hz(v, +x$4.ab(other))
    x$2.hA(v, +x$4.ac(other))
    …
  ```

- The shared helpers and their given modules are 55 modules under
  `trivalibs.graphics.math*` in that link.

### 2.2 `js.Object` classes constructed at runtime

| Class                        | Created                                               | Verdict                                                           |
| ---------------------------- | ----------------------------------------------------- | ----------------------------------------------------------------- |
| `BufferView` (`bufferdata`)  | per `StructArray` element access                      | phases 3–6 remove it from the core                                |
| `PanelBinding`               | per `panel.binding(…)` and per `bind("tex" := panel)` | plain `final class`; drops the prelude's alias workaround         |
| `BlendFn`, `BlendState`      | presets once; read once per new pipeline              | optional: plain classes, converted with `Obj.literal` on use      |
| `WgslFnData` (name/src/deps) | per `WgslFn`, at shader build                         | check why it is a `js.Object`; plain class unless JS reads fields |

`@js.native` facades and non-native traits describe objects that come from JS or
from literals and cost nothing.

### 2.3 Size and padding knowledge exists four times

`WGSLType` givens (`byteSize`, `alignment`, `vertexFormat`), their
`AttribBuffer` / `UniformBuffer` members, `UniformValue` givens and
`UniformArrayElem` givens all describe the same eight value types. They have
drifted: `alignment` is read nowhere; `WGSLType[Mat3].byteSize` is the packed 36
while WGSL's `mat3x3<f32>` occupies 48.

### 2.4 New: what else the per-class link shows

Bytes by top-level package in that link:

| Package                   | Modules |  Bytes | Share |
| ------------------------- | ------: | -----: | ----: |
| consumer (sketch + utils) |      29 | 744 KB |  47 % |
| `trivalibs.*`             |     161 | 529 KB |  34 % |
| `scala.*`                 |      93 | 180 KB |  11 % |
| `java.*` (core runtime)   |       6 | 125 KB |   8 % |

The library rule is "zero Scala stdlib at runtime". 93 `scala.*` modules say
otherwise. Each leak, with the module that imports it:

| #   | Leak                                                                                               | Pulled in by                                                                                                                  | Fix                                                                                       |
| --- | -------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------- |
| L1  | `RuntimeLong` (emulated 64-bit integers)                                                           | `NumExt.round`: `Math.round(p).toDouble` is `java.lang.Math.round`, which returns `Long`                                      | `js.Math.round(p)`. Every CPU `x.round` and `vec.round` goes through a Long today         |
| L2  | `scala.runtime.Tuples$` (21 KB), `Tuple1`–`Tuple22`, `Product1`–`Product22`, `TupleXXL`            | `geometry/buffers.scala` `VertexLayoutHelper.cons` / `leaf`: builds a runtime `Tuple` with `*:` **per vertex**                | phase 5 writes fields at compile-time offsets; no tuple is built                          |
| L3  | `WrappedVarArgs`, `mutable.ArraySeq`, `scala.Array$`                                               | varargs at shader-build call sites: `shader/lib/noise` (`Extended.wgsl`, `Simplex.wgsl`, `NoiseCommon`)                       | accepted for one-shot shader building today; concrete arities where a lib fn has ≤ 4 args |
| L4  | `js.WrappedArray`                                                                                  | `shader/derive.scala`                                                                                                         | native `Arr` method                                                                       |
| L5  | `js.WrappedDictionary`                                                                             | `geometry/Mesh`: `dict(k)` / `dict(k) = v`                                                                                    | `Dict` `.at` / `.set` (the known trap in `CLAUDE.md`)                                     |
| L6  | `immutable.Range` (+ iterator, `IndexedSeq`), `List$`, `StringOps$`, `Predef$`, `Manifest` classes | not yet attributed: no trivalibs module imports them directly, so either consumer code or a transitive stdlib path from L2–L5 | attribute in phase 0 by removing L1–L5 first and re-listing                               |

L2 is the one with a runtime cost beyond size: every vertex of every mesh
conversion allocates a tuple chain and walks it generically. Mesh building is
setup time for every sketch that uses `toBufferedGeometry`.

Per-frame painter path (`painter.scala`), read at source level:

| #   | Finding                                                                                                                                                                                           | Assessment                                                                                                                                |
| --- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| P1  | `getPipeline` builds its cache key on **every draw call**: an interpolated string with `shade.id`, `blendKeyStr(…)` (a second interpolation), `formats.join(",")` and five more fields            | cache the pipeline on the shape / layer per target configuration (formats array identity + depth + msaa); fall back to the key on a miss  |
| P2  | One `createCommandEncoder` + `queue.submit` per panel, plus one more per ping-pong layer, per mip-target layer and for a depth resolve                                                            | measure submits per frame in a multi-panel example first; one encoder per `paint(…)` call is possible because passes already run in order |
| P3  | With panel runtime bindings (`runtime != null`), both bind groups are rebuilt for every draw: two `createBindGroup` calls and their descriptor objects per shape per frame, bypassing `BindCache` | extend `BindCache` with the runtime dictionary's version, as it already does for `bindVersion` / `bindEpoch`                              |
| P4  | Render-pass descriptors and attachment literals per pass                                                                                                                                          | tens of nanoseconds against the WebGPU calls they feed; not a candidate                                                                   |
| P5  | `Arr(preferredFormat)` allocated per `renderShapeOnPass` / `renderLayerOnPass` call when `formats` is null                                                                                        | only the `draw` path; hoist to a field if P1 touches the code anyway                                                                      |

Minor, from the research: given aliases (`given Vec3ImmutableOps[Vec3] = Vec3`)
are lazy vals fetched through an init-checked accessor per op call. The JIT
inlines it; phase 2 removes the fetch along with the call.

### 2.5 New: compile time of library calls in user code

Not a runtime cost, but found with the same tools and decided by the same code.
A scalac trace (`-Yprofile-enabled -Yprofile-trace`) of a 1000-line consumer
file with seven shades, on a bloop that was not warmed up — the shares count,
not the milliseconds:

| Phase                            |    ms | Share |
| -------------------------------- | ----: | ----: |
| inlining                         | 4,163 |  68 % |
| typer                            |   968 |  16 % |
| erasure + transforms             |   530 |   9 % |
| backend (`genSJSIR`, `genBCode`) |   346 |   6 % |

Inlining by library entry point (outermost `inline` call, inclusive, over the
whole 17-file compile):

| Call                 | Calls |    ms | ms per call |
| -------------------- | ----: | ----: | ----------: |
| `p.shade(…)`         |     7 | 1,079 |         154 |
| `.bind(…)`           |    21 |   523 |          25 |
| `p.layerShade(…)`    |    12 |   430 |          36 |
| `Arr(…)`             |   154 |   445 |           3 |
| `binding.set(…)`     |    27 |   214 |           8 |
| `toBufferedGeometry` |     4 |   105 |          26 |
| `p.binding[…]`       |    21 |   103 |           5 |

Where it goes inside those calls:

- **One recursive `inline` walk per derived property.** `shade` walks each
  named-tuple schema separately for names (`fieldNamesImpl`, 336 expansions in
  that compile), WGSL types, builtins, vertex formats, byte sizes, sampler
  checks, bind-group entries, panel declarations. Each walk is an
  `inline erasedValue[T] match` recursion that the compiler re-types at every
  step, and each emits its own `Arr(x) ++ rest` chain into the consumer's
  bundle.
- **`bind`** repeats name lookup (`containsNameImpl`), type check
  (`checkFieldTypeImpl`) and value dispatch (`bindFieldValueImpl`,
  `processEntry`) per pair.
- **`Arr(…)`**: 3 ms per call is small, but it is the most frequent inline call
  in the library and in user code.

A file with no painter calls spent 29 ms in the inlining phase. So the
consumer's rebuild time is, to a first approximation, a count of `shade` /
`layerShade` / `bind` calls in the edited file.

---

## 3. Design

### 3.1 Small math ops inline at the call site

Componentwise ops and scalar broadcasts get inlined, so every call site has its
own monomorphic code whatever else is linked. Two ways to say it:

|                         | `inline` (Scala 3 keyword)                                                | `@inline` (Scala.js annotation)                         |
| ----------------------- | ------------------------------------------------------------------------- | ------------------------------------------------------- |
| happens                 | in scalac, at every call site, on every compile of the calling file       | in the Scala.js optimizer at link time                  |
| guarantee               | always                                                                    | a hint; needs the optimizer to resolve the given module |
| cost                    | larger trees to type-check and pickle in **user** code                    | optimizer work, incremental in watch mode               |
| generic callers (`[V]`) | keep working: an `inline def` implementing an abstract def stays callable | keep working: it stays a plain method                   |

Both end in the same emitted JS
([math-ops-specialization-analysis.md](math-ops-specialization-analysis.md)).
**Default to `@inline`.** In the consumer's live-coding loop scalac is the
bottleneck by a wide margin — about 3 s of a 3.5 s rebuild for a 1000-line
sketch file, against 0.4 s for the dev link — and two thirds of that scalac time
is already `inline` expansion (§2.5). Work that can move from the frontend to
the linker should. Phase 2 measures both variants on emitted JS, bundle size
**and** compile time of a math-heavy file, and switches an op to the keyword
only where the hint is declined.

Large ops stay functions: `inverse`, `matMul`, `perspective`, `lookAt`,
`fromTranslationRotationScale`, Bézier, quaternion ops.

The math classes become `final` (`Vec2–4`, `Mat2–4`, `Quat`). It changes no
emitted JS; it states that they are values. They stay plain Scala classes, never
`js.Object` (311 vs. 5.5 ns per allocation on V8).

### 3.2 `WGSLType` is the single source of truth for f32 layout

Scope facts that make this possible: uniforms are f32 only (`Float`, `Double`,
`Vec2–4`, `Mat2–4`, `UniformArray` of those), vertex attributes are flat and f32
only. So every GPU buffer the painter writes is a flat run of f32 at offsets
known at compile time.

```scala
/** Shader-side contract: every type a shade can name. */
trait WGSLType[T]:
  def wgslName: String
  def vertexFormat: String
  def isSampler: Boolean = false
  def isDepthTexture: Boolean = false

/** A WGSLType the CPU writes into GPU buffers, as f32 words. The only place
  * that knows a value type's sizes, padding and conversion. */
trait F32Type[T] extends WGSLType[T]:
  type Floats <: Int         // packed, as a vertex attribute: Vec3 = 3, Mat3 = 9
  type UniformFloats <: Int  // WGSL uniform layout incl. padding: Vec3 = 4, Mat3 = 12
  type UniformAlign <: Int   // in floats: Float = 1, Vec2 = 2, Vec3/Vec4/Mat* = 4
  type Lanes <: Int          // per 16-byte row in a uniform array
  def write(a: F32Array, off: Int, v: T): Unit         // packed
  def writeUniform(a: F32Array, off: Int, v: T): Unit  // padded
  def read(a: F32Array, off: Int): T
  def readUniform(a: F32Array, off: Int): T
```

- One given per type. Sizes are literal types read with `constValue`; offsets
  and strides of a named-tuple schema are summed at compile time.
- Writers are `@inline` methods on the given, reached as a known module through
  `summonInline[F32Type[Vec3]]`, so the optimizer resolves and inlines them.
  `binding.set(mat)` becomes 16 stores and one upload. Abstract `inline def`s
  are the fallback.
- Replaces: `AttribBuffer` / `UniformBuffer` members, `UniformValue`,
  `UniformLayout`, `UniformArrayElem`, `AttribLayout` / `AttribLayoutHelper`,
  `FieldWriter` / `VertexLayout` / `VertexLayoutHelper`, the runtime offset sums
  in `layouts.scala`.

### 3.3 Buffer storage and refs

- **`F32Array`: a second facade for `Float32Array` with `Double` elements.**
  Stores emit `a[i] = v` with no `Math.fround`; the rounding happens in the
  store. Casting to and from the standard facade is an `instanceof` check that
  passes in both link modes — the alternative, an opaque type cast through
  `js.Array[Double]`, throws under the dev linker's checked casts.
- **Refs are `@inline final class`es** over `(F32Array, offset)`. The
  `vertices(i).set0(…)` syntax stays and allocates nothing while no ref escapes.
  Today's geometry builders pass refs into closures; phase 5 removes those.
- **CPU math keeps `Double` class fields.** In-place field writes match typed
  arrays, the measured costs are dispatch and refs, and Float32-backed CPU state
  would accumulate rounding frame over frame. `Mat4` is the one open case (phase
  8).

### 3.4 Dev-link compatibility is a requirement

The consumer's watch loop runs on the dev linker (fastLink) since 2026-11-28,
and its `asInstanceOf`s are checked. Library code must run there: no `Double`
cast to `Float`, no cast between unrelated JS types to change a static type.
§3.3's facade choice follows from this; phase 1 sweeps the existing casts.

Found and fixed so far: `bufferdata`'s `setPrimitiveValue` cast each tuple
element to `Float` / `Short` / `Int` before the DataView call and threw in
`rooms/columns`. The value now goes to DataView untyped through a private
`NarrowingDataView` facade, the same call in both linkers. With that, all 22
sketches of the consumer run under the dev linker (checked in the browser,
2026-11-29). The pattern for narrowing a JS number for a native API is in
`CLAUDE.md`, "Diagnosing bundle size".

---

## 4. Phases

Each phase becomes its own section here with a Findings block when it starts;
exit criteria decide when it is done.

### Phase 0 — baseline and guard rails

- Port the research workloads to `bench/` in the shape of `NoiseBench.scala`:
  `mix`, particles, operand combos, the sway and camera loops, plus three buffer
  workloads (vertex fill of 100k vertices through `allocateAttribs` + `set0` /
  `set1`; `toBufferedGeometry` of a mesh; a `line2d` stroke geometry).
- Record bundle sizes of two examples, raw and gzipped.
- **Link check** (`bun run check:link`): a script over a per-class module
  directory — `examples/out` after `bun run examples:inspect`, or a sketch's
  `dev-out/<path>/` after `bun run sketch:dev <path> --full` in the consumer
  repo (§2.0) — that reports
  - every `scala.*` module and which non-stdlib module imports it;
  - op functions that call through `$thiz.` or a given accessor;
  - `Object.defineProperty` constructors;
  - `RTLong` references outside the runtime itself.

  It is the tool for every later exit criterion, and for §2.4 L6.

- **Which compile counts** (§2.0): re-check §2.1 and §2.4 on a jar-compiled
  `rooms/columns` link and record what differs from the combined compile. Decide
  whether the examples' link check needs `src` compiled separately too (a
  library jar for `examples:inspect`), or whether dispatch criteria are judged
  on consumer links only.
- Exit: baseline numbers recorded here; the check reproduces §2.1, §2.2 and §2.4
  on the compile that ships, with artifacts of the combined compile noted.

### Phase 1 — leak and cast fixes, no API change

- L1 `NumExt.round` → `js.Math.round`. L4, L5.
- `PanelBinding` → plain `final class`; decide `BlendFn` / `BlendState` /
  `WgslFnData`.
- Sweep `asInstanceOf` in `src/` for casts the dev linker would reject (258
  before the `bufferdata` fix; most are union / opaque narrowing and fine). Run
  the examples under the dev linker (`bun run examples:inspect --js-mode dev`,
  then `bun run examples:dev`) and fix what throws. Done ahead: `bufferdata`'s
  setters (§3.4); the consumer's 22 sketches run clean.
- Exit: the link check lists no `RTLong`, `WrappedArray`, `WrappedDictionary`;
  every example runs under the dev linker.

### Phase 2 — inline the small math ops

- `@inline` (§3.1) on the componentwise ops and scalar broadcasts of
  `Vec2–4ImmutableOps` / `Vec2–4MutableOps`, plus `mix`, `dot`, `length`,
  `normalize`, `set` / `:=`, and `Mat*MutableOps.set`. `final` math classes.
- Independent of the buffer work and the largest measured CPU gain (2× class
  operators, 4–4.7× in-place).
- Exit: the link check finds no dispatching op function; benchmarks; bundle size
  within a few percent; compile time of a math-heavy example file not worse.

### Phase 3 — F32 core

- `F32Type` on the existing `WGSLType` givens, compile-time offsets for
  named-tuple schemas, the `@inline` ref class, the `F32Array` facade.
- munit tests for every size and padding rule against today's sources, except
  where a test documents a fix (`Mat3` as a uniform: 48 bytes).
- Spike first: the `@inline` writer reached through `summonInline` inlines in a
  program that links every `F32Type`.
- Nothing uses it yet. Exit: tests green; a sketch-sized write shows direct
  stores in the emitted JS.

### Phase 4 — uniform bindings on Float32Array

- `BufferBinding[T]` (the `F` parameter goes) holds an `F32Array` sized from
  `UniformFloats`. `set` writes through `F32Type.writeUniform` and uploads.
  `UniformArray` strides from `UniformFloats` / `Lanes`.
- `UniformValue`, `UniformLayout`, `UniformArrayElem` are deleted.
- `update(ref => …)` exposes a `StructRef` and has no caller: drop it or give it
  a typed form.
- Upload batching: count `writeBuffer` calls per frame in an instanced example
  first. If it matters, mark bindings dirty on `set` and upload once before the
  first `paint` that reads them.
- Exit: `painter_typed_bindings` and `uniform_array_gradient` build and run;
  `UniformArray` and headless painter tests green; the emitted
  `binding.set(mat4)` is 16 stores and one upload.

### Phase 5 — vertex attributes and geometry on Float32Array

- `allocateAttribs[A](n)` returns a `VertexArray[A]`: a `Float32Array` with a
  vertex count, stride from `A` at compile time, `v(i).set0(…)` through the
  `@inline` ref. Example vertex code stays as it is.
- The geometry builders write each field through `F32Type.write` at a
  compile-time offset. That replaces `FieldWriter`, `VertexLayout`,
  `VertexLayoutHelper` and the `WriteOne` closures — and with them L2.
- `layouts.scala`'s `vertexBufferLayout` takes offsets and stride from the same
  compile-time sums, so descriptor and writes come from one computation.
- `line2d`'s `writeLineVert` writes its 8 floats directly.
- User-visible type names change (`BufferedGeometry[LineAttribsBuffer]`,
  `StructArray[Vec2Buffer *: EmptyTuple]`): keep aliases for one round or
  rename.
- Optional, decide then: type `Form` by its attribute schema, so a form / shade
  mismatch is a compile error.
- Exit: every example builds; vertex-fill, mesh and `line2d` benchmarks show the
  gain; no `BufferView` constructor and no `scala.runtime.Tuples$` in the link
  of a geometry example.

### Phase 6 — remove `StructArray` from the core

- Delete the `*Buffer` givens from `math/cpu` and `WGSLType`'s buffer members;
  `byteSize` / `alignment` if phase 3 derived them.
- `utils/bufferdata.scala` stays as a general utility with its tests, outside
  the painter's imports, with the fixes applied (plain or `@inline` class, typed
  array views for 4-byte fields) so a later compute-buffer API starts from the
  fast form.
- Update the guides, the `write-sketch` skill and the API docs.
- Exit: no example links `trivalibs.bufferdata`; bundle sizes against phase 0.

### Phase 7 — painter frame path

- P1 pipeline lookup without building a string per draw. P3 bind-group cache
  under runtime bindings. P5 while there.
- P2 only after counting submits per frame in a multi-panel, multi-layer
  example.
- Independent of phases 2–6; can run any time after phase 0.
- Exit: a frame of a static scene builds no strings and creates no bind groups
  (checked with a counter in a headless test, not by eye).

### Phase 8 — `Mat4` storage, only if measured worth it

- Rerun `mat4 * vec4`, `mat4 * mat4`, `inverse` and the camera path after
  phase 2. If 16 fields still cost 2× or more against a Float64Array-backed
  version, back `Mat4` / `Mat3` by a Float64Array behind the same field API.
- Exit: a decision with numbers, either way.

### Phase 9 — compile time of `shade` / `layerShade` / `bind`

Its own design step; listed here because phases 3–5 rewrite the same derivation
code and should not make it slower.

- Baseline first: a `bench/compile/` input with N shades and M binds, compiled
  with the trace on a warm bloop; ms per `shade`, per `bind`. Consumer-side
  reference: a `Columns.scala` edit rebuilds in 2.8–3.45 s warm (§2.0).
  Splitting a sketch into files is the consumer's optional workaround when a
  sketch rebuilds slowly; this phase decides how often it is still needed.
- Candidates, cheapest first:
  1. **One walk instead of eight.** A single recursive `inline` over the schema
     that yields one descriptor (names, WGSL types, formats, sizes together),
     from which the rest is plain runtime code at shade creation. Setup runs
     once per shade; nothing per frame changes.
  2. **Givens instead of inline recursion** for the schema descriptor: one
     `given` per schema shape, summoned once, so identical schemas across shades
     share the derivation.
  3. **A quoted macro** for the descriptor and the `bind` checks. A macro runs
     compiled code over the type instead of making the typer re-expand a match
     per field; it is the largest change and brings a macro into the graphics
     core, where so far only `preact/component.scala` has one.
- `F32Type` (§3.2) already moves sizes and formats onto one given per type;
  phase 3 should produce the per-field data in the shape candidate 1 needs.
- Exit: ms per `shade` and per `bind` against the baseline; the emitted setup
  code no larger than today.

### Later, not planned

- An inline expression form for in-place updates (`pos += vel * dt` without a
  temporary): the remaining 3× to hand-written code.
- Fused writers into uniform refs (`setTRS(t, q, s)`).
- A compute-shader buffer API, which brings back a general struct layout.

---

## 5. Order and risk

| Phase | Changes for users                                 | Gain                                                                  | Risk                                        |
| ----- | ------------------------------------------------- | --------------------------------------------------------------------- | ------------------------------------------- |
| 0     | none                                              | the measuring tools                                                   | none                                        |
| 1     | none                                              | no Long on `round`; runs under the dev linker                         | low                                         |
| 2     | none (same API)                                   | 2× operators, 4–4.7× in-place                                         | code size; optimizer declining the hint     |
| 3     | none                                              | enabler                                                               | padding rules: covered by tests             |
| 4     | `BufferBinding` loses `F`; `update` goes          | `StructRef` writes 38 → 9.5 ns                                        | std140 edge cases (`Mat3`, arrays)          |
| 5     | `StructArray` / `LineAttribsBuffer` in type names | 1,300 → hand-written speed per element; up to 115 KB of tuple runtime | geometry builders are the largest rewrite   |
| 6     | `*Buffer` givens gone                             | bundle size                                                           | low                                         |
| 7     | none                                              | no per-draw strings / bind groups                                     | bind-group invalidation rules (`CLAUDE.md`) |
| 8     | maybe none                                        | up to 2.4–3.4× on `mat4 * vec4`                                       | to be measured                              |
| 9     | none                                              | consumer rebuild time: 68 % of scalac is this                         | derivation errors must stay readable        |

Every phase ends with `bun run check`, `bun run test`, the examples build and
the link check. Phases 4–6 change types that downstream code names; they land
together with a consumer-side build of everything.

---

## 6. Open questions

- Why `mixClassHand` (three field writes per iteration, nothing allocated in
  source) shows as many GCs as the allocating variant. Typed-array storage
  avoids the question; phase 8 looks at it.
- Whether Scala.js's double field initialization (`this.b = 0.0`, then the
  argument) blocks JSC's allocation removal.
- Whether the typer share (16 %, §2.5) hides expensive API shapes of its own:
  overload sets with implicit conversions in the shader DSL, the
  `transparent inline` CPU / GPU extensions. The trace has per-symbol typecheck
  events; read them when phase 9 starts.
- Firefox numbers.
