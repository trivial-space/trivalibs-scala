package trivalibs.graphics.shader

import trivalibs.graphics.painter.GPUBindGroupLayout
import trivalibs.graphics.painter.GPUDevice
import trivalibs.graphics.painter.GPUPipelineLayout
import trivalibs.utils.js.Arr
import trivalibs.utils.js.Obj

import scala.scalajs.js

/** WebGPU layout descriptors from shader schemas. The derivations run on
  * [[SchemaFields]] (one walk per schema) through [[schemaGen]]; these are the entry
  * points that take the schema type.
  */
object layouts:

  /** WebGPU vertex buffer layout of an attribute schema:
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
    schemaGen.vertexBufferLayout(SchemaFields.attribs[Attribs])

  /** Create a pipeline layout from bind group layouts */
  def createPipelineLayout(
      device: GPUDevice,
      bindGroupLayouts: Arr[GPUBindGroupLayout],
  ): GPUPipelineLayout =
    device.createPipelineLayout(
      Obj.literal(bindGroupLayouts = bindGroupLayouts),
    )
