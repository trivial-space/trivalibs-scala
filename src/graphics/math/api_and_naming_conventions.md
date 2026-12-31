# Math API & Naming Conventions

## Design rationale

The ops traits are implemented by several representations of the same value, so
one algorithm (a normalize, a matrix product) serves all of them:

| Representation                                   | Mutability | Typical use                                            |
| ------------------------------------------------ | ---------- | ------------------------------------------------------ |
| `Vec2Tuple` / `Mat2Tuple`                        | immutable  | constants, pattern matching, functional pipelines      |
| `Vec2–4`, `Quat` (class, `@inline`)              | mutable    | general-purpose values and intermediate results        |
| `Mat2–4` (class)                                 | mutable    | transforms; a plain heap object                        |
| `Vec2–4Ref` (`graphics/buffers`)                 | mutable    | a field in f32 vertex data, read and written in place  |
| `StructRef` of a `*Buffer` layout (`bufferdata`) | mutable    | general binary data (opt in through `bufferdata_math`) |

Vector values cost nothing where they do not escape (see "Operator expressions
allocate nothing"), so the operators are the default. The mutable forms
(`normalizeSelf`, `transposeTo(out)`, `:=`) exist to write into storage that
already exists — a vertex field, a matrix uploaded every frame, a reused object.

Tuples are pure values: their `ImmutableOps` chain without aliasing or mutation.

## CPU / GPU split

The math types live in three layers, mirrored by the directory layout:

- `math/` (root) — the traits of both sides. The **generic** ones,
  `Vec*BaseG[Num, Vec]` / `Vec*ImmutableOpsG[Num, Vec]`, are parameterized over
  the numeric type `Num` and the container type `Vec`, and purely abstract.
- `math/cpu/` — the **CPU** layer. `Vec*Base[Vec]` extends
  `Vec*BaseG[Double, Vec]`, fixing the numeric type to `Double`, and adds
  concrete Double implementations plus CPU-only traits (`Vec*Mutable`,
  `Vec*ImmutableOps`, `Vec*MutableOps`, `Vec*RefOps`, the quaternion ops).
  Concrete types here: the classes (`Vec2`, `Mat4`, `Quat`) and the tuples
  (`Vec2Tuple`). The refs implement the same traits from `graphics/buffers` and
  `utils/bufferdata_math`.
- `math/gpu/` — the **GPU** layer. Opaque expression types (`Vec2Expr`,
  `FloatExpr`, …) wrap WGSL source strings; they implement
  `Vec*BaseG[FloatExpr, Vec2Expr]` and `Vec*ImmutableOpsG[FloatExpr, Vec2Expr]`,
  so the same operation names build WGSL instead of computing values. This
  package also re-exports the CPU class names (`Vec2`, `Mat4`, …) for use in
  shader contract definitions.

In practice the `*G` traits are the traits of the GPU side, where numbers are
`FloatExpr` instead of `Double`. The CPU side only builds on `Vec*BaseG` /
`Mat*BaseG`, with `Num` fixed to `Double`, and has operators of its own. What
both sides share are the names, so an expression reads the same on either side.

**`Vec*ImmutableOps` (CPU) and `Vec*ImmutableOpsG` (GPU) are kept in sync by
hand.** Neither extends the other, so the compiler does not report a missing
operation. Vectors have the same operations on both sides: whatever one side
gets, the other gets in the same step, with the same name and parameters, also
if nothing needs it there yet. That includes the constructors (`Vec4(xy, zw)`,
`vec4(xy, zw)`). Only the vector operand of a CPU `+ - * /` may also be of
another representation.

An operation that makes sense on one side only is a deliberate exception, stated
here:

- CPU only: `from`, `quadraticBezier`, `cubicBezier`, and everything that writes
  into an existing target (`Vec*MutableOps`).

Matrices are not kept in sync: the CPU has many more operations, the GPU the
ones shaders need. An operation that exists on both sides has the same name.

## Type hierarchy

On the CPU side, each vector/matrix type is supported by a set of traits:

- `Vec*BaseG` / `Mat*BaseG` — generic read-only contract
- `Vec*Base` / `Mat*Base` — extends `*BaseG[Double, …]`; read-only field
  accessors (`x`, `y`, `m00`, …) plus scalar helpers that return no new instance
  (`dot`, `length_squared`, `length` for vectors; `determinant` for matrices)
- `Vec*Mutable` / `Mat*Mutable` — extends Base, adds field setters (`x_=`,
  `m00_=`, …)
- `Vec*ImmutableOpsG` / `Mat*ImmutableOpsG` — the same for operations that
  return a new instance via `create`; implemented by the GPU expressions only
- `Vec*ImmutableOps` / `Mat*ImmutableOps` — the `Double` CPU implementation of
  the immutable ops
- `Vec*MutableOps` / `Mat*MutableOps` — operations that write into an existing
  target (CPU-only)
- `Vec*RefOps` — `+ - * /` and `unary_-` for representations without values of
  their own (the refs), returning the class
- `QuatImmutableOps` / `QuatMutableOps` — quaternion ops over `Vec4Base` /
  `Vec4Mutable`, so `Vec4Tuple` (immutable) and `StructRef[Vec4Buffer]`
  (mutable) carry them too (see "Quaternions")

## Immutable vs mutable operation naming

The naming convention aligns with WGSL built-in function names and makes
allocation vs. mutation visible at the call site:

| Form                    | Trait          | Allocates?        | Works on tuples? | Returns         | Example                                 |
| ----------------------- | -------------- | ----------------- | ---------------- | --------------- | --------------------------------------- |
| Present tense (WGSL)    | `ImmutableOps` | yes, via `create` | yes              | new `Mat`/`Vec` | `m.transpose`, `v.normalize`            |
| Verb + `Self`           | `MutableOps`   | no                | no               | `self`          | `m.transposeSelf`, `v.normalizeSelf`    |
| Verb + `To(out, ...)`   | `MutableOps`   | no                | no               | `out`           | `m.transposeTo(out)`, `v.addTo(out, b)` |
| Operator `+= -= *= /=`  | `MutableOps`   | no                | no               | `Unit`          | `v += other`, `v *= 0.5`                |
| `:=`                    | `MutableOps`   | no                | no               | `Unit`          | `v := other`                            |
| `set(other)`, `set…(…)` | `MutableOps`   | no                | no               | `self`          | `v.set(other)`, `m.setIdentity()`       |

The in-place form of `+ - * /` is the compound operator, not a `…Self` method;
the target form is `addTo` / `subTo` / `mulTo` / `divTo(out, x)`, overloaded on
a vector or a scalar `x`. A vector operand of `+ - * /`, of the compound
operators and of the `To` forms may be of any representation (`vec += ref`,
`ref - tuple`). The matrix product follows the same pattern: `a * b` allocates
(the matrix classes are not `@inline`), `a.mulTo(out, b)` and `a *= b` do not —
use them for matrices computed every frame
(`binding.set(vp.mulTo(mvp, model))`).

### Operator expressions allocate nothing

`Vec2–4` and `Quat` are `@inline` classes (the Scala.js optimizer hint): an
instance that does not escape after inlining is replaced by local variables. So
`a += b * dt`, `a := a.mix(b, t) + b * s` and a local `val v = Vec3(…)` link to
plain arithmetic on fields; only a value that is stored — in a field, a
collection, a reassigned `var` — is allocated. Write the operators; the `To`
forms are for writing into an existing target, not a speed trick. The matrix
classes are not `@inline`.

The f32 refs (`Vec2–4Ref`, `StructRef` of the `*Buffer` layouts) have no values
of their own; `Vec*RefOps` gives them `+ - * /` and `unary_-` returning the
class, which is replaced the same way: `pos += vel * dt` on refs is loads and
stores. For other ops, `Vec3.from(ref)` first.

The ops traits are shared by every representation (class, tuple, ref), so an op
links to one function that dispatches on its givens as soon as a second
representation is in the program. Small ops are therefore `@inline` (inlined at
link time with the receiver known), the immutable-ops givens are
`inline given Vec3ImmutableOps[Vec3] = Vec3` (the call site sees the module, not
a lazy val), and the mutable-ops givens are given objects. New ops follow the
pattern; large ops (`inverse`, matrix products, quaternion ops, Bézier) stay
plain functions. `bun run check:link` lists ops that still dispatch.

### ImmutableOps — WGSL name, returns new value

```scala
m.transpose       // -> Mat  (new allocation)
m.inverse         // -> Mat  (new allocation)
v.normalize       // -> Vec  (new value; local variables if it does not escape)
m.rotateX(angle)  // -> Mat  (new allocation)
```

- Returns a new instance through the abstract `create` method (for vectors,
  allocated only if it escapes, see above)
- Available for tuples and classes; the refs get the arithmetic operators
  through `Vec*RefOps`, returning the class
- Safe to chain: `m.transpose.inverse`
- Rotations multiply on the right: `m.rotateX(a)` is `m * Mat4.fromRotationX(a)`
  (likewise `Y`, `Z`, on `Mat3`, and `Mat2`'s `m.rotate(a)` with
  `Mat2.fromRotation(a)`); the `Self` / `To` forms compute the same
- Beyond WGSL: `lerp` (alias of `mix`), `fit…`, `flipY` (`Vec2`),
  `quadraticBezier` / `cubicBezier`

### MutableOps — `Self` (in-place) and `To` (write to target)

```scala
m.transposeSelf           // mutates m, returns m
m.transposeTo(out)        // writes into out, returns out
m.inverseSelf             // mutates m, returns m
m.inverseTo(out)          // writes into out, returns out
v.normalizeSelf           // mutates v, returns v
v.normalizeTo(out)        // writes into out, returns out
m.rotateXSelf(angle)      // mutates m, returns m
m.rotateXTo(out, angle)   // writes into out, returns out
v.mulTo(out, 0.5)         // writes v * 0.5 into out, returns out
v += b * dt               // mutates v; the operator is the in-place form
```

- Reads the source, writes into the target, returns the target
- `*Self` methods are `inline` and delegate to the corresponding `*To` method
  with `self` as the output target
- `*To` methods take `out` as the first parameter, followed by any operation
  parameters (e.g. angle)
- Returning the target allows chaining and inline passing without an extra
  `val`:
  ```scala
  upload(m.inverseTo(scratch))          // compute into scratch, pass directly
  val result = a.transposeTo(b)         // transpose a into b
  ```
- All implementations read all fields into local `val`s before writing any
  output, so `self` as target is safe
- Available for the mutable representations (classes and refs); tuples do not
  have `MutableOps`

## Quaternions

`Quat` is for rotations, and its API favors the common rotation cases over
quaternion arithmetic; component arithmetic is what a `Vec4` is for.

- `q * p` composes (`p` first, then `q`), `q * v` rotates a `Vec3`.
- `q *= p` rotates `q` further by `p`: `q = p * q`, not `q * p`. That is the
  accumulating form — a per-frame `rotation *= Quat.fromRotationY(speed * tpf)`
  keeps turning about the world axis.
- `-q` is the reverse rotation (the conjugate), not component negation, which
  would be the same rotation.

`Quat` stores `(x, y, z, w)`, imaginary first. The ops are written over
`Vec4Base`, so the shared trait names carry a `quat` prefix where a `Vec4` op of
the same name exists (`quatMul`, `quatRotate`, `quatConjugate`, `quatInverse`,
`quatMulSelf`); `Quat` aliases them as the operators above and `conjugate`,
`inverse`. The `…Self` ops exist without `To` forms, which are added when a use
appears.

## Constructors and resets

Building a matrix or quaternion from parameters is a companion constructor with
a `from…` prefix; resetting an existing one in place from the same parameters is
the method `set…` with the same suffix and parameters, returning `self` for
chaining (`m.setIdentity().rotateYSelf(a)`):

| Constructor                                  | In-place reset                     |
| -------------------------------------------- | ---------------------------------- |
| `Mat4.identity`                              | `m.setIdentity()`                  |
| `Quat.fromAxisAngle(axis, angle)`            | `q.setAxisAngle(axis, angle)`      |
| `Mat4.fromTranslationRotationScale(t, r, s)` | `m.setTranslationRotationScale(…)` |

`set(other)` copies a whole value and returns `self`; the operator form `:=`
returns `Unit`, like the compound operators. Resets are added as uses appear;
today they are `setIdentity()` on the matrices and `setRotationX/Y/Z`,
`setAxisAngle`, `setLookRotation` on `Quat`.

## Reference semantics: wgpu-matrix

Matrix and quaternion semantics follow
[wgpu-matrix](https://github.com/greggman/wgpu-matrix), which targets WebGPU
(and agree with gl-matrix where that has no WebGPU-specific variant). New ops
are checked against it:

- column-major storage, `m30–m32` the translation; `a * b` is `A·B`, `m * v`
  transforms a column vector
- `m.rotateX(a)` is `m * fromRotationX(a)`; `fromTranslationRotationScale` is
  `T·R·S`
- `lookAt` is the right-handed view matrix (wgpu-matrix `lookAt`, not `aim`)
- `perspective` maps depth to `[0, 1]` (gl-matrix `perspectiveZO`), with
  `far = Double.PositiveInfinity` for an infinite far plane
- quaternions `(x, y, z, w)`, `quatMul` the Hamilton product

Names follow this document (`fromRotationX`, not `rotationX`).

## Scalar type convention

- **`Double`** is the numeric type of every Scala-side math API (native JS
  number, no overhead in Scala.js)
- GPU data is f32: the painter writes `Double` values into `F32Array`s through
  `F32Type`. No API takes or returns `Float`.

## Type naming

JS has only one native number type (`Double`), and WebGPU buffers are `f32` — so
CPU-side math is uniformly `Double`, and f32 appears only in storage.

| Category               | Naming                     | Example                                              |
| ---------------------- | -------------------------- | ---------------------------------------------------- |
| Mutable class (Double) | `Vec2`, `Vec3`, `Vec4`     | `class Vec2(var x: Double, var y: Double)`           |
| Tuple (Double)         | `Vec2Tuple`, `Vec3Tuple`   | `type Vec2Tuple = (Double, Double)`                  |
| Matrix class (Double)  | `Mat2`, `Mat3`, `Mat4`     | `class Mat2(var m00: Double, …)`                     |
| Matrix tuple           | `Mat2Tuple`, `Mat4Tuple`   | `type Mat2Tuple = (Double, Double, Double, Double)`  |
| Quaternion             | `Quat`                     | `class Quat(var x: Double, …, var w: Double)`        |
| f32 field ref          | `Vec2Ref`, `Vec3Ref`       | `class Vec3Ref(val data: F32Array, val offset: Int)` |
| Struct layout (f32)    | `Vec2Buffer`, `Mat4Buffer` | `type Vec2Buffer = (F32, F32)`                       |
| Struct layout (f64)    | `Vec2dBuffer`              | `type Vec2dBuffer = (F64, F64)`                      |
| GPU expression         | `Vec2Expr`, `Mat4Expr`     | `opaque type Vec2Expr <: Expr = Expr`                |

The GPU expression types (`Vec2Expr`, `Vec3Expr`, …, `FloatExpr`, `Mat*Expr`)
live in `math/gpu/`. They are opaque wrappers around WGSL source strings, with
`Let*` / `Var* `/ `Const*` subtypes for local declarations. Their operations
implement the generic `*G` traits with `Num = FloatExpr`, so writing `a + b` on
two `Vec2Expr`s emits `(a + b)` as WGSL.

## Buffer types

The painter's buffers (uniforms, vertices) are `F32Array`s, written by `F32Type`
and addressed per vertex field by the `Vec*Ref`s. The `*Buffer` / `*dBuffer`
struct layouts belong to `utils/bufferdata` — typed binary buffers of mixed
field types, e.g. compute-shader data read back — and get the math ops only by
importing `trivalibs.bufferdata.math.given`.

## WGSL mapping

`Vec2` maps to `vec2<f32>` in WGSL; its values are written to the GPU as f32.
WGSL does not support `f64`. There is a single `Vec2` type — `Double` on the
CPU, `f32` on the GPU — sharing one operation contract via the generic `*G`
traits; the numeric representation differs per context but the API does not.
WGSL has no quaternion type: upload a rotation `Mat3` / `Mat4`.

## Trait type parameter order

The generic `*G` traits are parameterized `[Num, Mat]` or `[Num, Vec]` — numeric
type first, container type second. The CPU layer instantiates `Num = Double`;
the GPU layer instantiates `Num = FloatExpr`.
