package trivalibs.graphics.buffers

import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.Vec4
import trivalibs.graphics.shader.F32Type

import scala.NamedTuple.AnyNamedTuple
import scala.compiletime.*

// =============================================================================
// F32Layout — compile-time offsets of a vertex schema
// =============================================================================

/** Sizes and offsets of a vertex schema, in f32 words, from each field's
  * [[F32Type]].
  *
  * A schema `A` is a named tuple (`(position: Vec3, uv: Vec2)`), a plain
  * tuple, or a single type (`Vec2`). Every result is a compile-time constant,
  * so vertex writes link to stores at fixed offsets.
  */
object F32Layout:

  /** Witness that `F32Type[T]` has `Floats = N`. A type-parameter form of the
    * refinement, which `summonFrom` patterns cannot bind; erased. Summoned
    * with a given `N` it is also the arity check of the vertex setters.
    */
  @scala.annotation.implicitNotFound(
    "A vertex field of type ${T} does not take ${N} values: Float and Double take 1, Vec2 2, Vec3 3, Vec4 4.",
  )
  // `summonFrom` cannot bind a type variable inside a refinement
  // (`F32Type[T] { type Floats = n }`), a given parameter can; `floatsOf` then
  // matches `FloatsOf[T, n]`. The result is a constant for the optimizer, not
  // for `inline if` (it expands to a block), so compile-time size checks summon
  // the witness with the expected literal (`summonInline[FloatsOf[T, 3]]`).
  sealed trait FloatsOf[T, N <: Int]

  object FloatsOf:
    inline given [T, N <: Int]
      => (ft: F32Type[T] { type Floats = N })
      => FloatsOf[T, N] = null.asInstanceOf[FloatsOf[T, N]]

  /** Packed f32 words of one `T`. */
  inline def floatsOf[T]: Int =
    summonFrom:
      case _: FloatsOf[T, n] => constValue[n]
      case _                 =>
        error(
          "A vertex field type has no GPU buffer layout. Vertex attributes take Float, Double, Vec2, Vec3 or Vec4.",
        )

  /** f32 words per vertex of schema `A`. */
  inline def stride[A]: Int =
    inline erasedValue[A] match
      case _: Tuple         => tupleFloats[A & Tuple]
      case _: AnyNamedTuple =>
        tupleFloats[NamedTuple.DropNames[A & AnyNamedTuple]]
      case _ => floatsOf[A]

  /** Word offset of field `k` of schema `A`. */
  inline def offset[A](inline k: Int): Int =
    inline erasedValue[A] match
      case _: Tuple         => tupleOffset[A & Tuple](k)
      case _: AnyNamedTuple =>
        tupleOffset[NamedTuple.DropNames[A & AnyNamedTuple]](k)
      case _ =>
        inline if k == 0 then 0
        else error("A single-type vertex schema has only field 0")

  /** Write one vertex value `v` of schema `A` at word `off`, field by field. A
    * tuple value is read with `productElement`, so nothing is allocated.
    */
  inline def write[A](a: F32Array, off: Int, v: A): Unit =
    inline erasedValue[A] match
      case _: Tuple =>
        writeFields[A & Tuple](a, off, v.asInstanceOf[Product], 0)
      case _: AnyNamedTuple =>
        writeFields[NamedTuple.DropNames[A & AnyNamedTuple]](
          a,
          off,
          v.asInstanceOf[Product],
          0,
        )
      case _ => summonInline[F32Type[A]].write(a, off, v)

  /** Write `x, y, z, w` (the first `n` of them) into field `k` of schema `A`
    * at word `base`. `n` must match the field's size — a compile error
    * otherwise.
    */
  inline def setField[A, N <: Int](
      a: F32Array,
      base: Int,
      inline k: Int,
      x: Double,
      y: Double,
      z: Double,
      w: Double,
  ): Unit =
    checkFieldFloats[A, N](k)
    val o = base + offset[A](k)
    a(o) = x
    inline if constValue[N] > 1 then a(o + 1) = y
    inline if constValue[N] > 2 then a(o + 2) = z
    inline if constValue[N] > 3 then a(o + 3) = w

  /** Compiles only if field `k` of schema `A` has `N` f32 words. */
  private inline def checkFieldFloats[A, N <: Int](inline k: Int): Unit =
    inline erasedValue[A] match
      case _: Tuple         => checkTupleField[A & Tuple, N](k)
      case _: AnyNamedTuple =>
        checkTupleField[NamedTuple.DropNames[A & AnyNamedTuple], N](k)
      case _ =>
        inline if k == 0 then summonInline[FloatsOf[A, N]]
        else error("A single-type vertex schema has only field 0")

  private inline def checkTupleField[Ts <: Tuple, N <: Int](
      inline k: Int,
  ): Unit =
    inline erasedValue[Ts] match
      case _: (h *: t) =>
        inline if k == 0 then summonInline[FloatsOf[h, N]]
        else checkTupleField[t, N](k - 1)
      case _: EmptyTuple => error("Vertex field index out of range")

  /** Field `k` of schema `A` at word `base`, as a ref into the array:
    * [[Vec2Ref]] / [[Vec3Ref]] / [[Vec4Ref]] (with the mutable vector ops) or
    * [[F32Ref]] for a scalar.
    */
  transparent inline def fieldRef[A](a: F32Array, base: Int, inline k: Int): Any =
    inline erasedValue[A] match
      case _: Tuple         => tupleFieldRef[A & Tuple](a, base, k)
      case _: AnyNamedTuple =>
        tupleFieldRef[NamedTuple.DropNames[A & AnyNamedTuple]](a, base, k)
      case _ =>
        inline if k == 0 then refFor[A](a, base)
        else error("A single-type vertex schema has only field 0")

  /** Field `k` of schema `A` at word `base`, as its value type. */
  transparent inline def readField[A](a: F32Array, base: Int, inline k: Int): Any =
    inline erasedValue[A] match
      case _: Tuple         => readTupleField[A & Tuple](a, base, k)
      case _: AnyNamedTuple =>
        readTupleField[NamedTuple.DropNames[A & AnyNamedTuple]](a, base, k)
      case _ =>
        inline if k == 0 then summonInline[F32Type[A]].read(a, base)
        else error("A single-type vertex schema has only field 0")

  private inline def tupleFloats[Ts <: Tuple]: Int =
    inline erasedValue[Ts] match
      case _: EmptyTuple => 0
      case _: (h *: t)   => floatsOf[h] + tupleFloats[t]

  private inline def tupleOffset[Ts <: Tuple](inline k: Int): Int =
    inline if k == 0 then 0
    else
      inline erasedValue[Ts] match
        case _: (h *: t)   => floatsOf[h] + tupleOffset[t](k - 1)
        case _: EmptyTuple => error("Vertex field index out of range")


  private transparent inline def readTupleField[Ts <: Tuple](
      a: F32Array,
      base: Int,
      inline k: Int,
  ): Any =
    inline erasedValue[Ts] match
      case _: (h *: t) =>
        inline if k == 0 then summonInline[F32Type[h]].read(a, base)
        else readTupleField[t](a, base + floatsOf[h], k - 1)
      case _: EmptyTuple => error("Vertex field index out of range")

  private transparent inline def tupleFieldRef[Ts <: Tuple](
      a: F32Array,
      base: Int,
      inline k: Int,
  ): Any =
    inline erasedValue[Ts] match
      case _: (h *: t) =>
        inline if k == 0 then refFor[h](a, base)
        else tupleFieldRef[t](a, base + floatsOf[h], k - 1)
      case _: EmptyTuple => error("Vertex field index out of range")

  private transparent inline def refFor[T](a: F32Array, off: Int): Any =
    inline erasedValue[T] match
      case _: Vec2   => new Vec2Ref(a, off)
      case _: Vec3   => new Vec3Ref(a, off)
      case _: Vec4   => new Vec4Ref(a, off)
      case _: Double => new F32Ref(a, off)
      case _: Float  => new F32Ref(a, off)
      case _         =>
        error("Vertex fields are Float, Double, Vec2, Vec3 or Vec4")

  private inline def writeFields[Ts <: Tuple](
      a: F32Array,
      off: Int,
      p: Product,
      inline i: Int,
  ): Unit =
    inline erasedValue[Ts] match
      case _: EmptyTuple => ()
      case _: (h *: t)   =>
        summonInline[F32Type[h]].write(
          a,
          off,
          p.productElement(i).asInstanceOf[h],
        )
        writeFields[t](a, off + floatsOf[h], p, i + 1)

// =============================================================================
// VertexArray / VertexRef
// =============================================================================

/** Vertex data of schema `A` (a named tuple like `(position: Vec3, uv: Vec2)`):
  * `length` vertices in a `Float32Array`, the stride fixed by `A` at compile
  * time. Pass it to `painter.form(vertices = …)`.
  *
  * Write a vertex by index and field — `v(i).set0(x, y, z)`, `v(i).set1(u, v)`
  * — one setter per field in declaration order, taking as many numbers as the
  * field has components. Nothing is allocated: `v(i)` is an `@inline` ref.
  */
final class VertexArray[A](val data: F32Array, val length: Int)

object VertexArray:
  /** Zero-filled vertex data for `count` vertices of schema `A`. */
  inline def allocate[A](count: Int): VertexArray[A] =
    new VertexArray[A](new F32Array(count * F32Layout.stride[A]), count)

  extension [A](v: VertexArray[A])
    /** f32 words per vertex. */
    inline def stride: Int = F32Layout.stride[A]

    /** Vertex `index`, for writing its fields with `set0`, `set1`, … */
    inline def apply(index: Int): VertexRef[A] =
      new VertexRef[A](v.data, index * F32Layout.stride[A])

    /** Run `f` on every vertex, in order: `for p <- particles do p(0) += p(1)`.
      * `f` is inlined into a plain loop over word offsets — no closure, and
      * the refs are not allocated.
      */
    inline def foreach(inline f: VertexRef[A] => Unit): Unit =
      val data = v.data
      val stride = F32Layout.stride[A]
      val end = v.length * stride
      var offset = 0
      while offset < end do
        f(new VertexRef[A](data, offset))
        offset += stride

/** One vertex of a [[VertexArray]]: the array and the word offset of the
  * vertex. An `@inline` class, so the optimizer removes it where it does not
  * escape — `v(i).set0(…)` links to plain stores.
  */
@inline final class VertexRef[A](val data: F32Array, val offset: Int)

object VertexRef:
  extension [A](r: VertexRef[A])
    /** Write a whole vertex value of the schema type. */
    inline def :=(value: A): Unit = F32Layout.write[A](r.data, r.offset, value)

    /** Field `k` of this vertex as a ref into the array — a [[Vec3Ref]] for a
      * `Vec3` field, with the mutable vector ops: `p(1) += gravity`,
      * `v(2)(1).b = 1.0`, `v(0)(0) := Vec2(0.0, 0.5)`.
      */
    transparent inline def apply(inline k: Int): Any =
      F32Layout.fieldRef[A](r.data, r.offset, k)

    /** Field `k` of this vertex, read back as its value type. */
    transparent inline def get(inline k: Int): Any =
      F32Layout.readField[A](r.data, r.offset, k)

    // One setter per field, overloaded by the field's component count.
    // format: off
    inline def set0(x: Double): Unit = F32Layout.setField[A, 1](r.data, r.offset, 0, x, 0, 0, 0)
    inline def set0(x: Double, y: Double): Unit = F32Layout.setField[A, 2](r.data, r.offset, 0, x, y, 0, 0)
    inline def set0(x: Double, y: Double, z: Double): Unit = F32Layout.setField[A, 3](r.data, r.offset, 0, x, y, z, 0)
    inline def set0(x: Double, y: Double, z: Double, w: Double): Unit = F32Layout.setField[A, 4](r.data, r.offset, 0, x, y, z, w)
    inline def set1(x: Double): Unit = F32Layout.setField[A, 1](r.data, r.offset, 1, x, 0, 0, 0)
    inline def set1(x: Double, y: Double): Unit = F32Layout.setField[A, 2](r.data, r.offset, 1, x, y, 0, 0)
    inline def set1(x: Double, y: Double, z: Double): Unit = F32Layout.setField[A, 3](r.data, r.offset, 1, x, y, z, 0)
    inline def set1(x: Double, y: Double, z: Double, w: Double): Unit = F32Layout.setField[A, 4](r.data, r.offset, 1, x, y, z, w)
    inline def set2(x: Double): Unit = F32Layout.setField[A, 1](r.data, r.offset, 2, x, 0, 0, 0)
    inline def set2(x: Double, y: Double): Unit = F32Layout.setField[A, 2](r.data, r.offset, 2, x, y, 0, 0)
    inline def set2(x: Double, y: Double, z: Double): Unit = F32Layout.setField[A, 3](r.data, r.offset, 2, x, y, z, 0)
    inline def set2(x: Double, y: Double, z: Double, w: Double): Unit = F32Layout.setField[A, 4](r.data, r.offset, 2, x, y, z, w)
    inline def set3(x: Double): Unit = F32Layout.setField[A, 1](r.data, r.offset, 3, x, 0, 0, 0)
    inline def set3(x: Double, y: Double): Unit = F32Layout.setField[A, 2](r.data, r.offset, 3, x, y, 0, 0)
    inline def set3(x: Double, y: Double, z: Double): Unit = F32Layout.setField[A, 3](r.data, r.offset, 3, x, y, z, 0)
    inline def set3(x: Double, y: Double, z: Double, w: Double): Unit = F32Layout.setField[A, 4](r.data, r.offset, 3, x, y, z, w)
    inline def set4(x: Double): Unit = F32Layout.setField[A, 1](r.data, r.offset, 4, x, 0, 0, 0)
    inline def set4(x: Double, y: Double): Unit = F32Layout.setField[A, 2](r.data, r.offset, 4, x, y, 0, 0)
    inline def set4(x: Double, y: Double, z: Double): Unit = F32Layout.setField[A, 3](r.data, r.offset, 4, x, y, z, 0)
    inline def set4(x: Double, y: Double, z: Double, w: Double): Unit = F32Layout.setField[A, 4](r.data, r.offset, 4, x, y, z, w)
    inline def set5(x: Double): Unit = F32Layout.setField[A, 1](r.data, r.offset, 5, x, 0, 0, 0)
    inline def set5(x: Double, y: Double): Unit = F32Layout.setField[A, 2](r.data, r.offset, 5, x, y, 0, 0)
    inline def set5(x: Double, y: Double, z: Double): Unit = F32Layout.setField[A, 3](r.data, r.offset, 5, x, y, z, 0)
    inline def set5(x: Double, y: Double, z: Double, w: Double): Unit = F32Layout.setField[A, 4](r.data, r.offset, 5, x, y, z, w)
    inline def set6(x: Double): Unit = F32Layout.setField[A, 1](r.data, r.offset, 6, x, 0, 0, 0)
    inline def set6(x: Double, y: Double): Unit = F32Layout.setField[A, 2](r.data, r.offset, 6, x, y, 0, 0)
    inline def set6(x: Double, y: Double, z: Double): Unit = F32Layout.setField[A, 3](r.data, r.offset, 6, x, y, z, 0)
    inline def set6(x: Double, y: Double, z: Double, w: Double): Unit = F32Layout.setField[A, 4](r.data, r.offset, 6, x, y, z, w)
    inline def set7(x: Double): Unit = F32Layout.setField[A, 1](r.data, r.offset, 7, x, 0, 0, 0)
    inline def set7(x: Double, y: Double): Unit = F32Layout.setField[A, 2](r.data, r.offset, 7, x, y, 0, 0)
    inline def set7(x: Double, y: Double, z: Double): Unit = F32Layout.setField[A, 3](r.data, r.offset, 7, x, y, z, 0)
    inline def set7(x: Double, y: Double, z: Double, w: Double): Unit = F32Layout.setField[A, 4](r.data, r.offset, 7, x, y, z, w)
    // format: on

/** Allocate vertex data for `count` vertices of the attribute schema `Attribs`
  * (a named tuple, e.g. `(position: Vec2, uv: Vec2)`). Write each vertex by
  * index with `.set0(...)`, `.set1(...)`, … (one setter per field, in
  * declaration order), then pass it to `painter.form(vertices = …)`:
  * {{{
  * val v = allocateAttribs[(position: Vec2, uv: Vec2)](3)
  * v(0).set0(-0.7, -0.7)
  * v(0).set1(0.0, 1.0)
  * }}}
  */
inline def allocateAttribs[Attribs](count: Int): VertexArray[Attribs] =
  VertexArray.allocate[Attribs](count)
