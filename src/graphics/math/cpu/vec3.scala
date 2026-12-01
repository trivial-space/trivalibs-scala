package trivalibs.graphics.math.cpu

import trivalibs.graphics.math.*

// === implementations for common vector types ===

// ===== Tuple and class types =====

type Vec3Tuple = (Double, Double, Double)

object Vec3Tuple extends Vec3ImmutableOps[Vec3Tuple]:
  inline def create(x: Double, y: Double, z: Double) = (x, y, z)
  inline given Vec3ImmutableOps[Vec3Tuple] = Vec3Tuple
  val zero: Vec3Tuple = (0.0, 0.0, 0.0)
  val X: Vec3Tuple = (1.0, 0.0, 0.0)
  val Y: Vec3Tuple = (0.0, 1.0, 0.0)
  val Z: Vec3Tuple = (0.0, 0.0, 1.0)

  given Vec3Base[Vec3Tuple]:
    extension (v: Vec3Tuple)
      inline def x = v._1
      inline def y = v._2
      inline def z = v._3

/** Mutable 3D vector (CPU workhorse). Construct `Vec3(x, y, z)`; ops include
  * `+ - * /` (vector or scalar), `.dot`, `.cross`, `.length`, `.normalize`,
  * `.mix`, in-place variants (`.addSelf`, `.normalizeSelf`, …), and swizzles.
  * Companion has `zero`, `one`, `X`/`Y`/`Z`. Two sibling representations exist:
  * [[Vec3Tuple]] (immutable) and `Vec3Ref` (a field in vertex data).
  */
final class Vec3(var x: Double = 0.0, var y: Double = 0.0, var z: Double = 0.0)

object Vec3 extends Vec3ImmutableOps[Vec3]:
  inline def create(x: Double, y: Double, z: Double) = new Vec3(x, y, z)
  inline given Vec3ImmutableOps[Vec3] = Vec3

  /** Concrete, so generic `[T: Lerp]` callers get a module and nothing
    * allocates at any call site. A parameterized instance would put an
    * anonymous class at each call site and allocate on every call. The tuple
    * representation has its own concrete instance in `LerpBy`'s companion,
    * since `Vec3Tuple`'s companion is not in the implicit scope of `Lerp[…]`.
    * The buffer representation has none. See
    * `documents/lerp-typeclass-refactor.md`.
    */
  given lerpInstance: LerpBy[Vec3, Double]:
    extension (a: Vec3) inline def lerp(b: Vec3, t: Double): Vec3 = a.mix(b, t)

  def apply(x: Double, y: Double, z: Double): Vec3 = new Vec3(x, y, z)
  def apply(scalar: Double): Vec3 = new Vec3(scalar, scalar, scalar)
  def apply(xy: Vec2, z: Double): Vec3 = new Vec3(xy.x, xy.y, z)

  def zero: Vec3 = new Vec3(0.0, 0.0, 0.0)
  def one: Vec3 = new Vec3(1.0, 1.0, 1.0)
  def X: Vec3 = new Vec3(1.0, 0.0, 0.0)
  def Y: Vec3 = new Vec3(0.0, 1.0, 0.0)
  def Z: Vec3 = new Vec3(0.0, 0.0, 1.0)

  given Vec3Mutable[Vec3]:
    extension (v: Vec3)
      inline def x = v.x
      inline def y = v.y
      inline def z = v.z
      inline def x_=(value: Double) = v.x = value
      inline def y_=(value: Double) = v.y = value
      inline def z_=(value: Double) = v.z = value

  given Vec3MutableOps[Vec3]()

  given Conversion[Vec3, Vec3Tuple] = _.toTuple
  given Conversion[Vec3Tuple, Vec3] = _.toVec3
