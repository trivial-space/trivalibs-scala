package trivalibs.graphics.shader

import trivalibs.graphics.buffers.BufferBinding
import trivalibs.graphics.buffers.UniformArray
import trivalibs.graphics.buffers.UniformValue
import trivalibs.graphics.math.gpu.Expr.Sampler
import trivalibs.graphics.painter.GPUDevice
import trivalibs.utils.js.Arr

import scala.NamedTuple.AnyNamedTuple
import scala.compiletime.*

/** Utilities for deriving WGSL code from Scala types at compile time */
object derive:

  // ===========================================================================
  // Named Tuple Introspection (handles both empty and non-empty tFreitaguples)
  // ===========================================================================

  /** Get field names from a named tuple type as a tuple of strings */
  inline def fieldNames[T]: Arr[String] =
    inline erasedValue[T] match
      case _: EmptyTuple    => Arr()
      case _: AnyNamedTuple =>
        fieldNamesImpl[NamedTuple.Names[T & AnyNamedTuple]]

  private inline def fieldNamesImpl[T <: Tuple]: Arr[String] =
    inline erasedValue[T] match
      case _: EmptyTuple     => Arr()
      case _: (name *: rest) =>
        Arr(constValue[name].asInstanceOf[String]) ++ fieldNamesImpl[rest]

  /** Get WGSL type names for each field in a named tuple */
  inline def fieldWgslTypes[T]: Arr[String] =
    inline erasedValue[T] match
      case _: EmptyTuple    => Arr()
      case _: AnyNamedTuple =>
        fieldWgslTypesImpl[NamedTuple.DropNames[T & AnyNamedTuple]]

  private inline def fieldWgslTypesImpl[T <: Tuple]: Arr[String] =
    inline erasedValue[T] match
      case _: EmptyTuple     => Arr()
      case _: (head *: rest) =>
        Arr(summonInline[WGSLType[head]].wgslName) ++ fieldWgslTypesImpl[rest]

  /** Get builtin info for each field in a named tuple of builtins */
  inline def fieldBuiltins[T]: Arr[(String, String, String)] =
    inline erasedValue[T] match
      case _: EmptyTuple    => Arr()
      case _: AnyNamedTuple =>
        fieldBuiltinsImpl[
          NamedTuple.Names[T & AnyNamedTuple],
          NamedTuple.DropNames[T & AnyNamedTuple],
        ]

  private inline def fieldBuiltinsImpl[N <: Tuple, T <: Tuple]
      : Arr[(String, String, String)] =
    inline (erasedValue[N], erasedValue[T]) match
      case (_: EmptyTuple, _: EmptyTuple)                   => Arr()
      case (_: (name *: namesRest), _: (head *: typesRest)) =>
        val bt = summonInline[BuiltinType[head]]
        Arr(
          (
            constValue[name].asInstanceOf[String],
            bt.wgslBuiltin,
            bt.wgslType,
          ),
        ) ++ fieldBuiltinsImpl[namesRest, typesRest]

  // ===========================================================================
  // WGSL Struct Generation
  // ===========================================================================

  /** Generate a WGSL struct with @location annotations */
  inline def generateLocationStruct[T](structName: String): String =
    val names = fieldNames[T]
    val types = fieldWgslTypes[T]
    generateLocationStructFromLists(structName, names, types)

  private def generateLocationStructFromLists(
      structName: String,
      names: Arr[String],
      types: Arr[String],
  ): String =
    if names.isEmpty then ""
    else
      val fields = locationFields(names, types)
      s"struct $structName {\n${fields.join("\n")}\n}"

  /** `  @location(i) name: type,` per field. A plain loop: `zip` /
    * `zipWithIndex` on a `js.Array` go through `js.WrappedArray`.
    */
  private def locationFields(names: Arr[String], types: Arr[String]): Arr[String] =
    val fields = Arr[String]()
    var i = 0
    while i < names.length do
      fields.push(s"  @location($i) ${names(i)}: ${types(i)},")
      i += 1
    fields

  /** Generate a WGSL struct with @builtin annotations */
  inline def generateBuiltinStruct[T](structName: String): String =
    val builtins = fieldBuiltins[T]
    generateBuiltinStructFromList(structName, builtins)

  private def generateBuiltinStructFromList(
      structName: String,
      builtins: Arr[(String, String, String)],
  ): String =
    if builtins.isEmpty then ""
    else
      val fields = builtins.map { case (name, builtin, typ) =>
        s"  @builtin($builtin) $name: $typ,"
      }
      s"struct $structName {\n${fields.join("\n")}\n}"

  /** WGSL fragment-entry parameter list for builtin inputs that can't live in
    * the varyings struct — e.g. `, @builtin(front_facing) frontFacing: bool`.
    * Empty string when the fragment declares no extra builtin inputs.
    */
  inline def fragBuiltinParams[T]: String =
    buildFragBuiltinParams(fieldBuiltins[T])

  private def buildFragBuiltinParams(
      builtins: Arr[(String, String, String)],
  ): String =
    var s = ""
    var i = 0
    while i < builtins.length do
      val b = builtins(i)
      s = s + s", @builtin(${b._2}) ${b._1}: ${b._3}"
      i += 1
    s

  /** Generate a combined struct with both @location and @builtin fields */
  inline def generateCombinedStruct[Locations, Builtins](
      structName: String,
  ): String =
    val locNames = fieldNames[Locations]
    val locTypes = fieldWgslTypes[Locations]
    val builtins = fieldBuiltins[Builtins]
    generateCombinedStructFromLists(structName, locNames, locTypes, builtins)

  private def generateCombinedStructFromLists(
      structName: String,
      locNames: Arr[String],
      locTypes: Arr[String],
      builtins: Arr[(String, String, String)],
  ): String =
    val builtinFields = builtins.map { case (name, builtin, typ) =>
      s"  @builtin($builtin) $name: $typ,"
    }
    val allFields = locationFields(locNames, locTypes) ++ builtinFields
    if allFields.isEmpty then ""
    else s"struct $structName {\n${allFields.join("\n")}\n}"

  // ===========================================================================
  // Uniform Generation
  // ===========================================================================

  /** Generate uniform declarations from nested named tuples */
  inline def generateUniforms[T]: String =
    inline erasedValue[T] match
      case _: EmptyTuple    => ""
      case _: AnyNamedTuple =>
        // T is a named tuple like (group1: (...), group2: (...))
        // We need to iterate over the values (the inner named tuples)
        generateUniformsFromNamedTuple[T & AnyNamedTuple](0)
      case _ => ""

  private inline def generateUniformsFromNamedTuple[T <: AnyNamedTuple](
      groupIdx: Int,
  ): String =
    generateUniformsImpl[NamedTuple.DropNames[T]](groupIdx)

  private inline def generateUniformsImpl[T <: Tuple](groupIdx: Int): String =
    inline erasedValue[T] match
      case _: EmptyTuple     => ""
      case _: (head *: rest) =>
        val groupDecls = generateUniformGroup[head](groupIdx)
        val restDecls = generateUniformsImpl[rest](groupIdx + 1)
        if restDecls.isEmpty then groupDecls
        else s"$groupDecls\n$restDecls"

  private inline def generateUniformGroup[T](groupIdx: Int): String =
    inline erasedValue[T] match
      case _: EmptyTuple    => ""
      case _: AnyNamedTuple =>
        val names = fieldNames[T]
        val types = uniformFieldTypes[NamedTuple.DropNames[T & AnyNamedTuple]]
        generateUniformGroupFromLists(groupIdx, names, types)
      case _ => ""

  /** Extract WGSL type names, unwrapping
    * VertexUniform/FragmentUniform/SharedUniform
    */
  private inline def uniformFieldTypes[T <: Tuple]: Arr[String] =
    inline erasedValue[T] match
      case _: EmptyTuple     => Arr()
      case _: (head *: rest) =>
        Arr(unwrapUniformType[head]) ++ uniformFieldTypes[rest]

  /** Unwrap uniform wrapper types to get the inner WGSL type name */
  private inline def unwrapUniformType[T]: String =
    // For now, all wrapper types are just type aliases, so T is the actual type
    summonInline[WGSLType[T]].wgslName

  // ===========================================================================
  // Uniform Field Index Resolution (compile-time name → binding index)
  // ===========================================================================

  /** Resolve a field name to its binding index within a named tuple. Produces a
    * compile-time error if the name doesn't match any field.
    */
  inline def uniformFieldIndex[Name <: String, U]: Int =
    inline erasedValue[U] match
      case _: AnyNamedTuple =>
        uniformFieldIndexImpl[
          Name,
          NamedTuple.Names[U & AnyNamedTuple],
          0,
        ]

  private inline def uniformFieldIndexImpl[
      Name <: String,
      Names <: Tuple,
      Idx <: Int,
  ]: Int =
    inline erasedValue[Names] match
      case _: EmptyTuple =>
        error("Binding name not found in Uniforms type")
      case _: (name *: rest) =>
        inline constValue[name] match
          case _: Name => constValue[Idx]
          case _       =>
            uniformFieldIndexImpl[Name, rest, compiletime.ops.int.S[Idx]]

  /** Resolve the value type for a named field, unwrapping visibility wrappers.
    * Returns the inner type (e.g. Vec3 from FragmentUniform[Vec3]).
    */
  inline def uniformFieldType[Name <: String, U]: Any =
    inline erasedValue[U] match
      case _: AnyNamedTuple =>
        uniformFieldTypeImpl[
          Name,
          NamedTuple.Names[U & AnyNamedTuple],
          NamedTuple.DropNames[U & AnyNamedTuple],
        ]

  private inline def uniformFieldTypeImpl[
      Name <: String,
      Names <: Tuple,
      Types <: Tuple,
  ]: Any =
    inline (erasedValue[Names], erasedValue[Types]) match
      case (_: EmptyTuple, _) =>
        error("Binding name not found in Uniforms type")
      case (_: (name *: namesRest), _: (head *: typesRest)) =>
        inline constValue[name] match
          case _: Name => erasedValue[UnwrapUniform[head]]
          case _       =>
            uniformFieldTypeImpl[Name, namesRest, typesRest]

  /** Match type to unwrap visibility wrappers */
  type UnwrapUniform[T] = T match
    case VertexUniform[t]   => t
    case FragmentUniform[t] => t
    case SharedUniform[t]   => t
    case _                  => T

  /** Auto-wraps bare types with FragmentUniform; already-wrapped types pass
    * through. Used by layerShade to infer fragment visibility for all uniforms.
    */
  type WrapFragment[T] = T match
    case VertexUniform[?]   => T
    case FragmentUniform[?] => T
    case SharedUniform[?]   => T
    case _                  => FragmentUniform[T]

  /** Make (or update) the uniform binding for field `Name` of schema `U` from a
    * raw value.
    *
    * The schema is consulted for one reason: a value may not be able to carry
    * its own uniform type. The only such case today is a `UniformArray` field
    * bound from a plain `Arr` — the capacity `N` is not inferable from the
    * values, but it is right here in the field's declared type. Everything else
    * is stored as the value's own type, including an `Arr` whose element type
    * does not match; [[checkUniformFieldType]] rejects that one first.
    *
    * A `transparent inline` walk rather than a match type because `U` is
    * usually a named-tuple *alias*, which match types will not reduce. The
    * binding is built here, at the field, rather than returned as an adapted
    * value: an inline method body is typed against its abstract parameters, so
    * a refined result type would be lost on the way out.
    */
  inline def bindUniformFieldValue[Name <: String, V, U](
      device: GPUDevice,
      existing: BufferBinding[?, ?] | Null,
      value: V,
  ): BufferBinding[?, ?] =
    inline erasedValue[U] match
      case _: AnyNamedTuple =>
        bindFieldValueImpl[
          Name,
          V,
          NamedTuple.Names[U & AnyNamedTuple],
          NamedTuple.DropNames[U & AnyNamedTuple],
        ](device, existing, value)

  private inline def bindFieldValueImpl[
      Name <: String,
      V,
      Names <: Tuple,
      Types <: Tuple,
  ](
      device: GPUDevice,
      existing: BufferBinding[?, ?] | Null,
      value: V,
  ): BufferBinding[?, ?] =
    inline (erasedValue[Names], erasedValue[Types]) match
      case (_: EmptyTuple, _) =>
        error("Binding name not found in Uniforms type")
      case (_: (name *: namesRest), _: (head *: typesRest)) =>
        inline constValue[name] match
          case _: Name =>
            bindAsField[UnwrapUniform[head], V](device, existing, value)
          case _ =>
            bindFieldValueImpl[Name, V, namesRest, typesRest](
              device,
              existing,
              value,
            )

  /** `Arr[E]` is stored as the field's `UniformArray[E, N]`; everything else as
    * its own type. Both branches name the stored type explicitly — it must not
    * be inferred, or it widens to `Any` inside the enclosing inline body.
    */
  private inline def bindAsField[Expected, V](
      device: GPUDevice,
      existing: BufferBinding[?, ?] | Null,
      value: V,
  ): BufferBinding[?, ?] =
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
      existing: BufferBinding[?, ?] | Null,
      value: A,
  ): BufferBinding[?, ?] =
    if existing != null then
      existing.asInstanceOf[BufferBinding[A, ?]].set(value)
      existing
    else
      summonFrom:
        case uv: UniformValue[A, f] =>
          BufferBinding[A, f](device, value)(using uv)

  /** Compile-time check that V matches the expected type for field Name in U. V
    * can be the raw type T or a BufferBinding[T, ?] — both are accepted.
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
          case _: Name =>
            type Expected = UnwrapUniform[head]
            summonFrom:
              case _: (V =:= Expected)                   => ()
              case _: (V <:< BufferBinding[Expected, ?]) => ()
              case _                                     =>
                checkAdaptableFieldType[Expected, V]
          case _ =>
            checkFieldTypeImpl[Name, V, namesRest, typesRest]

  /** The value types a field accepts beyond its own: a plain `Arr` of the
    * element type for a `UniformArray` field (the capacity comes from the
    * schema, see [[adaptUniformFieldValue]]), and `Float` ↔ `Double` either way
    * since both map to WGSL f32.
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
              case _: (V =:= Double)                   => ()
              case _: (V <:< BufferBinding[Double, ?]) => ()
              case _                                   =>
                error(
                  "Binding type mismatch: value type does not match uniform field type",
                )
          case _: (Expected =:= Double) =>
            summonFrom:
              case _: (V =:= Float)                   => ()
              case _: (V <:< BufferBinding[Float, ?]) => ()
              case _                                  =>
                error(
                  "Binding type mismatch: value type does not match uniform field type",
                )
          case _ =>
            error(
              "Binding type mismatch: value type does not match uniform field type",
            )

  // ===========================================================================
  // Uniform Group List Generation
  // ===========================================================================

  private def generateUniformGroupFromLists(
      groupIdx: Int,
      names: Arr[String],
      types: Arr[String],
  ): String =
    val decls = Arr[String]()
    var i = 0
    while i < names.length do
      val name = names(i)
      val typ = types(i)
      decls.push(
        if typ == "sampler" then
          s"@group($groupIdx) @binding($i) var $name: sampler;"
        else s"@group($groupIdx) @binding($i) var<uniform> $name: $typ;",
      )
      i += 1
    decls.join("\n")

  // ===========================================================================
  // Panel Type Helpers
  // ===========================================================================

  /** Check at compile time if name N exists as a field in named tuple T. */
  inline def containsName[N <: String & Singleton, T]: Boolean =
    inline erasedValue[T] match
      case _: EmptyTuple    => false
      case _: AnyNamedTuple =>
        containsNameImpl[N, NamedTuple.Names[T & AnyNamedTuple]]
      case _ => false

  private inline def containsNameImpl[N <: String & Singleton, Names <: Tuple]
      : Boolean =
    inline erasedValue[Names] match
      case _: EmptyTuple     => false
      case _: (name *: rest) =>
        inline constValue[name] match
          case _: N => true
          case _    => containsNameImpl[N, rest]

  /** Resolve a panel field name to its binding index. */
  inline def panelFieldIndex[Name <: String, P]: Int =
    inline erasedValue[P] match
      case _: AnyNamedTuple =>
        uniformFieldIndexImpl[
          Name,
          NamedTuple.Names[P & AnyNamedTuple],
          0,
        ]

  /** Generate @group(1) WGSL declarations for all panel texture fields. */
  inline def generatePanelDeclarations[P]: String =
    inline erasedValue[P] match
      case _: EmptyTuple    => ""
      case _: AnyNamedTuple =>
        generatePanelDeclsImpl[
          NamedTuple.Names[P & AnyNamedTuple],
          NamedTuple.DropNames[P & AnyNamedTuple],
        ](0)
      case _ => ""

  /** WGSL texture type for a panel field marker: depth panels declare
    * `texture_depth_2d`, all others `texture_2d<f32>`.
    */
  private inline def panelTexWgslType[T]: String =
    inline erasedValue[T] match
      case _: FragmentDepthPanel => "texture_depth_2d"
      case _: VertexDepthPanel   => "texture_depth_2d"
      case _: SharedDepthPanel   => "texture_depth_2d"
      case _                     => "texture_2d<f32>"

  private inline def generatePanelDeclsImpl[
      Names <: Tuple,
      Types <: Tuple,
  ](bindingIdx: Int): String =
    inline (erasedValue[Names], erasedValue[Types]) match
      case (_: EmptyTuple, _: EmptyTuple)                   => ""
      case (_: (name *: namesRest), _: (head *: typesRest)) =>
        val fieldName = constValue[name].asInstanceOf[String]
        val texType = panelTexWgslType[head]
        val decl =
          s"@group(1) @binding($bindingIdx) var $fieldName: $texType;"
        val rest = generatePanelDeclsImpl[namesRest, typesRest](bindingIdx + 1)
        if rest.isEmpty then decl else s"$decl\n$rest"

  /** Compile-time check that field Name in U is a Sampler uniform. Used in
    * processEntry when binding a GPUSampler.
    */
  inline def checkSamplerFieldType[Name <: String, U]: Unit =
    inline erasedValue[U] match
      case _: AnyNamedTuple =>
        checkSamplerFieldImpl[
          Name,
          NamedTuple.Names[U & AnyNamedTuple],
          NamedTuple.DropNames[U & AnyNamedTuple],
        ]

  private inline def checkSamplerFieldImpl[
      Name <: String,
      Names <: Tuple,
      Types <: Tuple,
  ]: Unit =
    inline (erasedValue[Names], erasedValue[Types]) match
      case (_: EmptyTuple, _) =>
        error("Field not found in Uniforms type")
      case (_: (name *: namesRest), _: (head *: typesRest)) =>
        inline constValue[name] match
          case _: Name =>
            inline erasedValue[head] match
              case _: VertexUniform[Sampler]                   => ()
              case _: FragmentUniform[Sampler]                 => ()
              case _: SharedUniform[Sampler]                   => ()
              case _: trivalibs.graphics.math.gpu.Expr.Sampler => ()
              case _                                           =>
                error(
                  "This uniform field is not a Sampler — bind GPUSampler only to Sampler fields",
                )
          case _ =>
            checkSamplerFieldImpl[Name, namesRest, typesRest]
