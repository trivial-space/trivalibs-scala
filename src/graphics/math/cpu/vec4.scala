package trivalibs.graphics.math.cpu

import trivalibs.graphics.interpolation.LerpBy
import trivalibs.graphics.math.*

// === implementations for common vector types ===

// ===== Tuple and class types =====

type Vec4Tuple = (Double, Double, Double, Double)

object Vec4Tuple extends Vec4ImmutableOps[Vec4Tuple]:
  inline def create(x: Double, y: Double, z: Double, w: Double) = (x, y, z, w)
  inline given Vec4ImmutableOps[Vec4Tuple] = Vec4Tuple
  val zero: Vec4Tuple = (0.0, 0.0, 0.0, 0.0)
  val X: Vec4Tuple = (1.0, 0.0, 0.0, 0.0)
  val Y: Vec4Tuple = (0.0, 1.0, 0.0, 0.0)
  val Z: Vec4Tuple = (0.0, 0.0, 1.0, 0.0)
  val W: Vec4Tuple = (0.0, 0.0, 0.0, 1.0)

  given Vec4Base[Vec4Tuple]:
    extension (v: Vec4Tuple)
      inline def x = v._1
      inline def y = v._2
      inline def z = v._3
      inline def w = v._4

/** Mutable 4D vector (also used for RGBA colors). `Vec4(x, y, z, w)`;
  * `+ - * /`, `.dot`, `.length`, `.normalize`, `.mix`, in-place variants,
  * swizzles (`.xyz`, `.rgb`, …); companion `zero`/`one`. Siblings: `Vec4Tuple`
  * (immutable), `Vec4Ref` (a field in vertex data).
  *
  * `@inline`: a `Vec4` that does not escape — the result of `m * v` used
  * right away, a local `val` — is replaced by local variables when linked, so
  * operator expressions allocate only the values that are stored.
  */
@inline final class Vec4(
    var x: Double = 0.0,
    var y: Double = 0.0,
    var z: Double = 0.0,
    var w: Double = 0.0,
)

object Vec4 extends Vec4ImmutableOps[Vec4]:
  inline def create(x: Double, y: Double, z: Double, w: Double) =
    new Vec4(x, y, z, w)
  inline given Vec4ImmutableOps[Vec4] = Vec4

  /** Concrete, so generic `[T: Lerp]` callers get a module and nothing
    * allocates at any call site. A parameterized instance would put an
    * anonymous class at each call site and allocate on every call. The tuple
    * representation has its own concrete instance in `LerpBy`'s companion,
    * since `Vec4Tuple`'s companion is not in the implicit scope of `Lerp[…]`.
    * The buffer representation has none.
    */
  given lerpInstance: LerpBy[Vec4, Double]:
    extension (a: Vec4) inline def lerp(b: Vec4, t: Double): Vec4 = a.mix(b, t)

  @inline def apply(x: Double, y: Double, z: Double, w: Double): Vec4 =
    new Vec4(x, y, z, w)
  @inline def apply(scalar: Double): Vec4 =
    new Vec4(scalar, scalar, scalar, scalar)
  @inline def apply(xyz: Vec3, w: Double): Vec4 =
    new Vec4(xyz.x, xyz.y, xyz.z, w)
  @inline def apply(xy: Vec2, z: Double, w: Double): Vec4 =
    new Vec4(xy.x, xy.y, z, w)
  @inline def apply(x: Double, yzw: Vec3): Vec4 =
    new Vec4(x, yzw.x, yzw.y, yzw.z)
  @inline def apply(xy: Vec2, zw: Vec2): Vec4 =
    new Vec4(xy.x, xy.y, zw.x, zw.y)
  @inline def apply(x: Double, yz: Vec2, w: Double): Vec4 =
    new Vec4(x, yz.x, yz.y, w)
  @inline def apply(x: Double, y: Double, zw: Vec2): Vec4 =
    new Vec4(x, y, zw.x, zw.y)

  def zero: Vec4 = new Vec4(0.0, 0.0, 0.0, 0.0)
  def one: Vec4 = new Vec4(1.0, 1.0, 1.0, 1.0)
  def X: Vec4 = new Vec4(1.0, 0.0, 0.0, 0.0)
  def Y: Vec4 = new Vec4(0.0, 1.0, 0.0, 0.0)
  def Z: Vec4 = new Vec4(0.0, 0.0, 1.0, 0.0)
  def W: Vec4 = new Vec4(0.0, 0.0, 0.0, 1.0)

  given Vec4Mutable[Vec4]:
    extension (v: Vec4)
      inline def x = v.x
      inline def y = v.y
      inline def z = v.z
      inline def w = v.w
      inline def x_=(value: Double) = v.x = value
      inline def y_=(value: Double) = v.y = value
      inline def z_=(value: Double) = v.z = value
      inline def w_=(value: Double) = v.w = value

  given Vec4MutableOps[Vec4]()

  // Not exported with the other givens (see `cpu/package.scala`): in lexical
  // scope they compete with the tuple's own `x`/`y`/… extensions.
  given vec4ToTuple: Conversion[Vec4, Vec4Tuple] = _.toTuple
  given tupleToVec4: Conversion[Vec4Tuple, Vec4] = _.toVec4

/** Operators for a mutable representation without values of its own — the f32
  * refs (`Vec4Ref`, `StructRef[Vec4Buffer]`). Each returns a [[Vec4]], which is
  * replaced by locals where it does not escape, so `color += tint * t` on refs
  * links to array loads and stores. Vector operands may be of any
  * representation. For other ops, `Vec4.from(ref)` first, equally free.
  */
trait Vec4RefOps[R]:
  extension (v: R)(using Vec4Base[R])
    @scala.annotation.targetName("refAddVec")
    @inline
    def +[Vec4_](other: Vec4_)(using Vec4Base[Vec4_]): Vec4 =
      Vec4(v.x + other.x, v.y + other.y, v.z + other.z, v.w + other.w)
    @scala.annotation.targetName("refAddScalar")
    @inline
    def +(scalar: Double): Vec4 =
      Vec4(v.x + scalar, v.y + scalar, v.z + scalar, v.w + scalar)
    @scala.annotation.targetName("refSubVec")
    @inline
    def -[Vec4_](other: Vec4_)(using Vec4Base[Vec4_]): Vec4 =
      Vec4(v.x - other.x, v.y - other.y, v.z - other.z, v.w - other.w)
    @scala.annotation.targetName("refSubScalar")
    @inline
    def -(scalar: Double): Vec4 =
      Vec4(v.x - scalar, v.y - scalar, v.z - scalar, v.w - scalar)
    @scala.annotation.targetName("refMulVec")
    @inline
    def *[Vec4_](other: Vec4_)(using Vec4Base[Vec4_]): Vec4 =
      Vec4(v.x * other.x, v.y * other.y, v.z * other.z, v.w * other.w)
    @scala.annotation.targetName("refMulScalar")
    @inline
    def *(scalar: Double): Vec4 =
      Vec4(v.x * scalar, v.y * scalar, v.z * scalar, v.w * scalar)
    @scala.annotation.targetName("refDivVec")
    @inline
    def /[Vec4_](other: Vec4_)(using Vec4Base[Vec4_]): Vec4 =
      Vec4(v.x / other.x, v.y / other.y, v.z / other.z, v.w / other.w)
    @scala.annotation.targetName("refDivScalar")
    @inline
    def /(scalar: Double): Vec4 =
      Vec4(v.x / scalar, v.y / scalar, v.z / scalar, v.w / scalar)
    @scala.annotation.targetName("refNegate")
    @inline
    def unary_- : Vec4 = Vec4(-v.x, -v.y, -v.z, -v.w)
