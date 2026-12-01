package trivalibs.graphics.buffers

import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.Vec2RefOps
import trivalibs.graphics.math.cpu.Vec3RefOps
import trivalibs.graphics.math.cpu.Vec4RefOps

// =============================================================================
// Refs into f32 data — one vertex field, read and written in place
// =============================================================================
//
// `@inline` classes over (array, word offset): the optimizer removes them where
// they do not escape, so `v(i)(1) += vel` links to loads and stores on the
// array. The vector refs carry the mutable vector ops through the givens in
// their companions, like the `Vec*` classes do; the ops are `@inline`, so a
// third representation causes no dispatch. Their operators (`vel * dt`) return
// the `@inline` class (`Vec3`), so `pos += vel * dt` stays loads and stores.

/** One f32 in an [[F32Array]]. */
@inline final class F32Ref(val data: F32Array, val offset: Int):
  inline def value: Double = data(offset)
  inline def value_=(v: Double): Unit = data(offset) = v
  inline def :=(v: Double): Unit = data(offset) = v

/** A `vec2` in an [[F32Array]], with the mutable `Vec2` ops. */
@inline final class Vec2Ref(val data: F32Array, val offset: Int)

object Vec2Ref:
  given Vec2Mutable[Vec2Ref]:
    extension (v: Vec2Ref)
      @inline def x = v.data(v.offset)
      @inline def y = v.data(v.offset + 1)
      @inline def x_=(value: Double) = v.data(v.offset) = value
      @inline def y_=(value: Double) = v.data(v.offset + 1) = value

  given Vec2MutableOps[Vec2Ref]()
  given Vec2RefOps[Vec2Ref]()

/** A `vec3` in an [[F32Array]], with the mutable `Vec3` ops. */
@inline final class Vec3Ref(val data: F32Array, val offset: Int)

object Vec3Ref:
  given Vec3Mutable[Vec3Ref]:
    extension (v: Vec3Ref)
      @inline def x = v.data(v.offset)
      @inline def y = v.data(v.offset + 1)
      @inline def z = v.data(v.offset + 2)
      @inline def x_=(value: Double) = v.data(v.offset) = value
      @inline def y_=(value: Double) = v.data(v.offset + 1) = value
      @inline def z_=(value: Double) = v.data(v.offset + 2) = value

  given Vec3MutableOps[Vec3Ref]()
  given Vec3RefOps[Vec3Ref]()

/** A `vec4` in an [[F32Array]], with the mutable `Vec4` ops. */
@inline final class Vec4Ref(val data: F32Array, val offset: Int)

object Vec4Ref:
  given Vec4Mutable[Vec4Ref]:
    extension (v: Vec4Ref)
      @inline def x = v.data(v.offset)
      @inline def y = v.data(v.offset + 1)
      @inline def z = v.data(v.offset + 2)
      @inline def w = v.data(v.offset + 3)
      @inline def x_=(value: Double) = v.data(v.offset) = value
      @inline def y_=(value: Double) = v.data(v.offset + 1) = value
      @inline def z_=(value: Double) = v.data(v.offset + 2) = value
      @inline def w_=(value: Double) = v.data(v.offset + 3) = value

  given Vec4MutableOps[Vec4Ref]()
  given Vec4RefOps[Vec4Ref]()
