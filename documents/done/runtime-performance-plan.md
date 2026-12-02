# Runtime performance — inline math, F32 buffers, lean linked output

**Status: phases 0–2 done (2026-11-30), phases 3–6, 9 and 10 done (2026-12-01),
phases 7 and 8 done (2026-12-02; 8 with no change). Archived 2026-12-02: typed
`Form`, a `Mesh`-free face-normal path and `FaceWriter` continue in
[independent-todos.md](../independent-todos.md); upload batching (phase 4) is
closed, 4 `writeBuffer` calls per frame in `rooms/columns`; "Later" and §6 stay
as a record.** Takes over the roadmap from the ClojureScript research repo
(`documents/research/scala-math-buffer-analysis.md` there, with its benchmark
code under `experiments/scala-math/`) and extends it with a second pass over the
linked JS of a large program. The research measured against trivalibs at
`76ba5f1`; the numbers below are copied from it so this document stands on its
own.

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
  DataView), but the layout knowledge moved onto `WGSLType` (`F32Type`) instead
  of a second set of leaf types. Kept as a historical record.
- [js-compiled-output-performance-analysis.md](js-compiled-output-performance-analysis.md)
  — the first pass over emitted JS (A1–A3, B1, B2 done). §2.4 below revisits
  what it left open.
- The consumer repo's `documents/done/sketch-dev-build-plan.md` — the build
  lanes this plan measures with: per-class dev output, the shared library jar,
  the checked-cast sweep. Done and archived; what it hands over is §2.0.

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

#### Findings (phase 0, done 2026-11-30)

Tools:

- `bun run check:link [dir]` (`check-link.ts`), over the modules the entry
  modules reach (the linker leaves modules that dropped out of a link in place;
  those are skipped and counted): bytes per top-level package (raw, gzip); every
  `scala.*` module grouped by the nearest non-stdlib modules that pull it in;
  `$f_` functions in `trivalibs.graphics.math*` that call a method on `$thiz` or
  a given parameter, with their callers; JS classes whose constructor runs
  `Object.defineProperty`; `RTLong` users outside the core module; the known
  wrappers (`WrappedArray`, `WrappedVarArgs`, `Tuples$`). `--strict` exits 1 on
  any finding; `--entries a,b` prints bundle sizes of entry modules and their
  imports.
- `bun run bench:math` (`bench/MathBench.scala`, `bench/math.bench.ts`), on bun
  (JSC) and node (V8). The bench links every representation (class, tuple,
  `StructRef`), as a large program does. The research workloads are rebuilt from
  their description (the research repo was not at hand), so the numbers are
  comparable among themselves, not with §1's table.

Which compile counts: a jar-compiled and a combined-compile `full` link of
`rooms/columns` are **byte-identical** today (290 modules, 1541 KB, 164 KB
gzip). The `$init$` difference of §2.0 does not reproduce; `quatMul` dispatches
through `x$2` in both. The examples differ between the two compiles in three
modules, in local variable names only. So §2.1 and §2.4 are library design, not
an artifact, and the examples' combined compile (`examples:inspect`) is good
enough for the link check.

The check on the jar-compiled `rooms/columns` link reproduces §2.1 (10
dispatching op functions, incl. `Vec2/Vec4/Mat4MutableOps.set` from the
`UniformValue` givens), §2.2 (`BufferView`, `PanelBinding`, `BlendFn`,
`BlendState`, `WgslFnData`), and §2.4 L1–L5 (93 `scala.*` modules; `RTLong` from
an inlined `.round` in `sketchlib`'s `BeamAtlas`; `WrappedArray` from `derive$`;
`WrappedDictionary` from `Mesh`; `Tuples$` from `VertexLayoutHelper$cons`). L6
attributed: `Range`, `WithFilter` and `AbstractFunction2` come from
`Columns.scala` itself (consumer code); `StringOps$` / `IndexedSeq` come with
`WrappedVarArgs` from the shader-lib varargs (L3); `List$`, `Predef$`,
`ArraySeq` and the `Manifest` classes come with `Tuples$` (L2).

Bundle sizes (`examples:build`, `full`, raw / gzip, entry + imports):
`geometry3d_scene` 566.8 / 77.6 KB, `painter_typed_bindings` 364.4 / 54.4 KB.

Baseline bench: the "before" column of phase 2's table (ns per iteration, best
of 7). Run in the CPU's performance power mode; power-saving mode moves the
numbers by up to 2×.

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

#### Findings (phase 1, done 2026-11-30)

- L1: `NumExt.round` is `js.Math.round` (same half-up rounding; `NaN` stays
  `NaN` instead of becoming 0). L4: `derive.scala` builds its `@location` /
  `@binding` lines in `while` loops instead of `zip` / `zipWithIndex`. L5:
  `Mesh` uses `Dict.has` / `.at` / `.set`. The examples link has no `RTLong`,
  `WrappedArray` or `WrappedDictionary` left, 4 fewer `scala.*` modules.
- `PanelBinding` and `WgslFnData` are plain `final class`es; the prelude exports
  them instead of the alias workaround. `BlendFn` / `BlendState` stay
  `js.Object`: they are the WebGPU blend descriptor as passed to the pipeline,
  built a handful of times (presets, user states), and a plain class would add
  an `Obj.literal` conversion at every pipeline creation for no runtime gain.
- Cast sweep: the remaining checked casts are `$uI` on integral doubles
  (`mod289`, JS lengths and indices), `Product` on tuples in `bufferdata`, and
  `Vec*` casts behind an `inline` type match. All tests also pass linked with
  `--js-mode dev`. The examples build under the dev linker; the two headless
  examples (`headless_triangle`, `headless_sequence`) run clean under it with
  node-webgpu. The browser examples were not run in a browser in this pass.
- Found on the way: `p.y` on a `Vec3Tuple` is ambiguous between the
  `Vec3Base[Vec3Tuple]` extension and `Conversion[Vec3Tuple, Vec3]`, depending
  on compile state: the first bench build accepted it, later clean builds
  rejected it, also against the pre-phase-2 jar. Fixed 2026-12-02: the tuple ⇄
  class conversions are no longer exported into identifier scope (implicit
  search still finds them in the companions); `test/math/TupleAccess.test.scala`
  pins it.

### Phase 2 — inline the small math ops

- `@inline` (§3.1) on the componentwise ops and scalar broadcasts of
  `Vec2–4ImmutableOps` / `Vec2–4MutableOps`, plus `mix`, `dot`, `length`,
  `normalize`, `set` / `:=`, and `Mat*MutableOps.set`. `final` math classes.
- Independent of the buffer work and the largest measured CPU gain (2× class
  operators, 4–4.7× in-place).
- Exit: the link check finds no dispatching op function; benchmarks; bundle size
  within a few percent; compile time of a math-heavy example file not worse.

#### Findings (phase 2, done 2026-11-30)

What changed:

- `@inline` on every concrete extension op of `Vec2–4Base`,
  `Vec2–4ImmutableOps`, `Vec2–4MutableOps` (componentwise, broadcasts, `dot`,
  `length`, `distance`, `normalize`, `cross`, `mix`, `step`, `smoothstep`,
  `reflect`, `refract`, `set` / `:=`, in-place ops), on `from` of every ops
  trait, and on `Mat2–4MutableOps.set` / `:=`. `final` on `Vec2–4`, `Mat2–4`,
  `Quat`.
- `@inline` alone was not enough. The spike showed the op body inlined, but
  `create` stayed a virtual call: `given Vec3ImmutableOps[Vec3] = Vec3` is a
  lazy val, so the call site saw `$m_Vec3$().y().w(…)` with an unknown receiver
  class. The immutable-ops givens are now
  `inline given Vec3ImmutableOps[Vec3] = Vec3`, so the call site sees the
  module. The mutable-ops givens were anonymous-class lazy vals
  (`= new Vec3MutableOps[Vec3] {}`) and are now given objects
  (`given Vec3MutableOps[Vec3]()`).
- Emitted JS: `a.mix(b, t) + b * s` on `Vec3` is
  `new Vec3(0.999 * a.x + 0.001 * b.x, …)` per op. In-place ops are direct field
  writes. `Vec4 := Vec4` is four field copies. Tuple ops are scalar-replaced
  entirely (no `Tuple3` allocated in the loop). `StructRef` ops still call the
  buffer given's accessors, but monomorphically, on a known module. The
  `StructRef` representation leaves in phases 4–6.

Link check, jar-compiled `rooms/columns`: dispatching op functions 10 → 3, and
the three left are the large ops kept as functions by design (`matMul`,
`inverse`, `quatMul`). They dispatch because `Mat4Base` / `Vec4Base` have
`StructRef` implementations linked, which phase 4 removes. Examples: 19 → 5. The
other two there, `QuatMutableOps.setFromRotationY` and
`Mat2MutableOps.rotateTo`, are small and outside this phase's list; candidates
for `@inline` when the quaternion and `Mat2` ops are next touched.

Size went down, not up. The inlined body replaces a call plus the shared
function and its given modules.

| Link                                          |        Before |         After |
| --------------------------------------------- | ------------: | ------------: |
| `rooms/columns`, jar, per class: modules      |           290 |           268 |
| — raw / gzip                                  | 1541 / 164 KB | 1486 / 160 KB |
| examples, per class: raw / gzip               | 2563 / 291 KB | 2504 / 285 KB |
| `geometry3d_scene`, shipped: raw / gzip       | 567 / 77.6 KB | 553 / 76.4 KB |
| `painter_typed_bindings`, shipped: raw / gzip | 364 / 54.4 KB | 343 / 52.0 KB |

Compile time: `bench/MathBench.scala` (the math-heavy file) compiled against the
before / after library jar, alternating, 10 recompiles each on one warm bloop:
median of the last five 0.94 s before, 0.91 s after. No change (the
`inline given`s add no measurable typer work).

Bench, ns per iteration, best of 7, before → after; the two builds were run back
to back twice, and the runs agree within noise:

| Workload                               | bun (JSC)    | node (V8)     |
| -------------------------------------- | ------------ | ------------- |
| vec3 mix, operators                    | 17.0 → 7.2   | 16.6 → 7.4    |
| vec3 mix, hand-written                 | 2.7 → 2.6    | 2.6 → 2.6     |
| vec3 mix, in-place class               | 17.7 → 5.6   | 14.9 → 3.9    |
| vec3 mix, in-place `StructRef`         | 23.2 → 12.6  | 80.7 → 38.5   |
| vec2 operators                         | 16.4 → 8.2   | 15.2 → 8.7    |
| vec3 normalize / dot / cross           | 15.1 → 6.2   | 29.1 → 7.1    |
| vec3 tuple operators                   | 12.6 → 1.1   | 19.3 → 6.4    |
| vec4 `:=` (class, then `StructRef`)    | 19.1 → 6.3   | 26.8 → 6.2    |
| particle step, class in-place          | 113.9 → 11.9 | 46.3 → 12.3   |
| particle step, class operators         | 72.6 → 10.4  | 72.3 → 9.8    |
| particle step, packed `StructArray`    | 203.9 → 41.8 | 975 → 1094    |
| particle step, hand `Float32Array`     | 5.1 → 4.8    | 6.8 → 6.5     |
| particle step, hand `DataView`         | 8.8 → 8.3    | 6.8 → 6.5     |
| `mat4 * vec4`                          | 15.1 → 12.9  | 13.2 → 12.1   |
| `mat4 * mat4`                          | 64.9 → 65.6  | 86.7 → 88.7   |
| `mat4` inverse                         | 48.8 → 48.8  | 67.7 → 67.9   |
| sway, 64 paintings (per frame)         | 9531 → 8623  | 13540 → 13179 |
| camera move + view-projection          | 362 → 270    | 341 → 297     |
| vertex fill, per vertex                | 11.8 → 11.9  | 285 → 295     |
| sphere 24×32 `toBufferedGeometry` (µs) | 329 → 347    | 1301 → 1304   |
| `line2d` 200-point stroke (µs)         | 62 → 48      | 178 → 167     |

Class and tuple ops are now within 2–3× of hand-written code (the rest is the
allocation; §"Later" has the in-place expression form). Matrix ops did not move:
they stay functions, and a monomorphic `Mat4` program never dispatched on them.
The `StructArray` paths and vertex fill on V8 are still dominated by the
`BufferView` `js.Object` per element access (§2.2), which phases 3–6 remove.

### Phase 3 — F32 core

- `F32Type` on the existing `WGSLType` givens, compile-time offsets for
  named-tuple schemas, the `@inline` ref class, the `F32Array` facade.
- munit tests for every size and padding rule against today's sources, except
  where a test documents a fix (`Mat3` as a uniform: 48 bytes).
- Spike first: the `@inline` writer reached through `summonInline` inlines in a
  program that links every `F32Type`.
- Nothing uses it yet. Exit: tests green; a sketch-sized write shows direct
  stores in the emitted JS.

#### Findings (phase 3, done 2026-12-01)

Phases 3–6 landed as one change; the numbers for all four are in phase 6's
findings.

- `F32Type[T] extends WGSLType[T]` (`shader/types.scala`): one given object per
  value type (`Float`, `Double`, `Vec2–4`, `Mat2–4`, and a conditional one for
  `UniformArray[T, N]`). Plain values `floats` (packed), `uniformFloats`
  (padded: `Vec3` 4, `Mat3` 12) and `lanes` (4 / 2 / 1), and `@inline` writers /
  readers `write`, `writeUniform`, `read`, `readUniform` over an `F32Array`.
  `WGSLType` keeps only `wgslName`, `vertexFormat` and the resource flags.
  `Mat3` as a uniform is now 48 bytes, as WGSL lays it out.
- Deviation from §3.2: only the packed size is a literal type (`type Floats`),
  because only vertex offsets must be compile-time constants. `UniformFloats`,
  `UniformAlign` and `Lanes` stayed values: each uniform is its own binding
  (`var<uniform> name: T`), so there is no struct to align, and array sizes are
  computed once per binding.
- A `summonFrom` pattern cannot bind a type variable inside a refinement
  (`F32Type[T] { type Floats = n }`), but a given parameter can.
  `F32Layout.FloatsOf[T, N]` is that witness; `floatsOf[T]` reads it with
  `constValue`. It folds for the optimizer, not for `inline if`, so the vertex
  setters check their arity by summoning `FloatsOf[FieldType, 3]` (a compile
  error with a readable message on mismatch).
- `F32Array` is a native facade class for `Float32Array` with `Double` elements.
  Stores need no `.toFloat`, and the conversions to and from the standard facade
  are casts between JS types, so they hold under the dev linker.
- Spike result: a named-tuple vertex written field by field through
  `summonInline[F32Type[h]].write` links to plain stores at constant offsets;
  even the user's tuple value is scalar-replaced (`productElement` disappears).
- Tests: `test/graphics/F32Layout.test.scala` (sizes, padding, column-major
  matrices, f32 rounding, offsets, setters, arity errors, field refs,
  `foreach`), plus the rewritten CPU-layout section of
  `UniformArray.test.scala`.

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

#### Findings (phase 4, done 2026-12-01)

- `BufferBinding[T]` holds an `F32Array` of `uniformFloats` rounded up to whole
  16-byte rows. `set` / `get` take `summonInline[F32Type[T]]` at the call site,
  where `T` is known, so the writes link to stores (16 for a `Mat4`) plus one
  `writeBuffer`. `UniformValue`, `UniformLayout`, `UniformArrayElem` and
  `UniformArray.valuesOnly` are gone; the panel's values-sized array binding is
  `BufferBinding.forValues` / `writeValues`.
- `update` had callers after all (four examples). It got the typed form:
  `update(f: T => Unit)` reads the value back as `T` (`Vec4`, `Mat2`, …), runs
  `f`, writes and uploads, so `tint.update(c => c.r = …)` and
  `rot.update(_.rotateSelf(…))` are unchanged at the call site. Readback is
  f32-rounded, as it was through `StructRef`.
- Not done: upload batching. No `writeBuffer` count per frame was taken; it
  stays a candidate for phase 7.
- Exit: the examples build; `UniformArray` (27) and headless painter (36) tests
  pass, the latter uploading real uniforms through node-webgpu.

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

#### Findings (phase 5, done 2026-12-01)

- `allocateAttribs[A](n)` returns a `VertexArray[A]`: one small class holding
  the `F32Array` and the vertex count (`Form` needs the count in non-inline
  code, where the schema's stride is not known). `v(i)` is an `@inline`
  `VertexRef`; `set0`…`set7` are overloaded by component count (1–4) and compile
  only with the field's count; `v(i) := value` writes a whole vertex value;
  `v(i).get(k)` reads a field back.
- Beyond the plan: field refs. `v(i)(k)` is a `Vec2Ref` / `Vec3Ref` / `Vec4Ref`
  (`@inline` classes over array and offset, `buffers/refs.scala`) with the
  mutable vector ops through givens in their companions, or an `F32Ref` for a
  scalar. `for p <- verts do …` is an inline `foreach` over word offsets. A CPU
  particle update in place therefore links to plain array loads and stores — no
  closure, no ref allocated where the ref does not escape. The accessors of the
  ref givens are `@inline` (linker hint) rather than Scala `inline`: a ref held
  outside the loop (`gravity`) is then also read with plain loads. In-place ops
  take the same representation on both sides (`Vec3Ref += Vec3Ref`), as the
  `StructRef` ops did.
- Geometry builders (`geometry/buffers.scala`) are plain functions now, not
  `transparent inline`: their bodies were inlined into every
  `toBufferedGeometry` call site. Only the per-vertex writer is built at the
  call site — a `js.Function` whose body is `F32Layout.write[T]`, stores at
  compile-time offsets. `FieldWriter`, `VertexLayout`, `VertexLayoutHelper` and
  the tuple-building `WriteOne` closures are gone, and with them L2.
  `toBufferedGeometry` returns `BufferedGeometry[T]` (the vertex type is the
  schema) or `BufferedGeometry[WithNormal[T]]`.
- `layouts.vertexBufferLayout` walks the schema once, collecting the `F32Type`
  givens; formats, offsets and stride are read from them at runtime. One walk
  replaces two, the shape phase 9 builds on.
- `line2d` writes its eight words per vertex directly.
- Renamed, no aliases kept: `BufferedGeometry[LineAttribsBuffer]` →
  `BufferedGeometry[LineAttribs]`, `StructArray[Vec2Buffer *: EmptyTuple]` →
  `VertexArray[Attribs]`. Four sketches and two examples updated.
- Not done: typing `Form` by its schema. Moved to
  [independent-todos.md](../independent-todos.md).
- Exit: every example builds, and the consumer's sketches compile. The examples
  link has no `BufferView` and no `scala.runtime.Tuples$`; vertex-fill, mesh and
  `line2d` numbers are in phase 6's table.

### Phase 6 — remove `StructArray` from the core

- Delete the `*Buffer` givens from `math/cpu` and `WGSLType`'s buffer members;
  `byteSize` / `alignment` if phase 3 derived them.
- `utils/bufferdata.scala` stays as a general utility with its tests, outside
  the painter's imports, with the fixes applied (plain or `@inline` class, typed
  array views for 4-byte fields) so a later compute-buffer API starts from the
  fast form.
- Update the guides, the `write-sketch` skill and the API docs.
- Exit: no example links `trivalibs.bufferdata`; bundle sizes against phase 0.

#### Findings (phase 6, done 2026-12-01)

- The `*Buffer` layouts and their `StructRef` math givens left `math/cpu` and
  the prelude. They were not deleted but moved, opt-in, to
  `trivalibs.bufferdata.math` (`utils/bufferdata_math.scala`,
  `import trivalibs.bufferdata.math.given`), for CPU work on general struct data
  such as compute-shader buffers. Unused givens are not linked, and since phase
  2 they cause no dispatch, so keeping them costs nothing.
- `bufferdata`: `BufferView` is an `@inline` plain class (no `js.Object`, no
  `defineProperty`). An array also holds a `Float32Array` over its buffer,
  shared with every ref taken from it; `F32` fields at aligned offsets read and
  write through it, others through the `DataView`. `U32` / `I32` stay on the
  `DataView`.
- `WGSLType.byteSize`, `alignment`, `AttribBuffer`, `UniformBuffer` are gone.
- Docs: guide sections on raw vertices (setters, field refs, `foreach`),
  bindings (`update`), the f32 gotcha, `CLAUDE.md`, README.
  `documents/f32-array-plan.md` moved to `done/`.
- Exit: no example links `trivalibs.bufferdata`; `BlendFn` / `BlendState` are
  the only `defineProperty` classes left; dispatching op functions in the
  examples 5 → 2 (`matMul` and `inverse` no longer dispatch, since no
  `StructRef` `Mat4` is linked; the quaternion ops remain). All 40 test suites
  pass under `full` and under the dev linker; the headless examples run under
  the dev linker.

Size (raw / gzip, per-class link; gzip of all modules concatenated in name
order):

| Link                              |      Phase 0 |      Phase 2 |   Phases 3–6 |
| --------------------------------- | -----------: | -----------: | -----------: |
| `rooms/columns`, jar: modules     |          290 |          268 |          202 |
| — raw / gzip                      | 1541 / 164 K | 1486 / 160 K | 1272 / 137 K |
| — `scala.*` modules               |           93 |           89 |           37 |
| examples: raw / gzip              | 2563 / 291 K | 2504 / 285 K | 2123 / 235 K |
| `geometry3d_scene`, shipped       |   567 / 78 K |   553 / 76 K |   425 / 61 K |
| `painter_typed_bindings`, shipped |   364 / 54 K |   343 / 52 K |   312 / 48 K |

Of the 270 KB `rooms/columns` lost against phase 0, about 125 KB is the Scala
tuple runtime that L2 pulled in (`Tuples$`, `Tuple5`–`22`, `Product5`–`22`,
`TupleXXL`, `Manifest`, `ArraySeq`), about 75 KB the `StructRef` /
`UniformValue` / `FieldWriter` givens and shared op functions, about 80 KB code
inlined into the sketch that now writes arrays directly, and 11 KB the Long
emulation (`round`). New modules add 17 KB.

Compile time: `Columns.scala` (with `Pillars.scala` and the shared `src`)
recompiled against the phase 0 jar and against the new one, alternating on one
bloop, 7 runs each: median 4.3 s before, 3.2 s after (noisy; spread 3.5–6.5 s
and 2.7–6.2 s). The mesh builders are no longer inlined at call sites, and the
`StructArray` match types are gone.

Bench, ns per iteration, phase 0 → phases 3–6 (second of two back-to-back runs;
the first agrees within noise except `vertex fill` on bun, 2.0 there):

| Workload                                | bun (JSC)    | node (V8)     |
| --------------------------------------- | ------------ | ------------- |
| vec3 mix, in-place `StructRef`          | 22.9 → 5.8   | 84.2 → 12.1   |
| vec4 `:=` (class, then `StructRef`)     | 19.0 → 0.9   | 30.5 → 4.5    |
| particle step, packed `StructArray`     | 208.3 → 15.9 | 1059 → 22.5   |
| particle step, `VertexArray`, indexed   | — → 12.5     | — → 19.4      |
| particle step, `VertexArray`, `foreach` | — → 5.4      | — → 11.1      |
| particle step, hand `Float32Array`      | 5.1 → 5.4    | 7.1 → 6.7     |
| `mat4 * mat4`                           | 69.2 → 61.7  | 92.3 → 60.9   |
| sway, 64 paintings (per frame)          | 9691 → 7641  | 14400 → 10324 |
| camera move + view-projection           | 385 → 275    | 352 → 318     |
| vertex fill, per vertex                 | 19.5 → 5.8   | 295 → 6.2     |
| sphere 24×32 `toBufferedGeometry` (µs)  | 349 → 67     | 1379 → 70     |
| `line2d` 200-point stroke (µs)          | 67 → 37      | 192 → 41      |

`VertexArray` is faster than the optimized `StructArray` on both engines, and
its `foreach` form is at hand-written speed on JSC, within 2× of it on V8. The
indexed variant pays for `k % count` and two refs held outside the loop. `sway`
now writes its uniform as `BufferBinding.set` does (`F32Type.writeUniform` into
an `F32Array`); before, through a `StructRef`. `mat4 * mat4` sped up because
`Mat4Base` has one implementation again.

### Phase 7 — painter frame path

- P3 bind-group cache under panel runtime bindings: a version on the panel's
  runtime dictionary, compared by `BindCache` like `bindVersion` / `bindEpoch`.
  P5 with it.
- Dropped: P1 (the pipeline key string is noise next to the draw call, not worth
  another cache) and P2 (38 submits per frame in `rooms/columns`; one submit per
  frame would also change when `queue.writeBuffer` calls between panels take
  effect).
- Exit: a frame of a static scene creates no bind groups (checked with a counter
  in a headless test, not by eye).

#### Count (2026-12-02)

`rooms/columns`, committed `main.js` driven under node-webgpu with a stub
canvas, WebGPU device calls wrapped with counters. Steady state per frame: 228
`createBindGroup`, 38 `createCommandEncoder` + `submit`, 4 `writeBuffer`. Of the
228, 226 are the runtime-bindings branch of `setBindGroups`: 113 shape draws on
the scene panel, which binds `"vp" := sceneVp`, two groups each. One is a
ping-pong layer's cached group rebuilt for the swapped source view, as intended.
Every room sketch and template binds `vp` on its scene panel the same way.

#### Findings (phase 7, done 2026-12-02)

- P3: `Panel.setRuntimeBinding` (what `panel.bind` calls) bumps a
  `runtimeVersion` when a name now refers to a different object; writing a raw
  value into a bound buffer does not. Draws on a panel with runtime bindings use
  a `BindCache` per owner and panel, which compares that version next to
  `bindVersion`. One cache per panel because the mirror utils draw the same
  shapes on the scene panel and on their own, each binding its own `vp`. A panel
  bound at runtime is recorded with its `bindEpoch`, like one bound on the
  shape. `runtimePanelOf` reads the version instead of `js.Object.keys` per
  draw.
- P5: the default formats array is a painter field.
- Tests: runtime-bound draws on two panels sharing a layer build one value group
  each, survive raw value writes, rebuild once on a rebind, and read the right
  value per panel; a runtime-bound pong panel is followed across swaps.
- Not rerun: the `rooms/columns` count. Its committed `main.js` predates the
  fix; expected after a rebuild, about 2 groups per frame instead of 228.

### Phase 8 — `Mat4` storage, only if measured worth it

- Rerun `mat4 * vec4`, `mat4 * mat4`, `inverse` and the camera path after
  phase 2. If 16 fields still cost 2× or more against a Float64Array-backed
  version, back `Mat4` / `Mat3` by a Float64Array behind the same field API.
- Exit: a decision with numbers, either way.

#### Findings (phase 8, done 2026-12-02)

Decision: `Mat4` keeps its 16 fields. Measured with `bench/Mat4Storage.scala`
(built together with `MathBench.scala`, full link): a `Mat4F64` prototype
wrapping a `Float64Array`, its ops plain methods on a final class, against the
library `Mat4`. ns per iteration, best of 9, range over two runs:

| Workload                       | fields, bun | f64, bun | fields, node | f64, node |
| ------------------------------ | ----------: | -------: | -----------: | --------: |
| `mat4 * vec4`                  |     1.4–1.7 |  1.4–1.9 |      1.3–1.5 |   1.6–1.8 |
| `mat4 * mat4`, allocating      |       53–75 |    36–39 |        59–63 | 1101–1155 |
| `mat4 *= mat4` (`mulTo`)       |       37–39 |    20–21 |        28–35 |     18–22 |
| `mulTo` + uniform upload       |       52–55 |    45–47 |        42–60 |     73–84 |
| `inverse`, allocating          |       50–54 |    35–41 |        66–74 | 1161–1168 |
| sway, 64 paintings (frame, µs) |     7.5–9.4 |        — |     7.7–13.8 |         — |
| camera move + view-projection  |     273–307 |        — |      315–453 |         — |

- `mat4 * vec4` is equal: phase 10 already scalar-replaces the result.
- Every allocating op is 16–20× slower on V8. 16 doubles are 128 bytes, over
  V8's limit for on-heap typed arrays (64 bytes), so each `new Float64Array(16)`
  allocates an off-heap `ArrayBuffer`. `a * b` and `.inverse` are the idiomatic
  forms, so this alone rules the storage out.
- In place, f64 is 1.9× faster on JSC and 1.3–1.6× on V8. Not code shape: the
  field `mulTo` reordered to load and write column by column, as the f64 loop
  does (`fieldsMulToColumns`), stays at 37 ns on JSC and gains at most 25 % on
  V8.
- The upload as one `Float32Array.set(float64Array)` instead of 16 stores wins
  15 % on JSC and loses 1.4–1.9× on V8.
- The frame cost does not call for it: the product is about 40 ns of the 120–150
  ns a swaying painting costs, so a 2× faster in-place product saves about 1.3
  µs per frame for 64 paintings.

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

#### Findings (phase 9, done 2026-12-01)

Priority set during this phase: when runtime performance of the linked JS and
build time (scalac and linker) trade against each other, runtime wins
(`CLAUDE.md`, "Runtime performance before compile time"). Nothing here changes
frame-time code except `bind`, which got faster.

Measuring: `bun bench/compile.ts [--trace] -- <scala-cli args>`. The library
plus `bench/compile/Schemas.scala` go into a content-named jar; each input
(`Base`, `ShadesWgsl` — 10 shades from WGSL strings, the derivation alone —
`Shades` — 10 DSL shades — `LayerShades` — 6 — `Binds` — 20 calls, 50 pairs) is
recompiled against it on one warm bloop. Wall-clock medians proved too noisy
between sessions (the `Base` file moved from 574 to 1028 ms between two runs);
the reliable measure is scalac's own phase totals from `-Yprofile-trace`, the
old and new jar alternated in one session.

Where the time went (baseline traces): `inlining` was 68–71 % of a shade file.
Inside it, every derived property walked its schema again (`fieldNamesImpl` 172
steps for 10 shades), each step built `Arr(x) ++ rest` (538 `Arr.apply`
expansions, the single largest item), the four fixed builtin schemas were
re-walked by every shade (`fieldBuiltinsImpl`, 150 ms), and the whole shade
construction — WGSL generation, layouts, device calls — was inlined into every
call site in four near-identical copies. A `bind` pair walked the uniform schema
three times (`containsName`, the type check, the value adaptation).

What changed (candidate 1 of the list above):

- `shader/fields.scala`: `SchemaFields` (names, the `WGSLType` / `F32Type` given
  of each field with its visibility wrapper removed, stage visibility) and
  `SchemaBuiltins`, each from **one** inline walk per schema that pushes into
  arrays. Walks: `attribs` (requires `F32Type`), `locations`, `uniforms`
  (wrapper → visibility, bare fields get a caller-given default: both stages for
  shapes, fragment for layers), `uniformGroups`, `panels`, `builtins`. The fixed
  schemas (`VertIn`, `VertOut`, `FragIn`, `FragOut`, the layer shade's vertex
  input and varyings) are walked once, as library `val`s.
- `schemaGen`: plain functions from the descriptors to the WGSL module text,
  vertex buffer layout, bind-group layouts, panel layout and name → slot tables.
  `Painter.makeShade` is the single, non-inline shade builder; the `shade` /
  `layerShade` overloads expand only the walks and that call. `ShaderDef`
  (`Shader.full`) uses the same descriptors. `derive` keeps only the bind
  checks; `layouts` only `vertexBufferLayout` and `createPipelineLayout`. A bare
  `Sampler` uniform on a shape now gets a sampler bind-group entry (it got a
  buffer entry before).
- `bind`: one walk per pair over the uniform schema, then the panel schema, that
  checks the value against the field it finds and writes the slot at the field's
  index as a compile-time constant. At runtime a bind no longer looks the name
  up in the shade's dictionary: a per-frame `shape.bind("translation" := v)` is
  two array stores and the upload, at slot 2.
- Not done: candidate 2 (givens per schema shape — implicit search results are
  not shared between call sites, so it would need user-declared givens) and
  candidate 3 (a macro); the remaining cost does not call for them yet.

Results, scalac total ms per file (phase totals from the trace of the 5th
alternating run; per call: minus `Base`, divided by the calls):

| Input                     | Before | After | Per call     |
| ------------------------- | -----: | ----: | ------------ |
| `ShadesWgsl` (10 shades)  |    713 |   238 | 61 → 14 ms   |
| `Shades` (10, DSL bodies) |   1181 |   574 | 108 → 48 ms  |
| `LayerShades` (6)         |    594 |   301 | 82 → 34 ms   |
| `Binds` (20 calls)        |    395 |   418 | 14.5 → 16 ms |

Shades compile 2–4× faster; the rest of a DSL shade is the typer working through
the body (the `ToExpr` / `UniformToExpr` match types behind `ctx.in.x`,
`ctx.bindings.x`). Binds are even; the gain there is at runtime.

Emitted code: the examples' per-class link shrank 2123 → 1939 KB raw (235 → 209
KB gzip); consumer code −187 KB, library +10 KB for the shared generators. Per
shipped example it depends on the shade count: `blur` (6 shades) 484 → 410 KB,
`geometry3d_scene` (1 shade) 425 → 436 KB (+0.3 KB gzip) — with one shade the
shared generator outweighs the inlined code it replaces. The jar-compiled
`rooms/columns` link: 1272 → 1119 KB raw, 137 → 125 KB gzip; its sketch code
alone 667 → 507 KB.

In the consumer's `sketch:watch`, a `Columns.scala` edit now rebuilds in 1.8–2.2
s, dev link included (2.8–3.45 s before, §2.0).

Checks:

- Equivalence: the examples built from git HEAD and from the change, the
  headless drivers run on both: identical output (it prints every generated WGSL
  module) and identical rendered PNGs.
- `test/graphics/painter/BindChecks.test.scala` (new; nothing tested `bind`'s
  compile-time checks before): unknown name, wrong value type, wrong binding
  type, sampler on a non-sampler field, a uniform value on a panel field, a
  panel on a uniform field, an `Arr` of the wrong element type, one wrong pair
  among several — each a compile error with its intended message, plus positive
  controls.

### Phase 10 — allocation-free operator expressions

Moved here from "Later, not planned". The operator forms are the clearest way to
write vector math, and today they allocate: `a += b * 0.001` links to a
`new Vec3` for `b * 0.001` whose fields `+=` then reads. The allocation-free
alternative, `b.mulS(0.001, tmp); a += tmp` with a scratch target, is a gotcha
that is easy to overlook. Goal: the operator forms compile to the code of the
in-place form, on every representation, so that the clear form is also the fast
one.

- **`@inline final class Vec2–4`, `Quat`.** The Scala.js optimizer hint on a
  class: an instance that does not escape after inlining is replaced by local
  variables. The same mechanism already scalar-replaces tuples (phase 2) and the
  `@inline` refs (phase 5). Matrices stay as they are (phase 8).
- **Naming.** In place: the compound operators (`+=`, `-=`, `*=`, `/=`, vector
  and scalar). Into a target: `addTo`, `subTo`, `mulTo`, `divTo(out, x)`,
  overloaded on `x: Vec` and `x: Double`, `out` first — the "verb + `To`" row of
  `api_and_naming_conventions.md`, as `normalizeTo(out)`. `add` / `sub` / `mul`
  / `div(other, out = v)` and `addS` / `subS` / `mulS` / `divS` go: one name
  covered both rows through the `out = v` default, and the `S` suffix existed
  only because Scala forbids default arguments on two overloads.
- **Operands of any representation.** The compound operators and the `To` forms
  take `other: V2` with a `VecNBase[V2]`, as `:=` already does, so `ref += v`
  and `v += ref` work.
- **Operators on refs.** `Vec2–4Ref` (and the opt-in `StructRef` givens in
  `trivalibs.bufferdata.math`) get allocating operators through explicit
  extensions: one CPU trait per dimension whose ops take a receiver of any
  representation and return the class (`Vec3`), with an instance in each ref
  companion. The returned class is scalar-replaced like any other temporary.
- **Bench.** The in-place workloads move to operator form; the scratch-target
  forms stay as comparison, renamed to `mulTo`. A hand-written baseline through
  the `F32Array` facade joins the existing one, which goes through Scala.js's
  `Float32Array` and so pays a `Math.fround` per store that library code never
  emits.
- **Guides.** Operators are the form to write. On refs, where a value is
  modified and then read again in a loop over many elements, the fastest form
  computes the value once and writes it once:
  `val v = vel * 0.99 + g; vel := v; pos += v * dt`. The in-place chain
  (`vel *= 0.99; vel += g; pos += vel * dt`) costs up to 1.3× on JSC there —
  acceptable everywhere else, so the guides recommend the clearest form and name
  the trick for the loops where it matters.
- Exit: `a += b * s` and `pos += vel * dt` (class and ref) link to field / array
  arithmetic with no `new` in the loop; operator forms within noise of the
  scratch-target forms or faster; `check:link` and bundle sizes against phase 9;
  all tests under `full` and the dev linker; the consumer's sketches compile.

#### Findings (spike, 2026-12-01)

Done on a scratch copy of `src`: `@inline` on `Vec2–4` and `Quat`, the widened
`Vec3` compound operators, and a `Vec3RefOps` trait given in `Vec3Ref`'s
companion. Nothing in the repo changed.

- **`@inline` with `var` fields works.** `a += b * 0.001` links to
  `a.x = a.x + 0.001 * b.x` per component; `a := a.mix(b, t) + b * s` on a local
  `val a` keeps `a` itself in locals. A scratch `val tmp = new Vec3()` is
  replaced too. The replaced fields show up as `var x$1 = 0.0; x$1 = x` copies
  (the field default, then the argument); they made no measurable difference.
- **A reassigned `var` still allocates.** In
  `var a = …; a = a.mix(b, t) + b * s` the intermediates are gone, but the value
  stored into the `var` is allocated once per iteration. Same in `vec2Ops`.
- **`Conversion[Vec3Ref, Vec3]` is out.** `r.x` / `r.y` become ambiguous between
  the ref's own extension and the conversion, as `Vec3Tuple` did in phase 1.
  Explicit extensions (`Vec3RefOps[R]`, `+` / `*` with a `Vec3Base` operand and
  a `Double` overload, returning `Vec3`) work: `pos += vel * 0.016` on refs
  links to array loads and stores only.
- **Overload resolution of the wider operands** is as intended: `a += b`,
  `a += 0.5`, `a += 1`, `a *= 2`, `a *= b`, `a += ref`, `ref += a`, `ref += 1`
  each pick the right variant.

Bench, ns per iteration, best of 20, workloads alternated in one process, bun
(JSC) / node (V8):

| Workload                                           | Before            | After       |
| -------------------------------------------------- | ----------------- | ----------- |
| mix, `a *= 0.999; a += b * 0.001`                  | 4.0–5.2 / 4.4–4.9 | 1.7 / 1.7   |
| mix, scratch target (`mulS(0.001, tmp)`)           | 5.6–7.4 / 4.4–4.8 | 1.7 / 1.7   |
| mix, hand-written                                  | 2.6 / 2.6         | 2.6 / 2.6   |
| `mat4 * vec4`                                      | 12.6–17.5 / 13–15 | 1.5 / 1.5   |
| particles, `VertexArray` indexed, scratch ref      | 10.5 / 16.9       | same        |
| — operators                                        | —                 | 10.8 / 11.9 |
| particles, `VertexArray` `foreach`, scratch ref    | 4.5 / 9.8         | same        |
| — operators, in-place chain                        | —                 | 5.7 / 7.5   |
| — operators, computed once (`val v = …; vel := v`) | —                 | 2.9 / 4.6   |
| — hand-written over `F32Array`                     | —                 | 2.8 / 4.4   |

- `mat4 * vec4`: the `Vec4` the product returns is now scalar-replaced. Phase 8
  reruns its numbers on top of this; `mat4 * mat4` and `inverse` did not move.
- The in-place chain on refs is 1.3× slower than the scratch-ref form on JSC
  (faster on V8). Traced by editing the linked JS: reading back a `Float32Array`
  element right after writing it (`vel` after `vel += g`) is the cost. Using the
  computed value instead of the reload closes the gap on JSC and is fastest on
  V8; the source form of that is "compute once, write once". The optimizer does
  not forward array stores, and must not here: the reload reads the f32-rounded
  value.
- No regression beyond noise in `sway`, camera, matrices, sphere
  `toBufferedGeometry`, `line2d`, after repeated alternating runs.
- Not measured yet: code size (implementation exit).

#### Findings (implementation, done 2026-12-01)

What changed:

- `@inline final class` on `Vec2–4` and `Quat`; the companions' `apply`s are
  `@inline` too.
- `Vec2–4MutableOps`: `add` / `sub` / `mul` / `div(other, out = v)` and `addS` /
  `subS` / `mulS` / `divS` are gone. In place is `+= -= *= /=`; into a target
  `addTo` / `subTo` / `mulTo` / `divTo(out, x)`, `x` a vector of any
  representation or a scalar. `normalizeTo` goes through `divTo`.
- Beyond the plan: the vector variants of `+ - * /` in `Vec2–4ImmutableOps` take
  any representation too (`vec - ref`, `vec + tuple`), so operands mix freely in
  both directions; the result has the receiver's representation. No clash with
  the CPU / GPU interop overloads (`Vec3 + Vec3Expr`): `CpuVecInterop` passes
  unchanged.
- `Vec2RefOps` / `Vec3RefOps` / `Vec4RefOps` (`math/cpu`): `+ - * /` (vector of
  any representation, or scalar) and `unary_-` for a receiver of any
  representation, returning the class. Given in the companions of `Vec2–4Ref`
  and, opt-in, for the `StructRef` layouts in `trivalibs.bufferdata.math`. Other
  ops on a ref go through `Vec3.from(ref)`, equally free.
- Callers: the bench, one test. No example and no sketch called the removed
  names; the consumer workspace compiles (Metals `compile-full`).
- Tests: `test/math/MutableOps.test.scala` (compound operators with each operand
  kind, `Int` literals, the `To` forms with `out` aliasing `v` or `other`, ref
  and `StructRef` operators, the removed names not compiling). All 42 suites
  pass under `full` and the dev linker.
- Docs: `api_and_naming_conventions.md` (naming table, "operator expressions
  allocate nothing"), the sketch-authoring guide's CPU-particle section (the
  operator form, and compute-once for heavy loops), `CLAUDE.md`.
- Bench: the scratch-target workloads use `mulTo`; new are the operator forms
  (`mixInPlaceOps`, `particlesClassInPlaceOps`, `particlesVertexArrayOps`,
  `particlesVertexArrayForeachOps`), the compute-once form
  (`particlesVertexArrayForeachOnce`) and a hand-written loop over `F32Array`
  (`particlesHandF32Array`). `mixInPlaceStructRef` and `particlesPacked` are in
  operator form now (no scratch `StructRef`).
- Unrelated, found on the way: `bench:compile` wrote its working copies to
  `bench/compile/out/work/`, inside the IDE build's `.` input, so Metals saw
  every package object twice and indexed nothing. They go to `out/.work/` now
  (scala-cli skips hidden directories). The consumer excludes `trivalibs/bench`
  like `test` and `examples`.

Emitted JS (bench link, `full`): no `new` and no out-of-line call left in the
loops of the operator workloads (class, `Vec3Ref`, `StructRef`, `mat4 * vec4`);
the one loop that allocates is `mixOps`, whose result goes to a reassigned
`var`. Allocation sites in the whole bench link: `Vec2` 57 → 32, `Vec3` 36 → 17,
`Vec4` 4 → 0.

Bench, ns per iteration, best of 9, git HEAD and the change linked side by side
and alternated in one process, bun (JSC) / node (V8):

| Workload                               | Before      | After       |
| -------------------------------------- | ----------- | ----------- |
| mix, operators into a `var`            | 8.5 / 10.3  | 7.5 / 7.9   |
| mix, hand-written                      | 3.0 / 3.1   | 2.6 / 3.1   |
| mix, scratch target (`mulTo`)          | 5.9 / 4.5   | 1.8 / 2.0   |
| mix, `a *= 0.999; a += b * 0.001`      | —           | 1.8 / 2.0   |
| mix, `StructRef` (scratch → operators) | 6.0 / 11.7  | 8.5 / 9.5   |
| vec4 `:=`                              | 0.9 / 5.0   | 0.5 / 3.6   |
| particles, class, scratch target       | 12.0 / 12.3 | 11.0 / 10.4 |
| — in-place operators                   | —           | 11.1 / 10.4 |
| particles, `StructArray` (→ operators) | 14.6 / 22.4 | 12.5 / 17.3 |
| particles, `VertexArray`, scratch ref  | 11.0 / 19.6 | 11.0 / 19.7 |
| — operators                            | —           | 9.3 / 14.7  |
| particles, `foreach`, scratch ref      | 4.7 / 11.0  | 4.8 / 11.2  |
| — operators, in-place chain            | —           | 5.0 / 9.2   |
| — operators, computed once             | —           | 3.6 / 5.5   |
| — hand-written over `F32Array`         | —           | 2.9 / 4.6   |
| `mat4 * vec4`                          | 13.3 / 12.6 | 1.5 / 1.5   |
| `mat4 * mat4`, `inverse`, sway, camera | same        | same        |

`meshToBuffered` and `line2d` looked 7–13 % slower in the full run; run alone
with 25 rounds they are even or faster (`line2d` on V8 37–39 → 30–31 ms), so
that was heap state from the workloads before them. The `StructRef` mix on JSC
pays the same read-after-write reload as the in-place chain on refs.

Size (raw / gzip):

| Link                              | Before          | After           |
| --------------------------------- | --------------- | --------------- |
| examples, per class               | 1949 / 208.4 KB | 1943 / 211.9 KB |
| `geometry3d_scene`, shipped       | 446.8 / 62.3 KB | 446.7 / 62.3 KB |
| `painter_typed_bindings`, shipped | 320.6 / 48.7 KB | 321.4 / 48.6 KB |
| `blur`, shipped                   | 415.5 / 57.7 KB | 416.2 / 57.7 KB |
| `instances`, shipped              | 340.1 / 52.6 KB | 340.9 / 52.6 KB |

`check:link` on the examples is otherwise unchanged: two dispatching op
functions (the quaternion ones), no `RTLong`, no new `scala.*` module.

Phase 8 starts from these numbers: `mat4 * vec4` no longer allocates its result;
`mat4 * mat4` and `inverse` did not move.

#### Findings (consumer sketches, 2026-12-01)

All 22 sketches of the consumer repo, linked `full` against the library before
and after, in `fewestmodules` and `smallestmodules`.

The rollback budget. The optimizer tries several things tentatively: replacing
an `@inline` class instance (`Vec2–4`, `Quat`, Scala.js' own `Tuple2`) by
locals, virtualizing a `js.Array` literal (`Arr(…)`), inlining a closure. When
the value escapes, it rolls back to where the attempt started and re-optimizes
from there. Past `MaxRollbacksPerMethod` (256, `OptimizerCore`) the whole method
is re-optimized without these optimistic optimizations: no closure inlining
(`for … until` allocates a `Range` and a lambda, `foreach` a lambda), no scalar
replacement. Closures written inside the method share its budget, and a helper
with a vector parameter is inlined at every call site
(`shouldInlineBecauseOfArgs`), its rollbacks with it.

The expensive shape is a nested literal that escapes as a whole: mesh geometry,
`Arr(Quad(vertex(…), …))` with each vertex a `(position, uv)` tuple of fresh
vectors, passed to `Mesh` / `p.form`. Every level is a tentative attempt; the
outer one fails first, and each failure re-runs the levels nested inside it,
which fail in turn. The vectors being `@inline` added a level. One wall quad of
`rooms/canvases` costs about 94 rollbacks: 26 for the outer `Arr`, 24 each for
`Quad.apply` (`Arr(tl, bl, br, tr)`) and the vertex tuples, 8 each for the
`Vec3` and `Vec2`. Its `mkWall(center: Vec3, …)` was inlined four times into the
sketch's one 600-line setup closure, 435 rollbacks in all. Only canvases crossed
the budget. Its main method went from 2 to 48 lambdas and 3 `Range`s, and the
frame closure allocated 2 extra closures per frame.

Measured with a patched linker: a copy of `OptimizerCore` that reports the
rollback count per method and the source position of each rollback, run before
the stock linker on a `scala-cli run` classpath. Without it, a sentinel
`for k <- 0 until 2` in the method shows the fallback: a `Range` in the output.

Moving the frame, the shades and bakers, or the loops into `def`s did nothing:
the walls were the cost. A sketch-side fix (a scalar-only
`mkWall(rotY, width, centerDistance)`, which is not inlined: 67 / 183) works but
shapes the code around the optimizer. The fix taken is in the library
(`@noinline` polygon builders, below); the sketch keeps its
`mkWall(center: Vec3, …)` and builds the wall with `Quad.fromDimensionsCenter`:
main 75 rollbacks.

Everywhere else the frame paths allocate the same or less (`base-triangle`,
`tests/texture-bake`: 2 `Vec3` fewer per frame). Allocation sites drop in every
sketch (columns 189 → 136). Bundle growth comes from two sources, both in setup
code: the replacement boilerplate (`var f = 0.0;` plus a copy per field), and
helpers that take or return a `Vec3` now inlined at each call site so the
replacement continues through them (`sketchlib.utils.room`: `Walls.corner` at 4
sites, `BeamAtlas.face` / `facesOutOfPlan` into `band`; grid-ceiling's main
method 106 → 128 KB).

Size, `fewestmodules`, minified with Oxc (Vite 8's default), gzip KB:

| Sketch                                      | Before | After | Δ     |
| ------------------------------------------- | ------ | ----- | ----- |
| textures (4), bloom, pillar                 | 22–24  | same  | ±0.2% |
| base-triangle, line2d tests, texture-bake   | 22–29  |       | ≤1.0% |
| rooms/base, strokes study, tile-strokes     | 29–43  |       | ≤0.8% |
| gradients, open-space, one-line             | 31–51  |       | ≤2.7% |
| rooms/canvases (with the fix)               | 48.7   | 49.7  | 2.1%  |
| room templates (grid-canvases, hex, l-room) | 53–54  | 55–57 | ~5.3% |
| grid-ceiling                                | 44.7   | 47.5  | 6.3%  |
| rooms/columns                               | 60.7   | 66.0  | 8.7%  |

terser (`compress.passes: 2`) removes more of the boilerplate than Oxc, but not
enough to switch: the whole deploy goes 808 → 790 KB gzip (2%), columns to 62.2
KB, and it needs `compress.sequences: false` to get around a terser crash on
Rolldown output. The consumer stays on Oxc.

Polygon constructors and builders are now `@noinline` (`Quad.apply`,
`Triangle.apply`, `Quad.fromDimensions`/`fromCorners`/`fromThreeCorners`, the
`Box` face builders). A call with a `Vec3`, tuple or lambda argument is inlined
unless the callee is `@noinline`, so before this a builder's vertex literals
counted against the caller and gave builder users no protection. Rollbacks of
the largest method, patched linker:

| Sketch                                        | before | `Quad.apply` only | + builders |
| --------------------------------------------- | -----: | ----------------: | ---------: |
| canvases, `mkWall(center: Vec3…)` + hand quad |    435 |               243 |          — |
| canvases, `mkWall(center: Vec3…)` + builder   |    283 |               283 |         75 |
| canvases, `mkWall(rotY…)` + hand quad         |    183 |                87 |         87 |
| canvases, `mkWall(rotY…)` + builder           |    107 |               107 |         63 |
| columns (`paintBay`)                          |     82 |                70 |         54 |
| base                                          |     61 |                61 |         49 |
| grid-ceiling                                  |    136 |               136 |         40 |
| `BeamAtlas` constructor (room templates)      |     70 |                70 |       < 40 |
| grid-canvases / hex / l-room                  |  45–49 |             45–49 |      43–49 |

Oxc gzip with the builders `@noinline`: grid-ceiling −4.1%, room templates −1.9
to −2.0%, columns −1.5%, base −0.4%, canvases −0.1%; pillar, gradients,
open-space, texture-bake unchanged. No sketch grew. What remains per
hand-written quad is the vertex tuple level (about 24 rollbacks with its
`Vec3`/`Vec2`), which only a different vertex representation would remove.

### Later, not planned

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
| 8     | none (measured, not done)                         | in place 1.3–1.9×; allocating ops 16–20× slower on V8                 | —                                           |
| 9     | none                                              | consumer rebuild time: 68 % of scalac is this                         | derivation errors must stay readable        |
| 10    | `add`/`mulS`/… → operators and `addTo`/`mulTo`/…  | operator expressions allocation-free; `mat4 * vec4` 13 → 1.5 ns       | code size of inlined constructors           |

Every phase ends with `bun run check`, `bun run test`, the examples build and
the link check. Phases 4–6 change types that downstream code names; they land
together with a consumer-side build of everything.

---

## 6. Open questions

- Why `mixClassHand` (three field writes per iteration, nothing allocated in
  source) shows as many GCs as the allocating variant. Typed-array storage
  avoids the question; phase 8 did not settle it.
- Whether Scala.js's double field initialization (`this.b = 0.0`, then the
  argument) blocks JSC's allocation removal.
- Whether the typer share (16 %, §2.5) hides expensive API shapes of its own:
  overload sets with implicit conversions in the shader DSL, the
  `transparent inline` CPU / GPU extensions. The trace has per-symbol typecheck
  events; read them when phase 9 starts.
- Firefox numbers.
