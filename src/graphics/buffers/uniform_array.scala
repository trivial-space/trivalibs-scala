package trivalibs.graphics.buffers

import trivalibs.graphics.shader.F32Type
import trivalibs.utils.js.Arr

// =============================================================================
// UniformArray[T, N] — a fixed-capacity uniform array
// =============================================================================

/** The value of an `array<T, N>` uniform — `N` is the capacity, fixed at
  * compile time, and part of the type so a shade's declaration and its binding
  * cannot disagree.
  *
  * Declare it in a shade's uniform schema and bind it like any other uniform —
  * the values travel as a plain `Arr`, the capacity comes from the type:
  * {{{
  * type Uniforms = (stops: FragmentUniform[UniformArray[Vec4, 8]])
  *
  * layer.bind("stops" := Arr(Vec4(…), Vec4(…)))   // one-shot: capacity from the schema
  *
  * val stops = painter.binding[UniformArray[Vec4, 8]]   // held and updated
  * stops.set(Arr(Vec4(…), Vec4(…)))
  * layer.bind("stops" := stops)
  * }}}
  * and index it in a shader body with `ctx.bindings.stops(i)`, by a constant or
  * by an `IntExpr`.
  *
  * Binding **fewer than `N` values is supported on purpose**, not a mistake to
  * guard against: the capacity is the maximum a shade can read, and a `count`
  * uniform alongside says how many are live, which is how one shade serves a
  * varying number of elements. Elements past the ones written keep their
  * previous contents — zero on a fresh binding, but *stale* after a longer
  * write, so the count has to be honoured. More than `N` values throws.
  *
  * `N` counts **elements, not GPU rows**. WGSL requires a uniform array's
  * element stride to be a multiple of 16 bytes, so scalars and `Vec2`s are
  * lane-packed into `vec4` rows (see [[F32Type.lanes]]):
  * `UniformArray[Double, 8]` declares `array<vec4<f32>, 2>` and is still
  * indexed `0..7` in the shader. `N` need not be a multiple of the lane count —
  * `UniformArray[Double, 7]` simply leaves the last lane dead, and still
  * rejects an eighth value.
  *
  * Element types are those with an [[F32Type]]: `Float`, `Double`, `Vec2–4`,
  * `Mat2–4`.
  *
  * A nominal class rather than an `opaque type` over `Arr[T]`: the DSL maps
  * uniform types to expression types with a match type, and an opaque alias is
  * not provably disjoint from `Vec2` / `Float` / … outside its own file, which
  * stalls every other case of that match.
  */
final class UniformArray[T, N <: Int](val values: Arr[T])

object UniformArray:
  /** Wrap values as an `array<T, N>` uniform value. */
  inline def apply[T: F32Type, N <: Int](
      values: Arr[T],
  ): UniformArray[T, N] = new UniformArray[T, N](values)

  /** f32 words an array of `count` elements of `elem` occupies, rounded up to
    * whole 16-byte rows.
    */
  def floatsFor[T](count: Int, elem: F32Type[T]): Int =
    if elem.lanes == 1 then count * elem.uniformFloats
    else ((count + elem.lanes - 1) / elem.lanes) * 4

  /** Write `values` element by element from word `off`: packed elements
    * densely (four scalars or two `Vec2`s fill a `vec4` row), all others one
    * padded element per row.
    */
  def writeValues[T](
      a: F32Array,
      off: Int,
      values: Arr[T],
      elem: F32Type[T],
  ): Unit =
    val stride = if elem.lanes == 1 then elem.uniformFloats else elem.floats
    var i = 0
    while i < values.length do
      elem.writeUniform(a, off + i * stride, values(i))
      i += 1

  /** Read `count` elements from word `off`, laid out as [[writeValues]]
    * writes them.
    */
  def readValues[T](
      a: F32Array,
      off: Int,
      count: Int,
      elem: F32Type[T],
  ): Arr[T] =
    val stride = if elem.lanes == 1 then elem.uniformFloats else elem.floats
    val out = Arr[T]()
    var i = 0
    while i < count do
      out.push(elem.readUniform(a, off + i * stride))
      i += 1
    out

// =============================================================================
// Arr → UniformArray
// =============================================================================

extension [T](values: Arr[T])
  /** View an `Arr` as the value of an `array<T, N>` uniform, naming only the
    * capacity — the element type comes from the `Arr` itself:
    * {{{
    * val stops = p.binding(colors.asUniform[MaxStops])
    * layer.bind("stops" := colors.asUniform[MaxStops])
    * }}}
    * No copy: the `Arr` becomes the array value's backing store.
    */
  inline def asUniform[N <: Int]: UniformArray[T, N] =
    new UniformArray[T, N](values)
