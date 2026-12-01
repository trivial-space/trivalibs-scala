package trivalibs.graphics.shader

import trivalibs.graphics.buffers.BufferBinding
import trivalibs.graphics.buffers.UniformArray
import trivalibs.graphics.math.gpu.Expr.Sampler
import trivalibs.graphics.painter.GPUDevice
import trivalibs.utils.js.Arr

import scala.NamedTuple.AnyNamedTuple
import scala.compiletime.*

/** Compile-time checks and value adaptation for binding uniform values by
  * field name. The schema walks that derive WGSL and layouts live in
  * [[SchemaFields]] and [[schemaGen]].
  */
object derive:

  /** Match type to unwrap visibility wrappers */
  type UnwrapUniform[T] = T match
    case VertexUniform[t]   => t
    case FragmentUniform[t] => t
    case SharedUniform[t]   => t
    case _                  => T

  /** `@group(1)` texture declarations for the panel fields of `P`. */
  inline def generatePanelDeclarations[P]: String =
    schemaGen.panelDecls(SchemaFields.panels[P])

  // ===========================================================================
  // Binding a value to a uniform field
  // ===========================================================================

  /** `Arr[E]` is stored as the field's `UniformArray[E, N]`; everything else as
    * its own type. Both branches name the stored type explicitly — it must not
    * be inferred, or it widens to `Any` inside the enclosing inline body.
    */
  inline def bindAsField[Expected, V](
      device: GPUDevice,
      existing: BufferBinding[?] | Null,
      value: V,
  ): BufferBinding[?] =
    inline erasedValue[Expected] match
      case _: UniformArray[t, n] =>
        summonFrom:
          case _: (V <:< Arr[`t`]) =>
            storeUniformValue[UniformArray[t, n]](
              device,
              existing,
              new UniformArray[t, n](value.asInstanceOf[Arr[t]]),
            )
          case _ => storeUniformValue[V](device, existing, value)
      case _ => storeUniformValue[V](device, existing, value)

  /** Write into the binding already in the slot, or allocate one for it. */
  private inline def storeUniformValue[A](
      device: GPUDevice,
      existing: BufferBinding[?] | Null,
      value: A,
  ): BufferBinding[?] =
    if existing != null then
      existing.asInstanceOf[BufferBinding[A]].set(value)
      existing
    else BufferBinding[A](device, value)(using summonInline[F32Type[A]])

  // ===========================================================================
  // Compile-time checks
  // ===========================================================================

  /** Compile-time check that V matches the expected type for field Name in U. V
    * can be the raw type T or a BufferBinding[T] — both are accepted.
    */
  inline def checkUniformFieldType[Name <: String, V, U]: Unit =
    inline erasedValue[U] match
      case _: AnyNamedTuple =>
        checkFieldTypeImpl[
          Name,
          V,
          NamedTuple.Names[U & AnyNamedTuple],
          NamedTuple.DropNames[U & AnyNamedTuple],
        ]

  private inline def checkFieldTypeImpl[
      Name <: String,
      V,
      Names <: Tuple,
      Types <: Tuple,
  ]: Unit =
    inline (erasedValue[Names], erasedValue[Types]) match
      case (_: EmptyTuple, _) =>
        error("Binding name not found in Uniforms type")
      case (_: (name *: namesRest), _: (head *: typesRest)) =>
        inline constValue[name] match
          case _: Name => checkFieldValue[UnwrapUniform[head], V]
          case _       =>
            checkFieldTypeImpl[Name, V, namesRest, typesRest]

  /** Compile-time check that a value of type `V` can be bound to a uniform
    * field of type `Expected` (visibility wrapper already removed): the type
    * itself, a `BufferBinding` of it, or an adaptable value (see
    * [[checkAdaptableFieldType]]).
    */
  inline def checkFieldValue[Expected, V]: Unit =
    summonFrom:
      case _: (V =:= Expected)                => ()
      case _: (V <:< BufferBinding[Expected]) => ()
      case _ => checkAdaptableFieldType[Expected, V]

  /** Compile-time check that a uniform field of type `Field` (wrapper and all)
    * is a `Sampler`.
    */
  inline def checkSamplerField[Field]: Unit =
    inline erasedValue[Field] match
      case _: VertexUniform[Sampler]   => ()
      case _: FragmentUniform[Sampler] => ()
      case _: SharedUniform[Sampler]   => ()
      case _: Sampler                  => ()
      case _                           =>
        error(
          "This uniform field is not a Sampler — bind GPUSampler only to Sampler fields",
        )

  /** The value types a field accepts beyond its own: a plain `Arr` of the
    * element type for a `UniformArray` field (the capacity comes from the
    * schema, see [[bindAsField]]), and `Float` ↔ `Double` either way since both
    * map to WGSL f32.
    */
  private inline def checkAdaptableFieldType[Expected, V]: Unit =
    inline erasedValue[Expected] match
      case _: UniformArray[t, n] =>
        summonFrom:
          case _: (V <:< Arr[`t`]) => ()
          case _                   =>
            error(
              "Binding type mismatch: a UniformArray field takes a UniformArray, a BufferBinding, or an Arr of its element type",
            )
      case _ =>
        summonFrom:
          case _: (Expected =:= Float) =>
            summonFrom:
              case _: (V =:= Double)                => ()
              case _: (V <:< BufferBinding[Double]) => ()
              case _                                =>
                error(
                  "Binding type mismatch: value type does not match uniform field type",
                )
          case _: (Expected =:= Double) =>
            summonFrom:
              case _: (V =:= Float)                => ()
              case _: (V <:< BufferBinding[Float]) => ()
              case _                               =>
                error(
                  "Binding type mismatch: value type does not match uniform field type",
                )
          case _ =>
            error(
              "Binding type mismatch: value type does not match uniform field type",
            )
