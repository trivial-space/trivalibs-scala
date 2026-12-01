package trivalibs.graphics.shader

import trivalibs.graphics.buffers.F32Array
import trivalibs.graphics.buffers.UniformArray
import trivalibs.graphics.math.cpu.*
import trivalibs.graphics.math.gpu.Expr.DepthTexture2D
import trivalibs.graphics.math.gpu.Expr.Sampler
import trivalibs.graphics.math.gpu.Expr.Texture2D
import trivalibs.graphics.math.gpu.IVec2
import trivalibs.graphics.math.gpu.IVec3
import trivalibs.graphics.math.gpu.IVec4
import trivalibs.graphics.math.gpu.UInt
import trivalibs.graphics.math.gpu.UVec2
import trivalibs.graphics.math.gpu.UVec3
import trivalibs.graphics.math.gpu.UVec4
import trivalibs.utils.js.Arr
import trivalibs.utils.js.jsError

import scala.annotation.implicitNotFound
import scala.compiletime.*

/** Shader-side contract: every type a shade can name — its WGSL type name, its
  * vertex format (empty where it cannot be a vertex attribute) and whether it
  * is a texture / sampler resource.
  */
trait WGSLType[T]:
  def wgslName: String
  def vertexFormat: String
  def isSampler: Boolean = false
  def isDepthTexture: Boolean = false

object WGSLType:
  inline def apply[T](using wt: WGSLType[T]): WGSLType[T] = wt

/** A [[WGSLType]] the CPU writes into GPU buffers, as f32 words — the one place
  * that knows a value type's sizes, padding and conversion. Every uniform and
  * every vertex attribute is one of these: `Float`, `Double`, `Vec2–4`,
  * `Mat2–4`, and `UniformArray`s of them.
  *
  * The givens are objects and their writers `@inline`, so a call site that
  * names the type (`summonInline[F32Type[Mat4]]`) links to plain stores into
  * the array: `binding.set(mat)` is sixteen stores and one upload.
  */
@implicitNotFound(
  "${T} has no GPU buffer layout. Uniforms and vertex attributes take Float, Double, Vec2, Vec3, Vec4, Mat2, Mat3, Mat4 (uniforms also UniformArrays of those).",
)
trait F32Type[T] extends WGSLType[T]:
  /** f32 words of one value as a vertex attribute (packed): `Vec3` = 3, `Mat3`
    * = 9. A literal type, so vertex offsets and strides are compile-time
    * constants (see [[trivalibs.graphics.buffers.F32Layout]]).
    */
  type Floats <: Int

  /** [[Floats]] as a value. */
  def floats: Int

  /** f32 words of one value in the uniform address space, padding included:
    * `Vec3` = 4, `Mat3` = 12 (three columns padded to `vec4`). Also the element
    * stride in a uniform array whose [[lanes]] is 1.
    */
  def uniformFloats: Int

  /** Elements per 16-byte row of a uniform array: 4 for scalars, 2 for `Vec2`
    * (lane-packed into `vec4` rows by the library on both sides), 1 for
    * everything that already strides a multiple of 16 bytes.
    */
  def lanes: Int

  /** Write `v` packed, as a vertex attribute, at word `off`. */
  def write(a: F32Array, off: Int, v: T): Unit

  /** Read a packed value at word `off`. */
  def read(a: F32Array, off: Int): T

  /** Write `v` in uniform layout (padded) at word `off`. */
  @inline def writeUniform(a: F32Array, off: Int, v: T): Unit = write(a, off, v)

  /** Read a value in uniform layout at word `off`. */
  @inline def readUniform(a: F32Array, off: Int): T = read(a, off)

object F32Type:
  inline def apply[T](using ft: F32Type[T]): F32Type[T] = ft

// =============================================================================
// Primitive Types
// =============================================================================

given F32Type[Float]:
  type Floats = 1
  def wgslName = "f32"
  def vertexFormat = "float32"
  @inline def floats = 1
  @inline def uniformFloats = 1
  @inline def lanes = 4
  @inline def write(a: F32Array, off: Int, v: Float): Unit =
    a(off) = v
  @inline def read(a: F32Array, off: Int): Float =
    a(off).toFloat

// JS has only 64-bit floats, so Scala's Double maps to WGSL's f32.
given F32Type[Double]:
  type Floats = 1
  def wgslName = "f32"
  def vertexFormat = "float32"
  @inline def floats = 1
  @inline def uniformFloats = 1
  @inline def lanes = 4
  @inline def write(a: F32Array, off: Int, v: Double): Unit =
    a(off) = v
  @inline def read(a: F32Array, off: Int): Double = a(off)

given F32Type[Vec2]:
  type Floats = 2
  def wgslName = "vec2<f32>"
  def vertexFormat = "float32x2"
  @inline def floats = 2
  @inline def uniformFloats = 2
  @inline def lanes = 2
  @inline def write(a: F32Array, off: Int, v: Vec2): Unit =
    a(off) = v.x
    a(off + 1) = v.y
  @inline def read(a: F32Array, off: Int): Vec2 =
    Vec2(a(off), a(off + 1))

given F32Type[Vec3]:
  type Floats = 3
  def wgslName = "vec3<f32>"
  def vertexFormat = "float32x3"
  @inline def floats = 3
  @inline def uniformFloats = 4
  @inline def lanes = 1
  @inline def write(a: F32Array, off: Int, v: Vec3): Unit =
    a(off) = v.x
    a(off + 1) = v.y
    a(off + 2) = v.z
  @inline def read(a: F32Array, off: Int): Vec3 =
    Vec3(a(off), a(off + 1), a(off + 2))

given F32Type[Vec4]:
  type Floats = 4
  def wgslName = "vec4<f32>"
  def vertexFormat = "float32x4"
  @inline def floats = 4
  @inline def uniformFloats = 4
  @inline def lanes = 1
  @inline def write(a: F32Array, off: Int, v: Vec4): Unit =
    a(off) = v.x
    a(off + 1) = v.y
    a(off + 2) = v.z
    a(off + 3) = v.w
  @inline def read(a: F32Array, off: Int): Vec4 =
    Vec4(a(off), a(off + 1), a(off + 2), a(off + 3))

// Matrices are column-major on both sides: `mCR` is column C, row R.

given F32Type[Mat2]:
  type Floats = 4
  def wgslName = "mat2x2<f32>"
  def vertexFormat = ""
  @inline def floats = 4
  @inline def uniformFloats = 4
  @inline def lanes = 1
  @inline def write(a: F32Array, off: Int, m: Mat2): Unit =
    a(off) = m.m00
    a(off + 1) = m.m01
    a(off + 2) = m.m10
    a(off + 3) = m.m11
  @inline def read(a: F32Array, off: Int): Mat2 =
    Mat2(a(off), a(off + 1), a(off + 2), a(off + 3))

/** Packed as nine words; in the uniform address space each column is padded
  * to a `vec4`, so `mat3x3<f32>` occupies twelve.
  */
given F32Type[Mat3]:
  type Floats = 9
  def wgslName = "mat3x3<f32>"
  def vertexFormat = ""
  @inline def floats = 9
  @inline def uniformFloats = 12
  @inline def lanes = 1
  @inline def write(a: F32Array, off: Int, m: Mat3): Unit =
    a(off) = m.m00
    a(off + 1) = m.m01
    a(off + 2) = m.m02
    a(off + 3) = m.m10
    a(off + 4) = m.m11
    a(off + 5) = m.m12
    a(off + 6) = m.m20
    a(off + 7) = m.m21
    a(off + 8) = m.m22
  @inline def read(a: F32Array, off: Int): Mat3 =
    Mat3(
      a(off),
      a(off + 1),
      a(off + 2),
      a(off + 3),
      a(off + 4),
      a(off + 5),
      a(off + 6),
      a(off + 7),
      a(off + 8),
    )
  @inline override def writeUniform(a: F32Array, off: Int, m: Mat3): Unit =
    a(off) = m.m00
    a(off + 1) = m.m01
    a(off + 2) = m.m02
    a(off + 4) = m.m10
    a(off + 5) = m.m11
    a(off + 6) = m.m12
    a(off + 8) = m.m20
    a(off + 9) = m.m21
    a(off + 10) = m.m22
  @inline override def readUniform(a: F32Array, off: Int): Mat3 =
    Mat3(
      a(off),
      a(off + 1),
      a(off + 2),
      a(off + 4),
      a(off + 5),
      a(off + 6),
      a(off + 8),
      a(off + 9),
      a(off + 10),
    )

given F32Type[Mat4]:
  type Floats = 16
  def wgslName = "mat4x4<f32>"
  def vertexFormat = ""
  @inline def floats = 16
  @inline def uniformFloats = 16
  @inline def lanes = 1
  @inline def write(a: F32Array, off: Int, m: Mat4): Unit =
    a(off) = m.m00
    a(off + 1) = m.m01
    a(off + 2) = m.m02
    a(off + 3) = m.m03
    a(off + 4) = m.m10
    a(off + 5) = m.m11
    a(off + 6) = m.m12
    a(off + 7) = m.m13
    a(off + 8) = m.m20
    a(off + 9) = m.m21
    a(off + 10) = m.m22
    a(off + 11) = m.m23
    a(off + 12) = m.m30
    a(off + 13) = m.m31
    a(off + 14) = m.m32
    a(off + 15) = m.m33
  @inline def read(a: F32Array, off: Int): Mat4 =
    Mat4(
      a(off),
      a(off + 1),
      a(off + 2),
      a(off + 3),
      a(off + 4),
      a(off + 5),
      a(off + 6),
      a(off + 7),
      a(off + 8),
      a(off + 9),
      a(off + 10),
      a(off + 11),
      a(off + 12),
      a(off + 13),
      a(off + 14),
      a(off + 15),
    )

// =============================================================================
// Uniform Arrays — `array<T, N>` in the uniform address space
// =============================================================================

/** `N` counts elements. An element whose stride is already a multiple of 16
  * bytes gets a row each and the array is declared over the element's own
  * type; a lane-packed element (scalar, `Vec2`) is declared over `vec4<f32>`
  * rows, ⌈N/lanes⌉ of them, and written densely into them. Never a vertex
  * attribute.
  */
given [T, N <: Int]
  => (inner: F32Type[T], n: ValueOf[N]) => F32Type[UniformArray[T, N]]:
  type Floats = 0
  def wgslName =
    if inner.lanes == 1 then s"array<${inner.wgslName}, ${n.value}>"
    else s"array<vec4<f32>, ${uniformFloats / 4}>"
  def vertexFormat = ""
  def floats = 0
  def uniformFloats = UniformArray.floatsFor(n.value, inner)
  def lanes = 1
  def write(a: F32Array, off: Int, v: UniformArray[T, N]): Unit =
    writeUniform(a, off, v)
  def read(a: F32Array, off: Int): UniformArray[T, N] = readUniform(a, off)
  override def writeUniform(
      a: F32Array,
      off: Int,
      v: UniformArray[T, N],
  ): Unit =
    val vs = v.values
    if vs.length > n.value then
      throw jsError(
        s"UniformArray: ${vs.length} values given for an array of ${n.value}",
      )
    UniformArray.writeValues(a, off, vs, inner)
  override def readUniform(a: F32Array, off: Int): UniformArray[T, N] =
    new UniformArray[T, N](UniformArray.readValues(a, off, n.value, inner))

// =============================================================================
// Utility Type Aliases
// =============================================================================

/** Alias for empty named tuple - use instead of EmptyTuple for clarity */
type None = EmptyTuple

/** Default vertex builtin output */
type VertOut = (position: BuiltinPosition)

/** Default vertex builtin inputs always declared for DSL shape shaders, exposed
  * as `ctx.vertexIndex` / `ctx.instanceIndex`. Unused ones are stripped by the
  * GPU shader compiler, so they cost nothing when not referenced.
  */
type VertIn = (
    vertexIndex: BuiltinVertexIndex,
    instanceIndex: BuiltinInstanceIndex,
)

/** Default fragment builtin inputs always declared for DSL shades, exposed as
  * `ctx.frontFacing` (and `ctx.fragCoord`, which rides on the always-present
  * `@builtin(position)`). `sample_index` is intentionally excluded — using it
  * forces per-sample shading on MSAA targets — declare it via `Shader.full`
  * only when you actually need it.
  */
type FragIn = (frontFacing: BuiltinFrontFacing)

/** Default fragment output */
type FragOut = (color: Vec4)

// =============================================================================
// Uniform Visibility Wrappers
// =============================================================================

/** Uniform visible only in vertex shader */
sealed trait VertexUniform[T]

object VertexUniform:
  given [T] => (inner: WGSLType[T]) => WGSLType[VertexUniform[T]]:
    def wgslName = inner.wgslName
    def vertexFormat = inner.vertexFormat
    override def isSampler = inner.isSampler

/** Uniform visible only in fragment shader */
sealed trait FragmentUniform[T]

object FragmentUniform:
  given [T] => (inner: WGSLType[T]) => WGSLType[FragmentUniform[T]]:
    def wgslName = inner.wgslName
    def vertexFormat = inner.vertexFormat
    override def isSampler = inner.isSampler

/** Uniform visible in both vertex and fragment shaders */
sealed trait SharedUniform[T]

object SharedUniform:
  given [T] => (inner: WGSLType[T]) => WGSLType[SharedUniform[T]]:
    def wgslName = inner.wgslName
    def vertexFormat = inner.vertexFormat
    override def isSampler = inner.isSampler

// =============================================================================
// GPU Resource Types (Texture2D, Sampler) — used in shader DSL, no CPU side
// =============================================================================

given WGSLType[Texture2D]:
  def wgslName = "texture_2d<f32>"
  def vertexFormat = ""

given WGSLType[Sampler]:
  def wgslName = "sampler"
  def vertexFormat = ""
  override def isSampler = true

given WGSLType[DepthTexture2D]:
  def wgslName = "texture_depth_2d"
  def vertexFormat = ""
  override def isDepthTexture = true

// =============================================================================
// Panel Visibility Wrappers (Group 1 texture bindings)
// =============================================================================

/** Panel texture visible only in the fragment shader */
sealed trait FragmentPanel

/** Panel texture visible only in the vertex shader */
sealed trait VertexPanel

/** Panel texture visible in both vertex and fragment shaders */
sealed trait SharedPanel

// Depth-texture panel variants — same visibility, but the bound panel attachment
// is sampled as a depth texture (`texture_depth_2d`, `sampleType: "depth"`).
// `ctx.textures.<name>` yields a `DepthTexture2D`; bind with
// `panel.binding(depth = true)`.

/** Depth panel texture visible only in the fragment shader */
sealed trait FragmentDepthPanel

/** Depth panel texture visible only in the vertex shader */
sealed trait VertexDepthPanel

/** Depth panel texture visible in both vertex and fragment shaders */
sealed trait SharedDepthPanel

// =============================================================================
// Integer Types (shader-only; no CPU buffer representation)
// =============================================================================

given WGSLType[Int]:
  def wgslName = "i32"
  def vertexFormat = ""

given WGSLType[UInt]:
  def wgslName = "u32"
  def vertexFormat = ""

given WGSLType[IVec2]:
  def wgslName = "vec2<i32>"
  def vertexFormat = ""

given WGSLType[IVec3]:
  def wgslName = "vec3<i32>"
  def vertexFormat = ""

given WGSLType[IVec4]:
  def wgslName = "vec4<i32>"
  def vertexFormat = ""

given WGSLType[UVec2]:
  def wgslName = "vec2<u32>"
  def vertexFormat = ""

given WGSLType[UVec3]:
  def wgslName = "vec3<u32>"
  def vertexFormat = ""

given WGSLType[UVec4]:
  def wgslName = "vec4<u32>"
  def vertexFormat = ""
