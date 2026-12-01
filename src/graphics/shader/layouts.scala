package trivalibs.graphics.shader

import trivalibs.graphics.math.gpu.Expr.Sampler
import trivalibs.graphics.painter.GPUBindGroupLayout
import trivalibs.graphics.painter.GPUDevice
import trivalibs.graphics.painter.GPUPipelineLayout
import trivalibs.graphics.painter.GPUShaderStage
import trivalibs.utils.js.Arr
import trivalibs.utils.js.Obj

import scala.NamedTuple.AnyNamedTuple
import scala.compiletime.*
import scala.scalajs.js

/** Utilities for deriving WebGPU buffer layouts from Scala types at compile
  * time
  */
object layouts:

  // ===========================================================================
  // Vertex Buffer Layout Derivation
  // ===========================================================================

  /** The [[F32Type]] of every field of a vertex schema, in order. One walk
    * over the schema; formats, sizes and offsets are read from the result at
    * runtime, where they are plain values on the givens.
    */
  inline def fieldF32Types[T]: Arr[F32Type[?]] =
    inline erasedValue[T] match
      case _: EmptyTuple    => Arr()
      case _: AnyNamedTuple =>
        fieldF32TypesImpl[NamedTuple.DropNames[T & AnyNamedTuple]]

  private inline def fieldF32TypesImpl[T <: Tuple]: Arr[F32Type[?]] =
    inline erasedValue[T] match
      case _: EmptyTuple     => Arr()
      case _: (head *: rest) =>
        Arr[F32Type[?]](summonInline[F32Type[head]]) ++
          fieldF32TypesImpl[rest]

  /** Derive WebGPU vertex buffer layout descriptor from shader Attribs type.
    *
    * Returns a js.Dynamic object suitable for use in pipeline.vertex.buffers:
    * {{{
    * {
    *   arrayStride: 24,
    *   attributes: [
    *     { shaderLocation: 0, offset: 0, format: "float32x2" },
    *     { shaderLocation: 1, offset: 8, format: "float32x4" }
    *   ]
    * }
    * }}}
    * Offsets and stride are the packed sizes the vertex writers use
    * ([[trivalibs.graphics.buffers.F32Layout]]), from the same givens.
    */
  inline def vertexBufferLayout[Attribs]: js.Dynamic =
    vertexBufferLayoutOf(fieldF32Types[Attribs])

  /** [[vertexBufferLayout]] from the field types of a schema. */
  def vertexBufferLayoutOf(fields: Arr[F32Type[?]]): js.Dynamic =
    val attributes = Arr[js.Dynamic]()
    var offset = 0
    var i = 0
    while i < fields.length do
      val f = fields(i)
      attributes.push(
        Obj.literal(
          shaderLocation = i,
          offset = offset * 4,
          format = f.vertexFormat,
        ),
      )
      offset += f.floats
      i += 1
    Obj.literal(
      arrayStride = offset * 4,
      attributes = attributes,
    )

  // ===========================================================================
  // Bind Group Layout Derivation
  // ===========================================================================

  /** Extract shader stage visibility flags from uniform wrapper types */
  private inline def visibilityFlags[T]: Int =
    inline erasedValue[T] match
      case _: VertexUniform[?]   => GPUShaderStage.VERTEX
      case _: FragmentUniform[?] => GPUShaderStage.FRAGMENT
      case _: SharedUniform[?]   =>
        GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT
      case _ => GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT

  /** Derive bind group layout entries for a single group (inner named tuple) */
  private inline def bindGroupEntries[T]: Arr[js.Dynamic] =
    inline erasedValue[T] match
      case _: EmptyTuple    => Arr()
      case _: AnyNamedTuple =>
        bindGroupEntriesImpl[NamedTuple.DropNames[T & AnyNamedTuple]](0)
      case _ => Arr()

  private inline def bindGroupEntriesImpl[T <: Tuple](
      bindingIdx: Int,
  ): Arr[js.Dynamic] =
    inline erasedValue[T] match
      case _: EmptyTuple     => Arr()
      case _: (head *: rest) =>
        val entry = inline erasedValue[head] match
          case _: VertexUniform[Sampler] =>
            Obj.literal(
              binding = bindingIdx,
              visibility = GPUShaderStage.VERTEX,
              sampler = Obj.literal(),
            )
          case _: FragmentUniform[Sampler] =>
            Obj.literal(
              binding = bindingIdx,
              visibility = GPUShaderStage.FRAGMENT,
              sampler = Obj.literal(),
            )
          case _: SharedUniform[Sampler] =>
            Obj.literal(
              binding = bindingIdx,
              visibility = GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT,
              sampler = Obj.literal(),
            )
          case _ =>
            Obj.literal(
              binding = bindingIdx,
              visibility = visibilityFlags[head],
              buffer = Obj.literal(`type` = "uniform"),
            )
        Arr(entry) ++ bindGroupEntriesImpl[rest](bindingIdx + 1)

  /** Derive all bind group layout descriptors from the full Uniforms type.
    * Returns one entry array per group.
    */
  inline def bindGroupLayoutDescriptors[Uniforms]: Arr[Arr[js.Dynamic]] =
    inline erasedValue[Uniforms] match
      case _: EmptyTuple    => Arr()
      case _: AnyNamedTuple =>
        bindGroupLayoutsImpl[NamedTuple.DropNames[Uniforms & AnyNamedTuple]]
      case _ => Arr()

  private inline def bindGroupLayoutsImpl[T <: Tuple]: Arr[Arr[js.Dynamic]] =
    inline erasedValue[T] match
      case _: EmptyTuple     => Arr()
      case _: (head *: rest) =>
        Arr(bindGroupEntries[head]) ++ bindGroupLayoutsImpl[rest]

  /** Create bind group layouts from the Uniforms type parameter */
  inline def createBindGroupLayouts[Uniforms](
      device: GPUDevice,
  ): Arr[GPUBindGroupLayout] =
    val descriptors = bindGroupLayoutDescriptors[Uniforms]
    val result = Arr[GPUBindGroupLayout]()
    for entries <- descriptors do
      result.push(
        device.createBindGroupLayout(
          Obj.literal(entries = entries),
        ),
      )
    result

  /** Create a pipeline layout from bind group layouts */
  def createPipelineLayout(
      device: GPUDevice,
      bindGroupLayouts: Arr[GPUBindGroupLayout],
  ): GPUPipelineLayout =
    device.createPipelineLayout(
      Obj.literal(bindGroupLayouts = bindGroupLayouts),
    )

  /** Create both bind group layouts and pipeline layout from the Uniforms type
    */
  inline def createPipelineLayoutFromUniforms[Uniforms](
      device: GPUDevice,
  ): (Arr[GPUBindGroupLayout], GPUPipelineLayout) =
    val bgLayouts = createBindGroupLayouts[Uniforms](device)
    val pipelineLayout = createPipelineLayout(device, bgLayouts)
    (bgLayouts, pipelineLayout)

  // ===========================================================================
  // Panel Bind Group Layout (Group 1)
  // ===========================================================================

  /** Derive visibility flags from a panel wrapper type */
  private inline def panelVisibilityFlags[T]: Int =
    inline erasedValue[T] match
      case _: FragmentPanel => GPUShaderStage.FRAGMENT
      case _: VertexPanel   => GPUShaderStage.VERTEX
      case _: SharedPanel   => GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT
      case _: FragmentDepthPanel => GPUShaderStage.FRAGMENT
      case _: VertexDepthPanel   => GPUShaderStage.VERTEX
      case _: SharedDepthPanel   =>
        GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT
      case _ => GPUShaderStage.FRAGMENT

  /** Texture bind-group entry for a panel field: depth panels declare
    * `sampleType: "depth"`, all others the default (filterable float).
    */
  private inline def panelTextureLayout[T]: js.Dynamic =
    inline erasedValue[T] match
      case _: FragmentDepthPanel => Obj.literal(sampleType = "depth")
      case _: VertexDepthPanel   => Obj.literal(sampleType = "depth")
      case _: SharedDepthPanel   => Obj.literal(sampleType = "depth")
      case _                     => Obj.literal()

  private inline def panelBindGroupEntries[P]: Arr[js.Dynamic] =
    inline erasedValue[P] match
      case _: EmptyTuple    => Arr()
      case _: AnyNamedTuple =>
        panelBindGroupEntriesImpl[NamedTuple.DropNames[P & AnyNamedTuple]](0)
      case _ => Arr()

  private inline def panelBindGroupEntriesImpl[T <: Tuple](
      bindingIdx: Int,
  ): Arr[js.Dynamic] =
    inline erasedValue[T] match
      case _: EmptyTuple     => Arr()
      case _: (head *: rest) =>
        val entry = Obj.literal(
          binding = bindingIdx,
          visibility = panelVisibilityFlags[head],
          texture = panelTextureLayout[head],
        )
        Arr(entry) ++ panelBindGroupEntriesImpl[rest](bindingIdx + 1)

  /** Create the group 1 bind group layout for panel texture bindings. Returns
    * null when P = EmptyTuple.
    */
  inline def createPanelBindGroupLayout[P](
      device: GPUDevice,
  ): GPUBindGroupLayout | Null =
    inline erasedValue[P] match
      case _: EmptyTuple => null
      case _             =>
        val entries = panelBindGroupEntries[P]
        device.createBindGroupLayout(Obj.literal(entries = entries))
