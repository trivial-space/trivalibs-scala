package trivalibs.graphics.math.cpu

import trivalibs.graphics.math.*

// === implementations for common vector types ===

// ===== Tuple and class types =====

type Vec2Tuple = (Double, Double)

object Vec2Tuple extends Vec2ImmutableOps[Vec2Tuple]:
  inline def create(x: Double, y: Double) = (x, y)
  inline given Vec2ImmutableOps[Vec2Tuple] = Vec2Tuple
  val zero: Vec2Tuple = (0.0, 0.0)
  val X: Vec2Tuple = (1.0, 0.0)
  val Y: Vec2Tuple = (0.0, 1.0)

  given Vec2Base[Vec2Tuple]:
    extension (v: Vec2Tuple)
      inline def x = v._1
      inline def y = v._2

/** Mutable 2D vector. `Vec2(x, y)`; `+ - * /`, `.dot`, `.length`, `.normalize`,
  * `.mix`, in place `+= -= *= /=`, into a target `.addTo(out, …)`, swizzles;
  * companion `zero`/`one`/`X`/`Y`. Siblings: `Vec2Tuple` (immutable), `Vec2Ref`
  * (a field in vertex data).
  *
  * `@inline`: a `Vec2` that does not escape is replaced by local variables
  * when linked, so operator expressions allocate only the values that are
  * stored.
  */
@inline final class Vec2(var x: Double = 0.0, var y: Double = 0.0)

object Vec2 extends Vec2ImmutableOps[Vec2]:
  inline def create(x: Double, y: Double) = new Vec2(x, y)
  inline given Vec2ImmutableOps[Vec2] = Vec2

  /** Concrete, so generic `[T: Lerp]` callers get a module and nothing
    * allocates at any call site. A parameterized instance would put an
    * anonymous class at each call site and allocate on every call. The tuple
    * representation has its own concrete instance in `LerpBy`'s companion,
    * since `Vec2Tuple`'s companion is not in the implicit scope of `Lerp[…]`.
    * The buffer representation has none. See
    * `documents/lerp-typeclass-refactor.md`.
    */
  given lerpInstance: LerpBy[Vec2, Double]:
    extension (a: Vec2) inline def lerp(b: Vec2, t: Double): Vec2 = a.mix(b, t)

  @inline def apply(x: Double, y: Double): Vec2 = new Vec2(x, y)
  @inline def apply(scalar: Double): Vec2 = new Vec2(scalar, scalar)

  def zero: Vec2 = new Vec2(0.0, 0.0)
  def one: Vec2 = new Vec2(1.0, 1.0)
  def X: Vec2 = new Vec2(1.0, 0.0)
  def Y: Vec2 = new Vec2(0.0, 1.0)

  given Vec2Mutable[Vec2]:
    extension (v: Vec2)
      inline def x = v.x
      inline def y = v.y
      inline def x_=(value: Double) = v.x = value
      inline def y_=(value: Double) = v.y = value

  given Vec2MutableOps[Vec2]()

  // Not exported with the other givens (see `cpu/package.scala`): in lexical
  // scope they compete with the tuple's own `x`/`y`/… extensions.
  given vec2ToTuple: Conversion[Vec2, Vec2Tuple] = _.toTuple
  given tupleToVec2: Conversion[Vec2Tuple, Vec2] = _.toVec2

/** Operators for a mutable representation without values of its own — the f32
  * refs (`Vec2Ref`, `StructRef[Vec2Buffer]`). Each returns a [[Vec2]], which is
  * replaced by locals where it does not escape, so `pos += vel * dt` on refs
  * links to array loads and stores. Vector operands may be of any
  * representation. For other ops, `Vec2.from(ref)` first, equally free.
  */
trait Vec2RefOps[R]:
  extension (v: R)(using Vec2Base[R])
    @scala.annotation.targetName("refAddVec")
    @inline
    def +[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec2 =
      Vec2(v.x + other.x, v.y + other.y)
    @scala.annotation.targetName("refAddScalar")
    @inline
    def +(scalar: Double): Vec2 = Vec2(v.x + scalar, v.y + scalar)
    @scala.annotation.targetName("refSubVec")
    @inline
    def -[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec2 =
      Vec2(v.x - other.x, v.y - other.y)
    @scala.annotation.targetName("refSubScalar")
    @inline
    def -(scalar: Double): Vec2 = Vec2(v.x - scalar, v.y - scalar)
    @scala.annotation.targetName("refMulVec")
    @inline
    def *[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec2 =
      Vec2(v.x * other.x, v.y * other.y)
    @scala.annotation.targetName("refMulScalar")
    @inline
    def *(scalar: Double): Vec2 = Vec2(v.x * scalar, v.y * scalar)
    @scala.annotation.targetName("refDivVec")
    @inline
    def /[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec2 =
      Vec2(v.x / other.x, v.y / other.y)
    @scala.annotation.targetName("refDivScalar")
    @inline
    def /(scalar: Double): Vec2 = Vec2(v.x / scalar, v.y / scalar)
    @scala.annotation.targetName("refNegate")
    @inline
    def unary_- : Vec2 = Vec2(-v.x, -v.y)
