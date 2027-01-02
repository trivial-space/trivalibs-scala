package trivalibs.utils.numbers

/** π as a compile-time constant, so sketch and library code can write `Pi`
  * unqualified instead of reaching into the `math` namespace.
  * `import trivalibs.utils.numbers.*`.
  */
inline val Pi = 3.141592653589793

/** τ = 2π — a full turn. The natural unit for angles: `t * Tau` is one
  * revolution, `Tau / 6` is a sixth of a circle.
  */
inline val Tau = 6.283185307179586

inline given Conversion[Float, Float] = identity
inline given Conversion[Double, Double] = identity
inline given Conversion[Float, Double] = identity
inline given Conversion[Double, Float]:
  inline def apply(x: Double): Float = x.toFloat

trait NumOps[P]:
  extension (p: P)
    def +(other: P): P
    def -(other: P): P
    def *(other: P): P
    def /(other: P): P
    def unary_- : P
  def zero: P
  def one: P

object NumOps:
  given NumOps[Double]:
    extension (p: Double)
      inline def +(other: Double) = p + other
      inline def -(other: Double) = p - other
      inline def *(other: Double) = p * other
      inline def /(other: Double) = p / other
      inline def unary_- = -p
    val zero = 0.0
    val one = 1.0

  given NumOps[Float]:
    extension (p: Float)
      inline def +(other: Float) = p + other
      inline def -(other: Float) = p - other
      inline def *(other: Float) = p * other
      inline def /(other: Float) = p / other
      inline def unary_- = -p
    val zero = 0.0f
    val one = 1.0f

/** Scalar math extensions on `Double`/`Float` (given instances in [[NumExt]]'s
  * companion): `.sqrt .pow .sin .cos .tan .abs .floor .ceil .fract .exp .log
  * .min .max .clamp .clamp01 .mix .lerp .step .smoothstep
  * .smoothstep01 .fit0111 .fit1101`,
  * etc. Prefer these over `math.*` (`x.sin`, not `math.sin(x)`) — the same
  * names exist on the GPU `Expr` types, so CPU and shader math read alike.
  * `import trivalibs.utils.numbers.NumExt.given` to use them.
  */
trait NumExt[P]:
  extension (p: P)
    def sqrt: P
    def inverseSqrt: P
    def pow(exp: P): P
    def abs: P
    def sign: P
    def floor: P
    def ceil: P
    def round: P
    def trunc: P
    def fract: P

    /** Euclidean remainder: always in `[0, |other|)` regardless of sign, unlike
      * the truncated `%`. Defined as `self - floor(self / |other|) * |other|`.
      */
    def rem(other: P): P

    def exp: P
    def exp2: P
    def log: P
    def log2: P
    def degrees: P
    def radians: P

    def sin: P
    def cos: P
    def tan: P
    def asin: P
    def acos: P
    def atan: P
    def atan2(other: P): P
    def sinh: P
    def cosh: P
    def tanh: P

    def min(other: P): P
    def max(other: P): P
    def clamp(min: P, max: P): P
    def clamp01: P
    def fit0111: P
    def fit1101: P
    def mix(b: P, t: P): P
    /** Linear interpolation from the receiver to `b`. Bounds first, parameter
      * last — for the reverse spelling (`t.lerpIn(lo, hi)`, which reads better
      * when `t` is the varying value) see
      * `graphics/interpolation/interpolation.scala`.
      * That one is a single definition per receiver type on purpose, and it is
      * why no `lerpIn` lives here: an extension method resolves by name from a
      * single source, so two of them hide rather than overload each other.
      */
    inline def lerp(b: P, t: P): P = mix(b, t)

    def gte(edge: P): P // 1 if self >= edge, else 0
    def gt(edge: P): P // 1 if self >  edge, else 0
    def lte(edge: P): P // 1 if self <= edge, else 0
    def lt(edge: P): P // 1 if self <  edge, else 0

    inline def step(edge: P): P = gte(edge) // alias for gte
    def smoothstep(edge0: P, edge1: P): P

    /** [[smoothstep]] over the unit interval, with the edges folded into the
      * equation: `t·t·(3 − 2·t)` on the clamped receiver. Same shape as
      * `smoothstep(0, 1)`, without the `(p − 0) / (1 − 0)` remapping.
      */
    def smoothstep01: P

// ---------------------------------------------------------------------------
// IntExt — integer-domain ops (min, max, clamp, step predicates)
// ---------------------------------------------------------------------------

trait IntExt[P]:
  extension (p: P)
    def min(other: P): P
    def max(other: P): P
    def clamp(lo: P, hi: P): P
    def gte(edge: P): P
    def gt(edge: P): P
    def lte(edge: P): P
    def lt(edge: P): P
    inline def step(edge: P): P = gte(edge)

object IntExt:
  given IntExt[Int]:
    extension (p: Int)
      inline def min(other: Int): Int = Math.min(p, other)
      inline def max(other: Int): Int = Math.max(p, other)
      inline def clamp(lo: Int, hi: Int): Int =
        if p < lo then lo else if p > hi then hi else p
      inline def gte(edge: Int): Int = if p >= edge then 1 else 0
      inline def gt(edge: Int): Int = if p > edge then 1 else 0
      inline def lte(edge: Int): Int = if p <= edge then 1 else 0
      inline def lt(edge: Int): Int = if p < edge then 1 else 0

extension (p: Int)
  inline def abs: Int = Math.abs(p)
  inline def sign: Int = Integer.signum(p)

// ---------------------------------------------------------------------------
// NumExt — float-domain ops (trig, sqrt, fract, fit, smoothstep, …)
// ---------------------------------------------------------------------------

object NumExt:
  given NumExt[Double]:
    extension (p: Double)
      inline def sqrt = Math.sqrt(p)
      inline def inverseSqrt = 1.0 / Math.sqrt(p)
      inline def pow(e: Double) = Math.pow(p, e)
      inline def abs = Math.abs(p)
      inline def sign = Math.signum(p)
      inline def floor = Math.floor(p)
      inline def ceil = Math.ceil(p)
      // `java.lang.Math.round(Double)` returns a `Long`: emulated 64-bit
      // integers in Scala.js. The JS function rounds the same way (half up).
      inline def round = scala.scalajs.js.Math.round(p)
      inline def trunc = if p < 0.0 then Math.ceil(p) else Math.floor(p)
      inline def fract = p - Math.floor(p)
      inline def rem(other: Double) =
        val o = Math.abs(other)
        p - Math.floor(p / o) * o
      inline def exp = Math.exp(p)
      inline def exp2 = Math.pow(2.0, p)
      inline def log = Math.log(p)
      inline def log2 = Math.log(p) / Math.log(2.0)
      inline def degrees = Math.toDegrees(p)
      inline def radians = Math.toRadians(p)

      inline def sin = Math.sin(p)
      inline def cos = Math.cos(p)
      inline def tan = Math.tan(p)
      inline def asin = Math.asin(p)
      inline def acos = Math.acos(p)
      inline def atan = Math.atan(p)
      inline def atan2(other: Double) = Math.atan2(p, other)
      inline def sinh = Math.sinh(p)
      inline def cosh = Math.cosh(p)
      inline def tanh = Math.tanh(p)

      inline def min(other: Double) = Math.min(p, other)
      inline def max(other: Double) = Math.max(p, other)
      inline def clamp(min: Double, max: Double) =
        if p < min then min else if p > max then max else p
      inline def clamp01 = clamp(0.0, 1.0)
      inline def fit0111 = p * 2.0 - 1.0
      inline def fit1101 = p * 0.5 + 0.5
      inline def mix(b: Double, t: Double) = p * (1.0 - t) + b * t
      inline def gte(edge: Double) = if p >= edge then 1.0 else 0.0
      inline def gt(edge: Double) = if p > edge then 1.0 else 0.0
      inline def lte(edge: Double) = if p <= edge then 1.0 else 0.0
      inline def lt(edge: Double) = if p < edge then 1.0 else 0.0
      inline def smoothstep(edge0: Double, edge1: Double) =
        val t = ((p - edge0) / (edge1 - edge0)).clamp01
        t * t * (3.0 - 2.0 * t)
      inline def smoothstep01 =
        val t = p.clamp01
        t * t * (3.0 - 2.0 * t)

  given NumExt[Float]:
    extension (p: Float)
      inline def sqrt = Math.sqrt(p).toFloat
      inline def inverseSqrt = (1.0 / Math.sqrt(p)).toFloat
      inline def pow(e: Float) = Math.pow(p, e).toFloat
      inline def abs = Math.abs(p)
      inline def sign = Math.signum(p)
      inline def floor = Math.floor(p).toFloat
      inline def ceil = Math.ceil(p).toFloat
      inline def round = Math.round(p).toFloat
      inline def trunc =
        (if p < 0f then Math.ceil(p) else Math.floor(p)).toFloat
      inline def fract = p - Math.floor(p).toFloat
      inline def rem(other: Float) =
        val o = Math.abs(other)
        (p - Math.floor(p / o) * o)
      inline def exp = Math.exp(p).toFloat
      inline def exp2 = Math.pow(2.0, p).toFloat
      inline def log = Math.log(p).toFloat
      inline def log2 = (Math.log(p) / Math.log(2.0)).toFloat
      inline def degrees = Math.toDegrees(p).toFloat
      inline def radians = Math.toRadians(p).toFloat

      inline def sin = Math.sin(p).toFloat
      inline def cos = Math.cos(p).toFloat
      inline def tan = Math.tan(p).toFloat
      inline def asin = Math.asin(p).toFloat
      inline def acos = Math.acos(p).toFloat
      inline def atan = Math.atan(p).toFloat
      inline def atan2(other: Float) = Math.atan2(p, other).toFloat
      inline def sinh = Math.sinh(p).toFloat
      inline def cosh = Math.cosh(p).toFloat
      inline def tanh = Math.tanh(p).toFloat

      inline def min(other: Float) = Math.min(p, other)
      inline def max(other: Float) = Math.max(p, other)
      inline def clamp(min: Float, max: Float) =
        if p < min then min else if p > max then max else p
      inline def clamp01 = clamp(0f, 1f)
      inline def fit0111 = (p * 2.0f - 1.0f)
      inline def fit1101 = (p * 0.5f + 0.5f)
      inline def mix(b: Float, t: Float) = p * (1.0f - t) + b * t
      inline def gte(edge: Float) = if p >= edge then 1f else 0f
      inline def gt(edge: Float) = if p > edge then 1f else 0f
      inline def lte(edge: Float) = if p <= edge then 1f else 0f
      inline def lt(edge: Float) = if p < edge then 1f else 0f
      inline def smoothstep(edge0: Float, edge1: Float) =
        val t = ((p - edge0) / (edge1 - edge0)).clamp01
        t * t * (3.0f - 2.0f * t)
      inline def smoothstep01 =
        val t = p.clamp01
        t * t * (3.0f - 2.0f * t)
