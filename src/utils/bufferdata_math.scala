package trivalibs.bufferdata.math

import trivalibs.bufferdata.F32
import trivalibs.bufferdata.F64
import trivalibs.bufferdata.StructRef
import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.QuatMutableOps
import trivalibs.graphics.math.cpu.Vec2RefOps
import trivalibs.graphics.math.cpu.Vec3RefOps
import trivalibs.graphics.math.cpu.Vec4RefOps

// =============================================================================
// The math ops on StructArray elements — opt in
// =============================================================================
//
// Struct layouts for vectors and matrices, with the mutable math ops on their
// `StructRef`s: `arr(i)(0) += arr(i)(1)`, `ref.normalizeSelf`, `ref := vec3`.
// For CPU work on general binary data — compute-shader buffers read back,
// mixed-type records. The painter's own buffers (uniforms, vertices) are f32
// only and use `F32Type`, `VertexArray` and the `Vec3Ref`s instead.
//
//   import trivalibs.bufferdata.math.given
//
// Opt-in, so these representations are not in implicit scope wherever the
// math types are. Nothing here is linked unless used, and the small ops are
// `@inline`, so they add no dispatch to programs that also use the classes.
// `Mat2Buffer` has the same shape as `Vec4Buffer` and is not exported: import
// `trivalibs.bufferdata.math.Mat2Buffer.given` explicitly.

type Vec2Buffer = (F32, F32)

object Vec2Buffer:
  given vec2MutableBuffer: Vec2Mutable[StructRef[Vec2Buffer]]:
    extension (v: StructRef[Vec2Buffer])
      @inline def x = v.getAt(0): Double
      @inline def y = v.getAt(1): Double
      @inline def x_=(value: Double) = v.setAt(0)(value.toFloat)
      @inline def y_=(value: Double) = v.setAt(1)(value.toFloat)

  given vec2MutableOpsBuffer: Vec2MutableOps[StructRef[Vec2Buffer]]()
  given vec2RefOpsBuffer: Vec2RefOps[StructRef[Vec2Buffer]]()

type Vec2dBuffer = (F64, F64)

object Vec2dBuffer:
  given vec2MutableDBuffer: Vec2Mutable[StructRef[Vec2dBuffer]]:
    extension (v: StructRef[Vec2dBuffer])
      @inline def x = v.getAt(0): Double
      @inline def y = v.getAt(1): Double
      @inline def x_=(value: Double) = v.setAt(0)(value)
      @inline def y_=(value: Double) = v.setAt(1)(value)

  given vec2MutableOpsDBuffer: Vec2MutableOps[StructRef[Vec2dBuffer]]()
  given vec2RefOpsDBuffer: Vec2RefOps[StructRef[Vec2dBuffer]]()

/** Struct layout of a 3-component vector (3×`f32`); the `…dBuffer` variant is
  * `f64`. Its `StructRef` has the mutable `Vec3` ops.
  */
type Vec3Buffer = (F32, F32, F32)

object Vec3Buffer:
  given vec3MutableBuffer: Vec3Mutable[StructRef[Vec3Buffer]]:
    extension (v: StructRef[Vec3Buffer])
      @inline def x = v.getAt(0): Double
      @inline def y = v.getAt(1): Double
      @inline def z = v.getAt(2): Double
      @inline def x_=(value: Double) = v.setAt(0)(value.toFloat)
      @inline def y_=(value: Double) = v.setAt(1)(value.toFloat)
      @inline def z_=(value: Double) = v.setAt(2)(value.toFloat)

  given vec3MutableOpsBuffer: Vec3MutableOps[StructRef[Vec3Buffer]]()
  given vec3RefOpsBuffer: Vec3RefOps[StructRef[Vec3Buffer]]()

type Vec3dBuffer = (F64, F64, F64)

object Vec3dBuffer:
  given vec3MutableDBuffer: Vec3Mutable[StructRef[Vec3dBuffer]]:
    extension (v: StructRef[Vec3dBuffer])
      @inline def x = v.getAt(0): Double
      @inline def y = v.getAt(1): Double
      @inline def z = v.getAt(2): Double
      @inline def x_=(value: Double) = v.setAt(0)(value)
      @inline def y_=(value: Double) = v.setAt(1)(value)
      @inline def z_=(value: Double) = v.setAt(2)(value)

  given vec3MutableOpsDBuffer: Vec3MutableOps[StructRef[Vec3dBuffer]]()
  given vec3RefOpsDBuffer: Vec3RefOps[StructRef[Vec3dBuffer]]()

type Vec4Buffer = (F32, F32, F32, F32)

object Vec4Buffer:
  given vec4MutableBuffer: Vec4Mutable[StructRef[Vec4Buffer]]:
    extension (v: StructRef[Vec4Buffer])
      @inline def x = v.getAt(0): Double
      @inline def y = v.getAt(1): Double
      @inline def z = v.getAt(2): Double
      @inline def w = v.getAt(3): Double
      @inline def x_=(value: Double) = v.setAt(0)(value.toFloat)
      @inline def y_=(value: Double) = v.setAt(1)(value.toFloat)
      @inline def z_=(value: Double) = v.setAt(2)(value.toFloat)
      @inline def w_=(value: Double) = v.setAt(3)(value.toFloat)

  given vec4MutableOpsBuffer: Vec4MutableOps[StructRef[Vec4Buffer]]()
  given vec4RefOpsBuffer: Vec4RefOps[StructRef[Vec4Buffer]]()

type Vec4dBuffer = (F64, F64, F64, F64)

object Vec4dBuffer:
  given vec4MutableDBuffer: Vec4Mutable[StructRef[Vec4dBuffer]]:
    extension (v: StructRef[Vec4dBuffer])
      @inline def x = v.getAt(0): Double
      @inline def y = v.getAt(1): Double
      @inline def z = v.getAt(2): Double
      @inline def w = v.getAt(3): Double
      @inline def x_=(value: Double) = v.setAt(0)(value)
      @inline def y_=(value: Double) = v.setAt(1)(value)
      @inline def z_=(value: Double) = v.setAt(2)(value)
      @inline def w_=(value: Double) = v.setAt(3)(value)

  given vec4MutableOpsDBuffer: Vec4MutableOps[StructRef[Vec4dBuffer]]()
  given vec4RefOpsDBuffer: Vec4RefOps[StructRef[Vec4dBuffer]]()

type Mat2Buffer = (F32, F32, F32, F32)

object Mat2Buffer:
  given Mat2Mutable[StructRef[Mat2Buffer]]:
    extension (m: StructRef[Mat2Buffer])
      @inline def m00 = m.getAt(0): Double
      @inline def m01 = m.getAt(1): Double
      @inline def m10 = m.getAt(2): Double
      @inline def m11 = m.getAt(3): Double
      @inline def m00_=(v: Double) = m.setAt(0)(v.toFloat)
      @inline def m01_=(v: Double) = m.setAt(1)(v.toFloat)
      @inline def m10_=(v: Double) = m.setAt(2)(v.toFloat)
      @inline def m11_=(v: Double) = m.setAt(3)(v.toFloat)

  given Mat2MutableOps[StructRef[Mat2Buffer]]()

type Mat3Buffer = (F32, F32, F32, F32, F32, F32, F32, F32, F32)

object Mat3Buffer:
  given mat3MutableBuffer: Mat3Mutable[StructRef[Mat3Buffer]]:
    extension (m: StructRef[Mat3Buffer])
      @inline def m00 = m.getAt(0): Double
      @inline def m01 = m.getAt(1): Double
      @inline def m02 = m.getAt(2): Double
      @inline def m10 = m.getAt(3): Double
      @inline def m11 = m.getAt(4): Double
      @inline def m12 = m.getAt(5): Double
      @inline def m20 = m.getAt(6): Double
      @inline def m21 = m.getAt(7): Double
      @inline def m22 = m.getAt(8): Double
      @inline def m00_=(v: Double) = m.setAt(0)(v.toFloat)
      @inline def m01_=(v: Double) = m.setAt(1)(v.toFloat)
      @inline def m02_=(v: Double) = m.setAt(2)(v.toFloat)
      @inline def m10_=(v: Double) = m.setAt(3)(v.toFloat)
      @inline def m11_=(v: Double) = m.setAt(4)(v.toFloat)
      @inline def m12_=(v: Double) = m.setAt(5)(v.toFloat)
      @inline def m20_=(v: Double) = m.setAt(6)(v.toFloat)
      @inline def m21_=(v: Double) = m.setAt(7)(v.toFloat)
      @inline def m22_=(v: Double) = m.setAt(8)(v.toFloat)

  given mat3MutableOpsBuffer: Mat3MutableOps[StructRef[Mat3Buffer]]()

// format: off
type Mat3PaddedBuffer = (F32, F32, F32, F32, F32, F32, F32, F32, F32, F32, F32, F32)
// format: on

object Mat3PaddedBuffer:
  given mat3MutablePaddedBuffer: Mat3Mutable[StructRef[Mat3PaddedBuffer]]:
    extension (m: StructRef[Mat3PaddedBuffer])
      // Columns at indices 0-2, 4-6, 8-10 (index 3, 7, 11 are padding)
      @inline def m00 = m.getAt(0): Double
      @inline def m01 = m.getAt(1): Double
      @inline def m02 = m.getAt(2): Double
      @inline def m10 = m.getAt(4): Double
      @inline def m11 = m.getAt(5): Double
      @inline def m12 = m.getAt(6): Double
      @inline def m20 = m.getAt(8): Double
      @inline def m21 = m.getAt(9): Double
      @inline def m22 = m.getAt(10): Double
      @inline def m00_=(v: Double) = m.setAt(0)(v.toFloat)
      @inline def m01_=(v: Double) = m.setAt(1)(v.toFloat)
      @inline def m02_=(v: Double) = m.setAt(2)(v.toFloat)
      @inline def m10_=(v: Double) = m.setAt(4)(v.toFloat)
      @inline def m11_=(v: Double) = m.setAt(5)(v.toFloat)
      @inline def m12_=(v: Double) = m.setAt(6)(v.toFloat)
      @inline def m20_=(v: Double) = m.setAt(8)(v.toFloat)
      @inline def m21_=(v: Double) = m.setAt(9)(v.toFloat)
      @inline def m22_=(v: Double) = m.setAt(10)(v.toFloat)

  given mat3MutableOpsPaddedBuffer: Mat3MutableOps[StructRef[Mat3PaddedBuffer]]()

// format: off
type Mat4Buffer = (
  F32, F32, F32, F32,
  F32, F32, F32, F32,
  F32, F32, F32, F32,
  F32, F32, F32, F32
)
// format: on

object Mat4Buffer:
  given Mat4Mutable[StructRef[Mat4Buffer]]:
    extension (m: StructRef[Mat4Buffer])
      @inline def m00 = m.getAt(0): Double
      @inline def m01 = m.getAt(1): Double
      @inline def m02 = m.getAt(2): Double
      @inline def m03 = m.getAt(3): Double
      @inline def m10 = m.getAt(4): Double
      @inline def m11 = m.getAt(5): Double
      @inline def m12 = m.getAt(6): Double
      @inline def m13 = m.getAt(7): Double
      @inline def m20 = m.getAt(8): Double
      @inline def m21 = m.getAt(9): Double
      @inline def m22 = m.getAt(10): Double
      @inline def m23 = m.getAt(11): Double
      @inline def m30 = m.getAt(12): Double
      @inline def m31 = m.getAt(13): Double
      @inline def m32 = m.getAt(14): Double
      @inline def m33 = m.getAt(15): Double
      @inline def m00_=(v: Double) = m.setAt(0)(v.toFloat)
      @inline def m01_=(v: Double) = m.setAt(1)(v.toFloat)
      @inline def m02_=(v: Double) = m.setAt(2)(v.toFloat)
      @inline def m03_=(v: Double) = m.setAt(3)(v.toFloat)
      @inline def m10_=(v: Double) = m.setAt(4)(v.toFloat)
      @inline def m11_=(v: Double) = m.setAt(5)(v.toFloat)
      @inline def m12_=(v: Double) = m.setAt(6)(v.toFloat)
      @inline def m13_=(v: Double) = m.setAt(7)(v.toFloat)
      @inline def m20_=(v: Double) = m.setAt(8)(v.toFloat)
      @inline def m21_=(v: Double) = m.setAt(9)(v.toFloat)
      @inline def m22_=(v: Double) = m.setAt(10)(v.toFloat)
      @inline def m23_=(v: Double) = m.setAt(11)(v.toFloat)
      @inline def m30_=(v: Double) = m.setAt(12)(v.toFloat)
      @inline def m31_=(v: Double) = m.setAt(13)(v.toFloat)
      @inline def m32_=(v: Double) = m.setAt(14)(v.toFloat)
      @inline def m33_=(v: Double) = m.setAt(15)(v.toFloat)

  given Mat4MutableOps[StructRef[Mat4Buffer]]()

/** The quaternion ops on a `Vec4Buffer` element. */
given QuatMutableOps[StructRef[Vec4Buffer]]()

export Vec2Buffer.given
export Vec2dBuffer.given
export Vec3Buffer.given
export Vec3dBuffer.given
export Vec4Buffer.given
export Vec4dBuffer.given
export Mat3Buffer.given
export Mat3PaddedBuffer.given
export Mat4Buffer.given
