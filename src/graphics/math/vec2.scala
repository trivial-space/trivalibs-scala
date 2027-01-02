package trivalibs.graphics.math

import trivalibs.utils.numbers.NumExt.given

// ---------------------------------------------------------------------------
// Generic variants — purely abstract, `Num` is `Double` or `FloatExpr`.
// `Vec2ImmutableOpsG` is implemented by the GPU expressions only. The CPU has
// `Vec2ImmutableOps` below; both are kept in sync by hand, see
// `api_and_naming_conventions.md`.
// ---------------------------------------------------------------------------

trait Vec2BaseG[Num, Vec]:
  extension (v: Vec)
    def x: Num
    def y: Num
    inline def u: Num = x
    inline def v: Num = y
    def dot(other: Vec): Num
    def length_squared: Num
    def length: Num

    /** Euclidean distance between `v` and `other` — `length(v - other)`. */
    def distance(other: Vec): Num

    /** The z component of the 3D cross product: positive if `other` points to
      * the left of `v` (x to the right, y up), 0 if they are parallel.
      */
    def cross(other: Vec): Num

trait Vec2ImmutableOpsG[Num, Vec]:
  def create(x: Num, y: Num): Vec

  extension (v: Vec)(using Vec2BaseG[Num, Vec])
    @scala.annotation.targetName("addVecG")
    def +(other: Vec): Vec
    @scala.annotation.targetName("addScalarG")
    def +(scalar: Num): Vec
    @scala.annotation.targetName("negateVecG")
    def unary_- : Vec
    @scala.annotation.targetName("subVecG")
    def -(other: Vec): Vec
    @scala.annotation.targetName("subScalarG")
    def -(scalar: Num): Vec
    @scala.annotation.targetName("mulVecG")
    def *(other: Vec): Vec
    @scala.annotation.targetName("mulScalarG")
    def *(scalar: Num): Vec
    @scala.annotation.targetName("divVecG")
    def /(other: Vec): Vec
    @scala.annotation.targetName("divScalarG")
    def /(scalar: Num): Vec
    def normalize: Vec

    /** `v` turned 90° to the left (x to the right, y up): `(-y, x)`. */
    def perp: Vec

    def abs: Vec
    def sign: Vec
    def floor: Vec
    def ceil: Vec
    def round: Vec
    def fract: Vec
    def exp: Vec
    def log: Vec
    def log2: Vec
    def sqrt: Vec
    def inverseSqrt: Vec
    def trunc: Vec
    def exp2: Vec
    @scala.annotation.targetName("powVecG")
    def pow(e: Vec): Vec
    @scala.annotation.targetName("powScalarG")
    def pow(e: Num): Vec

    def min(other: Vec): Vec
    def max(other: Vec): Vec
    def clamp(lo: Num, hi: Num): Vec
    def clamp01: Vec
    def fit0111: Vec
    def fit1101: Vec

    /** `(x, 1 - y)`: a `uv` whose y runs the other way, between the top left
      * origin of textures and a bottom left one. For values from -1 to 1, such
      * as clip space, change the range first: `clip.fit1101.flipY`.
      */
    def flipY: Vec
    @scala.annotation.targetName("mixVecG")
    def mix(b: Vec, t: Vec): Vec
    @scala.annotation.targetName("mixScalarG")
    def mix(b: Vec, t: Num): Vec
    @scala.annotation.targetName("lerpVecG")
    inline def lerp(b: Vec, t: Vec): Vec = v.mix(b, t)
    @scala.annotation.targetName("lerpScalarG")
    inline def lerp(b: Vec, t: Num): Vec = v.mix(b, t)
    @scala.annotation.targetName("ltVecG")
    def <(other: Vec): Vec
    @scala.annotation.targetName("lteVecG")
    def <=(other: Vec): Vec
    @scala.annotation.targetName("gtVecG")
    def >(other: Vec): Vec
    @scala.annotation.targetName("gteVecG")
    def >=(other: Vec): Vec
    @scala.annotation.targetName("stepVecG")
    def step(edge: Vec): Vec
    @scala.annotation.targetName("stepScalarG")
    def step(edge: Num): Vec
    @scala.annotation.targetName("smoothstepVecG")
    def smoothstep(edge0: Vec, edge1: Vec): Vec
    @scala.annotation.targetName("smoothstepScalarG")
    def smoothstep(edge0: Num, edge1: Num): Vec

    /** Reflects incident vector `v` about the surface normal `n`. `n` must be
      * unit length. Computed as `v - 2 * dot(n, v) * n`.
      */
    def reflect(n: Vec): Vec

    /** Refracts incident vector `v` through a surface with normal `n` and ratio
      * of indices of refraction `eta` (source / destination). Returns a zero
      * vector on total internal reflection. `v` and `n` must be unit length.
      */
    def refract(n: Vec, eta: Num): Vec

// ---------------------------------------------------------------------------
// CPU-specific variants — concrete Double implementations + CPU-only ops.
// ---------------------------------------------------------------------------

trait Vec2Base[Vec] extends Vec2BaseG[Double, Vec]:
  extension (v: Vec)
    @inline
    def dot(other: Vec): Double =
      v.x * other.x + v.y * other.y
    @inline
    def length_squared: Double = v.dot(v)

    /** The z component of the 3D cross product: positive if `other` points to
      * the left of `v` (x to the right, y up), 0 if they are parallel.
      */
    @inline
    def cross(other: Vec): Double =
      v.x * other.y - v.y * other.x
    @inline
    def length: Double = v.length_squared.sqrt
    @inline
    def distance(other: Vec): Double =
      val dx = v.x - other.x
      val dy = v.y - other.y
      (dx * dx + dy * dy).sqrt

// format: off
trait Vec2ImmutableOps[Vec]:

  def create(x: Double, y: Double): Vec

  @inline
  def from[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec =
    create(other.x, other.y)

  /** Quadratic Bézier at `t` — `a` and `b` are the endpoints, `c` the single
    * control point. `t = 0` gives `a`, `t = 1` gives `b`.
    */
  def quadraticBezier(t: Double, a: Vec, c: Vec, b: Vec)(using
      Vec2Base[Vec]
  ): Vec =
    val oneT = 1.0 - t
    val oneT2 = oneT * oneT
    val t2 = t * t
    create(
      c.x + (a.x - c.x) * oneT2 + (b.x - c.x) * t2,
      c.y + (a.y - c.y) * oneT2 + (b.y - c.y) * t2
    )

  /** Cubic Bézier at `t` — `a` and `b` are the endpoints, `c1` the control
    * point pulling out of `a`, `c2` the one pulling into `b`. `t = 0` gives
    * `a`, `t = 1` gives `b`.
    */
  def cubicBezier(t: Double, a: Vec, c1: Vec, c2: Vec, b: Vec)(using
      Vec2Base[Vec]
  ): Vec =
    val oneT = 1.0 - t
    val oneT2 = oneT * oneT
    val oneT3 = oneT2 * oneT
    val t2 = t * t
    val t3 = t2 * t
    val w1 = oneT2 * t * 3.0
    val w2 = oneT * t2 * 3.0
    create(
      a.x * oneT3 + c1.x * w1 + c2.x * w2 + b.x * t3,
      a.y * oneT3 + c1.y * w1 + c2.y * w2 + b.y * t3
    )

  extension (v: Vec)(using Vec2Base[Vec])
    // The vector operand of `+ - * /` may be of any representation (a ref, a
    // tuple); the result has the receiver's.
    @scala.annotation.targetName("addVec")
    @inline
    def +[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec = create(v.x + other.x, v.y + other.y)
    @scala.annotation.targetName("addScalar")
    @inline
    def +(scalar: Double): Vec = create(v.x + scalar, v.y + scalar)
    @scala.annotation.targetName("negateVec")
    @inline
    def unary_- : Vec = create(-v.x, -v.y)
    @scala.annotation.targetName("subVec")
    @inline
    def -[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec = create(v.x - other.x, v.y - other.y)
    @scala.annotation.targetName("subScalar")
    @inline
    def -(scalar: Double): Vec = create(v.x - scalar, v.y - scalar)
    @scala.annotation.targetName("mulVec")
    @inline
    def *[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec = create(v.x * other.x, v.y * other.y)
    @scala.annotation.targetName("mulScalar")
    @inline
    def *(scalar: Double): Vec = create(v.x * scalar, v.y * scalar)
    @scala.annotation.targetName("divVec")
    @inline
    def /[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec = create(v.x / other.x, v.y / other.y)
    @scala.annotation.targetName("divScalar")
    @inline
    def /(scalar: Double): Vec = create(v.x / scalar, v.y / scalar)
    @inline
    def normalize: Vec = v / v.length

    /** `v` turned 90° to the left (x to the right, y up): `(-y, x)`. */
    @inline
    def perp: Vec = create(-v.y, v.x)

    @inline
    def abs: Vec = create(v.x.abs, v.y.abs)
    @inline
    def sign: Vec = create(v.x.sign, v.y.sign)
    @inline
    def floor: Vec = create(v.x.floor, v.y.floor)
    @inline
    def ceil: Vec = create(v.x.ceil, v.y.ceil)
    @inline
    def round: Vec = create(v.x.round, v.y.round)
    @inline
    def fract: Vec = create(v.x.fract, v.y.fract)
    @inline
    def exp: Vec = create(v.x.exp, v.y.exp)
    @inline
    def log: Vec = create(v.x.log, v.y.log)
    @inline
    def log2: Vec = create(v.x.log2, v.y.log2)
    @inline
    def sqrt: Vec = create(v.x.sqrt, v.y.sqrt)
    @inline
    def inverseSqrt: Vec = create(v.x.inverseSqrt, v.y.inverseSqrt)
    @inline
    def trunc: Vec = create(v.x.trunc, v.y.trunc)
    @inline
    def exp2: Vec = create(v.x.exp2, v.y.exp2)
    @scala.annotation.targetName("powVec")
    @inline
    def pow(e: Vec): Vec = create(v.x.pow(e.x), v.y.pow(e.y))
    @scala.annotation.targetName("powScalar")
    @inline
    def pow(e: Double): Vec = create(v.x.pow(e), v.y.pow(e))

    @inline
    def min(other: Vec): Vec = create(v.x.min(other.x), v.y.min(other.y))
    @inline
    def max(other: Vec): Vec = create(v.x.max(other.x), v.y.max(other.y))
    @inline
    def clamp(lo: Double, hi: Double): Vec =
      create(v.x.clamp(lo, hi), v.y.clamp(lo, hi))
    @inline
    def clamp01: Vec = create(v.x.clamp01, v.y.clamp01)
    @inline
    def fit0111: Vec = create(v.x.fit0111, v.y.fit0111)
    @inline
    def fit1101: Vec = create(v.x.fit1101, v.y.fit1101)
    @inline
    def flipY: Vec = create(v.x, 1.0 - v.y)
    @scala.annotation.targetName("mixVec")
    @inline
    def mix(b: Vec, t: Vec): Vec =
      create(v.x.mix(b.x, t.x), v.y.mix(b.y, t.y))
    @scala.annotation.targetName("mixScalar")
    @inline
    def mix(b: Vec, t: Double): Vec =
      create(v.x.mix(b.x, t), v.y.mix(b.y, t))
    @scala.annotation.targetName("lerpVec")
    inline def lerp(b: Vec, t: Vec): Vec = v.mix(b, t)
    @scala.annotation.targetName("lerpScalar")
    inline def lerp(b: Vec, t: Double): Vec = v.mix(b, t)
    @scala.annotation.targetName("ltVec")
    @inline
    def <(other: Vec): Vec = create(v.x.lt(other.x), v.y.lt(other.y))
    @scala.annotation.targetName("lteVec")
    @inline
    def <=(other: Vec): Vec = create(v.x.lte(other.x), v.y.lte(other.y))
    @scala.annotation.targetName("gtVec")
    @inline
    def >(other: Vec): Vec = create(v.x.gt(other.x), v.y.gt(other.y))
    @scala.annotation.targetName("gteVec")
    @inline
    def >=(other: Vec): Vec = create(v.x.gte(other.x), v.y.gte(other.y))
    @scala.annotation.targetName("stepVec")
    @inline
    def step(edge: Vec): Vec = create(v.x.step(edge.x), v.y.step(edge.y))
    @scala.annotation.targetName("stepScalar")
    @inline
    def step(edge: Double): Vec = create(v.x.step(edge), v.y.step(edge))
    @scala.annotation.targetName("smoothstepVec")
    @inline
    def smoothstep(edge0: Vec, edge1: Vec): Vec =
      create(v.x.smoothstep(edge0.x, edge1.x), v.y.smoothstep(edge0.y, edge1.y))
    @scala.annotation.targetName("smoothstepScalar")
    @inline
    def smoothstep(edge0: Double, edge1: Double): Vec =
      create(v.x.smoothstep(edge0, edge1), v.y.smoothstep(edge0, edge1))

    @inline
    def reflect(n: Vec): Vec =
      val d = v.dot(n) * 2.0
      create(v.x - n.x * d, v.y - n.y * d)
    @inline
    def refract(n: Vec, eta: Double): Vec =
      val dotNI = n.dot(v)
      val k = 1.0 - eta * eta * (1.0 - dotNI * dotNI)
      if k < 0.0 then create(0.0, 0.0)
      else
        val s = eta * dotNI + k.sqrt
        create(v.x * eta - n.x * s, v.y * eta - n.y * s)
// format: on

trait Vec2Mutable[Vec] extends Vec2Base[Vec]:
  extension (v: Vec)
    def x_=(value: Double): Unit
    def y_=(value: Double): Unit
    inline def u_=(value: Double): Unit = x_=(value)
    inline def v_=(value: Double): Unit = y_=(value)

trait Vec2MutableOps[Vec]:

  extension (v: Vec)(using Vec2Mutable[Vec])
    @inline
    def set[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Vec =
      v.x = other.x
      v.y = other.y
      v
    @inline
    def :=[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Unit =
      v.set(other)

    /** `v op other` written into `out`, which is returned; componentwise for a
      * vector of any representation, broadcast for a scalar. `out` may be `v`
      * or `other`. In place, use the operators (`+=`, `*=`, …).
      */
    @scala.annotation.targetName("addVecTo")
    @inline
    def addTo[Vec2_](out: Vec, other: Vec2_)(using Vec2Base[Vec2_]): Vec =
      out.x = v.x + other.x
      out.y = v.y + other.y
      out
    @scala.annotation.targetName("addScalarTo")
    @inline
    def addTo(out: Vec, scalar: Double): Vec =
      out.x = v.x + scalar
      out.y = v.y + scalar
      out
    @scala.annotation.targetName("subVecTo")
    @inline
    def subTo[Vec2_](out: Vec, other: Vec2_)(using Vec2Base[Vec2_]): Vec =
      out.x = v.x - other.x
      out.y = v.y - other.y
      out
    @scala.annotation.targetName("subScalarTo")
    @inline
    def subTo(out: Vec, scalar: Double): Vec =
      out.x = v.x - scalar
      out.y = v.y - scalar
      out
    @scala.annotation.targetName("mulVecTo")
    @inline
    def mulTo[Vec2_](out: Vec, other: Vec2_)(using Vec2Base[Vec2_]): Vec =
      out.x = v.x * other.x
      out.y = v.y * other.y
      out
    @scala.annotation.targetName("mulScalarTo")
    @inline
    def mulTo(out: Vec, scalar: Double): Vec =
      out.x = v.x * scalar
      out.y = v.y * scalar
      out
    @scala.annotation.targetName("divVecTo")
    @inline
    def divTo[Vec2_](out: Vec, other: Vec2_)(using Vec2Base[Vec2_]): Vec =
      out.x = v.x / other.x
      out.y = v.y / other.y
      out
    @scala.annotation.targetName("divScalarTo")
    @inline
    def divTo(out: Vec, scalar: Double): Vec =
      out.x = v.x / scalar
      out.y = v.y / scalar
      out

    /** In place; the vector operand may be of any representation, so
      * `pos += vel * dt` works on refs too. A temporary like `vel * dt` is
      * replaced by locals where it does not escape, so this allocates nothing.
      */
    @scala.annotation.targetName("addVecAssign")
    @inline
    def +=[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Unit =
      v.addTo(v, other)
    @scala.annotation.targetName("addScalarAssign")
    @inline
    def +=(scalar: Double): Unit =
      v.addTo(v, scalar)
    @scala.annotation.targetName("subVecAssign")
    @inline
    def -=[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Unit =
      v.subTo(v, other)
    @scala.annotation.targetName("subScalarAssign")
    @inline
    def -=(scalar: Double): Unit =
      v.subTo(v, scalar)
    @scala.annotation.targetName("mulVecAssign")
    @inline
    def *=[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Unit =
      v.mulTo(v, other)
    @scala.annotation.targetName("mulScalarAssign")
    @inline
    def *=(scalar: Double): Unit =
      v.mulTo(v, scalar)
    @scala.annotation.targetName("divVecAssign")
    @inline
    def /=[Vec2_](other: Vec2_)(using Vec2Base[Vec2_]): Unit =
      v.divTo(v, other)
    @scala.annotation.targetName("divScalarAssign")
    @inline
    def /=(scalar: Double): Unit =
      v.divTo(v, scalar)

    @inline
    def normalizeTo(out: Vec): Vec = v.divTo(out, v.length)
    inline def normalizeSelf: Vec = v.normalizeTo(v)
