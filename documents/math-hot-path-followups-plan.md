# Math hot-path follow-ups — `mat4 * vec4`, module reads in loops

**Status: plan, not started (2026-12-03).** Follow-up to
[runtime-performance-plan.md](done/runtime-performance-plan.md). Source: the
rerun of the ClojureScript research repo's math benchmarks against this library
at 6598923 (`documents/research/scala-math-buffer-analysis.md` §8 there, bench
code in `experiments/scala-math/`). Numbers are copied here so this document
stands on its own: ns per iteration, V8 = node 24.16, JSC = bun 1.4.4,
`jsMode full`, `smallestmodules` unless noted.

The rerun confirmed the previous plan's goal for vectors: operators, in-place
ops and `VertexArray` loops link to scalar-replaced code at hand-written speed.
Two findings remain.

## 1. `mat4 * vec4` is inlined by heuristic only

**Finding.** With 1,024 matrices and vectors, read through `.x`
(`combo(n)(k => (m(k) * a(k)).x)`):

| Link                     |    V8 |   JSC | GCs (V8) |
| ------------------------ | ----: | ----: | -------: |
| class workloads only     | 17.56 | 18.17 |      388 |
| everything linked        | 21.32 | 22.03 |      393 |
| vec4 \* vec4, same shape |  2.68 |  4.31 |        3 |

The linked JS calls `$f_…Mat4ImmutableOps__vecMul…`, which returns
`new $c_…Vec4(…)`. The call is not inlined, so the `@inline` Vec4 escapes and is
allocated. `bench:math`'s `mat4MulVec4` (one constant matrix) reports 1.5 ns
because there the optimizer chose to inline it. `vecMul` in
`Mat2/3/4ImmutableOps` has no `@inline`; the vector ops do.

**Steps.**

1. Bench first: add `mat4MulVec4Varying` to `bench/MathBench.scala` (1,024
   matrices and vectors, result read through `.x`), next to the constant one.
2. `@inline` on `vecMul` in `Mat2ImmutableOps`, `Mat3ImmutableOps` and
   `Mat4ImmutableOps` (and the `…G` variants, if they link). Check both bench
   call sites in the linked JS: no `$f_…vecMul`, no `new …Vec4`.
3. Code size: count `m * v` call sites in the examples and sketches. The body is
   16 multiply-adds; compare `check:link` bundle sizes before and after.
4. `check:link` rule: `$f_` math functions whose body constructs an `@inline`
   class (`Vec2–4`, `Quat`), with their callers. Each is a place where scalar
   replacement depends on the optimizer's inlining heuristic. Today's dispatch
   rule misses this case, since `vecMul` does not dispatch in a one-class link.

**Exit.** The varying bench runs within about 2× of `vec4 * vec4` with no GCs,
on both engines. The constant bench is unchanged. The new `check:link` rule
reports nothing in the examples.

## 2. Module accessor calls inside loops

**Finding.** Reading a package-level `val` inside a loop
(`$m_X$package$().field`) cost about 6 ns per iteration and made V8 allocate.
That was the whole remaining gap of a vec3 `mix` loop. The probes below edit the
linked JS of the same function:

| `mix` loop body, reads of two package-level `Vec3`s           |    V8 / JSC | GCs |
| ------------------------------------------------------------- | ----------: | --: |
| accessor call in the loop (`$m_X$package$().s`), as linked    | 6.75 / 7.44 | 383 |
| same, `fewestmodules` link                                    |  12.6 / 6.9 | 760 |
| module reference hoisted before the loop, field read in it    | 1.01 / 0.92 |   1 |
| module variable read directly in the loop (`$n_X$package$.s`) | 2.27 / 1.00 |   1 |
| values read into locals before the loop (`val a = ca`)        | 0.96 / 0.98 |   3 |

: The field read itself is cheap. The cost is calling the accessor
(`if (!$n_X) { $n_X = new $c_X() } return $n_X`) inside the loop. It is not an
ES-module effect, since the one-file link shows it too. Whether the cause is the
constructor in the branch that never runs, or a call V8 does not inline, is not
isolated. The fix is the same either way: read before the loop.

Every `val` in a package (top-level definitions) or in an `object` that
per-frame code reads inside a loop is affected: a sketch's
`val up = Vec3(0, 1, 0)`, a library object's constants, and given aliases, which
are lazy vals in objects.

**Steps.**

1. Probe the forms (small scala-cli program, linked JS read, timed):
   - Does Scala.js drop the init check for an object whose constructor only
     stores constants?
   - `inline val` / `final val` for primitives: folded, so nothing is read?
   - A `val` in an `object` vs. a package-level one.

   Record which form a constant should take.

2. Audit: in a large per-class link (`rooms/columns` in the sketches repo, and
   `examples:inspect`), find `$m_` calls inside loop bodies on per-frame paths
   (the painter's frame loop, `animate`, line and geometry builders, input
   updates). Make it a `check:link` rule: a `while` body calling `$m_` of a
   module whose init check is not dropped. In the library, read into locals
   before the loop.
3. Guide: `docs/guide/sketch-authoring-guide.md` §2a′ ("Write it this way") and
   `gotchas.md`. Read package-level and object `val`s into a local before a
   per-frame loop, with the numbers above. Add it to the rules in
   `src/graphics/math/api_and_naming_conventions.md` if step 1 finds a better
   form for constants.

**Exit.** Probe results recorded here, the `check:link` rule reports no such
call on library per-frame paths, and the guide has the note.

## 3. Further candidates (not scheduled)

Ordered by expected value. Each starts with a measurement.

- **TRS uniform writes on JSC.** The `rooms/canvases` sway loop (TRS model
  matrix plus shadow rect per painting, written with `F32Type.writeUniform`)
  takes 51 / 107 ns as written, against 46 / 40 composed into the `F32Array` by
  hand. V8 is at hand-written speed; JSC is 2.7× off (394 GCs). For 64 paintings
  that is about 4 µs per frame on JSC. `Mat4.fromTranslationRotationScale`
  returns a heap `Mat4` that is only copied into the array. Options:
  - a TRS writer straight into an `F32Array` (`writeTRS(arr, off, t, r, s)`);
  - an in-place `setTRS` on a kept `Mat4`.
- **Camera `viewProjMat`.** `projectionMat * transform.matrix.inverse` allocates
  three `Mat4` per call: 271 / 338 ns, 8,179 GCs per 1 M calls. Cheap once per
  frame. A dirty flag pays off only for sketches that read it several times per
  frame.
- **Bench shapes.** `bench:math` uses constant inputs at one call site each. Add
  the varying-input and escaping-target shapes from the research bench:
  - `combo`: 1,024 inputs, result through `.x`;
  - a target `Vec3` that lives on the heap.

  Then heuristic inlining cannot hide a regression, as it did in §1.

- **`StructRef[Vec3Buffer]` (F32) in-place math still allocates.** 16.7 / 7.6
  ns, 389 GCs; the F64 layout runs 9.5 / 5.1 with 3. Opt-in module, off the
  painter's paths. Look at it only if a consumer uses it.
- **No action:** in-place chains on `VertexArray` refs (`vel += g; vel *= d`)
  reload through the buffer, 8.3 ns against 5.3 computed once. The guide already
  recommends computing once.
