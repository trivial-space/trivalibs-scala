package trivalibs.graphics.shader.dsl

import trivalibs.graphics.math.cpu.*
import trivalibs.graphics.math.gpu.*
import trivalibs.graphics.shader.WGSLType
import trivalibs.utils.js.Arr
import trivalibs.utils.js.Dict
import trivalibs.utils.js.has
import trivalibs.utils.js.set

import scala.NamedTuple.AnyNamedTuple
import scala.compiletime.*

// ---------------------------------------------------------------------------
// WgslFnData — runtime carrier (zero Scala boxing)
// ---------------------------------------------------------------------------

final class WgslFnData(
    val name: String,
    val src: String,
    val deps: Arr[WgslFnData] = Arr(),
)

// ---------------------------------------------------------------------------
// FnRegistry — collects WgslFns called inside a scope (a Program body or a
// WgslFn.dsl body). The currently-active registry lives in a module-level
// `var` (safe on single-threaded Scala.js). Program.vert/frag,
// LayerProgram.frag, and WgslFn.dsl save+set+restore it around their body
// execution; the per-arity `apply` extensions report into it via
// FnRegistry.trackUse. Calls outside any scope are a no-op (no error) so that
// helper functions which build bodies as plain lambdas continue to compose.
// ---------------------------------------------------------------------------

class FnRegistry:
  private val seen = Dict[Boolean]()
  private val collected = Arr[WgslFnData]()
  def use(d: WgslFnData): Unit =
    if !seen.has(d.name) then
      seen.set(d.name, true)
      d.deps.foreach(use)
      collected.push(d)
  def items: Arr[WgslFnData] = collected

object FnRegistry:
  // Ambient active registry. Single-threaded JS → no synchronization needed.
  private var active: FnRegistry | Null = null

  def trackUse(d: WgslFnData): Unit =
    val r = active
    if r != null then r.use(d)

  /** Run `body` with `reg` installed as the active registry, restoring the
    * previous one (typically null) on exit. Used by Program.vert/frag,
    * LayerProgram.frag, and WgslFn.dsl to scope auto-registration.
    */
  inline def withActive[T](reg: FnRegistry)(body: => T): T =
    val prev = active
    active = reg
    try body
    finally active = prev

// ---------------------------------------------------------------------------
// WgslFn[P, R] — typed opaque wrapper
//
// P = named tuple of parameter types, e.g. (v: Vec2, angle: Float)
// R = return type, e.g. Vec2 (or Unit for void)
// ---------------------------------------------------------------------------

opaque type WgslFn[P, R] = WgslFnData

object WgslFn:

  // -------------------------------------------------------------------------
  // Raw WGSL body constructor
  // -------------------------------------------------------------------------

  /** Define a WGSL function with a raw string body.
    *
    * Example:
    * {{{
    * val rotate: WgslFn[(v: Vec2, angle: Float), Vec2] =
    *   WgslFn.raw("rotate"):
    *     "return vec2<f32>(v.x * cos(angle) - v.y * sin(angle), ...);"
    * }}}
    */
  inline def raw[P, R](name: String)(body: String): WgslFn[P, R] =
    val paramList = buildParamList[P]
    val retType = wgslReturnType[R]
    val src = s"fn $name($paramList) -> $retType {\n$body\n}"
    WgslFnData(name, src)

  /** Build a WgslFn from a pre-built full WGSL source string. Use when the
    * source includes struct declarations or helper functions that cannot be
    * expressed as individual WgslFns (e.g. psrdnoise's `NG2` struct return).
    * The caller must ensure `src` contains a function named `name` whose
    * parameter types and return type match `P` and `R`.
    */
  def fromSrc[P, R](name: String)(src: String): WgslFn[P, R] =
    WgslFnData(name, src)

  // -------------------------------------------------------------------------
  // DSL body constructor
  // -------------------------------------------------------------------------

  /** Define a WGSL function using the Scala shader DSL.
    *
    * Example:
    * {{{
    * val rotate: WgslFn[(v: Vec2, angle: Float), Vec2] =
    *   WgslFn.dsl("rotate"): (p, ret) =>
    *     ret(vec2(
    *       p.v.x * p.angle.cos - p.v.y * p.angle.sin,
    *       p.v.x * p.angle.sin + p.v.y * p.angle.cos,
    *     ))
    * }}}
    */
  inline def dsl[P, R](name: String)(
      body: (
          TypedExprAccessor[NamedTuple.Map[P & AnyNamedTuple, ToExpr]],
          ReturnEmitter[R],
      ) => Block,
  ): WgslFn[P, R] =
    val p = TypedExprAccessor[NamedTuple.Map[P & AnyNamedTuple, ToExpr]]("")
    val ret = ReturnEmitter[R]()
    val reg = FnRegistry()
    val block = FnRegistry.withActive(reg)(body(p, ret))
    val paramList = buildParamList[P]
    val retType = wgslReturnType[R]
    val src = s"fn $name($paramList) -> $retType {\n${Block.unwrap(block)}\n}"
    WgslFnData(name, src, reg.items)

  // -------------------------------------------------------------------------
  // Internal: compile-time param list + return type
  // -------------------------------------------------------------------------

  // The parameter list is built as one straight chain of string concatenations
  // over compile-time names and the `WGSLType` givens' constant `wgslName`s —
  // no array, loop or join — so the Scala.js optimizer folds it into a single
  // string literal per `WgslFn`, instead of emitting builder code at every
  // definition site.
  private inline def buildParamList[P]: String =
    inline erasedValue[P] match
      case _: EmptyTuple    => ""
      case _: AnyNamedTuple =>
        namedParams[
          NamedTuple.Names[P & AnyNamedTuple],
          NamedTuple.DropNames[P & AnyNamedTuple],
        ]("")
      case _: Tuple => positionalParams[P & Tuple](0, "")

  private inline def namedParams[N <: Tuple, T <: Tuple](
      inline sep: String,
  ): String =
    inline erasedValue[N] match
      case _: EmptyTuple => ""
      case _: (n *: ns)  =>
        inline erasedValue[T] match
          case _: (t *: ts) =>
            sep + constValue[n].asInstanceOf[String] + ": " +
              summonInline[WGSLType[t]].wgslName + namedParams[ns, ts](", ")

  private inline def positionalParams[T <: Tuple](
      inline i: Int,
      inline sep: String,
  ): String =
    inline erasedValue[T] match
      case _: EmptyTuple => ""
      case _: (t *: ts)  =>
        sep + "p" + i + ": " + summonInline[WGSLType[t]].wgslName +
          positionalParams[ts](i + 1, ", ")

  inline def wgslReturnType[R]: String =
    inline erasedValue[R] match
      case _: Unit => "void"
      case _       => summonInline[WGSLType[R]].wgslName

  inline def callExpr[R](s: String): ToExpr[R] =
    inline erasedValue[R] match
      case _: Float   => FloatExpr(s).asInstanceOf[ToExpr[R]]
      case _: Double  => FloatExpr(s).asInstanceOf[ToExpr[R]]
      case _: Int     => IntExpr(s).asInstanceOf[ToExpr[R]]
      case _: UInt    => UIntExpr(s).asInstanceOf[ToExpr[R]]
      case _: Vec2    => Vec2Expr(s).asInstanceOf[ToExpr[R]]
      case _: Vec3    => Vec3Expr(s).asInstanceOf[ToExpr[R]]
      case _: Vec4    => Vec4Expr(s).asInstanceOf[ToExpr[R]]
      case _: IVec2   => IVec2Expr(s).asInstanceOf[ToExpr[R]]
      case _: IVec3   => IVec3Expr(s).asInstanceOf[ToExpr[R]]
      case _: IVec4   => IVec4Expr(s).asInstanceOf[ToExpr[R]]
      case _: UVec2   => UVec2Expr(s).asInstanceOf[ToExpr[R]]
      case _: UVec3   => UVec3Expr(s).asInstanceOf[ToExpr[R]]
      case _: UVec4   => UVec4Expr(s).asInstanceOf[ToExpr[R]]
      case _: Mat2    => Mat2Expr(s).asInstanceOf[ToExpr[R]]
      case _: Mat3    => Mat3Expr(s).asInstanceOf[ToExpr[R]]
      case _: Mat4    => Mat4Expr(s).asInstanceOf[ToExpr[R]]
      case _: Boolean => BoolExpr(s).asInstanceOf[ToExpr[R]]

  // Inside the companion, WgslFn[P,R] is transparent (= WgslFnData),
  // so we can access .name and .src directly.
  private[dsl] def nameOf[P, R](fn: WgslFn[P, R]): String = fn.name
  private[dsl] def srcOf[P, R](fn: WgslFn[P, R]): String = fn.src

  // -------------------------------------------------------------------------
  // Dependency declaration — withDeps chains deps onto a WgslFn so that
  // Program.fn / LayerProgram.fn registers them automatically before self.
  // -------------------------------------------------------------------------

  // Implicit coercion: any WgslFn[P,R] → WgslFnData.
  // Inside the companion WgslFn[P,R] is transparent (= WgslFnData), so identity
  // is valid. The given lives in implicit scope (companion of WgslFn) and is
  // found automatically at call sites without explicit import.
  given [P, R]: Conversion[WgslFn[P, R], WgslFnData] = identity

  extension [P, R](fn: WgslFn[P, R])
    // One overload per arity, because Scala varargs link collection wrappers.
    def withDeps(a: WgslFnData): WgslFn[P, R] =
      fn.withDepList(Arr(a))
    def withDeps(a: WgslFnData, b: WgslFnData): WgslFn[P, R] =
      fn.withDepList(Arr(a, b))
    def withDeps(a: WgslFnData, b: WgslFnData, c: WgslFnData): WgslFn[P, R] =
      fn.withDepList(Arr(a, b, c))
    def withDeps(
        a: WgslFnData,
        b: WgslFnData,
        c: WgslFnData,
        d: WgslFnData,
    ): WgslFn[P, R] =
      fn.withDepList(Arr(a, b, c, d))
    def withDeps(
        a: WgslFnData,
        b: WgslFnData,
        c: WgslFnData,
        d: WgslFnData,
        e: WgslFnData,
    ): WgslFn[P, R] =
      fn.withDepList(Arr(a, b, c, d, e))
    def withDeps(
        a: WgslFnData,
        b: WgslFnData,
        c: WgslFnData,
        d: WgslFnData,
        e: WgslFnData,
        f: WgslFnData,
    ): WgslFn[P, R] =
      fn.withDepList(Arr(a, b, c, d, e, f))

    /** `withDeps` for a list, or for more functions than it takes. */
    def withDepList(ds: Arr[WgslFnData]): WgslFn[P, R] =
      val seen = Dict[Boolean]()
      val merged = Arr[WgslFnData]()
      var i = 0
      while i < fn.deps.length do
        val d = fn.deps(i)
        if !seen.has(d.name) then
          seen.set(d.name, true)
          merged.push(d)
        i += 1
      i = 0
      while i < ds.length do
        val d = ds(i)
        if !seen.has(d.name) then
          seen.set(d.name, true)
          merged.push(d)
        i += 1
      WgslFnData(fn.name, fn.src, merged)

  // -------------------------------------------------------------------------
  // Non-inline call builders — the `apply` extensions below stay inline only
  // for the typed `ToExpr[R]` result and delegate the dep registration and
  // string building here, so a call site costs one small call instead of the
  // whole builder inlined.
  // -------------------------------------------------------------------------

  /** Registers `fn` with the active program and returns the WGSL call text.
    * Internal plumbing of the `apply` extensions.
    */
  def call(fn: WgslFnData, a1: Any): String =
    FnRegistry.trackUse(fn)
    fn.name + "(" + a1 + ")"

  def call(fn: WgslFnData, a1: Any, a2: Any): String =
    FnRegistry.trackUse(fn)
    fn.name + "(" + a1 + ", " + a2 + ")"

  def call(fn: WgslFnData, a1: Any, a2: Any, a3: Any): String =
    FnRegistry.trackUse(fn)
    fn.name + "(" + a1 + ", " + a2 + ", " + a3 + ")"

  def call(fn: WgslFnData, a1: Any, a2: Any, a3: Any, a4: Any): String =
    FnRegistry.trackUse(fn)
    fn.name + "(" + a1 + ", " + a2 + ", " + a3 + ", " + a4 + ")"

  def call(fn: WgslFnData, a1: Any, a2: Any, a3: Any, a4: Any, a5: Any): String =
    FnRegistry.trackUse(fn)
    fn.name + "(" + a1 + ", " + a2 + ", " + a3 + ", " + a4 + ", " + a5 + ")"

  def call(
      fn: WgslFnData,
      a1: Any,
      a2: Any,
      a3: Any,
      a4: Any,
      a5: Any,
      a6: Any,
  ): String =
    FnRegistry.trackUse(fn)
    fn.name + "(" + a1 + ", " + a2 + ", " + a3 + ", " + a4 + ", " + a5 + ", " +
      a6 + ")"

  def call(
      fn: WgslFnData,
      a1: Any,
      a2: Any,
      a3: Any,
      a4: Any,
      a5: Any,
      a6: Any,
      a7: Any,
  ): String =
    FnRegistry.trackUse(fn)
    fn.name + "(" + a1 + ", " + a2 + ", " + a3 + ", " + a4 + ", " + a5 + ", " +
      a6 + ", " + a7 + ")"

  def call(
      fn: WgslFnData,
      a1: Any,
      a2: Any,
      a3: Any,
      a4: Any,
      a5: Any,
      a6: Any,
      a7: Any,
      a8: Any,
  ): String =
    FnRegistry.trackUse(fn)
    fn.name + "(" + a1 + ", " + a2 + ", " + a3 + ", " + a4 + ", " + a5 + ", " +
      a6 + ", " + a7 + ", " + a8 + ")"

  // -------------------------------------------------------------------------
  // apply extensions — per-arity, enabling myFn(arg1, arg2) call syntax
  //
  // Defined inside the companion so they are in the opaque type's implicit
  // scope and resolved automatically at call sites without explicit import.
  // -------------------------------------------------------------------------

  // Arity 1 — unnamed
  extension [N1, R](fn: WgslFn[N1 *: EmptyTuple, R])
    inline def apply(a1: ToExpr[N1]): ToExpr[R] =
      callExpr[R](call(fn, a1))

  // Arity 1 — named tuple
  extension [K1 <: String, N1, R](
      fn: WgslFn[NamedTuple.NamedTuple[K1 *: EmptyTuple, N1 *: EmptyTuple], R]
  )
    inline def apply(a1: ToExpr[N1]): ToExpr[R] =
      callExpr[R](call(fn, a1))

  // Arity 2 — unnamed
  extension [N1, N2, R](fn: WgslFn[N1 *: N2 *: EmptyTuple, R])
    inline def apply(a1: ToExpr[N1], a2: ToExpr[N2]): ToExpr[R] =
      callExpr[R](call(fn, a1, a2))

  // Arity 2 — named tuple
  extension [K1 <: String, K2 <: String, N1, N2, R](
      fn: WgslFn[
        NamedTuple.NamedTuple[K1 *: K2 *: EmptyTuple, N1 *: N2 *: EmptyTuple],
        R,
      ]
  )
    inline def apply(a1: ToExpr[N1], a2: ToExpr[N2]): ToExpr[R] =
      callExpr[R](call(fn, a1, a2))

  // Arity 3 — unnamed
  extension [N1, N2, N3, R](fn: WgslFn[N1 *: N2 *: N3 *: EmptyTuple, R])
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3))

  // Arity 3 — named tuple
  extension [K1 <: String, K2 <: String, K3 <: String, N1, N2, N3, R](
      fn: WgslFn[NamedTuple.NamedTuple[
        K1 *: K2 *: K3 *: EmptyTuple,
        N1 *: N2 *: N3 *: EmptyTuple,
      ], R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3))

  // Arity 4 — unnamed
  extension [N1, N2, N3, N4, R](
      fn: WgslFn[N1 *: N2 *: N3 *: N4 *: EmptyTuple, R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4))

  // Arity 4 — named tuple
  extension [
      K1 <: String,
      K2 <: String,
      K3 <: String,
      K4 <: String,
      N1,
      N2,
      N3,
      N4,
      R,
  ](
      fn: WgslFn[NamedTuple.NamedTuple[
        K1 *: K2 *: K3 *: K4 *: EmptyTuple,
        N1 *: N2 *: N3 *: N4 *: EmptyTuple,
      ], R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4))

  // Arity 5 — unnamed
  extension [N1, N2, N3, N4, N5, R](
      fn: WgslFn[N1 *: N2 *: N3 *: N4 *: N5 *: EmptyTuple, R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
        a5: ToExpr[N5],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4, a5))

  // Arity 5 — named tuple
  extension [
      K1 <: String,
      K2 <: String,
      K3 <: String,
      K4 <: String,
      K5 <: String,
      N1,
      N2,
      N3,
      N4,
      N5,
      R,
  ](
      fn: WgslFn[NamedTuple.NamedTuple[
        K1 *: K2 *: K3 *: K4 *: K5 *: EmptyTuple,
        N1 *: N2 *: N3 *: N4 *: N5 *: EmptyTuple,
      ], R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
        a5: ToExpr[N5],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4, a5))

  // Arity 6 — unnamed
  extension [N1, N2, N3, N4, N5, N6, R](
      fn: WgslFn[N1 *: N2 *: N3 *: N4 *: N5 *: N6 *: EmptyTuple, R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
        a5: ToExpr[N5],
        a6: ToExpr[N6],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4, a5, a6))

  // Arity 6 — named tuple
  extension [
      K1 <: String,
      K2 <: String,
      K3 <: String,
      K4 <: String,
      K5 <: String,
      K6 <: String,
      N1,
      N2,
      N3,
      N4,
      N5,
      N6,
      R,
  ](
      fn: WgslFn[NamedTuple.NamedTuple[
        K1 *: K2 *: K3 *: K4 *: K5 *: K6 *: EmptyTuple,
        N1 *: N2 *: N3 *: N4 *: N5 *: N6 *: EmptyTuple,
      ], R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
        a5: ToExpr[N5],
        a6: ToExpr[N6],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4, a5, a6))

  // Arity 7 — unnamed
  extension [N1, N2, N3, N4, N5, N6, N7, R](
      fn: WgslFn[N1 *: N2 *: N3 *: N4 *: N5 *: N6 *: N7 *: EmptyTuple, R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
        a5: ToExpr[N5],
        a6: ToExpr[N6],
        a7: ToExpr[N7],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4, a5, a6, a7))

  // Arity 7 — named tuple
  extension [
      K1 <: String,
      K2 <: String,
      K3 <: String,
      K4 <: String,
      K5 <: String,
      K6 <: String,
      K7 <: String,
      N1,
      N2,
      N3,
      N4,
      N5,
      N6,
      N7,
      R,
  ](
      fn: WgslFn[NamedTuple.NamedTuple[
        K1 *: K2 *: K3 *: K4 *: K5 *: K6 *: K7 *: EmptyTuple,
        N1 *: N2 *: N3 *: N4 *: N5 *: N6 *: N7 *: EmptyTuple,
      ], R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
        a5: ToExpr[N5],
        a6: ToExpr[N6],
        a7: ToExpr[N7],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4, a5, a6, a7))

  // Arity 8 — unnamed
  extension [N1, N2, N3, N4, N5, N6, N7, N8, R](
      fn: WgslFn[N1 *: N2 *: N3 *: N4 *: N5 *: N6 *: N7 *: N8 *: EmptyTuple, R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
        a5: ToExpr[N5],
        a6: ToExpr[N6],
        a7: ToExpr[N7],
        a8: ToExpr[N8],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4, a5, a6, a7, a8))

  // Arity 8 — named tuple
  extension [
      K1 <: String,
      K2 <: String,
      K3 <: String,
      K4 <: String,
      K5 <: String,
      K6 <: String,
      K7 <: String,
      K8 <: String,
      N1,
      N2,
      N3,
      N4,
      N5,
      N6,
      N7,
      N8,
      R,
  ](
      fn: WgslFn[NamedTuple.NamedTuple[
        K1 *: K2 *: K3 *: K4 *: K5 *: K6 *: K7 *: K8 *: EmptyTuple,
        N1 *: N2 *: N3 *: N4 *: N5 *: N6 *: N7 *: N8 *: EmptyTuple,
      ], R]
  )
    inline def apply(
        a1: ToExpr[N1],
        a2: ToExpr[N2],
        a3: ToExpr[N3],
        a4: ToExpr[N4],
        a5: ToExpr[N5],
        a6: ToExpr[N6],
        a7: ToExpr[N7],
        a8: ToExpr[N8],
    ): ToExpr[R] =
      callExpr[R](call(fn, a1, a2, a3, a4, a5, a6, a7, a8))

// ---------------------------------------------------------------------------
// ReturnEmitter[R] — typed return statement builder for WgslFn.dsl
// ---------------------------------------------------------------------------

class ReturnEmitter[R]:
  def apply(v: Expr): Stmt =
    Stmt.raw(s"  return ${v.wgsl};")
