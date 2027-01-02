# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with
code in the **trivalibs** library repository.

trivalibs is a standalone Scala.js library, consumed by downstream projects as a
git submodule (or, eventually, a published artifact). This repo can be opened
directly as its own workspace — `project.scala` at the root is the single source
of truth for lib + tests + examples.

## Build & Dev Commands

```bash
bun run check            # Type-check the library in isolation, from a clean build
bun run test             # Run all tests
bun run examples:build   # Build all examples → examples/out/ (wiped first; full + fewestmodules)
bun run examples:watch   # Incremental examples build with file watching
bun run examples:inspect # One module per class, for bundle analysis (see "Diagnosing bundle size")
bun run examples:dev     # Bun static dev server for examples
bun run examples:dist    # Assemble the deployable examples site → dist/
bun run deploy           # examples:dist + wrangler deploy → trivalibs-examples.trivialspace.net
bun run check:link [dir] # Link check of a per-class link (default examples/out): stdlib leaks, dispatching ops, …
bun run bench:math       # CPU math / buffer benchmark (bun and node)
bun run bench:compile    # scalac ms per shade / layerShade / bind (--trace for phase times)
bun run publish:local    # Publish a Scala artifact to ~/.ivy2/local
```

`check` deletes the build state before compiling, on purpose. scala-cli's
incremental cache reports stale results often enough to matter: a green check
over genuinely broken code, and failures that no longer exist. `check` is the
correctness gate, so it buys certainty for ~6s; fast iteration is what `sketch`
/ `sketch:watch` in the consuming repo are for. **Any comparative measurement —
emitted JS, does-this-still-compile — must clear `.scala-build` too, or the
answer cannot be trusted.**

Examples are deployed manually (`bun run deploy`), not by CI — unlike the
consuming sketch repo, building them needs the Scala toolchain, and library
examples change far less often than sketches. Run it once after an example is
added or changed.

All scripts run from the repo root and pass `src` / `examples` / `test` plus
`project.scala` explicitly as scala-cli inputs (never a bare `.` — that pulls in
unrelated sources and can hang). Never use sbt.

## Standalone workspace

`project.scala` at the root carries every `using` directive for the whole repo
(lib + tests + examples) as a single scala-cli project. Opening `trivalibs/`
directly in VS Code / Metals gives a fully type-checked view of everything.

Downstream consumers exclude this file
(`//> using exclude trivalibs/project.scala`) so their own `project.scala` is
the only config Metals sees when the consumer repo is the workspace root.

## Navigating Scala code: Metals first

**The Metals MCP (`mcp__metals__*`) is the default tool for every question about
Scala code** — in this library and in any repo consuming it. Its tools are
deferred: load them first, e.g. ToolSearch
`select:mcp__metals__glob-search,mcp__metals__inspect,mcp__metals__get-source,mcp__metals__get-docs,mcp__metals__get-usages,mcp__metals__compile-file`.
Metals resolves what a call site actually binds to — extension methods, inline
DSL overloads, givens, opaque types, named-tuple fields. Text search only finds
names, and in a library built on extensions and overloads the name is routinely
the wrong one.

| Question                            | Metals                                             | Not                                     |
| ----------------------------------- | -------------------------------------------------- | --------------------------------------- |
| where is `X` defined                | `glob-search` / `typed-glob-search` → `get-source` | `grep`, `rg`, `find`                    |
| signature, members, scaladoc of `X` | `inspect`, `get-docs`                              | reading the defining file top to bottom |
| who uses `X`                        | `get-usages`                                       | grepping for the name                   |
| does this compile                   | `compile-file` (`compile-module`, `compile-full`)  | sandboxed scala-cli (~20 s cold bloop)  |
| which dependency provides `X`       | `find-dep`                                         | guessing from imports                   |
| run tests                           | `test`                                             |                                         |

- Grep / Read stay right for non-Scala text (docs, plans, HTML, TS scripts), for
  strings and comments, and for reading a file once Metals has located the
  symbol.
- **Empty or missing results workspace-wide mean a compile error, not a missing
  symbol.** The workspace is one scala-cli build target — here `src` + `test` +
  `examples`, in a consumer repo everything it compiles, `trivalibs/src`
  included — so one broken file anywhere empties the index for all. Run
  `compile-full`, fix the error, then search again — do not fall back to grep
  and carry on.
- After changing `using` directives in `project.scala`, call `import-build`.
- If Metals is unreachable, say so; do not switch to grep silently.

## Tests

Tests live in `test/`, picked up automatically by the `.test.scala` suffix. No
per-folder setup file — directives come from the root `project.scala`.

**Adding a new test file**: create `test/<area>/<Name>.test.scala`, extend
`munit.FunSuite`.

```scala
// test/shader/MyFeature.test.scala
package trivalibs.graphics.shader.dsl

import munit.FunSuite

class MyFeatureTest extends FunSuite:
  test("description"):
    assertEquals(...)
```

## Project Overview

A Scala.js library for web and graphics programming, evolving toward a type-safe
painting framework. The long-term vision is a unified CPU/GPU programming model
where Scala types and math work identically on both sides — replacing WGSL
strings with a Scala shader DSL.

The library spans two integrated halves: the **graphics** stack (math, shader
DSL, buffers, geometry, scene, painter) for GPU rendering, and **preact** —
type-safe Preact bindings with signals and an HTML DSL — for the interactive DOM
layer that wraps and drives the graphics canvases (UI controls, overlays, layer
composition on top of the rendered output).

Imperative style throughout: it targets JavaScript APIs directly and avoids
functional patterns and the Scala standard library to minimize overhead. Scala 3
is used for its metaprogramming and contextual abstraction — great tailored DSLs
with minimal low-level overhead.

## Architecture

### Source Layout

- `src/graphics/math/` — Vec2–4, Mat2–4 with three representations each (mutable
  class, immutable tuple, buffer type). Operations via type class traits
  (`Vec3Base[Num, Vec]`, `Vec3Mutable`, `Vec3ImmutableOps`).
- `src/graphics/interpolation/` — the `Lerp` type class, for code generic in the
  value it interpolates; derived for named tuples and plain classes. Depends on
  `utils` only: a type puts its own instance into its companion. **A new class
  whose fields are only valid together** (unit length, right angles) needs an
  own `LerpBy` or a `given NoLerp[…]` there, otherwise it gets a wrong one
  automatically. Never export a `LerpBy` given: in identifier scope it hides the
  `lerp` of the vectors.
- `src/graphics/lib/` — the helper library's CPU side plus the shared CPU/GPU
  extensions: `color.scala`, `coords.scala`,
  `noise/{simplex, extended, worley, extensions}.scala`, and `args.scala` (the
  `FloatArg` / `IntArg` / `VecArg` parameter unions). Mirrors `shader/lib/` path
  for path — see "Lib helpers: three layers" below.
- `src/graphics/shader/` — `ShaderDef` with 7 type parameters. Named tuple type
  params → compile-time WGSL structs + WebGPU layouts. Key files: `types.scala`
  (`WGSLType`; `F32Type`, each value type's f32 layout and writers),
  `fields.scala` (`SchemaFields`, the compile-time schema walk), `derive.scala`
  (compile-time checks of `bind`), `layouts.scala`, `builtins.scala`.
  `shader/lib/` holds reusable WGSL function libraries (`noise/` simplex /
  extended (psrdnoise) / worley, `color`, `coords`, `random/hash`, `blur`,
  `line`).
- `src/graphics/buffers/` — f32 data in an `F32Array` and its layout, no GPU
  objects: `VertexArray[A]` from `allocateAttribs[A]` (field refs with the
  vector ops), `F32Layout` (compile-time vertex offsets), `UniformArray`.
- `src/graphics/geometry/` — segments, polygons, regions, frames, and mesh /
  plane / grid / shape geometry. **Before adding to it, read "Extending it" in
  `docs/guide/geometry.md`, and update that guide in the same change.** The
  operations of `Line` are described in `docs/guide/lines.md` instead.
- `src/graphics/scene/` — transform / camera / scene graph.
- `src/graphics/painter/` — the Painter abstraction. `webgpu.scala` holds the
  manual WebGPU JS facade traits — painter-internal, not a generic binding.
  `BufferBinding[T]` (`binding.scala`) is a uniform value and its GPU buffer.
  Bind groups are cached per shape / layer / instance, and per panel with
  runtime bindings it is drawn on (`BindCache`), and validated by three
  counters, so each has a hard rule:
  - **Any change to `Panel` that replaces, swaps, moves or destroys a texture or
    view must call `viewsChanged()`** (bumps `bindEpoch`). A missed call fails
    silently: cached bind groups keep sampling the stale or destroyed texture.
    See the `bindEpoch` doc comment for the current call sites.
  - **Slot writes go through `Bindable.setValueSlot` / `setPanelSlot`**, which
    bump `bindVersion` when the slot's reference changes. Never assign
    `bindings` / `panelBindings` entries directly.
  - **Panel runtime binding writes go through `Panel.setRuntimeBinding`**, which
    bumps `runtimeVersion` when a name's reference changes. Never set
    `runtimeBindings` entries directly.
- `src/utils/` — generic JS helpers: `bufferdata.scala`
  (`StructArray`/`StructRef`, typed binary buffers of mixed field types, not
  used by the painter; math ops opt-in via `bufferdata_math.scala`),
  `numbers.scala` (numeric extensions), `js.scala` (interop helpers),
  `class_fields.scala` (`ClassFields`: a plain class seen as the named tuple of
  its fields, by macro), `animate.scala` (`requestAnimationFrame` lifecycle),
  `misc.scala`, `random.scala`.
- `src/preact/` — type-safe Preact bindings with signals and HTML DSL; the
  interactive DOM layer that integrates with and drives the graphics layers.
- `examples/` — one example per feature, each with `index.html` + `main.js` +
  `*.scala`. Compiled JS lands in `examples/out/`. Examples double as
  idiomatic-usage docs and ship with the library. Files an example loads at
  runtime (images, data) go in its own `assets/` folder, committed and copied
  into `dist/` by `build-dist.ts`; headless drivers write their output there.
- `examples/example_helpers/` — JS/TS and Scala utils shared between examples
  that are not library usage (e.g. `png.ts` for the headless drivers), kept out
  so each example shows only the library. No `index.html`, so not an example.

### Critical Type-Level Patterns

**Named tuples as schema**: `type Attribs = (position: Vec2, color: Vec4)` —
tuple position = layout index, field name = WGSL variable name, type = WGSLType
mapping.

**CPU and GPU meet by name**: uniforms, panels and vertex attributes are all
matched by field name, and a new interop API does the same. The default vertex
names are `position`, `uv` and `normal`; geometry builders use them, and a bare
vector becomes `position` (`named` in `geometry/buffers.scala`). The one
exception are vertices that are plain tuples: they match a shade by order and
completely, and swapped fields of the same type are not detected
(`shader/vertex_fit.scala`). Say so wherever an API takes them.

**Named tuple aliases don't reduce in match types**: The compiler can't prove a
type alias is a `NamedTuple`. Walk the schema with an
`inline erasedValue[T] match` on `AnyNamedTuple`, which runs after the alias is
substituted, or use `given` chains (implicit search). See `F32Layout` in
`src/graphics/buffers/vertices.scala`.

**One compile-time walk per schema**: an `inline` API over a named-tuple schema
(`shade`, `bind`) walks it once and leaves the rest to plain library functions;
every walk step is re-typed at each call site, i.e. user compile time (see
`shader/fields.scala`). Runtime code reached through a given is better `@inline`
(linker) than Scala `inline`: it costs the caller's compile nothing.

### Design Documents

- `documents/*.md` — Living blueprints for feature designs and implementations,
  for not yet completed features.
- `documents/independent-todos.md` — small open tasks without a plan of their
  own. Never archived; a finished entry moves to
  `documents/done/completed-independent-todos.md`.
- `documents/done/*.md` — Completed designs, for reference and historical
  record, including base designs and decisions that shaped the current codebase.
- `documents/scala-reference/*.md` — Scala language features and conventions,
  for reference when writing new code or reviewing PRs. Advanced recent features
  not yet present in general language model knowledge.
- `documents/rust-painter/*.md` — Reference of the Rust Painter implementation,
  that the Scala port followed. Our scala implementation has mostly reached
  feature parity.

## JS Bundle Size Rules

**This is the library — every byte here is inlined into every downstream
bundle.** Optimization is critical: zero Scala stdlib at runtime, only the type
system and compile-time features. Every runtime construct must compile to
minimal JS:

- **Zero-cost abstractions wherever feasible.** Wrapping a value in an opaque
  type and unwrapping it is type checking only and leaves nothing in the linked
  JS.
- **No `enum`**: Use `opaque type Foo = String` with `val` constants in the
  companion. Add `extension (x: Foo) inline def toJs: js.Any` if the opaque type
  must be passed to `js.Dynamic.literal`. Note: `inline val` is not allowed on
  opaque types — use plain `val`.
- **No `scala.collection.*`**: Use `Arr` (`js.Array`), `Dict` (`js.Dictionary`),
  or manual loops. `Dict[V]` works as a string-keyed cache (plain JS object).
  For integer-indexed sparse data, use `Arr[T | Null]`.
- **No `Option`**: Two substitutes in `utils/js.scala`, pick by semantics:
  - `Opt[T]` (`T | Null`) — nullable value. Empty is `null`. Check with plain
    `x == null` / `x != null`.
  - `Maybe[T]` (`js.UndefOr[T]`) — "not provided" semantics. Empty is
    `Maybe.Not`. Check with `js.isUndefined(x)`. Build conditionally with
    `maybe(condition, value)`.
  - Both share one API with `Option` semantics: `.get` (unchecked unwrap, a cast
    that never throws), `.getOr(default)`, `.orElse(alternative)` (returns an
    optional). It exists only on values whose static type is optional, so it
    never shadows same-named `js.Dynamic` or `Selectable` members.
  - `Maybe[Opt[T]]` ("not passed" vs. "explicitly `null`", e.g. `blendState`
    params): the ops act on the `Maybe` layer first, so `c.getOr(null)` yields
    the `Opt[T]`.
  - `x != null` on a local or parameter narrows `x` to `T`, so no `.get` after
    it. Fields don't narrow: unwrap them with `.get`. Never use the stdlib
    `.nn`; it throws a Java `NullPointerException`.
- **Explicit nulls**: trivalibs and every consumer compile with
  `-Yexplicit-nulls`. The `Opt` guard depends on it: without it every reference
  type is nullable again, and the `Opt` ops would shadow `js.Dynamic` /
  `Selectable` members. Nullable fields, vars and params are typed `Opt[…]`; no
  `scala.language.unsafeNulls`.
- **No `case class`**: it links equality, hashing and printing for every type,
  plus Scala collections. Use a plain `class`. For cache lookups in a `Dict`,
  build string keys manually with `s"..."`.
- **Plain Scala classes for structured data**, not `extends js.Object`: the
  linker cannot optimize JS classes the same way. A release build shortens the
  field names, so `js.Object` is for data whose fields JS code reads or writes
  by name, and for facades.
- **`.map/.filter/.sortBy` must delegate to JS**: Use `inline` extension methods
  on `Arr` that compile to raw `js.Array` methods — never Scala collection
  traits. Add new helpers as needed.
- **`js.Dynamic` / `Obj.literal`** fine internally; user-facing API typed.
- **No Scala/Java exceptions**: never `throw new NoSuchElementException`,
  `IllegalArgumentException`, `RuntimeException`, etc. — Scala.js renders these
  with their Java namespace (e.g. `java.util.NoSuchElementException`) in the JS
  console, leaking implementation details to consumers. Throw a plain JS `Error`
  instead via `throw jsError(message)` (`jsError` from `utils/js.scala` throws
  by itself, the `throw` shows it at the call site). Never construct a
  `js.JavaScriptException`: it links the hashing of all Scala collections (~21k
  chars). Use `js.Error(...)` directly when rejecting a `js.Promise`.
- **Trivalibs helpers everywhere**: `Arr`, `Dict`, `Obj.literal`, `Opt`,
  `Maybe`, `maybe()`.

### Library code vs. example code

Optimisation aggressiveness depends on _where_ the code lives:

- **Library code (`src/`)**: optimise for native JS APIs aggressively. Library
  code is inlined into every downstream bundle, so any Scala-stdlib leak
  multiplies across every consumer. Prefer raw JS calls, `while` loops, and
  native helpers even when more verbose. Add `inline` extension methods so the
  ergonomic call site still compiles to native JS.
- **Example code (`examples/`)**: Scala convenience shorthands are allowed.
  `for`-comprehensions, string interpolation etc. are fine here — readability
  wins, and the cost is local to one example bundle.

### Runtime performance before compile time

Build time matters — scalac plus the linker, the whole edit-to-reload cycle —
but a sketch runs in the viewer's browser sixty times a second. When a design
trades one against the other, runtime performance of the linked JS wins, even at
the cost of slower builds or less dev-time convenience. Move work out of scalac
or the linker, or into setup-time code, only where the emitted JS stays as fast.

### CPU vs GPU cost model

Shader-side and CPU-side helpers are judged by different costs:

- **GPU (shader DSL, `WgslFn`, `shader/lib/`)**: Scala-level boilerplate and JS
  bundle growth are acceptable — wrapper defs with defaults, build-time
  branching — **as long as the emitted WGSL is free of it** (only the needed fn
  calls, no dead code).
- **CPU (`math/`, `graphics/lib/` — the CPU mirrors of shader helpers)**:
  helpers get called in hot paths and render loops. The linked JS for a call
  must be the most direct form — ideally one call to a plain scalar kernel. No
  surviving Scala wrapper frame, typeclass / given dispatch, per-call allocation
  or runtime option check. Get convenience (defaults, named params,
  CPU/GPU-shared extension names) from `inline` / `transparent inline` defs with
  compile-time branching, and verify representative call sites in a
  `jsMode full` link.
- **Math links inline.** Small vector / matrix ops are `@inline` and `Vec2–4` /
  `Quat` are `@inline` classes, so operator expressions (`a += b * dt`) link to
  plain arithmetic without allocation or dispatch; write the operators, also in
  library code. Rules for new ops:
  `src/graphics/math/api_and_naming_conventions.md`; `bun run check:link` lists
  ops that still dispatch.
- **Inlining has a budget.** Scalar replacement is speculative and rolled back
  for values that escape; a method with too many rollbacks is silently linked
  without it. Library functions that build data which is always stored (like the
  polygon constructors and builders) are `@noinline` — see
  `geometry/polygon.scala`.

Note: `Arr(...)` literals are safe in library code too — `Arr.apply` has
concrete-arity `inline` overloads (0..12) that compile to native `js.Array(...)`
with no varargs pipeline. The library-vs-example split is about Scala-stdlib
constructs that have _no_ native-compiling helper, not about trivalibs helpers.

### Known stdlib-leak traps (verified bundle-size wins)

These all _look_ harmless but pull large Scala-stdlib subtrees. In library code,
avoid them; in `inline` library helpers, route through native JS:

- **`f"...%.1f..."` interpolator** → links the whole `java.util.Formatter`
  ecosystem (~1.9k lines: Formatter, Locale, BigInteger, BigDecimal, every
  `IllegalFormat*Exception`). Use `js.JSNumberOps`'s `.toFixed(n)` instead.
- **Scala varargs (`xs: T*`)** → every call site goes through
  `ScalaRunTime.wrapRefArray` → `ArraySeq` → `toJSVarArgsImpl`, dragging in
  `scala.-Array$` (~4k lines) + WrappedArray + WrappedVarArgs + Tuple2-4. For
  hot-path / frequently-called library constructors, provide concrete-arity
  `inline` overloads (see `Arr.apply`, `Painter.paint`). One-shot
  shader-build-time varargs (e.g. `Block(stmts*)`) may keep varargs.
- **`.mkString(sep)`** → `IterableOnceOps.mkString` + StringBuilder + collection
  traversal. On an `Arr`/`js.Array` use the native `.join(sep)`.
- **`0 until n` / `for i <- 0 until n`** → allocates `Range$Exclusive`; its
  `.foreach` pulls in the `IndexedSeq` iterator machinery → the entire
  `Vector1-6` + `VectorBuilder` + `NewVectorIterator` family (~76k chars in one
  observed chunk). Use a plain `var i = 0; while i < n do … i += 1` loop.
- **`String.contains(char)` / `.nonEmpty`** → `scala.collection.StringOps`. Use
  native `.indexOf(c) >= 0` and `.length > 0`.
- **`js.Dictionary` `apply` / `update` / `dict(k) = v`** → routes through
  `scala.scalajs.js.WrappedDictionary` (a Scala collection wrapper). Use the
  `Dict` extensions `.at(key)` / `.set(key, value)` / `.has(key)` from
  `trivalibs.utils.js` — they compile to raw JS property access. Prefer the
  `Dict` alias over `js.Dictionary` everywhere; the extensions are in scope
  wherever `Dict` is imported.
- **`.get` / `.orElse` on a non-optional value whose type mentions `Unit`**
  (e.g. `LineVertex[Unit]`, or one narrowed by `x != null`) → Scala.js finds
  `js.internal.UnitOps.unitOrOps` through the implicit scope of `Unit`, so
  instead of a compile error the call becomes `UndefOrOps.get`, which throws
  `java.util.NoSuchElementException`. Drop the redundant `.get`. Detect it by
  searching a `jsMode full` bundle for `"undefined.get"`.
- **`Math.round(d)` on a `Double`** → `java.lang.Math.round` returns a `Long`,
  so every call runs through `RuntimeLong` (emulated 64-bit integers). Use
  NumExt's `d.round`.
- **`zip` / `zipWithIndex` on an `Arr`** → `js.WrappedArray` + collection
  builders. Index with a `while` loop instead.
- **`==` / `!=` where the linker does not know the type** (an array element,
  `opt.get`, two DOM objects) → generic `equals`, which links the equality of
  all Scala collections and can pull in `IndexedSeq`, `StringOps` and the JVM
  system properties (~13–30k chars). For "is the string empty" use
  `.length > 0`, for objects `eq`, for numbers put both into a `val x: Double`
  first. On an `Arr`, `indexOf` is safe with the extension from
  `trivalibs.utils.js` in scope; write `indexOf(x) >= 0` instead of
  `contains(x)`. `bun run check:link` lists every such place under "Collection
  leaks".

### Diagnosing bundle size

**Performance measurements and checks of the emitted code always use the `full`
link, with `smallestmodules`** to isolate the code in question.

`bun run examples:inspect` (or `examples:inspect:watch`) builds the examples
with `smallestmodules`: one module per class, so module filenames reveal exactly
which classes (and which stdlib subtrees) are pulled in. It keeps the `full`
link (DCE applied, the deployment target); append `--js-mode dev` for the
checked-casts linker. The example shims are unchanged, so `bun run examples:dev`
serves it as usual. `examples:build` (and so `deploy`) wipes `examples/out`
first, so per-class leftovers never ship. In the consuming sketch repo, the dev
lane (`sketch:watch`) already emits one module per class.

Note: `jsMode fast` enables strict runtime type checks (`$uF`, `$isFloat`, etc.)
that `full` mode erases. Code that casts a `Double` to `Float` (or any narrowing
`asInstanceOf`) compiles fine under `full` but throws `ClassCastException` under
`fast`. `full` is the deployment target, but the consuming repo's dev lane
(`sketch:watch`) links in `dev`, so library code must not rely on that erasure.
Reading a missing key is such a cast too when the values are Scala classes: test
`dict.has(key)` before `dict.at(key)`. Narrowing a JS number for a native API:
pass the value through untyped instead of casting it, like `NarrowingDataView`
in `utils/bufferdata.scala`.

## Conventions

- **Examples**: Each implementation step gets a new example in `examples/`.
  Previous examples are never deleted and must keep compiling. No type
  annotation on a value where the type is inferred: it would suggest that users
  have to write it.
- When writing new shader code in examples, prefer the scala shader DSL over raw
  WGSL strings.
- **Plain data, type classes, extensions.** The default for all library design:
  - A type only holds data: a vector, a (named) tuple, an `Arr` behind an opaque
    type, or a class with nothing but fields. No functions as fields.
  - Operations are extensions. What an operation needs from a generic type is a
    type class with `given` instances (`Lerp`), not a base trait.
  - Classes are plain, not `case class`. Staying close to JS and small comes
    before idiomatic Scala. Code generic in a named tuple can take them too,
    through `ClassFields`. Fields are `var` where changing them in a running
    sketch makes sense, otherwise `val`; the emitted code is the same.
  - **Immutable by default, also with plain classes.** An operation returns
    something new and never changes its receiver or arguments. Its name is the
    plain present tense: `normalize`, `invert`, not `normalized`, `inverted`.
  - **Mutation always shows in the name:** `…Self` changes the value itself,
    `…To(out)` writes into an existing one, plus `set…`, `:=` and the compound
    operators (`+=`). Full table:
    `src/graphics/math/api_and_naming_conventions.md`.
  - A class with methods, or another design, needs a substantial, measured
    performance gain in the linked JS.
  - Objects that own GPU resources or keep state over time (`Painter`, `Panel`,
    `CanvasInput`) are not data and stay classes.

  Plain data can go anywhere: into a buffer, into shader code, through any other
  library's functions.

- **No props / options classes.** Rust needs a props struct (plus a `Default`
  impl and `..default()` spread) because it has no optional arguments; Scala
  does. When porting such an API, expand the struct into default parameters on
  the method itself, or into overloads — don't carry the wrapper class over.
  E.g. Rust's `LineGeometryProps` became the default parameters of
  `Line.toBufferedGeometry`. Drop fields the Rust original never reads.
- **Lib helpers: three layers, mirrored CPU / GPU.** Helper domains (color,
  coords, noise) exist on both sides with identical object, member and parameter
  names; the package prefix picks the side
  (`trivalibs.graphics.lib.noise.Simplex` CPU,
  `trivalibs.graphics.shader.lib.noise.Simplex` GPU). Per domain:

  | Layer      | GPU (`graphics/shader/lib`)                                                                                                | CPU (`graphics/lib`)                                                                                                                       |
  | ---------- | -------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
  | definition | `X.wgsl`: `WgslFn` values, one per code path, every arg explicit — the layer for `.withDeps` and raw WGSL                  | `X.kernel`: plain `def`s over scalar components                                                                                            |
  | object API | ordinary wrapper defs with named, defaulted params; pick the `wgsl` fn at shader-build time                                | `inline def`s; only the optional params (`seed`, `tilingPeriod`, `rot`) are `inline`, to pick the kernel at compile time; erase completely |
  | extensions | one `transparent inline` def per name in `graphics/lib` for **both** sides, branching on the receiver type at compile time | (same def)                                                                                                                                 |

  ```scala
  val bg: Vec3     = Vec3(hue, 0.8, 0.5).hsv2rgb   // CPU: inline → scalar kernel
  val c: Vec3Expr  = vec3(hue, 0.8, 0.5).hsv2rgb   // GPU: → color_hsv2rgb(…)
  n := uv.simplexFbm(octaves = 5, seed = 7.0)      // same call on a Vec2
  ```

  Why one extension def for both sides: Scala forbids default arguments on more
  than one overloaded alternative, so same-named extensions for `Vec2` and
  `Vec2Expr` (or CPU and GPU exported into one prelude) cannot both carry
  defaults. Their parameters take `FloatArg` / `IntArg` / `VecArg` unions
  (`graphics/lib/args.scala`), narrowed per side at compile time with explicit
  conversions (`d.toExpr`, `i.i`). Optional behavior is a parameter defaulting
  to `null` (`seed`, `tilingPeriod`, `rot`), never a suffixed name. The full
  convention set (naming, parameter order, ranges, WGSL names) is in
  `documents/done/cpu-gpu-lib-plan.md` (C1–C14). GPU-only helpers (`Hash`,
  `Blur`, `LineCross`) have the `wgsl` layer and wrappers but no CPU side;
  `Hash` has GPU-only extensions (`x.hash`, `u.hashU`, `u.hash1`), and CPU
  randomness is `utils/random`.

- **Shader DSL: no type-ascription casts in user-facing code.** Write shader
  expressions naturally — `0.5`, `(1.0 - uv.y)`, `band * vec3(...)`,
  `lod.min(4.0)` etc. — without `: FloatExpr` (or similar) annotations. If a
  natural-looking expression fails to compile, that's a **library-API gap**: it
  usually points to a missing overload, conversion, or scalar/vector broadcast.
  Ask the user whether to fix it library-side (add the missing overload /
  conversion / extension) or accept the annotation locally; default is the
  library fix. Common gap shapes:
  - missing left-operand overloads (e.g. `FloatExpr * Vec3Expr` — fixed by
    sibling overloads in the same NumOps extension block, see
    `gpu/float_expr.scala`);
  - missing `Double`/`Int` literal overloads when introducing more parameter
    overloads on the same operator (Scala won't apply implicit conversions
    through an overloaded method set);
  - missing scalar form of an existing vector op (e.g. `.min(0.5)` next to
    `.min(floatExpr)`).

## Documentation

- **`docs/` vs `documents/`**: `docs/` holds **consumable** documentation for
  _using_ the library (the public reference — `docs/guide/` manuals, `docs/api/`
  generated/reference, `docs/skills/`). `documents/` holds **internal**
  feature-planning / contribution docs for _extending_ the library.
- **Doc-comments**: write Scaladoc (`/** … */`) on public APIs — one-line
  purpose, params, and any non-obvious behaviour / gotcha. Comments are stripped
  before JS bundling — document freely. Group-level comments (one per op family)
  are fine where per-method comments would be noise. Use `[[Symbol]]` wiki-links
  only for symbols Scaladoc can resolve in scope.
- **Generate the API site**: `bun run docs`. Output (`docs/api/html/`) is
  gitignored and published by CI; never commit it.

## Scala Conventions

- make use of named tuples @documents/scala-reference/named-tuples.md
- use new given syntax: @documents/scala-reference/given-syntax.md
- never put multiple statements on the same line, even if they are short. We
  don't want semicolons anywhere in Scala.
- the same one-statement-per-line rule applies to WGSL bodies in shader strings
  (`WgslFn.raw` bodies, `ShaderDef` bodies, etc.). Each statement gets its own
  line — no collapsing pairs of statements onto a single line.
- when working with typeclasses, use [T: Typeclass] notation instead of
  [T](using Typeclass[T]) where possible
- **Class body layout.** All eager fields (`val` / `var`) first — public, then
  private, unless an initializer depends on a later one. Then the
  constructor-time statements, then defs — public, then private. Scala runs the
  body top to bottom, so a statement above a field runs before that field's
  initializer, which can then overwrite what the statement set. Fields first
  rules that out; `lazy val`s may sit with the defs that use them. Constructor
  statements only set up the object's own state (e.g. validating arguments).
  Anything that hands out `this` — passing it to another object, registering
  callbacks — goes in a `private[pkg]` setup def that the factory calls right
  after `new` (`Painter.initializeSurface()`), so `this` never escapes
  half-built. A large class (`Painter`) keeps its fields at the top, then groups
  the defs into content sections under `// ====` headers (device and surface,
  size, readback, factories, rendering, …), each public-first; sections of only
  private helpers come last.
- Floating point math goes through NumExt (`utils/numbers.scala`), never
  `Math.*` / `math.*` / `js.Math.*`: `x.sin` instead of `math.sin(x)`, `x.round`
  instead of `Math.round(x)`, `a.max(b)` instead of `Math.max(a, b)`. NumExt is
  the one place that picks the JS-native form for each op (`round` is
  `js.Math.round`, since `java.lang.Math.round(Double)` returns a `Long`). A
  missing op is added to NumExt, not called directly.
- **Per-frame `update` methods take `tpf`** (milliseconds since the last frame,
  as `animate` provides) — not an absolute timestamp. E.g. `CanvasInput.update`,
  `HoldGesture.update`, `BasicFirstPersonCameraController.update`. This keeps
  stepping consistent, pauses/resumes cleanly with the render loop, and avoids
  wall-clock coupling. Time-since-event _queries_ are the exception (e.g.
  `keyHeldMs`, `pointerDownMs`, `buttonHeldMs`): they take an optional
  `now = js.Date.now()` because they measure real elapsed time.
