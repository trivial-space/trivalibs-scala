package trivalibs.graphics.math.gpu

import trivalibs.graphics.interpolation.LerpBy
import trivalibs.graphics.math.*
import trivalibs.utils.numbers.NumExt
import trivalibs.utils.numbers.NumOps

// ---------------------------------------------------------------------------
// Implicit conversions from numeric literals
// ---------------------------------------------------------------------------

/** Formats a `Double` literal as WGSL — appends `.0` if it would otherwise look
  * like an integer, so the WGSL parser picks `f32`. Also used by the `Double`
  * left-scalar arithmetic extensions in expr.scala.
  */
private[gpu] def floatToWgsl(v: Double): String =
  val s = v.toString
  if s.indexOf('.') >= 0 || s.indexOf('E') >= 0 || s.indexOf('e') >= 0 then s
  else s + ".0"

given Conversion[Double, FloatExpr] = v => v.toExpr
given Conversion[Float, FloatExpr] = v => FloatExpr(floatToWgsl(v.toDouble))
given Conversion[Int, FloatExpr] = v => FloatExpr(s"f32($v)")

// ---------------------------------------------------------------------------
// Free-function linear interpolation
// ---------------------------------------------------------------------------

/** Linear interpolation `a + (b - a) * t` (WGSL `mix`). The free-function,
  * edge-first spelling keeps a constant→constant interpolation with a variable
  * `t` legible — `mix(0.45, 1.0, n)` reads as "from `0.45` to `1.0` by `n`".
  * Edges and `t` accept plain `Double` literals. [[lerp]] is the same op under
  * the conventional name; the `a.mix(b, t)` method form also exists.
  */
def mix(a: FloatExpr, b: FloatExpr, t: FloatExpr): FloatExpr = a.mix(b, t)

/** Linear interpolation `a + (b - a) * t` — `lerp(a, b, t)`, the conventional
  * name for [[mix]] (edges first, `t` the moving parameter).
  */
def lerp(a: FloatExpr, b: FloatExpr, t: FloatExpr): FloatExpr = a.mix(b, t)

// ---------------------------------------------------------------------------
// NumOps / NumExt for FloatExpr
// LocalFloat <: FloatExpr, so these apply to LocalFloat too.
// ---------------------------------------------------------------------------

/** Arithmetic on `FloatExpr` (`+ - * /`, unary `-`). A `Double`/`Int`/`Float`
  * converts to `FloatExpr` as the **right** operand only (see the `Expr`
  * left-operand gotcha).
  */
given NumOps[FloatExpr]:
  extension (a: FloatExpr)
    def +(b: FloatExpr): FloatExpr = FloatExpr(s"(${a.wgsl} + ${b.wgsl})")
    def -(b: FloatExpr): FloatExpr = FloatExpr(s"(${a.wgsl} - ${b.wgsl})")
    def *(b: FloatExpr): FloatExpr = FloatExpr(s"(${a.wgsl} * ${b.wgsl})")
    def /(b: FloatExpr): FloatExpr = FloatExpr(s"(${a.wgsl} / ${b.wgsl})")
    def unary_- : FloatExpr = FloatExpr(s"(-${a.wgsl})")

    /** Truncated remainder — WGSL's own `%`, so the sign follows the dividend
      * (`-1.0 % 2.0` is `-1.0`). Matches `IntExpr`'s `%` and Scala's. For the
      * floor-based form that stays in `[0, |b|)` whatever the signs — the
      * GLSL `mod`, and what a wrap or a checkerboard usually wants — use
      * [[trivalibs.utils.numbers.NumExt.rem]]. That one is not an operator
      * because it is not one WGSL instruction: it expands both operands.
      */
    def %(b: FloatExpr): FloatExpr = FloatExpr(s"(${a.wgsl} % ${b.wgsl})")

    // Numeric-literal overloads. Adding vector overloads below disables the
    // Conversion[Double|Int, FloatExpr] path for the right operand (Scala
    // won't apply implicit conversions through an overloaded method set), so
    // these explicit overloads land literals directly.
    def +(b: Double): FloatExpr = a + (b: FloatExpr)
    def -(b: Double): FloatExpr = a - (b: FloatExpr)
    def *(b: Double): FloatExpr = a * (b: FloatExpr)
    def /(b: Double): FloatExpr = a / (b: FloatExpr)
    def %(b: Double): FloatExpr = a % (b: FloatExpr)
    def +(b: Int): FloatExpr = a + (b: FloatExpr)
    def -(b: Int): FloatExpr = a - (b: FloatExpr)
    def *(b: Int): FloatExpr = a * (b: FloatExpr)
    def /(b: Int): FloatExpr = a / (b: FloatExpr)
    def %(b: Int): FloatExpr = a % (b: FloatExpr)

    // Left-scalar broadcast against a vector. Mirrors `Vec * FloatExpr` on
    // the right side so `floatExpr * vec3Expr` resolves without manual
    // `vec3(s,s,s)` wrapping. `@targetName` keeps JVM signatures distinct
    // (opaque types all erase to `Expr`).
    @annotation.targetName("fAddVec2")
    def +(v: Vec2Expr): Vec2Expr = Vec2Expr(s"(${a.wgsl} + ${v.wgsl})")
    @annotation.targetName("fAddVec3")
    def +(v: Vec3Expr): Vec3Expr = Vec3Expr(s"(${a.wgsl} + ${v.wgsl})")
    @annotation.targetName("fAddVec4")
    def +(v: Vec4Expr): Vec4Expr = Vec4Expr(s"(${a.wgsl} + ${v.wgsl})")

    @annotation.targetName("fSubVec2")
    def -(v: Vec2Expr): Vec2Expr = Vec2Expr(s"(${a.wgsl} - ${v.wgsl})")
    @annotation.targetName("fSubVec3")
    def -(v: Vec3Expr): Vec3Expr = Vec3Expr(s"(${a.wgsl} - ${v.wgsl})")
    @annotation.targetName("fSubVec4")
    def -(v: Vec4Expr): Vec4Expr = Vec4Expr(s"(${a.wgsl} - ${v.wgsl})")

    @annotation.targetName("fMulVec2")
    def *(v: Vec2Expr): Vec2Expr = Vec2Expr(s"(${a.wgsl} * ${v.wgsl})")
    @annotation.targetName("fMulVec3")
    def *(v: Vec3Expr): Vec3Expr = Vec3Expr(s"(${a.wgsl} * ${v.wgsl})")
    @annotation.targetName("fMulVec4")
    def *(v: Vec4Expr): Vec4Expr = Vec4Expr(s"(${a.wgsl} * ${v.wgsl})")

    @annotation.targetName("fDivVec2")
    def /(v: Vec2Expr): Vec2Expr = Vec2Expr(s"(${a.wgsl} / ${v.wgsl})")
    @annotation.targetName("fDivVec3")
    def /(v: Vec3Expr): Vec3Expr = Vec3Expr(s"(${a.wgsl} / ${v.wgsl})")
    @annotation.targetName("fDivVec4")
    def /(v: Vec4Expr): Vec4Expr = Vec4Expr(s"(${a.wgsl} / ${v.wgsl})")

    // Same broadcast against a CPU `Vec*` constant — `band * HaloColor`. No
    // `@targetName` needed: the CPU types are plain classes with distinct
    // erasures, unlike the `*Expr` opaque types above.
    def +(v: Vec2): Vec2Expr = a + v.toExpr
    def +(v: Vec3): Vec3Expr = a + v.toExpr
    def +(v: Vec4): Vec4Expr = a + v.toExpr

    def -(v: Vec2): Vec2Expr = a - v.toExpr
    def -(v: Vec3): Vec3Expr = a - v.toExpr
    def -(v: Vec4): Vec4Expr = a - v.toExpr

    def *(v: Vec2): Vec2Expr = a * v.toExpr
    def *(v: Vec3): Vec3Expr = a * v.toExpr
    def *(v: Vec4): Vec4Expr = a * v.toExpr

    def /(v: Vec2): Vec2Expr = a / v.toExpr
    def /(v: Vec3): Vec3Expr = a / v.toExpr
    def /(v: Vec4): Vec4Expr = a / v.toExpr
  def zero: FloatExpr = FloatExpr("0.0")
  def one: FloatExpr = FloatExpr("1.0")

/** Scalar math on `FloatExpr` mapping to WGSL builtins: `.sqrt .pow .sin .cos
  * .tan .abs .floor .ceil .fract .exp .log .min .max .clamp .clamp01 .mix
  * .lerp .lerpIn .step .smoothstep .smoothstep01 .fit0111 .fit1101` and
  * comparisons (`<`,
  * `>`, … → `BoolExpr`). Mirrors the CPU `NumExt`, so shader math reads like
  * CPU math. `.lerp` / `.lerpIn` are inherited from the trait — `.lerpIn` takes
  * the bounds as arguments (`hash.lerpIn(0.6, 1.0)`), which is the readable
  * spelling when `t` varies per fragment and the bounds are constants.
  */

given NumExt[FloatExpr]:
  extension (a: FloatExpr)
    def sqrt: FloatExpr = FloatExpr(s"sqrt(${a.wgsl})")
    def inverseSqrt: FloatExpr = FloatExpr(s"inverseSqrt(${a.wgsl})")
    def pow(exp: FloatExpr): FloatExpr = FloatExpr(
      s"pow(${a.wgsl}, ${exp.wgsl})",
    )
    def abs: FloatExpr = FloatExpr(s"abs(${a.wgsl})")
    def sign: FloatExpr = FloatExpr(s"sign(${a.wgsl})")
    def floor: FloatExpr = FloatExpr(s"floor(${a.wgsl})")
    def ceil: FloatExpr = FloatExpr(s"ceil(${a.wgsl})")
    def round: FloatExpr = FloatExpr(s"round(${a.wgsl})")
    def trunc: FloatExpr = FloatExpr(s"trunc(${a.wgsl})")
    def fract: FloatExpr = FloatExpr(s"fract(${a.wgsl})")

    /** Euclidean remainder — always in `[0, |b|)`, unlike WGSL's truncated `%`.
      * Lowers to `a - floor(a / abs(b)) * abs(b)`.
      */
    def rem(b: FloatExpr): FloatExpr =
      FloatExpr(
        s"(${a.wgsl} - floor(${a.wgsl} / abs(${b.wgsl})) * abs(${b.wgsl}))",
      )
    def exp: FloatExpr = FloatExpr(s"exp(${a.wgsl})")
    def exp2: FloatExpr = FloatExpr(s"exp2(${a.wgsl})")
    def log: FloatExpr = FloatExpr(s"log(${a.wgsl})")
    def log2: FloatExpr = FloatExpr(s"log2(${a.wgsl})")
    def degrees: FloatExpr = FloatExpr(s"degrees(${a.wgsl})")
    def radians: FloatExpr = FloatExpr(s"radians(${a.wgsl})")
    def sin: FloatExpr = FloatExpr(s"sin(${a.wgsl})")
    def cos: FloatExpr = FloatExpr(s"cos(${a.wgsl})")
    def tan: FloatExpr = FloatExpr(s"tan(${a.wgsl})")
    def asin: FloatExpr = FloatExpr(s"asin(${a.wgsl})")
    def acos: FloatExpr = FloatExpr(s"acos(${a.wgsl})")
    def atan: FloatExpr = FloatExpr(s"atan(${a.wgsl})")
    def atan2(other: FloatExpr): FloatExpr = FloatExpr(
      s"atan2(${a.wgsl}, ${other.wgsl})",
    )
    def sinh: FloatExpr = FloatExpr(s"sinh(${a.wgsl})")
    def cosh: FloatExpr = FloatExpr(s"cosh(${a.wgsl})")
    def tanh: FloatExpr = FloatExpr(s"tanh(${a.wgsl})")
    def min(other: FloatExpr): FloatExpr = FloatExpr(
      s"min(${a.wgsl}, ${other.wgsl})",
    )
    def max(other: FloatExpr): FloatExpr = FloatExpr(
      s"max(${a.wgsl}, ${other.wgsl})",
    )
    def clamp(min: FloatExpr, max: FloatExpr): FloatExpr =
      FloatExpr(s"clamp(${a.wgsl}, ${min.wgsl}, ${max.wgsl})")
    def clamp01: FloatExpr = FloatExpr(s"saturate(${a.wgsl})")
    def fit0111: FloatExpr = FloatExpr(s"(${a.wgsl} * 2.0 - 1.0)")
    def fit1101: FloatExpr = FloatExpr(s"(${a.wgsl} * 0.5 + 0.5)")
    def mix(b: FloatExpr, t: FloatExpr): FloatExpr =
      FloatExpr(s"mix(${a.wgsl}, ${b.wgsl}, ${t.wgsl})")
    def gte(edge: FloatExpr): FloatExpr = FloatExpr(
      s"step(${edge.wgsl}, ${a.wgsl})",
    )
    def gt(edge: FloatExpr): FloatExpr = FloatExpr(
      s"(1.0 - step(${a.wgsl}, ${edge.wgsl}))",
    )
    def lte(edge: FloatExpr): FloatExpr = FloatExpr(
      s"step(${a.wgsl}, ${edge.wgsl})",
    )
    def lt(edge: FloatExpr): FloatExpr = FloatExpr(
      s"(1.0 - step(${edge.wgsl}, ${a.wgsl}))",
    )
    def smoothstep(edge0: FloatExpr, edge1: FloatExpr): FloatExpr =
      FloatExpr(s"smoothstep(${edge0.wgsl}, ${edge1.wgsl}, ${a.wgsl})")
    // The edges go in as literals rather than expanding to `saturate(a)` and
    // the cubic: that would repeat `a` three times in the generated WGSL, and
    // constant edges are exactly what a shader compiler folds anyway.
    def smoothstep01: FloatExpr =
      FloatExpr(s"smoothstep(0.0, 1.0, ${a.wgsl})")

/** Reverse-argument [[lerp]] on `FloatExpr` — the receiver is the interpolation
  * parameter `t`, the bounds are the arguments: `hash.lerpIn(0.6, 1.0)`,
  * `t.lerpIn(vec3(0), tint)`. The generic form is pure type-class dispatch: any
  * type with a [[trivalibs.graphics.interpolation.LerpBy]] instance for a `FloatExpr`
  * parameter works as the bounds — `FloatExpr` itself and every `Vec*Expr`
  * width, each of which has a concrete instance in its `Expr` companion. A CPU
  * `Vec*` bound is lifted at the call site (`t.lerpIn(vec3(SkyTint),
  * vec3(1))`), like any other domain crossing.
  *
  * There are deliberately **no CPU-vector overloads here**. `Double` converts
  * to `FloatExpr`, so a `lerpIn(lo: Vec3, hi: Vec3)` in this block is also
  * applicable to a CPU receiver: `0.5.lerpIn(Vec3(0), Vec3(1))` then resolves
  * into this GPU set and returns a `Vec3Expr` where the caller wrote CPU math
  * and expected a `Vec3` (measured — it is silent, not an error). Each
  * receiver keeps its bounds in its own domain for that reason, and the CPU
  * `lerpIn` lives in `graphics/interpolation/interpolation.scala`.
  *
  * The two literal overloads are the only non-generic additions, and they are
  * not equals. Measured, by deleting each and rebuilding clean:
  *
  *   - **`Double` is required.** Without it `t.lerpIn(0.81, 1.0)` selects the
  *     generic form, infers `T = Double`, and fails on a missing
  *     `LerpBy[Double, FloatExpr]` — Scala will not apply
  *     `Conversion[Double, FloatExpr]` through an overloaded method set.
  *   - **`Int` is redundant for compilation** — `t.lerpIn(0, 1)` resolves
  *     through the `Double` overload by numeric widening. It is kept for emit
  *     consistency: every other op in the DSL lowers an `Int` literal to
  *     `f32(n)`, and without this overload `lerpIn` alone would emit `0.0`.
  */
extension (t: FloatExpr)
  inline def lerpIn[T](lo: T, hi: T)(using inline l: LerpBy[T, FloatExpr]): T =
    l.lerp(lo)(hi, t)

  /** Bounds held in locals — `t.lerpIn(stopPrev, stopNext)`. A local is a
    * subtype of its expression type and `LerpBy` is invariant in the bound, so
    * the generic form above infers `T = LetFloat` and finds no instance. Taking
    * the bounds as `LetExpr[T]` recovers the element type from the class type
    * argument instead, and covers `Var*` / `Const*` too — both extend
    * `LetExpr`. The casts are free: every local is an `Expr` of its element
    * type at runtime.
    */
  inline def lerpIn[T <: Expr](lo: LetExpr[T], hi: LetExpr[T])(using
      inline l: LerpBy[T, FloatExpr],
  ): T =
    l.lerp(lo.asInstanceOf[T])(hi.asInstanceOf[T], t)
  def lerpIn(lo: Double, hi: Double): FloatExpr = (lo: FloatExpr).mix(hi, t)
  def lerpIn(lo: Int, hi: Int): FloatExpr = (lo: FloatExpr).mix(hi, t)

// ---------------------------------------------------------------------------
// Vec2 — LocalVec2 <: Vec2Expr, so only one Base + one ImmutableOps needed
// ---------------------------------------------------------------------------

given Vec2BaseG[FloatExpr, Vec2Expr]:
  extension (v: Vec2Expr)
    def x: FloatExpr = FloatExpr(s"${v.wgsl}.x")
    def y: FloatExpr = FloatExpr(s"${v.wgsl}.y")
    def dot(other: Vec2Expr): FloatExpr = FloatExpr(
      s"dot(${v.wgsl}, ${other.wgsl})",
    )
    def dot(other: Vec2): FloatExpr = v.dot(other.toExpr)
    def length_squared: FloatExpr = FloatExpr(s"dot(${v.wgsl}, ${v.wgsl})")
    def length: FloatExpr = FloatExpr(s"length(${v.wgsl})")
    def distance(other: Vec2Expr): FloatExpr = FloatExpr(
      s"distance(${v.wgsl}, ${other.wgsl})",
    )
    def distance(other: Vec2): FloatExpr = v.distance(other.toExpr)
    // WGSL's `cross` is 3D only. Written with a builtin, so that each operand
    // is emitted once.
    def cross(other: Vec2Expr): FloatExpr = FloatExpr(
      s"determinant(mat2x2<f32>(${v.wgsl}, ${other.wgsl}))",
    )
    def cross(other: Vec2): FloatExpr = v.cross(other.toExpr)

/** Vector ops for `Vec2Expr` / `Vec3Expr` / `Vec4Expr` (this and the analogous
  * `Vec3`/`Vec4` givens below): component-wise `+ - * /` (vector or scalar),
  * `.dot`, `.length`, `.distance`, `.normalize`, `.cross` (Vec3, and Vec2 as a
  * scalar), `.perp` (Vec2), `.mix`,
  * `.clamp`/`.clamp01`, `.min`/`.max`, `.abs`/`.floor`/`.fract`/`.sqrt`/
  * `.inverseSqrt`/`.trunc`/`.exp2`, `.pow` (vector or scalar exponent),
  * `.smoothstep` (vector or scalar edges), `.fit0111`/ `.fit1101`,
  * `.flipY` (Vec2, for a `uv`), and swizzles
  * (`.xy`, `.xyz`, `.rgb`, `.wzyx`, …). Same surface as the GPU `Expr[T]` so
  * shader code reads like the CPU `Vec*` API.
  */
given Vec2ImmutableOpsG[FloatExpr, Vec2Expr]:
  def create(x: FloatExpr, y: FloatExpr): Vec2Expr =
    Vec2Expr(s"vec2<f32>(${x.wgsl}, ${y.wgsl})")

  extension (v: Vec2Expr)(using Vec2BaseG[FloatExpr, Vec2Expr])
    @annotation.targetName("addVecG")
    override def +(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"(${v.wgsl} + ${other.wgsl})")
    @annotation.targetName("addScalarG")
    override def +(scalar: FloatExpr): Vec2Expr =
      Vec2Expr(s"(${v.wgsl} + ${scalar.wgsl})")
    def +(scalar: Double): Vec2Expr = v + (scalar: FloatExpr)
    def +(other: Vec2): Vec2Expr = v + other.toExpr
    @annotation.targetName("negateVecG")
    override def unary_- : Vec2Expr = Vec2Expr(s"(-${v.wgsl})")
    @annotation.targetName("subVecG")
    override def -(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"(${v.wgsl} - ${other.wgsl})")
    @annotation.targetName("subScalarG")
    override def -(scalar: FloatExpr): Vec2Expr =
      Vec2Expr(s"(${v.wgsl} - ${scalar.wgsl})")
    def -(scalar: Double): Vec2Expr = v - (scalar: FloatExpr)
    def -(other: Vec2): Vec2Expr = v - other.toExpr
    @annotation.targetName("mulVecG")
    override def *(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"(${v.wgsl} * ${other.wgsl})")
    @annotation.targetName("mulScalarG")
    override def *(scalar: FloatExpr): Vec2Expr =
      Vec2Expr(s"(${v.wgsl} * ${scalar.wgsl})")
    def *(scalar: Double): Vec2Expr = v * (scalar: FloatExpr)
    def *(other: Vec2): Vec2Expr = v * other.toExpr
    @annotation.targetName("divVecG")
    override def /(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"(${v.wgsl} / ${other.wgsl})")
    @annotation.targetName("divScalarG")
    override def /(scalar: FloatExpr): Vec2Expr =
      Vec2Expr(s"(${v.wgsl} / ${scalar.wgsl})")
    def /(scalar: Double): Vec2Expr = v / (scalar: FloatExpr)
    def /(other: Vec2): Vec2Expr = v / other.toExpr

    override def normalize: Vec2Expr = Vec2Expr(s"normalize(${v.wgsl})")
    override def perp: Vec2Expr =
      Vec2Expr(s"(${v.wgsl}.yx * vec2<f32>(-1.0, 1.0))")
    override def abs: Vec2Expr = Vec2Expr(s"abs(${v.wgsl})")
    override def sign: Vec2Expr = Vec2Expr(s"sign(${v.wgsl})")
    override def floor: Vec2Expr = Vec2Expr(s"floor(${v.wgsl})")
    override def ceil: Vec2Expr = Vec2Expr(s"ceil(${v.wgsl})")
    override def round: Vec2Expr = Vec2Expr(s"round(${v.wgsl})")
    override def fract: Vec2Expr = Vec2Expr(s"fract(${v.wgsl})")
    override def exp: Vec2Expr = Vec2Expr(s"exp(${v.wgsl})")
    override def log: Vec2Expr = Vec2Expr(s"log(${v.wgsl})")
    override def log2: Vec2Expr = Vec2Expr(s"log2(${v.wgsl})")
    override def sqrt: Vec2Expr = Vec2Expr(s"sqrt(${v.wgsl})")
    override def inverseSqrt: Vec2Expr = Vec2Expr(s"inverseSqrt(${v.wgsl})")
    override def trunc: Vec2Expr = Vec2Expr(s"trunc(${v.wgsl})")
    override def exp2: Vec2Expr = Vec2Expr(s"exp2(${v.wgsl})")
    @annotation.targetName("powVecG")
    override def pow(e: Vec2Expr): Vec2Expr = Vec2Expr(
      s"pow(${v.wgsl}, ${e.wgsl})",
    )
    @annotation.targetName("powScalarG")
    override def pow(e: FloatExpr): Vec2Expr =
      Vec2Expr(s"pow(${v.wgsl}, vec2<f32>(${e.wgsl}))")
    def pow(scalar: Double): Vec2Expr = v.pow(scalar: FloatExpr)
    def pow(e: Vec2): Vec2Expr = v.pow(e.toExpr)
    override def min(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"min(${v.wgsl}, ${other.wgsl})")
    @annotation.targetName("minScalarG")
    def min(scalar: FloatExpr): Vec2Expr =
      Vec2Expr(s"min(${v.wgsl}, vec2<f32>(${scalar.wgsl}))")
    def min(scalar: Double): Vec2Expr = v.min(scalar: FloatExpr)
    def min(other: Vec2): Vec2Expr = v.min(other.toExpr)
    override def max(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"max(${v.wgsl}, ${other.wgsl})")
    @annotation.targetName("maxScalarG")
    def max(scalar: FloatExpr): Vec2Expr =
      Vec2Expr(s"max(${v.wgsl}, vec2<f32>(${scalar.wgsl}))")
    def max(scalar: Double): Vec2Expr = v.max(scalar: FloatExpr)
    def max(other: Vec2): Vec2Expr = v.max(other.toExpr)
    override def clamp(lo: FloatExpr, hi: FloatExpr): Vec2Expr =
      Vec2Expr(s"clamp(${v.wgsl}, ${lo.wgsl}, ${hi.wgsl})")
    def clamp(lo: Double, hi: Double): Vec2Expr =
      v.clamp(lo: FloatExpr, hi: FloatExpr)
    override def clamp01: Vec2Expr = Vec2Expr(s"saturate(${v.wgsl})")
    override def fit0111: Vec2Expr = Vec2Expr(s"(${v.wgsl} * 2.0 - 1.0)")
    override def fit1101: Vec2Expr = Vec2Expr(s"(${v.wgsl} * 0.5 + 0.5)")
    override def flipY: Vec2Expr = Vec2Expr(
      s"(${v.wgsl} * vec2<f32>(1.0, -1.0) + vec2<f32>(0.0, 1.0))",
    )
    @annotation.targetName("mixVecG")
    override def mix(b: Vec2Expr, t: Vec2Expr): Vec2Expr =
      Vec2Expr(s"mix(${v.wgsl}, ${b.wgsl}, ${t.wgsl})")
    @annotation.targetName("mixScalarG")
    override def mix(b: Vec2Expr, t: FloatExpr): Vec2Expr =
      Vec2Expr(s"mix(${v.wgsl}, ${b.wgsl}, ${t.wgsl})")
    def mix(b: Vec2Expr, t: Double): Vec2Expr = v.mix(b, t: FloatExpr)
    def mix(b: Vec2Expr, t: Vec2): Vec2Expr = v.mix(b, t.toExpr)
    @annotation.targetName("mixCpuVecG")
    def mix(b: Vec2, t: Vec2Expr): Vec2Expr = v.mix(b.toExpr, t)
    @annotation.targetName("mixCpuScalarG")
    def mix(b: Vec2, t: FloatExpr): Vec2Expr = v.mix(b.toExpr, t)
    def mix(b: Vec2, t: Vec2): Vec2Expr = v.mix(b.toExpr, t.toExpr)
    def mix(b: Vec2, t: Double): Vec2Expr = v.mix(b.toExpr, t: FloatExpr)

    // `lerp` is an inline trait member delegating to `mix`; the trait supplies
    // only the two all-expr forms, so the remaining combinations are added here.
    def lerp(b: Vec2Expr, t: Double): Vec2Expr = v.mix(b, t: FloatExpr)
    def lerp(b: Vec2Expr, t: Vec2): Vec2Expr = v.mix(b, t.toExpr)
    @annotation.targetName("lerpCpuVecG")
    def lerp(b: Vec2, t: Vec2Expr): Vec2Expr = v.mix(b.toExpr, t)
    @annotation.targetName("lerpCpuScalarG")
    def lerp(b: Vec2, t: FloatExpr): Vec2Expr = v.mix(b.toExpr, t)
    def lerp(b: Vec2, t: Vec2): Vec2Expr = v.mix(b.toExpr, t.toExpr)
    def lerp(b: Vec2, t: Double): Vec2Expr = v.mix(b.toExpr, t: FloatExpr)
    @annotation.targetName("stepVecG")
    override def step(edge: Vec2Expr): Vec2Expr =
      Vec2Expr(s"step(${edge.wgsl}, ${v.wgsl})")
    @annotation.targetName("stepScalarG")
    override def step(edge: FloatExpr): Vec2Expr =
      Vec2Expr(s"step(${edge.wgsl}, ${v.wgsl})")
    def step(edge: Double): Vec2Expr = v.step(edge: FloatExpr)
    def step(edge: Vec2): Vec2Expr = v.step(edge.toExpr)
    @annotation.targetName("smoothstepVecG")
    override def smoothstep(edge0: Vec2Expr, edge1: Vec2Expr): Vec2Expr =
      Vec2Expr(s"smoothstep(${edge0.wgsl}, ${edge1.wgsl}, ${v.wgsl})")
    @annotation.targetName("smoothstepScalarG")
    override def smoothstep(edge0: FloatExpr, edge1: FloatExpr): Vec2Expr =
      Vec2Expr(
        s"smoothstep(vec2<f32>(${edge0.wgsl}), vec2<f32>(${edge1.wgsl}), ${v.wgsl})",
      )
    def smoothstep(edge0: Double, edge1: Double): Vec2Expr =
      v.smoothstep(edge0: FloatExpr, edge1: FloatExpr)
    // Both edges must be the same kind — a scalar edge paired with a vector one
    // is a type error in WGSL, so those combinations are deliberately absent.
    def smoothstep(edge0: Vec2, edge1: Vec2): Vec2Expr =
      v.smoothstep(edge0.toExpr, edge1.toExpr)
    def smoothstep(edge0: Vec2, edge1: Vec2Expr): Vec2Expr =
      v.smoothstep(edge0.toExpr, edge1)
    def smoothstep(edge0: Vec2Expr, edge1: Vec2): Vec2Expr =
      v.smoothstep(edge0, edge1.toExpr)
    def smoothstep(edge0: Double, edge1: FloatExpr): Vec2Expr =
      v.smoothstep(edge0: FloatExpr, edge1)
    def smoothstep(edge0: FloatExpr, edge1: Double): Vec2Expr =
      v.smoothstep(edge0, edge1: FloatExpr)
    @annotation.targetName("ltVecG")
    override def <(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"(1.0 - step(${other.wgsl}, ${v.wgsl}))")
    @annotation.targetName("ltScalarG")
    def <(scalar: FloatExpr): Vec2Expr = v < vec2(scalar)
    def <(scalar: Double): Vec2Expr = v < (scalar: FloatExpr)
    def <(other: Vec2): Vec2Expr = v < other.toExpr
    @annotation.targetName("lteVecG")
    override def <=(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"step(${v.wgsl}, ${other.wgsl})")
    @annotation.targetName("lteScalarG")
    def <=(scalar: FloatExpr): Vec2Expr = v <= vec2(scalar)
    def <=(scalar: Double): Vec2Expr = v <= (scalar: FloatExpr)
    def <=(other: Vec2): Vec2Expr = v <= other.toExpr
    @annotation.targetName("gtVecG")
    override def >(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"(1.0 - step(${v.wgsl}, ${other.wgsl}))")
    @annotation.targetName("gtScalarG")
    def >(scalar: FloatExpr): Vec2Expr = v > vec2(scalar)
    def >(scalar: Double): Vec2Expr = v > (scalar: FloatExpr)
    def >(other: Vec2): Vec2Expr = v > other.toExpr
    @annotation.targetName("gteVecG")
    override def >=(other: Vec2Expr): Vec2Expr =
      Vec2Expr(s"step(${other.wgsl}, ${v.wgsl})")
    @annotation.targetName("gteScalarG")
    def >=(scalar: FloatExpr): Vec2Expr = v >= vec2(scalar)
    def >=(scalar: Double): Vec2Expr = v >= (scalar: FloatExpr)
    def >=(other: Vec2): Vec2Expr = v >= other.toExpr

    override def reflect(n: Vec2Expr): Vec2Expr =
      Vec2Expr(s"reflect(${v.wgsl}, ${n.wgsl})")
    def reflect(n: Vec2): Vec2Expr = v.reflect(n.toExpr)
    override def refract(n: Vec2Expr, eta: FloatExpr): Vec2Expr =
      Vec2Expr(s"refract(${v.wgsl}, ${n.wgsl}, ${eta.wgsl})")
    def refract(n: Vec2Expr, eta: Double): Vec2Expr =
      v.refract(n, eta: FloatExpr)
    def refract(n: Vec2, eta: FloatExpr): Vec2Expr = v.refract(n.toExpr, eta)
    def refract(n: Vec2, eta: Double): Vec2Expr =
      v.refract(n.toExpr, eta: FloatExpr)

// ---------------------------------------------------------------------------
// Vec3 — LocalVec3 <: Vec3Expr
// ---------------------------------------------------------------------------

given Vec3BaseG[FloatExpr, Vec3Expr]:
  extension (v: Vec3Expr)
    def x: FloatExpr = FloatExpr(s"${v.wgsl}.x")
    def y: FloatExpr = FloatExpr(s"${v.wgsl}.y")
    def z: FloatExpr = FloatExpr(s"${v.wgsl}.z")
    def dot(other: Vec3Expr): FloatExpr = FloatExpr(
      s"dot(${v.wgsl}, ${other.wgsl})",
    )
    def dot(other: Vec3): FloatExpr = v.dot(other.toExpr)
    def length_squared: FloatExpr = FloatExpr(s"dot(${v.wgsl}, ${v.wgsl})")
    def length: FloatExpr = FloatExpr(s"length(${v.wgsl})")
    def distance(other: Vec3Expr): FloatExpr = FloatExpr(
      s"distance(${v.wgsl}, ${other.wgsl})",
    )
    def distance(other: Vec3): FloatExpr = v.distance(other.toExpr)

given Vec3ImmutableOpsG[FloatExpr, Vec3Expr]:
  def create(x: FloatExpr, y: FloatExpr, z: FloatExpr): Vec3Expr =
    Vec3Expr(s"vec3<f32>(${x.wgsl}, ${y.wgsl}, ${z.wgsl})")

  extension (v: Vec3Expr)(using Vec3BaseG[FloatExpr, Vec3Expr])
    @annotation.targetName("addVecG")
    override def +(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"(${v.wgsl} + ${other.wgsl})")
    @annotation.targetName("addScalarG")
    override def +(scalar: FloatExpr): Vec3Expr =
      Vec3Expr(s"(${v.wgsl} + ${scalar.wgsl})")
    def +(scalar: Double): Vec3Expr = v + (scalar: FloatExpr)
    def +(other: Vec3): Vec3Expr = v + other.toExpr
    @annotation.targetName("negateVecG")
    override def unary_- : Vec3Expr = Vec3Expr(s"(-${v.wgsl})")
    @annotation.targetName("subVecG")
    override def -(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"(${v.wgsl} - ${other.wgsl})")
    @annotation.targetName("subScalarG")
    override def -(scalar: FloatExpr): Vec3Expr =
      Vec3Expr(s"(${v.wgsl} - ${scalar.wgsl})")
    def -(scalar: Double): Vec3Expr = v - (scalar: FloatExpr)
    def -(other: Vec3): Vec3Expr = v - other.toExpr
    @annotation.targetName("mulVecG")
    override def *(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"(${v.wgsl} * ${other.wgsl})")
    @annotation.targetName("mulScalarG")
    override def *(scalar: FloatExpr): Vec3Expr =
      Vec3Expr(s"(${v.wgsl} * ${scalar.wgsl})")
    def *(scalar: Double): Vec3Expr = v * (scalar: FloatExpr)
    def *(other: Vec3): Vec3Expr = v * other.toExpr
    @annotation.targetName("divVecG")
    override def /(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"(${v.wgsl} / ${other.wgsl})")
    @annotation.targetName("divScalarG")
    override def /(scalar: FloatExpr): Vec3Expr =
      Vec3Expr(s"(${v.wgsl} / ${scalar.wgsl})")
    def /(scalar: Double): Vec3Expr = v / (scalar: FloatExpr)
    def /(other: Vec3): Vec3Expr = v / other.toExpr

    override def cross(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"cross(${v.wgsl}, ${other.wgsl})")
    def cross(other: Vec3): Vec3Expr = v.cross(other.toExpr)
    override def normalize: Vec3Expr = Vec3Expr(s"normalize(${v.wgsl})")
    override def abs: Vec3Expr = Vec3Expr(s"abs(${v.wgsl})")
    override def sign: Vec3Expr = Vec3Expr(s"sign(${v.wgsl})")
    override def floor: Vec3Expr = Vec3Expr(s"floor(${v.wgsl})")
    override def ceil: Vec3Expr = Vec3Expr(s"ceil(${v.wgsl})")
    override def round: Vec3Expr = Vec3Expr(s"round(${v.wgsl})")
    override def fract: Vec3Expr = Vec3Expr(s"fract(${v.wgsl})")
    override def exp: Vec3Expr = Vec3Expr(s"exp(${v.wgsl})")
    override def log: Vec3Expr = Vec3Expr(s"log(${v.wgsl})")
    override def log2: Vec3Expr = Vec3Expr(s"log2(${v.wgsl})")
    override def sqrt: Vec3Expr = Vec3Expr(s"sqrt(${v.wgsl})")
    override def inverseSqrt: Vec3Expr = Vec3Expr(s"inverseSqrt(${v.wgsl})")
    override def trunc: Vec3Expr = Vec3Expr(s"trunc(${v.wgsl})")
    override def exp2: Vec3Expr = Vec3Expr(s"exp2(${v.wgsl})")
    @annotation.targetName("powVecG")
    override def pow(e: Vec3Expr): Vec3Expr = Vec3Expr(
      s"pow(${v.wgsl}, ${e.wgsl})",
    )
    @annotation.targetName("powScalarG")
    override def pow(e: FloatExpr): Vec3Expr =
      Vec3Expr(s"pow(${v.wgsl}, vec3<f32>(${e.wgsl}))")
    def pow(scalar: Double): Vec3Expr = v.pow(scalar: FloatExpr)
    def pow(e: Vec3): Vec3Expr = v.pow(e.toExpr)
    override def min(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"min(${v.wgsl}, ${other.wgsl})")
    @annotation.targetName("minScalarG")
    def min(scalar: FloatExpr): Vec3Expr =
      Vec3Expr(s"min(${v.wgsl}, vec3<f32>(${scalar.wgsl}))")
    def min(scalar: Double): Vec3Expr = v.min(scalar: FloatExpr)
    def min(other: Vec3): Vec3Expr = v.min(other.toExpr)
    override def max(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"max(${v.wgsl}, ${other.wgsl})")
    @annotation.targetName("maxScalarG")
    def max(scalar: FloatExpr): Vec3Expr =
      Vec3Expr(s"max(${v.wgsl}, vec3<f32>(${scalar.wgsl}))")
    def max(scalar: Double): Vec3Expr = v.max(scalar: FloatExpr)
    def max(other: Vec3): Vec3Expr = v.max(other.toExpr)
    override def clamp(lo: FloatExpr, hi: FloatExpr): Vec3Expr =
      Vec3Expr(s"clamp(${v.wgsl}, ${lo.wgsl}, ${hi.wgsl})")
    def clamp(lo: Double, hi: Double): Vec3Expr =
      v.clamp(lo: FloatExpr, hi: FloatExpr)
    override def clamp01: Vec3Expr = Vec3Expr(s"saturate(${v.wgsl})")
    override def fit0111: Vec3Expr = Vec3Expr(s"(${v.wgsl} * 2.0 - 1.0)")
    override def fit1101: Vec3Expr = Vec3Expr(s"(${v.wgsl} * 0.5 + 0.5)")
    @annotation.targetName("mixVecG")
    override def mix(b: Vec3Expr, t: Vec3Expr): Vec3Expr =
      Vec3Expr(s"mix(${v.wgsl}, ${b.wgsl}, ${t.wgsl})")
    @annotation.targetName("mixScalarG")
    override def mix(b: Vec3Expr, t: FloatExpr): Vec3Expr =
      Vec3Expr(s"mix(${v.wgsl}, ${b.wgsl}, ${t.wgsl})")
    def mix(b: Vec3Expr, t: Double): Vec3Expr = v.mix(b, t: FloatExpr)
    def mix(b: Vec3Expr, t: Vec3): Vec3Expr = v.mix(b, t.toExpr)
    @annotation.targetName("mixCpuVecG")
    def mix(b: Vec3, t: Vec3Expr): Vec3Expr = v.mix(b.toExpr, t)
    @annotation.targetName("mixCpuScalarG")
    def mix(b: Vec3, t: FloatExpr): Vec3Expr = v.mix(b.toExpr, t)
    def mix(b: Vec3, t: Vec3): Vec3Expr = v.mix(b.toExpr, t.toExpr)
    def mix(b: Vec3, t: Double): Vec3Expr = v.mix(b.toExpr, t: FloatExpr)

    // `lerp` is an inline trait member delegating to `mix`; the trait supplies
    // only the two all-expr forms, so the remaining combinations are added here.
    def lerp(b: Vec3Expr, t: Double): Vec3Expr = v.mix(b, t: FloatExpr)
    def lerp(b: Vec3Expr, t: Vec3): Vec3Expr = v.mix(b, t.toExpr)
    @annotation.targetName("lerpCpuVecG")
    def lerp(b: Vec3, t: Vec3Expr): Vec3Expr = v.mix(b.toExpr, t)
    @annotation.targetName("lerpCpuScalarG")
    def lerp(b: Vec3, t: FloatExpr): Vec3Expr = v.mix(b.toExpr, t)
    def lerp(b: Vec3, t: Vec3): Vec3Expr = v.mix(b.toExpr, t.toExpr)
    def lerp(b: Vec3, t: Double): Vec3Expr = v.mix(b.toExpr, t: FloatExpr)
    @annotation.targetName("stepVecG")
    override def step(edge: Vec3Expr): Vec3Expr =
      Vec3Expr(s"step(${edge.wgsl}, ${v.wgsl})")
    @annotation.targetName("stepScalarG")
    override def step(edge: FloatExpr): Vec3Expr =
      Vec3Expr(s"step(${edge.wgsl}, ${v.wgsl})")
    def step(edge: Double): Vec3Expr = v.step(edge: FloatExpr)
    def step(edge: Vec3): Vec3Expr = v.step(edge.toExpr)
    @annotation.targetName("smoothstepVecG")
    override def smoothstep(edge0: Vec3Expr, edge1: Vec3Expr): Vec3Expr =
      Vec3Expr(s"smoothstep(${edge0.wgsl}, ${edge1.wgsl}, ${v.wgsl})")
    @annotation.targetName("smoothstepScalarG")
    override def smoothstep(edge0: FloatExpr, edge1: FloatExpr): Vec3Expr =
      Vec3Expr(
        s"smoothstep(vec3<f32>(${edge0.wgsl}), vec3<f32>(${edge1.wgsl}), ${v.wgsl})",
      )
    def smoothstep(edge0: Double, edge1: Double): Vec3Expr =
      v.smoothstep(edge0: FloatExpr, edge1: FloatExpr)
    // Both edges must be the same kind — a scalar edge paired with a vector one
    // is a type error in WGSL, so those combinations are deliberately absent.
    def smoothstep(edge0: Vec3, edge1: Vec3): Vec3Expr =
      v.smoothstep(edge0.toExpr, edge1.toExpr)
    def smoothstep(edge0: Vec3, edge1: Vec3Expr): Vec3Expr =
      v.smoothstep(edge0.toExpr, edge1)
    def smoothstep(edge0: Vec3Expr, edge1: Vec3): Vec3Expr =
      v.smoothstep(edge0, edge1.toExpr)
    def smoothstep(edge0: Double, edge1: FloatExpr): Vec3Expr =
      v.smoothstep(edge0: FloatExpr, edge1)
    def smoothstep(edge0: FloatExpr, edge1: Double): Vec3Expr =
      v.smoothstep(edge0, edge1: FloatExpr)
    @annotation.targetName("ltVecG")
    override def <(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"(1.0 - step(${other.wgsl}, ${v.wgsl}))")
    @annotation.targetName("ltScalarG")
    def <(scalar: FloatExpr): Vec3Expr = v < vec3(scalar)
    def <(scalar: Double): Vec3Expr = v < (scalar: FloatExpr)
    def <(other: Vec3): Vec3Expr = v < other.toExpr
    @annotation.targetName("lteVecG")
    override def <=(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"step(${v.wgsl}, ${other.wgsl})")
    @annotation.targetName("lteScalarG")
    def <=(scalar: FloatExpr): Vec3Expr = v <= vec3(scalar)
    def <=(scalar: Double): Vec3Expr = v <= (scalar: FloatExpr)
    def <=(other: Vec3): Vec3Expr = v <= other.toExpr
    @annotation.targetName("gtVecG")
    override def >(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"(1.0 - step(${v.wgsl}, ${other.wgsl}))")
    @annotation.targetName("gtScalarG")
    def >(scalar: FloatExpr): Vec3Expr = v > vec3(scalar)
    def >(scalar: Double): Vec3Expr = v > (scalar: FloatExpr)
    def >(other: Vec3): Vec3Expr = v > other.toExpr
    @annotation.targetName("gteVecG")
    override def >=(other: Vec3Expr): Vec3Expr =
      Vec3Expr(s"step(${other.wgsl}, ${v.wgsl})")
    @annotation.targetName("gteScalarG")
    def >=(scalar: FloatExpr): Vec3Expr = v >= vec3(scalar)
    def >=(scalar: Double): Vec3Expr = v >= (scalar: FloatExpr)
    def >=(other: Vec3): Vec3Expr = v >= other.toExpr

    override def reflect(n: Vec3Expr): Vec3Expr =
      Vec3Expr(s"reflect(${v.wgsl}, ${n.wgsl})")
    def reflect(n: Vec3): Vec3Expr = v.reflect(n.toExpr)
    override def refract(n: Vec3Expr, eta: FloatExpr): Vec3Expr =
      Vec3Expr(s"refract(${v.wgsl}, ${n.wgsl}, ${eta.wgsl})")
    def refract(n: Vec3Expr, eta: Double): Vec3Expr =
      v.refract(n, eta: FloatExpr)
    def refract(n: Vec3, eta: FloatExpr): Vec3Expr = v.refract(n.toExpr, eta)
    def refract(n: Vec3, eta: Double): Vec3Expr =
      v.refract(n.toExpr, eta: FloatExpr)

// ---------------------------------------------------------------------------
// Vec4 — LocalVec4 <: Vec4Expr
// ---------------------------------------------------------------------------

given Vec4BaseG[FloatExpr, Vec4Expr]:
  extension (v: Vec4Expr)
    def x: FloatExpr = FloatExpr(s"${v.wgsl}.x")
    def y: FloatExpr = FloatExpr(s"${v.wgsl}.y")
    def z: FloatExpr = FloatExpr(s"${v.wgsl}.z")
    def w: FloatExpr = FloatExpr(s"${v.wgsl}.w")
    def dot(other: Vec4Expr): FloatExpr = FloatExpr(
      s"dot(${v.wgsl}, ${other.wgsl})",
    )
    def dot(other: Vec4): FloatExpr = v.dot(other.toExpr)
    def length_squared: FloatExpr = FloatExpr(s"dot(${v.wgsl}, ${v.wgsl})")
    def length: FloatExpr = FloatExpr(s"length(${v.wgsl})")
    def distance(other: Vec4Expr): FloatExpr = FloatExpr(
      s"distance(${v.wgsl}, ${other.wgsl})",
    )
    def distance(other: Vec4): FloatExpr = v.distance(other.toExpr)

given Vec4ImmutableOpsG[FloatExpr, Vec4Expr]:
  def create(x: FloatExpr, y: FloatExpr, z: FloatExpr, w: FloatExpr): Vec4Expr =
    Vec4Expr(s"vec4<f32>(${x.wgsl}, ${y.wgsl}, ${z.wgsl}, ${w.wgsl})")

  extension (v: Vec4Expr)(using Vec4BaseG[FloatExpr, Vec4Expr])
    @annotation.targetName("addVecG")
    override def +(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"(${v.wgsl} + ${other.wgsl})")
    @annotation.targetName("addScalarG")
    override def +(scalar: FloatExpr): Vec4Expr =
      Vec4Expr(s"(${v.wgsl} + ${scalar.wgsl})")
    def +(scalar: Double): Vec4Expr = v + (scalar: FloatExpr)
    def +(other: Vec4): Vec4Expr = v + other.toExpr
    @annotation.targetName("negateVecG")
    override def unary_- : Vec4Expr = Vec4Expr(s"(-${v.wgsl})")
    @annotation.targetName("subVecG")
    override def -(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"(${v.wgsl} - ${other.wgsl})")
    @annotation.targetName("subScalarG")
    override def -(scalar: FloatExpr): Vec4Expr =
      Vec4Expr(s"(${v.wgsl} - ${scalar.wgsl})")
    def -(scalar: Double): Vec4Expr = v - (scalar: FloatExpr)
    def -(other: Vec4): Vec4Expr = v - other.toExpr
    @annotation.targetName("mulVecG")
    override def *(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"(${v.wgsl} * ${other.wgsl})")
    @annotation.targetName("mulScalarG")
    override def *(scalar: FloatExpr): Vec4Expr =
      Vec4Expr(s"(${v.wgsl} * ${scalar.wgsl})")
    def *(scalar: Double): Vec4Expr = v * (scalar: FloatExpr)
    def *(other: Vec4): Vec4Expr = v * other.toExpr
    @annotation.targetName("divVecG")
    override def /(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"(${v.wgsl} / ${other.wgsl})")
    @annotation.targetName("divScalarG")
    override def /(scalar: FloatExpr): Vec4Expr =
      Vec4Expr(s"(${v.wgsl} / ${scalar.wgsl})")
    def /(scalar: Double): Vec4Expr = v / (scalar: FloatExpr)
    def /(other: Vec4): Vec4Expr = v / other.toExpr

    override def normalize: Vec4Expr = Vec4Expr(s"normalize(${v.wgsl})")
    override def abs: Vec4Expr = Vec4Expr(s"abs(${v.wgsl})")
    override def sign: Vec4Expr = Vec4Expr(s"sign(${v.wgsl})")
    override def floor: Vec4Expr = Vec4Expr(s"floor(${v.wgsl})")
    override def ceil: Vec4Expr = Vec4Expr(s"ceil(${v.wgsl})")
    override def round: Vec4Expr = Vec4Expr(s"round(${v.wgsl})")
    override def fract: Vec4Expr = Vec4Expr(s"fract(${v.wgsl})")
    override def exp: Vec4Expr = Vec4Expr(s"exp(${v.wgsl})")
    override def log: Vec4Expr = Vec4Expr(s"log(${v.wgsl})")
    override def log2: Vec4Expr = Vec4Expr(s"log2(${v.wgsl})")
    override def sqrt: Vec4Expr = Vec4Expr(s"sqrt(${v.wgsl})")
    override def inverseSqrt: Vec4Expr = Vec4Expr(s"inverseSqrt(${v.wgsl})")
    override def trunc: Vec4Expr = Vec4Expr(s"trunc(${v.wgsl})")
    override def exp2: Vec4Expr = Vec4Expr(s"exp2(${v.wgsl})")
    @annotation.targetName("powVecG")
    override def pow(e: Vec4Expr): Vec4Expr = Vec4Expr(
      s"pow(${v.wgsl}, ${e.wgsl})",
    )
    @annotation.targetName("powScalarG")
    override def pow(e: FloatExpr): Vec4Expr =
      Vec4Expr(s"pow(${v.wgsl}, vec4<f32>(${e.wgsl}))")
    def pow(scalar: Double): Vec4Expr = v.pow(scalar: FloatExpr)
    def pow(e: Vec4): Vec4Expr = v.pow(e.toExpr)
    override def min(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"min(${v.wgsl}, ${other.wgsl})")
    @annotation.targetName("minScalarG")
    def min(scalar: FloatExpr): Vec4Expr =
      Vec4Expr(s"min(${v.wgsl}, vec4<f32>(${scalar.wgsl}))")
    def min(scalar: Double): Vec4Expr = v.min(scalar: FloatExpr)
    def min(other: Vec4): Vec4Expr = v.min(other.toExpr)
    override def max(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"max(${v.wgsl}, ${other.wgsl})")
    @annotation.targetName("maxScalarG")
    def max(scalar: FloatExpr): Vec4Expr =
      Vec4Expr(s"max(${v.wgsl}, vec4<f32>(${scalar.wgsl}))")
    def max(scalar: Double): Vec4Expr = v.max(scalar: FloatExpr)
    def max(other: Vec4): Vec4Expr = v.max(other.toExpr)
    override def clamp(lo: FloatExpr, hi: FloatExpr): Vec4Expr =
      Vec4Expr(s"clamp(${v.wgsl}, ${lo.wgsl}, ${hi.wgsl})")
    def clamp(lo: Double, hi: Double): Vec4Expr =
      v.clamp(lo: FloatExpr, hi: FloatExpr)
    override def clamp01: Vec4Expr = Vec4Expr(s"saturate(${v.wgsl})")
    override def fit0111: Vec4Expr = Vec4Expr(s"(${v.wgsl} * 2.0 - 1.0)")
    override def fit1101: Vec4Expr = Vec4Expr(s"(${v.wgsl} * 0.5 + 0.5)")
    @annotation.targetName("mixVecG")
    override def mix(b: Vec4Expr, t: Vec4Expr): Vec4Expr =
      Vec4Expr(s"mix(${v.wgsl}, ${b.wgsl}, ${t.wgsl})")
    @annotation.targetName("mixScalarG")
    override def mix(b: Vec4Expr, t: FloatExpr): Vec4Expr =
      Vec4Expr(s"mix(${v.wgsl}, ${b.wgsl}, ${t.wgsl})")
    def mix(b: Vec4Expr, t: Double): Vec4Expr = v.mix(b, t: FloatExpr)
    def mix(b: Vec4Expr, t: Vec4): Vec4Expr = v.mix(b, t.toExpr)
    @annotation.targetName("mixCpuVecG")
    def mix(b: Vec4, t: Vec4Expr): Vec4Expr = v.mix(b.toExpr, t)
    @annotation.targetName("mixCpuScalarG")
    def mix(b: Vec4, t: FloatExpr): Vec4Expr = v.mix(b.toExpr, t)
    def mix(b: Vec4, t: Vec4): Vec4Expr = v.mix(b.toExpr, t.toExpr)
    def mix(b: Vec4, t: Double): Vec4Expr = v.mix(b.toExpr, t: FloatExpr)

    // `lerp` is an inline trait member delegating to `mix`; the trait supplies
    // only the two all-expr forms, so the remaining combinations are added here.
    def lerp(b: Vec4Expr, t: Double): Vec4Expr = v.mix(b, t: FloatExpr)
    def lerp(b: Vec4Expr, t: Vec4): Vec4Expr = v.mix(b, t.toExpr)
    @annotation.targetName("lerpCpuVecG")
    def lerp(b: Vec4, t: Vec4Expr): Vec4Expr = v.mix(b.toExpr, t)
    @annotation.targetName("lerpCpuScalarG")
    def lerp(b: Vec4, t: FloatExpr): Vec4Expr = v.mix(b.toExpr, t)
    def lerp(b: Vec4, t: Vec4): Vec4Expr = v.mix(b.toExpr, t.toExpr)
    def lerp(b: Vec4, t: Double): Vec4Expr = v.mix(b.toExpr, t: FloatExpr)
    @annotation.targetName("stepVecG")
    override def step(edge: Vec4Expr): Vec4Expr =
      Vec4Expr(s"step(${edge.wgsl}, ${v.wgsl})")
    @annotation.targetName("stepScalarG")
    override def step(edge: FloatExpr): Vec4Expr =
      Vec4Expr(s"step(${edge.wgsl}, ${v.wgsl})")
    def step(edge: Double): Vec4Expr = v.step(edge: FloatExpr)
    def step(edge: Vec4): Vec4Expr = v.step(edge.toExpr)
    @annotation.targetName("smoothstepVecG")
    override def smoothstep(edge0: Vec4Expr, edge1: Vec4Expr): Vec4Expr =
      Vec4Expr(s"smoothstep(${edge0.wgsl}, ${edge1.wgsl}, ${v.wgsl})")
    @annotation.targetName("smoothstepScalarG")
    override def smoothstep(edge0: FloatExpr, edge1: FloatExpr): Vec4Expr =
      Vec4Expr(
        s"smoothstep(vec4<f32>(${edge0.wgsl}), vec4<f32>(${edge1.wgsl}), ${v.wgsl})",
      )
    def smoothstep(edge0: Double, edge1: Double): Vec4Expr =
      v.smoothstep(edge0: FloatExpr, edge1: FloatExpr)
    // Both edges must be the same kind — a scalar edge paired with a vector one
    // is a type error in WGSL, so those combinations are deliberately absent.
    def smoothstep(edge0: Vec4, edge1: Vec4): Vec4Expr =
      v.smoothstep(edge0.toExpr, edge1.toExpr)
    def smoothstep(edge0: Vec4, edge1: Vec4Expr): Vec4Expr =
      v.smoothstep(edge0.toExpr, edge1)
    def smoothstep(edge0: Vec4Expr, edge1: Vec4): Vec4Expr =
      v.smoothstep(edge0, edge1.toExpr)
    def smoothstep(edge0: Double, edge1: FloatExpr): Vec4Expr =
      v.smoothstep(edge0: FloatExpr, edge1)
    def smoothstep(edge0: FloatExpr, edge1: Double): Vec4Expr =
      v.smoothstep(edge0, edge1: FloatExpr)
    @annotation.targetName("ltVecG")
    override def <(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"(1.0 - step(${other.wgsl}, ${v.wgsl}))")
    @annotation.targetName("ltScalarG")
    def <(scalar: FloatExpr): Vec4Expr = v < vec4(scalar)
    def <(scalar: Double): Vec4Expr = v < (scalar: FloatExpr)
    def <(other: Vec4): Vec4Expr = v < other.toExpr
    @annotation.targetName("lteVecG")
    override def <=(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"step(${v.wgsl}, ${other.wgsl})")
    @annotation.targetName("lteScalarG")
    def <=(scalar: FloatExpr): Vec4Expr = v <= vec4(scalar)
    def <=(scalar: Double): Vec4Expr = v <= (scalar: FloatExpr)
    def <=(other: Vec4): Vec4Expr = v <= other.toExpr
    @annotation.targetName("gtVecG")
    override def >(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"(1.0 - step(${v.wgsl}, ${other.wgsl}))")
    @annotation.targetName("gtScalarG")
    def >(scalar: FloatExpr): Vec4Expr = v > vec4(scalar)
    def >(scalar: Double): Vec4Expr = v > (scalar: FloatExpr)
    def >(other: Vec4): Vec4Expr = v > other.toExpr
    @annotation.targetName("gteVecG")
    override def >=(other: Vec4Expr): Vec4Expr =
      Vec4Expr(s"step(${other.wgsl}, ${v.wgsl})")
    @annotation.targetName("gteScalarG")
    def >=(scalar: FloatExpr): Vec4Expr = v >= vec4(scalar)
    def >=(scalar: Double): Vec4Expr = v >= (scalar: FloatExpr)
    def >=(other: Vec4): Vec4Expr = v >= other.toExpr

    override def reflect(n: Vec4Expr): Vec4Expr =
      Vec4Expr(s"reflect(${v.wgsl}, ${n.wgsl})")
    def reflect(n: Vec4): Vec4Expr = v.reflect(n.toExpr)
    override def refract(n: Vec4Expr, eta: FloatExpr): Vec4Expr =
      Vec4Expr(s"refract(${v.wgsl}, ${n.wgsl}, ${eta.wgsl})")
    def refract(n: Vec4Expr, eta: Double): Vec4Expr =
      v.refract(n, eta: FloatExpr)
    def refract(n: Vec4, eta: FloatExpr): Vec4Expr = v.refract(n.toExpr, eta)
    def refract(n: Vec4, eta: Double): Vec4Expr =
      v.refract(n.toExpr, eta: FloatExpr)

// ---------------------------------------------------------------------------
// Mat2
// ---------------------------------------------------------------------------

given Mat2BaseG[FloatExpr, Mat2Expr] =
  new Mat2BaseG[FloatExpr, Mat2Expr]:
    extension (m: Mat2Expr)
      def m00: FloatExpr = FloatExpr(s"${m.wgsl}[0][0]")
      def m01: FloatExpr = FloatExpr(s"${m.wgsl}[0][1]")
      def m10: FloatExpr = FloatExpr(s"${m.wgsl}[1][0]")
      def m11: FloatExpr = FloatExpr(s"${m.wgsl}[1][1]")
      def determinant: FloatExpr =
        FloatExpr(s"determinant(${m.wgsl})")

given Mat2ImmutableOpsG[FloatExpr, Mat2Expr]:
  def create(
      m00: FloatExpr,
      m01: FloatExpr,
      m10: FloatExpr,
      m11: FloatExpr,
  ): Mat2Expr =
    Mat2Expr(s"mat2x2<f32>(${m00.wgsl}, ${m01.wgsl}, ${m10.wgsl}, ${m11.wgsl})")

  extension (m: Mat2Expr)(using Mat2BaseG[FloatExpr, Mat2Expr])
    @annotation.targetName("matMulG")
    override def *(other: Mat2Expr): Mat2Expr =
      Mat2Expr(s"(${m.wgsl} * ${other.wgsl})")
    @annotation.targetName("vecMulG")
    override def *[Vec](v: Vec)(using
        Vec2BaseG[FloatExpr, Vec],
        Vec2ImmutableOpsG[FloatExpr, Vec],
    ): Vec =
      Vec2Expr(s"(${m.wgsl} * ${v.asInstanceOf[Expr].wgsl})").asInstanceOf[Vec]
    // CPU operands. The generic `*[Vec]` above cannot serve these: it demands
    // `Vec2BaseG[FloatExpr, Vec]` evidence, and a CPU `Vec2` only has
    // `Vec2Base[Vec2]` (i.e. `Vec2BaseG[Double, Vec2]`).
    def *(v: Vec2): Vec2Expr =
      Vec2Expr(s"(${m.wgsl} * ${v.toExpr.wgsl})")
    def *(other: Mat2): Mat2Expr =
      Mat2Expr(s"(${m.wgsl} * ${other.toExpr.wgsl})")
    def transpose: Mat2Expr = Mat2Expr(s"transpose(${m.wgsl})")

// ---------------------------------------------------------------------------
// Mat3
// ---------------------------------------------------------------------------

given Mat3BaseG[FloatExpr, Mat3Expr] =
  new Mat3BaseG[FloatExpr, Mat3Expr]:
    extension (m: Mat3Expr)
      def m00: FloatExpr = FloatExpr(s"${m.wgsl}[0][0]")
      def m01: FloatExpr = FloatExpr(s"${m.wgsl}[0][1]")
      def m02: FloatExpr = FloatExpr(s"${m.wgsl}[0][2]")
      def m10: FloatExpr = FloatExpr(s"${m.wgsl}[1][0]")
      def m11: FloatExpr = FloatExpr(s"${m.wgsl}[1][1]")
      def m12: FloatExpr = FloatExpr(s"${m.wgsl}[1][2]")
      def m20: FloatExpr = FloatExpr(s"${m.wgsl}[2][0]")
      def m21: FloatExpr = FloatExpr(s"${m.wgsl}[2][1]")
      def m22: FloatExpr = FloatExpr(s"${m.wgsl}[2][2]")
      def determinant: FloatExpr =
        FloatExpr(s"determinant(${m.wgsl})")

given Mat3ImmutableOpsG[FloatExpr, Mat3Expr]:
  def create(
      m00: FloatExpr,
      m01: FloatExpr,
      m02: FloatExpr,
      m10: FloatExpr,
      m11: FloatExpr,
      m12: FloatExpr,
      m20: FloatExpr,
      m21: FloatExpr,
      m22: FloatExpr,
  ): Mat3Expr =
    Mat3Expr(
      s"mat3x3<f32>(${m00.wgsl}, ${m01.wgsl}, ${m02.wgsl}, ${m10.wgsl}, ${m11.wgsl}, ${m12.wgsl}, ${m20.wgsl}, ${m21.wgsl}, ${m22.wgsl})",
    )

  extension (m: Mat3Expr)(using Mat3BaseG[FloatExpr, Mat3Expr])
    @annotation.targetName("matMulG")
    override def *(other: Mat3Expr): Mat3Expr =
      Mat3Expr(s"(${m.wgsl} * ${other.wgsl})")
    @annotation.targetName("vecMulG")
    override def *[Vec](v: Vec)(using
        Vec3BaseG[FloatExpr, Vec],
        Vec3ImmutableOpsG[FloatExpr, Vec],
    ): Vec =
      Vec3Expr(s"(${m.wgsl} * ${v.asInstanceOf[Expr].wgsl})").asInstanceOf[Vec]
    // CPU operands — see the note on the Mat2 block above.
    def *(v: Vec3): Vec3Expr =
      Vec3Expr(s"(${m.wgsl} * ${v.toExpr.wgsl})")
    def *(other: Mat3): Mat3Expr =
      Mat3Expr(s"(${m.wgsl} * ${other.toExpr.wgsl})")
    def transpose: Mat3Expr = Mat3Expr(s"transpose(${m.wgsl})")

// ---------------------------------------------------------------------------
// Mat4
// ---------------------------------------------------------------------------

given Mat4BaseG[FloatExpr, Mat4Expr] =
  new Mat4BaseG[FloatExpr, Mat4Expr]:
    extension (m: Mat4Expr)
      def m00: FloatExpr = FloatExpr(s"${m.wgsl}[0][0]")
      def m01: FloatExpr = FloatExpr(s"${m.wgsl}[0][1]")
      def m02: FloatExpr = FloatExpr(s"${m.wgsl}[0][2]")
      def m03: FloatExpr = FloatExpr(s"${m.wgsl}[0][3]")
      def m10: FloatExpr = FloatExpr(s"${m.wgsl}[1][0]")
      def m11: FloatExpr = FloatExpr(s"${m.wgsl}[1][1]")
      def m12: FloatExpr = FloatExpr(s"${m.wgsl}[1][2]")
      def m13: FloatExpr = FloatExpr(s"${m.wgsl}[1][3]")
      def m20: FloatExpr = FloatExpr(s"${m.wgsl}[2][0]")
      def m21: FloatExpr = FloatExpr(s"${m.wgsl}[2][1]")
      def m22: FloatExpr = FloatExpr(s"${m.wgsl}[2][2]")
      def m23: FloatExpr = FloatExpr(s"${m.wgsl}[2][3]")
      def m30: FloatExpr = FloatExpr(s"${m.wgsl}[3][0]")
      def m31: FloatExpr = FloatExpr(s"${m.wgsl}[3][1]")
      def m32: FloatExpr = FloatExpr(s"${m.wgsl}[3][2]")
      def m33: FloatExpr = FloatExpr(s"${m.wgsl}[3][3]")
      def determinant: FloatExpr =
        FloatExpr(s"determinant(${m.wgsl})")

// format: off
given Mat4ImmutableOpsG[FloatExpr, Mat4Expr]:
  def create(
      m00: FloatExpr, m01: FloatExpr, m02: FloatExpr, m03: FloatExpr,
      m10: FloatExpr, m11: FloatExpr, m12: FloatExpr, m13: FloatExpr,
      m20: FloatExpr, m21: FloatExpr, m22: FloatExpr, m23: FloatExpr,
      m30: FloatExpr, m31: FloatExpr, m32: FloatExpr, m33: FloatExpr,
  ): Mat4Expr =
    Mat4Expr(s"mat4x4<f32>(${m00.wgsl}, ${m01.wgsl}, ${m02.wgsl}, ${m03.wgsl}, ${m10.wgsl}, ${m11.wgsl}, ${m12.wgsl}, ${m13.wgsl}, ${m20.wgsl}, ${m21.wgsl}, ${m22.wgsl}, ${m23.wgsl}, ${m30.wgsl}, ${m31.wgsl}, ${m32.wgsl}, ${m33.wgsl})")
  // format: on

  extension (m: Mat4Expr)(using Mat4BaseG[FloatExpr, Mat4Expr])
    @annotation.targetName("matMulG")
    override def *(other: Mat4Expr): Mat4Expr =
      Mat4Expr(s"(${m.wgsl} * ${other.wgsl})")
    @annotation.targetName("vecMulG")
    override def *[Vec](v: Vec)(using
        Vec4BaseG[FloatExpr, Vec],
        Vec4ImmutableOpsG[FloatExpr, Vec],
    ): Vec =
      Vec4Expr(s"(${m.wgsl} * ${v.asInstanceOf[Expr].wgsl})").asInstanceOf[Vec]
    // CPU operands — see the note on the Mat2 block above.
    def *(v: Vec4): Vec4Expr =
      Vec4Expr(s"(${m.wgsl} * ${v.toExpr.wgsl})")
    def *(other: Mat4): Mat4Expr =
      Mat4Expr(s"(${m.wgsl} * ${other.toExpr.wgsl})")
    def transpose: Mat4Expr = Mat4Expr(s"transpose(${m.wgsl})")

// ---------------------------------------------------------------------------
// Swizzles — consecutive sub-vector splits + full-arity reverse.
// ---------------------------------------------------------------------------

extension (v: Vec2Expr) def yx: Vec2Expr = Vec2Expr(s"${v.wgsl}.yx")

extension (v: Vec3Expr)
  @annotation.targetName("vec3_xy")
  def xy: Vec2Expr = Vec2Expr(s"${v.wgsl}.xy")
  @annotation.targetName("vec3_xz")
  def xz: Vec2Expr = Vec2Expr(s"${v.wgsl}.xz")
  @annotation.targetName("vec3_yz")
  def yz: Vec2Expr = Vec2Expr(s"${v.wgsl}.yz")
  def zyx: Vec3Expr = Vec3Expr(s"${v.wgsl}.zyx")
  @annotation.targetName("vec3_rg")
  inline def rg: Vec2Expr = v.xy
  @annotation.targetName("vec3_gb")
  inline def gb: Vec2Expr = v.yz
  inline def bgr: Vec3Expr = v.zyx

extension (v: Vec4Expr)
  @annotation.targetName("vec4_xy")
  def xy: Vec2Expr = Vec2Expr(s"${v.wgsl}.xy")
  @annotation.targetName("vec4_xz")
  def xz: Vec2Expr = Vec2Expr(s"${v.wgsl}.xz")
  @annotation.targetName("vec4_yz")
  def yz: Vec2Expr = Vec2Expr(s"${v.wgsl}.yz")
  def zw: Vec2Expr = Vec2Expr(s"${v.wgsl}.zw")
  def xyz: Vec3Expr = Vec3Expr(s"${v.wgsl}.xyz")
  def yzw: Vec3Expr = Vec3Expr(s"${v.wgsl}.yzw")
  def wzyx: Vec4Expr = Vec4Expr(s"${v.wgsl}.wzyx")
  @annotation.targetName("vec4_rg")
  inline def rg: Vec2Expr = v.xy
  @annotation.targetName("vec4_gb")
  inline def gb: Vec2Expr = v.yz
  inline def ba: Vec2Expr = v.zw
  inline def rgb: Vec3Expr = v.xyz
  inline def gba: Vec3Expr = v.yzw
  inline def abgr: Vec4Expr = v.wzyx

// ---------------------------------------------------------------------------
// Vector constructors (lowercase, matching WGSL syntax)
// ---------------------------------------------------------------------------

/** GPU `vec2<f32>` constructor: `vec2(x, y)` or `vec2(scalar)` (broadcast).
  * Lowercase to match WGSL; the CPU-side counterpart is `Vec2(...)`.
  */
object vec2:
  def apply(x: FloatExpr, y: FloatExpr): Vec2Expr =
    Vec2Expr(s"vec2<f32>(${x.wgsl}, ${y.wgsl})")
  def apply(scalar: FloatExpr): Vec2Expr = Vec2Expr(
    s"vec2<f32>(${scalar.wgsl})",
  )

  /** Float conversion of an unsigned int vec — e.g. `vec2(tex.dimensions)` to
    * do UV→texel math against a texture's size.
    */
  @annotation.targetName("vec2FromUVec2")
  def apply(v: UVec2Expr): Vec2Expr = Vec2Expr(s"vec2<f32>(${v.wgsl})")

  /** Lift a CPU [[Vec2]] into the shader — `vec2(someVec2)`. Narrow a wider CPU
    * vector with a swizzle first (`vec2(v3.xy)`, `vec2(v4.zw)`) so the
    * discarded components stay visible at the call site.
    */
  def apply(v: Vec2): Vec2Expr = v.toExpr

  /** Literal broadcast. Required explicitly: the `Vec2` overload above makes
    * this a same-arity overload set, and Scala will not apply the
    * `Conversion[Double, FloatExpr]` through one (see the `NumOps` note above).
    */
  def apply(scalar: Double): Vec2Expr = apply(scalar: FloatExpr)

/** GPU `vec3<f32>` constructor: `vec3(x, y, z)`, `vec3(xy, z)`, `vec3(x, yz)`,
  * or `vec3(scalar)`.
  */
object vec3:
  def apply(x: FloatExpr, y: FloatExpr, z: FloatExpr): Vec3Expr =
    Vec3Expr(s"vec3<f32>(${x.wgsl}, ${y.wgsl}, ${z.wgsl})")
  def apply(scalar: FloatExpr): Vec3Expr = Vec3Expr(
    s"vec3<f32>(${scalar.wgsl})",
  )
  def apply(xy: Vec2Expr, z: FloatExpr): Vec3Expr =
    Vec3Expr(s"vec3<f32>(${xy.wgsl}, ${z.wgsl})")
  @annotation.targetName("vec3FromXYz")
  def apply(x: FloatExpr, yz: Vec2Expr): Vec3Expr =
    Vec3Expr(s"vec3<f32>(${x.wgsl}, ${yz.wgsl})")

  /** Lift a CPU [[Vec3]] into the shader — `vec3(CeilTint)`. Useful in operator
    * receiver position, where implicit conversion does not fire:
    * `vec3(CeilTint) * noise`. Narrow a [[Vec4]] with a swizzle first
    * (`vec3(tint.rgb)`, `vec3(v4.xyz)`).
    */
  def apply(v: Vec3): Vec3Expr = v.toExpr

  /** Literal broadcast — see the note on `vec2.apply(scalar: Double)`. */
  def apply(scalar: Double): Vec3Expr = apply(scalar: FloatExpr)

/** GPU `vec4<f32>` constructor: from scalars and shorter vectors in any split,
  * such as `vec4(x, y, z, w)`, `vec4(xyz, w)`, `vec4(xy, zw)` or
  * `vec4(x, y, zw)`, or `vec4(scalar)`. Common for colors: `vec4(rgb, 1.0)`.
  */
object vec4:
  def apply(x: FloatExpr, y: FloatExpr, z: FloatExpr, w: FloatExpr): Vec4Expr =
    Vec4Expr(s"vec4<f32>(${x.wgsl}, ${y.wgsl}, ${z.wgsl}, ${w.wgsl})")
  def apply(xyz: Vec3Expr, w: FloatExpr): Vec4Expr =
    Vec4Expr(s"vec4<f32>(${xyz.wgsl}, ${w.wgsl})")
  def apply(xy: Vec2Expr, z: FloatExpr, w: FloatExpr): Vec4Expr =
    Vec4Expr(s"vec4<f32>(${xy.wgsl}, ${z.wgsl}, ${w.wgsl})")
  @annotation.targetName("vec4FromXYzw")
  def apply(x: FloatExpr, yzw: Vec3Expr): Vec4Expr =
    Vec4Expr(s"vec4<f32>(${x.wgsl}, ${yzw.wgsl})")
  @annotation.targetName("vec4FromXyZw")
  def apply(xy: Vec2Expr, zw: Vec2Expr): Vec4Expr =
    Vec4Expr(s"vec4<f32>(${xy.wgsl}, ${zw.wgsl})")
  @annotation.targetName("vec4FromXYzW")
  def apply(x: FloatExpr, yz: Vec2Expr, w: FloatExpr): Vec4Expr =
    Vec4Expr(s"vec4<f32>(${x.wgsl}, ${yz.wgsl}, ${w.wgsl})")
  @annotation.targetName("vec4FromXYZw")
  def apply(x: FloatExpr, y: FloatExpr, zw: Vec2Expr): Vec4Expr =
    Vec4Expr(s"vec4<f32>(${x.wgsl}, ${y.wgsl}, ${zw.wgsl})")
  def apply(scalar: FloatExpr): Vec4Expr = Vec4Expr(
    s"vec4<f32>(${scalar.wgsl})",
  )

  /** Lift a CPU [[Vec4]] into the shader — `vec4(wallColor)`. */
  def apply(v: Vec4): Vec4Expr = v.toExpr

  /** Literal broadcast — see the note on `vec2.apply(scalar: Double)`. */
  def apply(scalar: Double): Vec4Expr = apply(scalar: FloatExpr)
