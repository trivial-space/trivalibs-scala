package trivalibs.graphics.interpolation

import trivalibs.utils.ClassFields
import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given

import scala.NamedTuple.AnyNamedTuple
import scala.NamedTuple.DropNames
import scala.compiletime.*
import scala.scalajs.js

// Interpolation primitives shared across the library. The package depends on
// `utils` only: `math` puts the instances of its types into their companions,
// `geometry` asks for them.
//
// `LerpBy` is the *abstracted-over* form: a constraint for algorithms that are
// generic in the value they interpolate (`Line[T]`, `Quad.subdivide`,
// `Grid.subdivide`, `splitByPlane`). Concrete interpolation on a known vector
// type goes through the ops traits instead — `a.mix(b, t)`, and the Bézier
// statics `Vec2.cubicBezier(t, a, c1, c2, b)` — which compile to plain
// arithmetic with no instance to summon.
//
// The givens here are deliberately reachable through implicit scope only, never
// exported into identifier scope by the preludes: an extension method resolves
// by name from a single source, so an imported `LerpBy` given would *hide* the
// ops traits' own `lerp` — collapsing their overload sets (component-wise `t`,
// CPU-value bounds, literal bounds) to this single signature.
//
// If a generic curve consumer ever appears (a spline / catmull-rom builder, or
// `Line[T]` growing curved segments in T-space), extend this module with an
// `Interpolate[T] extends Lerp[T]` carrying the Bézier ops, with the vector
// instances delegating to those statics — so the math keeps exactly one
// implementation and the type class stays a thin dispatch layer.

/** Linear interpolation of a `T` by a parameter of type `P`.
  *
  * Numbers and vectors have an instance. **Named tuples and plain classes get
  * one automatically** if all their fields have one, so every vertex can be
  * divided and clipped:
  * {{{
  * type Corner = (position: Vec3, uv: Vec2)
  * class WallVertex(val position: Vec3, val uv: Vec2, val edges: Vec4)
  * }}}
  * Each field is interpolated on its own, in a straight line: a `normal`
  * between two different ones gets shorter. Where that is wrong, or a field has
  * no instance, write one. It wins over the automatic one:
  * {{{
  * object WallVertex:
  *   given LerpBy[WallVertex, Double]:
  *     extension (a: WallVertex)
  *       def lerp(b: WallVertex, t: Double): WallVertex = …
  * }}}
  * In the companion of a class it is found everywhere. A named tuple has no
  * companion: its instance has to be imported where it is used, and without the
  * import the automatic one is taken.
  *
  * The second parameter exists for exactly one reason: the shader side's scalar
  * is `FloatExpr`, and a shader interpolates by a `FloatExpr` that varies per
  * fragment. It is **not** there to accommodate `Float` — on Scala.js every
  * number is a double, `Float` only adds conversion boilerplate on the Scala↔JS
  * boundary, and CPU code here does not use it. [[Lerp]] — the `Double` alias —
  * is the only spelling any CPU algorithm needs.
  */
trait LerpBy[T, P]:
  extension (a: T) def lerp(b: T, t: P): T

/** [[LerpBy]] with a plain `Double` parameter — the CPU case, and what
  * `[T: Lerp]` means at every subdivision / plane-clipping / `Line` call site.
  *
  * Use it in *constraints* (`[T: Lerp]`, `using Lerp[T]`). Do **not** use it as
  * the parent of a `given …:` body — an alias is not a class type there, and
  * whether it dealiases depends on compilation order, so it compiles in one
  * build and fails in another. The instances spell `LerpBy[T, Double]` out.
  */
type Lerp[T] = LerpBy[T, Double]

// The givens live in the companion so implicit search finds them without an
// import at every call site — and so that they stay *out* of identifier scope,
// where they would hide the vector ops' own `lerp` (see the note above).
//
// The instances of numbers and vectors are concrete and non-parameterized — a
// module each, which costs one singleton and no allocation at any call site. A
// parameterized given would instead materialise an anonymous class per call
// site and `new` it on every call, which is why there is no generic
// `[V] => Vec3ImmutableOps[V] => Lerp[V]`. The price is that a new
// representation needs its instance added by hand.
//
// The two derived instances cannot be concrete. They keep the cost low in
// another way: the inlined part only collects what depends on the type, the
// classes exist once (see `FieldLerp`). One small object per summon is left.
object LerpBy:

  /** `Double` interpolates by itself. Two deliberate choices here, both
    * performance rather than style, both measured:
    *
    *   - **concrete instances, not one `[P: NumExt] => LerpBy[P, P]`.** A
    *     parameterized given compiles to a class, and at an `inline` use site
    *     the class is duplicated per call site and `new`-ed on every call. A
    *     non-parameterized given is a module — no allocation, ever.
    *   - **`inline def lerp`.** With a module given the receiver is statically
    *     known at an inlined `lerpIn`, so an `inline` body folds the whole call
    *     into arithmetic: `t.lerpIn(a, b)` emits `a * (1.0 - t) + b * t`,
    *     matching what `NumExt`'s own `inline lerpIn` used to emit. Without it
    *     the call survives as a module call. (An `inline` member is only legal
    *     because these are given *bodies*; inside an `inline given` alias it
    *     would be a nested inline method, which the compiler rejects.)
    *
    * `FloatExpr` gets its own instance in `math/gpu/expr.scala`, in the
    * companion that puts it in implicit scope.
    */
  given doubleLerp: LerpBy[Double, Double]:
    extension (a: Double)
      inline def lerp(b: Double, t: Double): Double = a.mix(b, t)

  /** For data-less generic containers — `Line[Unit]` needs a `Lerp` even though
    * there is nothing to interpolate.
    */
  given unitLerp: LerpBy[Unit, Double]:
    extension (a: Unit) def lerp(b: Unit, t: Double): Unit = ()

  /** Plain tuples of numbers, `Vec2Tuple` to `Vec4Tuple` in `math`. They have
    * to live here: the names are aliases, so the implicit scope of
    * `Lerp[Vec3Tuple]` is the companions of `Tuple3` and `Double`, never
    * `object Vec3Tuple`. `LerpBy`'s own companion is always in scope.
    */
  given vec2TupleLerp: LerpBy[(Double, Double), Double]:
    extension (a: (Double, Double))
      inline def lerp(b: (Double, Double), t: Double): (Double, Double) =
        (a._1.mix(b._1, t), a._2.mix(b._2, t))

  given vec3TupleLerp: LerpBy[(Double, Double, Double), Double]:
    extension (a: (Double, Double, Double))
      inline def lerp(
          b: (Double, Double, Double),
          t: Double,
      ): (Double, Double, Double) =
        (a._1.mix(b._1, t), a._2.mix(b._2, t), a._3.mix(b._3, t))

  given vec4TupleLerp: LerpBy[(Double, Double, Double, Double), Double]:
    extension (a: (Double, Double, Double, Double))
      inline def lerp(
          b: (Double, Double, Double, Double),
          t: Double,
      ): (Double, Double, Double, Double) =
        (
          a._1.mix(b._1, t),
          a._2.mix(b._2, t),
          a._3.mix(b._3, t),
          a._4.mix(b._4, t),
        )

  /** Every named tuple with 1 to 8 fields that have a [[Lerp]] each. */
  inline given namedTupleLerp: [T <: AnyNamedTuple] => LerpBy[T, Double] =
    FieldLerp.ofNamedTuple[T]

  /** Every plain class whose fields are public and have a [[Lerp]] each, see
    * [[trivalibs.utils.ClassFields]].
    */
  // Without a condition on `T`, so that a type that does not fit gets a compile
  // error with the reason instead of "no given instance".
  inline given classLerp: [T] => LerpBy[T, Double] = FieldLerp.ofClass[T]

/** Says that a class gets no automatic [[Lerp]], although all its fields have
  * one: between two valid values, field by field, is no valid one. Halfway
  * between two rotation matrices is not a rotation; a `Transform` interpolates
  * its translation, rotation and scale instead. Declared in the companion,
  * `given NoLerp[Mat4]()`. An own [[LerpBy]] still works.
  */
class NoLerp[T]

/** The derived instances of [[LerpBy]]: the `Lerp` of every field is looked up
  * where the type is known and passed to ordinary functions.
  */
object FieldLerp:
  type AnyLerp = LerpBy[Any, Double]

  /** Interpolates with a function, so that all classes share one instance type.
    */
  final class FunctionLerp[T](f: js.Function3[T, T, Double, T])
      extends LerpBy[T, Double]:
    extension (a: T) def lerp(b: T, t: Double): T = f(a, b, t)

  inline def ofClass[T]: LerpBy[T, Double] =
    summonFrom:
      case _: NoLerp[T]      => none[T]
      case c: ClassFields[T] =>
        val fields = all[DropNames[c.AsTuple]](Arr())
        new FunctionLerp[T]((a, b, t) =>
          ClassFields.combine[T](a, b, (i, x, y) => fields(i).lerp(x)(y, t)),
        )
      case _ => none[T]

  inline def ofNamedTuple[T <: AnyNamedTuple]: LerpBy[T, Double] =
    val lerp: AnyLerp = inline erasedValue[DropNames[T]] match
      case _: Tuple1[a]       => lerp1(of[a])
      case _: (a, b)          => lerp2(of[a], of[b])
      case _: (a, b, c)       => lerp3(of[a], of[b], of[c])
      case _: (a, b, c, d)    => lerp4(of[a], of[b], of[c], of[d])
      case _: (a, b, c, d, e) =>
        lerp5(of[a], of[b], of[c], of[d], of[e])
      case _: (a, b, c, d, e, f) =>
        lerp6(of[a], of[b], of[c], of[d], of[e], of[f])
      case _: (a, b, c, d, e, f, g) =>
        lerp7(of[a], of[b], of[c], of[d], of[e], of[f], of[g])
      case _: (a, b, c, d, e, f, g, h) =>
        lerp8(of[a], of[b], of[c], of[d], of[e], of[f], of[g], of[h])
      case _ =>
        error(
          "Named tuples are interpolated with 1 to 8 fields. Use a class, or write a LerpBy for this type.",
        )
    lerp.asInstanceOf[LerpBy[T, Double]]

  /** The instance of one field. */
  inline def of[H]: AnyLerp =
    summonFrom:
      case l: LerpBy[H, Double] => l.asInstanceOf[AnyLerp]
      case _                    => none[H]

  private inline def none[T]: Nothing =
    summonFrom:
      case _: NoLerp[T] =>
        ClassFields.refuse[T](
          "cannot be interpolated",
          "its values only make sense together",
          "Interpolate what it is made from, for a matrix a Transform, or write a LerpBy.",
        )
      case _ =>
        ClassFields.refuse[T](
          "cannot be interpolated",
          "",
          "Write a LerpBy for it, or for the vertex that contains it.",
        )

  inline def all[Ts <: Tuple](out: Arr[AnyLerp]): Arr[AnyLerp] =
    inline erasedValue[Ts] match
      case _: EmptyTuple => out
      case _: (h *: t)   =>
        out.push(of[h])
        all[t](out)

  def lerp1(l1: AnyLerp): AnyLerp =
    forTuple[Tuple1[Any]]: (a, b, t) =>
      Tuple1(l1.lerp(a._1)(b._1, t))

  def lerp2(l1: AnyLerp, l2: AnyLerp): AnyLerp =
    forTuple[(Any, Any)]: (a, b, t) =>
      (
        l1.lerp(a._1)(b._1, t),
        l2.lerp(a._2)(b._2, t),
      )

  def lerp3(l1: AnyLerp, l2: AnyLerp, l3: AnyLerp): AnyLerp =
    forTuple[(Any, Any, Any)]: (a, b, t) =>
      (
        l1.lerp(a._1)(b._1, t),
        l2.lerp(a._2)(b._2, t),
        l3.lerp(a._3)(b._3, t),
      )

  def lerp4(l1: AnyLerp, l2: AnyLerp, l3: AnyLerp, l4: AnyLerp): AnyLerp =
    forTuple[(Any, Any, Any, Any)]: (a, b, t) =>
      (
        l1.lerp(a._1)(b._1, t),
        l2.lerp(a._2)(b._2, t),
        l3.lerp(a._3)(b._3, t),
        l4.lerp(a._4)(b._4, t),
      )

  def lerp5(
      l1: AnyLerp,
      l2: AnyLerp,
      l3: AnyLerp,
      l4: AnyLerp,
      l5: AnyLerp,
  ): AnyLerp =
    forTuple[(Any, Any, Any, Any, Any)]: (a, b, t) =>
      (
        l1.lerp(a._1)(b._1, t),
        l2.lerp(a._2)(b._2, t),
        l3.lerp(a._3)(b._3, t),
        l4.lerp(a._4)(b._4, t),
        l5.lerp(a._5)(b._5, t),
      )

  def lerp6(
      l1: AnyLerp,
      l2: AnyLerp,
      l3: AnyLerp,
      l4: AnyLerp,
      l5: AnyLerp,
      l6: AnyLerp,
  ): AnyLerp =
    forTuple[(Any, Any, Any, Any, Any, Any)]: (a, b, t) =>
      (
        l1.lerp(a._1)(b._1, t),
        l2.lerp(a._2)(b._2, t),
        l3.lerp(a._3)(b._3, t),
        l4.lerp(a._4)(b._4, t),
        l5.lerp(a._5)(b._5, t),
        l6.lerp(a._6)(b._6, t),
      )

  def lerp7(
      l1: AnyLerp,
      l2: AnyLerp,
      l3: AnyLerp,
      l4: AnyLerp,
      l5: AnyLerp,
      l6: AnyLerp,
      l7: AnyLerp,
  ): AnyLerp =
    forTuple[(Any, Any, Any, Any, Any, Any, Any)]: (a, b, t) =>
      (
        l1.lerp(a._1)(b._1, t),
        l2.lerp(a._2)(b._2, t),
        l3.lerp(a._3)(b._3, t),
        l4.lerp(a._4)(b._4, t),
        l5.lerp(a._5)(b._5, t),
        l6.lerp(a._6)(b._6, t),
        l7.lerp(a._7)(b._7, t),
      )

  def lerp8(
      l1: AnyLerp,
      l2: AnyLerp,
      l3: AnyLerp,
      l4: AnyLerp,
      l5: AnyLerp,
      l6: AnyLerp,
      l7: AnyLerp,
      l8: AnyLerp,
  ): AnyLerp =
    forTuple[(Any, Any, Any, Any, Any, Any, Any, Any)]: (a, b, t) =>
      (
        l1.lerp(a._1)(b._1, t),
        l2.lerp(a._2)(b._2, t),
        l3.lerp(a._3)(b._3, t),
        l4.lerp(a._4)(b._4, t),
        l5.lerp(a._5)(b._5, t),
        l6.lerp(a._6)(b._6, t),
        l7.lerp(a._7)(b._7, t),
        l8.lerp(a._8)(b._8, t),
      )

  private inline def forTuple[T](f: js.Function3[T, T, Double, T]): AnyLerp =
    new FunctionLerp[T](f).asInstanceOf[AnyLerp]

/** Reverse-argument `lerp` on `Double` — the receiver is the interpolation
  * parameter `t`, the bounds are the arguments: `t.lerpIn(lo, hi)`. Any
  * [[Lerp]] type works as the bounds, scalars and every `Vec2`/`Vec3`/`Vec4`
  * representation included — `0.5.lerpIn(0.0, 1.0)`,
  * `t.lerpIn(FloorTint, CeilTint)`.
  *
  * `inline` with an `inline` context parameter so the summoned instance folds
  * away and the call compiles to the same arithmetic a direct `lo.mix(hi, t)`
  * does.
  *
  * The GPU side defines its own `lerpIn` on `FloatExpr`
  * (`math/gpu/float_expr.scala`) rather than sharing this one: `Double`
  * converts to `FloatExpr`, so a single mixed-domain definition would let a CPU
  * call resolve into the GPU set and hand back an expression where the author
  * wrote CPU math.
  */
// `lerpIn` is defined once per *receiver domain* — here for `Double`, and for
// `FloatExpr` in `gpu/float_expr.scala` — rather than once on `LerpBy` itself.
// That is not duplication kept for speed; the unified form does not work:
//
//   trait LerpBy[T, P]:
//     extension (t: P) def lerpIn(lo: T, hi: T): T = lo.lerp(hi, t)
//
// fails twice over. The receiver `P` is not enough to find the instance —
// `Double`'s implicit scope does not contain `LerpBy`'s companion, so nothing
// resolves until the givens are imported into identifier scope, which is the
// one thing that must not happen (it hides the ops traits' `lerp`). And with
// them imported it is *ambiguous*: the receiver fixes only `P`, leaving `T`
// free, so every instance sharing a parameter type offers the same extension —
// "both object doubleLerp and object unitLerp provide an extension method
// lerpIn on (0.5d : Double)". Taking the receiver as the *parameter* and
// inferring `T` from the arguments is what makes the call site resolvable.
extension (t: Double)
  inline def lerpIn[T](lo: T, hi: T)(using inline l: Lerp[T]): T =
    l.lerp(lo)(hi, t)
