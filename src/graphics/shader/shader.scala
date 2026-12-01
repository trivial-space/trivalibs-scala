package trivalibs.graphics.shader

import trivalibs.graphics.painter.GPUBindGroupLayout
import trivalibs.graphics.painter.GPUDevice
import trivalibs.graphics.painter.GPUPipelineLayout
import trivalibs.graphics.painter.GPUShaderStage
import trivalibs.utils.js.Arr

import scala.scalajs.js

/** Complete shader definition with all type parameters
  *
  * Type parameters are unconstrained to allow EmptyTuple (None) for optional
  * fields. The derive functions handle type checking at compile time via inline
  * matches.
  */
case class ShaderDef[
    Attribs, // Custom vertex attributes (@location)
    Varyings, // Vertex out = Fragment in (custom @location)
    Uniforms, // Tuple of NamedTuples with visibility wrappers
    VertBuiltinIn, // @builtin inputs (default: None)
    VertBuiltinOut, // @builtin outputs (default: VertOut)
    FragBuiltinIn, // @builtin inputs (default: None)
    FragmentOut, // Custom outputs (default: FragOut)
](
    vertexBody: String,
    fragmentBody: String,
    helperFns: String = "",
):

  /** Derive WebGPU vertex buffer layout descriptor from the Attribs type */
  inline def vertexBufferLayout: js.Dynamic =
    schemaGen.vertexBufferLayout(SchemaFields.attribs[Attribs])

  /** Create bind group layouts from the Uniforms type */
  inline def createBindGroupLayouts(
      device: GPUDevice,
  ): Arr[GPUBindGroupLayout] =
    schemaGen.bindGroupLayouts(device, SchemaFields.uniformGroups[Uniforms](bothStages))

  /** Create both bind group layouts and pipeline layout from the Uniforms type
    */
  inline def createPipelineLayout(
      device: GPUDevice,
  ): (Arr[GPUBindGroupLayout], GPUPipelineLayout) =
    val bgls = createBindGroupLayouts(device)
    (bgls, layouts.createPipelineLayout(device, bgls))

  /** Generate complete WGSL shader code. One walk per schema; the text is
    * built by [[schemaGen.shader]].
    */
  inline def generateWGSL: String =
    schemaGen.shader(
      SchemaFields.locations[Attribs],
      SchemaFields.builtins[VertBuiltinIn],
      SchemaFields.locations[Varyings],
      SchemaFields.builtins[VertBuiltinOut],
      SchemaFields.builtins[FragBuiltinIn],
      SchemaFields.locations[FragmentOut],
      SchemaFields.uniformGroups[Uniforms](bothStages),
      helperFns,
      vertexBody,
      fragmentBody,
    )

  private inline def bothStages: Int =
    GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT

/** Factory object with convenient constructors */
object Shader:
  /** Simple API with sensible defaults
    *
    * Defaults:
    *   - VertBuiltinIn = None
    *   - VertBuiltinOut = VertOut (position: BuiltinPosition)
    *   - FragBuiltinIn = None
    *   - FragmentOut = FragOut (color: Vec4)
    */
  def apply[A, V, U](
      vertexBody: String,
      fragmentBody: String,
      helperFns: String = "",
  ): ShaderDef[A, V, U, None, VertOut, None, FragOut] =
    new ShaderDef[A, V, U, None, VertOut, None, FragOut](
      vertexBody,
      fragmentBody,
      helperFns,
    )

  /** Full API for custom builtins or fragment outputs */
  def full[A, V, U, VBI, VBO, FBI, FO](
      vertexBody: String,
      fragmentBody: String,
      helperFns: String = "",
  ): ShaderDef[A, V, U, VBI, VBO, FBI, FO] =
    new ShaderDef[A, V, U, VBI, VBO, FBI, FO](
      vertexBody,
      fragmentBody,
      helperFns,
    )
