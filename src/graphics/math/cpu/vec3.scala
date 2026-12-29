package trivalibs.graphics.math.cpu

import trivalibs.graphics.interpolation.LerpBy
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
  * `.mix`, in place `+= -= *= /=` and `.normalizeSelf`, into a target
  * `.addTo(out, …)`, `.normalizeTo(out)`, …, and swizzles. Companion has
  * `zero`, `one`, `X`/`Y`/`Z`. Two sibling representations exist:
  * [[Vec3Tuple]] (immutable) and `Vec3Ref` (a field in vertex data).
  *
  * `@inline`: a `Vec3` that does not escape — the result of `b * dt` in
  * `a += b * dt`, a local `val` — is replaced by local variables when linked,
  * so operator expressions allocate only the values that are stored.
  */
@inline final class Vec3(var x: Double = 0.0, var y: Double = 0.0, var z: Double = 0.0)

object Vec3 extends Vec3ImmutableOps[Vec3]:
  inline def create(x: Double, y: Double, z: Double) = new Vec3(x, y, z)
  inline given Vec3ImmutableOps[Vec3] = Vec3

  /** Concrete, so generic `[T: Lerp]` callers get a module and nothing
    * allocates at any call site. A parameterized instance would put an
    * anonymous class at each call site and allocate on every call. The tuple
    * representation has its own concrete instance in `LerpBy`'s companion,
    * since `Vec3Tuple`'s companion is not in the implicit scope of `Lerp[…]`.
    * The buffer representation has none.
    */
  given lerpInstance: LerpBy[Vec3, Double]:
    extension (a: Vec3) inline def lerp(b: Vec3, t: Double): Vec3 = a.mix(b, t)

  @inline def apply(x: Double, y: Double, z: Double): Vec3 = new Vec3(x, y, z)
  @inline def apply(scalar: Double): Vec3 = new Vec3(scalar, scalar, scalar)
  @inline def apply(xy: Vec2, z: Double): Vec3 = new Vec3(xy.x, xy.y, z)
  @inline def apply(x: Double, yz: Vec2): Vec3 = new Vec3(x, yz.x, yz.y)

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

  // Not exported with the other givens (see `cpu/package.scala`): in lexical
  // scope they compete with the tuple's own `x`/`y`/… extensions.
  given vec3ToTuple: Conversion[Vec3, Vec3Tuple] = _.toTuple
  given tupleToVec3: Conversion[Vec3Tuple, Vec3] = _.toVec3

/** Operators for a mutable representation without values of its own — the f32
  * refs (`Vec3Ref`, `StructRef[Vec3Buffer]`). Each returns a [[Vec3]], which is
  * replaced by locals where it does not escape, so `pos += vel * dt` on refs
  * links to array loads and stores. Vector operands may be of any
  * representation. For other ops, `Vec3.from(ref)` first, equally free.
  */
trait Vec3RefOps[R]:
  extension (v: R)(using Vec3Base[R])
    @scala.annotation.targetName("refAddVec")
    @inline
    def +[Vec3_](other: Vec3_)(using Vec3Base[Vec3_]): Vec3 =
      Vec3(v.x + other.x, v.y + other.y, v.z + other.z)
    @scala.annotation.targetName("refAddScalar")
    @inline
    def +(scalar: Double): Vec3 = Vec3(v.x + scalar, v.y + scalar, v.z + scalar)
    @scala.annotation.targetName("refSubVec")
    @inline
    def -[Vec3_](other: Vec3_)(using Vec3Base[Vec3_]): Vec3 =
      Vec3(v.x - other.x, v.y - other.y, v.z - other.z)
    @scala.annotation.targetName("refSubScalar")
    @inline
    def -(scalar: Double): Vec3 = Vec3(v.x - scalar, v.y - scalar, v.z - scalar)
    @scala.annotation.targetName("refMulVec")
    @inline
    def *[Vec3_](other: Vec3_)(using Vec3Base[Vec3_]): Vec3 =
      Vec3(v.x * other.x, v.y * other.y, v.z * other.z)
    @scala.annotation.targetName("refMulScalar")
    @inline
    def *(scalar: Double): Vec3 = Vec3(v.x * scalar, v.y * scalar, v.z * scalar)
    @scala.annotation.targetName("refDivVec")
    @inline
    def /[Vec3_](other: Vec3_)(using Vec3Base[Vec3_]): Vec3 =
      Vec3(v.x / other.x, v.y / other.y, v.z / other.z)
    @scala.annotation.targetName("refDivScalar")
    @inline
    def /(scalar: Double): Vec3 = Vec3(v.x / scalar, v.y / scalar, v.z / scalar)
    @scala.annotation.targetName("refNegate")
    @inline
    def unary_- : Vec3 = Vec3(-v.x, -v.y, -v.z)
