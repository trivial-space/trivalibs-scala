package trivalibs.graphics.shader

import trivalibs.graphics.math.gpu.Expr.DepthTexture2D
import trivalibs.graphics.math.gpu.Expr.Texture2D
import trivalibs.graphics.painter.GPUBindGroupLayout
import trivalibs.graphics.painter.GPUDevice
import trivalibs.graphics.painter.GPUShaderStage
import trivalibs.utils.js.Arr
import trivalibs.utils.js.Dict
import trivalibs.utils.js.Obj
import trivalibs.utils.js.indexOf
import trivalibs.utils.js.set

import scala.NamedTuple.AnyNamedTuple
import scala.compiletime.*
import scala.scalajs.js

// =============================================================================
// Schema descriptors — one compile-time walk per schema, the rest at runtime
// =============================================================================

/** The fields of one schema (a named tuple of shader types), as collected by a
  * single compile-time walk: names, each field's [[WGSLType]] given (with its
  * visibility wrapper removed) and its stage visibility.
  *
  * Everything a shade derives from a schema — WGSL structs and declarations,
  * the vertex buffer layout, bind-group layouts, the name → slot tables — is
  * computed from this by plain library functions, once per shade, at setup. A
  * shade call site therefore expands one walk per schema instead of one per
  * derived property.
  */
final class SchemaFields:
  val names: Arr[String] = Arr()
  val types: Arr[WGSLType[?]] = Arr()
  val visibility: Arr[Int] = Arr()

  inline def length: Int = names.length
  inline def isEmpty: Boolean = names.length == 0

  def add(name: String, tpe: WGSLType[?], vis: Int): SchemaFields =
    names.push(name)
    types.push(tpe)
    visibility.push(vis)
    this

/** The fields of a builtin schema (`(position: BuiltinPosition)`, …). */
final class SchemaBuiltins:
  val names: Arr[String] = Arr()
  val types: Arr[BuiltinType[?]] = Arr()

  def add(name: String, tpe: BuiltinType[?]): SchemaBuiltins =
    names.push(name)
    types.push(tpe)
    this

object SchemaFields:
  private inline def bothStages: Int =
    GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT

  // ---- the walks ----

  /** Location fields (vertex outputs, fragment outputs, …). */
  inline def locations[T]: SchemaFields =
    inline erasedValue[T] match
      case _: EmptyTuple    => SchemaFields()
      case _: AnyNamedTuple =>
        locationsImpl[
          NamedTuple.Names[T & AnyNamedTuple],
          NamedTuple.DropNames[T & AnyNamedTuple],
        ](SchemaFields())

  private inline def locationsImpl[N <: Tuple, Ts <: Tuple](f: SchemaFields): SchemaFields =
    inline erasedValue[N] match
      case _: EmptyTuple => f
      case _: (n *: nr)  =>
        inline erasedValue[Ts] match
          case _: (h *: tr) =>
            locationsImpl[nr, tr](
              f.add(constValue[n].asInstanceOf[String], summonInline[WGSLType[h]], 0),
            )

  /** Vertex attribute fields: each must have an [[F32Type]] — a compile error
    * otherwise — and the given stored is that `F32Type`.
    */
  inline def attribs[T]: SchemaFields =
    inline erasedValue[T] match
      case _: EmptyTuple    => SchemaFields()
      case _: AnyNamedTuple =>
        attribsImpl[
          NamedTuple.Names[T & AnyNamedTuple],
          NamedTuple.DropNames[T & AnyNamedTuple],
        ](SchemaFields())

  private inline def attribsImpl[N <: Tuple, Ts <: Tuple](f: SchemaFields): SchemaFields =
    inline erasedValue[N] match
      case _: EmptyTuple => f
      case _: (n *: nr)  =>
        inline erasedValue[Ts] match
          case _: (h *: tr) =>
            attribsImpl[nr, tr](
              f.add(constValue[n].asInstanceOf[String], summonInline[F32Type[h]], 0),
            )

  /** The fields of a form's vertex schema, each with its [[F32Type]]. Like
    * [[attribs]], but also for vertices without names — a plain tuple or a
    * single type — whose fields are named `""`.
    */
  inline def vertex[A]: SchemaFields =
    inline erasedValue[A] match
      case _: Tuple         => unnamedImpl[A & Tuple](SchemaFields())
      case _: AnyNamedTuple => attribs[A]
      case _ => SchemaFields().add("", summonInline[F32Type[A]], 0)

  private inline def unnamedImpl[Ts <: Tuple](f: SchemaFields): SchemaFields =
    inline erasedValue[Ts] match
      case _: EmptyTuple => f
      case _: (h *: tr)  =>
        unnamedImpl[tr](f.add("", summonInline[F32Type[h]], 0))

  /** Uniform fields: the visibility wrappers are removed, and decide the
    * stage visibility; a bare field gets `bare` (both stages for a shape, the
    * fragment stage for a layer).
    */
  inline def uniforms[T](inline bare: Int): SchemaFields =
    inline erasedValue[T] match
      case _: EmptyTuple    => SchemaFields()
      case _: AnyNamedTuple =>
        uniformsImpl[
          NamedTuple.Names[T & AnyNamedTuple],
          NamedTuple.DropNames[T & AnyNamedTuple],
        ](SchemaFields(), bare)

  private inline def uniformsImpl[N <: Tuple, Ts <: Tuple](
      f: SchemaFields,
      inline bare: Int,
  ): SchemaFields =
    inline erasedValue[N] match
      case _: EmptyTuple => f
      case _: (n *: nr)  =>
        inline erasedValue[Ts] match
          case _: (h *: tr) =>
            val name = constValue[n].asInstanceOf[String]
            inline erasedValue[h] match
              case _: VertexUniform[t] =>
                f.add(name, summonInline[WGSLType[t]], GPUShaderStage.VERTEX)
              case _: FragmentUniform[t] =>
                f.add(name, summonInline[WGSLType[t]], GPUShaderStage.FRAGMENT)
              case _: SharedUniform[t] =>
                f.add(name, summonInline[WGSLType[t]], bothStages)
              case _ => f.add(name, summonInline[WGSLType[h]], bare)
            uniformsImpl[nr, tr](f, bare)

  /** Uniform groups: a named tuple of uniform schemas, one per bind group
    * (`(values: (mvp: Mat4, …))`).
    */
  inline def uniformGroups[T](inline bare: Int): Arr[SchemaFields] =
    inline erasedValue[T] match
      case _: EmptyTuple    => Arr()
      case _: AnyNamedTuple =>
        uniformGroupsImpl[NamedTuple.DropNames[T & AnyNamedTuple]](Arr(), bare)
      case _ => Arr()

  private inline def uniformGroupsImpl[Ts <: Tuple](
      groups: Arr[SchemaFields],
      inline bare: Int,
  ): Arr[SchemaFields] =
    inline erasedValue[Ts] match
      case _: EmptyTuple => groups
      case _: (h *: tr)  =>
        groups.push(uniforms[h](bare))
        uniformGroupsImpl[tr](groups, bare)

  /** Panel texture fields: the texture type (color or depth) and visibility
    * come from the panel marker.
    */
  inline def panels[T]: SchemaFields =
    inline erasedValue[T] match
      case _: EmptyTuple    => SchemaFields()
      case _: AnyNamedTuple =>
        panelsImpl[
          NamedTuple.Names[T & AnyNamedTuple],
          NamedTuple.DropNames[T & AnyNamedTuple],
        ](SchemaFields())

  private inline def panelsImpl[N <: Tuple, Ts <: Tuple](f: SchemaFields): SchemaFields =
    inline erasedValue[N] match
      case _: EmptyTuple => f
      case _: (n *: nr)  =>
        inline erasedValue[Ts] match
          case _: (h *: tr) =>
            val name = constValue[n].asInstanceOf[String]
            inline erasedValue[h] match
              case _: FragmentPanel =>
                f.add(name, color, GPUShaderStage.FRAGMENT)
              case _: VertexPanel => f.add(name, color, GPUShaderStage.VERTEX)
              case _: SharedPanel => f.add(name, color, bothStages)
              case _: FragmentDepthPanel =>
                f.add(name, depth, GPUShaderStage.FRAGMENT)
              case _: VertexDepthPanel =>
                f.add(name, depth, GPUShaderStage.VERTEX)
              case _: SharedDepthPanel => f.add(name, depth, bothStages)
              case _                   =>
                error(
                  "A panel field must be FragmentPanel, VertexPanel, SharedPanel or one of their Depth variants",
                )
            panelsImpl[nr, tr](f)

  /** Builtin fields (`@builtin(…)`). */
  inline def builtins[T]: SchemaBuiltins =
    inline erasedValue[T] match
      case _: EmptyTuple    => SchemaBuiltins()
      case _: AnyNamedTuple =>
        builtinsImpl[
          NamedTuple.Names[T & AnyNamedTuple],
          NamedTuple.DropNames[T & AnyNamedTuple],
        ](SchemaBuiltins())

  private inline def builtinsImpl[N <: Tuple, Ts <: Tuple](
      b: SchemaBuiltins,
  ): SchemaBuiltins =
    inline erasedValue[N] match
      case _: EmptyTuple => b
      case _: (n *: nr)  =>
        inline erasedValue[Ts] match
          case _: (h *: tr) =>
            builtinsImpl[nr, tr](
              b.add(
                constValue[n].asInstanceOf[String],
                summonInline[BuiltinType[h]],
              ),
            )

  private def color: WGSLType[?] = summon[WGSLType[Texture2D]]
  private def depth: WGSLType[?] = summon[WGSLType[DepthTexture2D]]

  // ---- the fixed schemas of the painter's shades, walked once ----

  /** `VertIn`: `vertexIndex`, `instanceIndex`. */
  val vertIn: SchemaBuiltins = builtins[VertIn]

  /** `VertOut`: `position`. */
  val vertOut: SchemaBuiltins = builtins[VertOut]

  /** `FragIn`: `frontFacing`. */
  val fragIn: SchemaBuiltins = builtins[FragIn]

  /** The layer shade's vertex input: `vertex_index`. */
  val layerVertIn: SchemaBuiltins =
    builtins[(vertex_index: BuiltinVertexIndex)]

  /** No builtins. */
  val none: SchemaBuiltins = SchemaBuiltins()

  /** `FragOut`: `color: Vec4`. */
  val fragOut: SchemaFields = locations[FragOut]

  /** The layer shade's varyings: `uv: Vec2`. */
  val layerVaryings: SchemaFields =
    locations[(uv: trivalibs.graphics.math.cpu.Vec2)]

  /** No fields. */
  val empty: SchemaFields = SchemaFields()

/** The fields of the vertex type `A` (see [[SchemaFields.vertex]]) as a type
  * class: `painter.form` needs them at runtime. Every vertex type has one,
  * derived where `A` is known, so code that makes forms of any type takes it as
  * a context bound: `def upload[A: VertexFields](…): Form[A]`.
  */
opaque type VertexFields[A] = SchemaFields

object VertexFields:
  inline given [A] => VertexFields[A] =
    // Without geometry nothing decides `A`, and the compiler picks either end.
    summonFrom:
      case _: (A =:= Nothing) => unknownVertex
      case _: (A =:= Any)     => unknownVertex
      case _                  => of[A](SchemaFields.vertex[A])

  private inline def unknownVertex: Nothing =
    error(
      "A form without geometry needs its vertex type: p.form[(position: Vec3, uv: Vec2)](…)",
    )

  def of[A](fields: SchemaFields): VertexFields[A] = fields

  extension [A](v: VertexFields[A]) def fields: SchemaFields = v

// =============================================================================
// Generation from the descriptors — plain functions, run once per shade
// =============================================================================

object schemaGen:

  /** A struct of `@location` fields followed by `@builtin` fields; empty when
    * both are.
    */
  def struct(name: String, locations: SchemaFields, builtins: SchemaBuiltins): String =
    val lines = Arr[String]()
    var i = 0
    while i < locations.length do
      lines.push(
        s"  @location($i) ${locations.names(i)}: ${locations.types(i).wgslName},",
      )
      i += 1
    i = 0
    while i < builtins.names.length do
      val b = builtins.types(i)
      lines.push(
        s"  @builtin(${b.wgslBuiltin}) ${builtins.names(i)}: ${b.wgslType},",
      )
      i += 1
    if lines.length == 0 then ""
    else s"struct $name {\n${lines.join("\n")}\n}"

  /** Fragment-entry parameters for builtin inputs that cannot live in the
    * varyings struct — e.g. `, @builtin(front_facing) frontFacing: bool`.
    */
  def fragBuiltinParams(builtins: SchemaBuiltins): String =
    var s = ""
    var i = 0
    while i < builtins.names.length do
      val b = builtins.types(i)
      s = s + s", @builtin(${b.wgslBuiltin}) ${builtins.names(i)}: ${b.wgslType}"
      i += 1
    s

  /** `@group(g) @binding(i) var<uniform> …` declarations, one group per entry
    * of `groups`.
    */
  def uniformDecls(groups: Arr[SchemaFields]): String =
    val decls = Arr[String]()
    var g = 0
    while g < groups.length do
      val f = groups(g)
      var i = 0
      while i < f.length do
        val name = f.names(i)
        val t = f.types(i)
        decls.push(
          if t.isSampler then s"@group($g) @binding($i) var $name: sampler;"
          else s"@group($g) @binding($i) var<uniform> $name: ${t.wgslName};",
        )
        i += 1
      g += 1
    decls.join("\n")

  /** `@group(1)` texture declarations for the panel fields. */
  def panelDecls(panels: SchemaFields): String =
    val decls = Arr[String]()
    var i = 0
    while i < panels.length do
      decls.push(
        s"@group(1) @binding($i) var ${panels.names(i)}: ${panels.types(i).wgslName};",
      )
      i += 1
    decls.join("\n")

  /** The complete shader module source. */
  def shader(
      attribs: SchemaFields,
      vertBuiltinIn: SchemaBuiltins,
      varyings: SchemaFields,
      vertBuiltinOut: SchemaBuiltins,
      fragBuiltinIn: SchemaBuiltins,
      fragOut: SchemaFields,
      uniformGroups: Arr[SchemaFields],
      helperFns: String,
      vertexBody: String,
      fragmentBody: String,
  ): String =
    val all = Arr(
      struct("VertexInput", attribs, vertBuiltinIn),
      struct("VertexOutput", varyings, vertBuiltinOut),
      struct("FragmentOutput", fragOut, SchemaFields.none),
      uniformDecls(uniformGroups),
      helperFns,
      s"""@vertex
fn vs_main(in: VertexInput) -> VertexOutput {
  var out: VertexOutput;
$vertexBody
  return out;
}""",
      s"""@fragment
fn fs_main(in: VertexOutput${fragBuiltinParams(fragBuiltinIn)}) -> FragmentOutput {
  var out: FragmentOutput;
$fragmentBody
  return out;
}""",
    )
    val parts = Arr[String]()
    var i = 0
    while i < all.length do
      if all(i).length > 0 then parts.push(all(i))
      i += 1
    parts.join("\n\n")

  /** WebGPU vertex buffer layout of the attribute fields (each an
    * [[F32Type]], see [[SchemaFields.attribs]]): packed f32 offsets, the same the
    * vertex writers use.
    */
  def vertexBufferLayout(attribs: SchemaFields): js.Dynamic =
    vertexBufferLayout(attribs, attribs)

  /** WebGPU vertex buffer layout for a shade that reads `attribs` from vertices
    * with the fields `vertex`: the shader locations count the attributes, the
    * offsets and the stride are those of the vertex. Attributes are found by
    * name, or by position when the vertex fields have no names (see
    * [[SchemaFields.vertex]]). [[VertexFit]] checks at compile time that every
    * attribute is there.
    */
  def vertexBufferLayout(
      attribs: SchemaFields,
      vertex: SchemaFields,
  ): js.Dynamic =
    val offsets = Arr[Int]()
    var stride = 0
    var i = 0
    while i < vertex.length do
      offsets.push(stride * 4)
      stride += vertex.types(i).asInstanceOf[F32Type[?]].floats
      i += 1
    // Not `!= ""`: on an array element that links the generic equality.
    val named = vertex.length > 0 && vertex.names(0).length > 0
    val attributes = Arr[js.Dynamic]()
    i = 0
    while i < attribs.length do
      val field = if named then vertex.names.indexOf(attribs.names(i)) else i
      attributes.push(
        Obj.literal(
          shaderLocation = i,
          offset = offsets(field),
          format = attribs.types(i).asInstanceOf[F32Type[?]].vertexFormat,
        ),
      )
      i += 1
    Obj.literal(arrayStride = stride * 4, attributes = attributes)

  /** Bind-group layout entries of a uniform group: a sampler or a uniform
    * buffer per field, with its stage visibility.
    */
  def bindGroupEntries(uniforms: SchemaFields): Arr[js.Dynamic] =
    val entries = Arr[js.Dynamic]()
    var i = 0
    while i < uniforms.length do
      entries.push(
        if uniforms.types(i).isSampler then
          Obj.literal(
            binding = i,
            visibility = uniforms.visibility(i),
            sampler = Obj.literal(),
          )
        else
          Obj.literal(
            binding = i,
            visibility = uniforms.visibility(i),
            buffer = Obj.literal(`type` = "uniform"),
          ),
      )
      i += 1
    entries

  /** One bind-group layout per uniform group. */
  def bindGroupLayouts(
      device: GPUDevice,
      groups: Arr[SchemaFields],
  ): Arr[GPUBindGroupLayout] =
    val out = Arr[GPUBindGroupLayout]()
    var g = 0
    while g < groups.length do
      out.push(
        device.createBindGroupLayout(
          Obj.literal(entries = bindGroupEntries(groups(g))),
        ),
      )
      g += 1
    out

  /** The `@group(1)` bind-group layout of the panel textures; `null` when
    * there are none.
    */
  def panelBindGroupLayout(
      device: GPUDevice,
      panels: SchemaFields,
  ): GPUBindGroupLayout | Null =
    if panels.isEmpty then null
    else
      val entries = Arr[js.Dynamic]()
      var i = 0
      while i < panels.length do
        entries.push(
          Obj.literal(
            binding = i,
            visibility = panels.visibility(i),
            texture =
              if panels.types(i).isDepthTexture then
                Obj.literal(sampleType = "depth")
              else Obj.literal(),
          ),
        )
        i += 1
      device.createBindGroupLayout(Obj.literal(entries = entries))

  /** Field name → slot index. */
  def indices(fields: SchemaFields): Dict[Int] =
    val dict = Dict[Int]()
    var i = 0
    while i < fields.length do
      dict.set(fields.names(i), i)
      i += 1
    dict
