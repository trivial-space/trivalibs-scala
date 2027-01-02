package trivalibs.graphics.painter

import trivalibs.graphics.buffers.VertexArray
import trivalibs.graphics.geometry.BufferedGeometry
import trivalibs.graphics.geometry.PrimitiveTopology
import trivalibs.graphics.painter.*
import trivalibs.graphics.shader.SchemaFields
import trivalibs.utils.js.*

import scala.scalajs.js.typedarray.ArrayBuffer
import scala.scalajs.js.typedarray.Uint16Array
import scala.scalajs.js.typedarray.Uint32Array
import scala.scalajs.js.typedarray.Uint8Array

/** WebGPU buffer sizes and writes must be a non-zero multiple of 4 bytes. */
private inline def paddedBufferSize(size: Int): Int =
  val p = (size + 3) & ~3
  if p < 4 then 4 else p

/** One vertex buffer (plus optional index buffer) of a [[Form]].
  *
  * Allocated capacity (`maxSize`) is tracked separately from the bytes
  * currently in use (`currentSize`): an upload reuses the existing `GPUBuffer`
  * whenever the new data still fits, and the draw binds only the live slice —
  * so a smaller upload can never leak vertices from a previous, larger one.
  */
private[painter] class FormBuffers:
  var vertexBuffer: Opt[GPUBuffer] = null
  var vertexBufferMaxSize: Int = 0
  var vertexBufferCurrentSize: Int = 0
  var vertexCount: Int = 0
  var indexBuffer: Opt[GPUBuffer] = null
  var indexBufferMaxSize: Int = 0
  var indexBufferCurrentSize: Int = 0
  var indexCount: Int = 0
  var indexFormat: String = "uint16"

  /** The topology of the uploaded geometry, `null` if it has none. */
  var topology: Opt[PrimitiveTopology] = null

/** The fields of a form's vertices, in buffer order (see
  * [[SchemaFields.vertex]]). One object per distinct layout and painter:
  * [[Painter.vertexLayout]] hands out the same one for equal fields, so its
  * `id` stands for the layout in the pipeline cache key.
  */
private[painter] final class VertexLayout(val id: Int, val fields: SchemaFields)

/** The topology of the first `count` buffers, or `null` if none has one. An
  * error if they differ, because a form draws all its buffers with one.
  */
private[painter] def sharedTopology(
    buffers: Arr[FormBuffers],
    count: Int,
): Opt[PrimitiveTopology] =
  var shared: Opt[PrimitiveTopology] = null
  var i = 0
  while i < count do
    val own = buffers(i).topology
    if own != null then
      if shared == null then shared = own
      else if shared != own then
        throw jsError(
          s"The geometries of a form need the same topology, found $shared and $own. Use one form for each, or set `topology` on the form to choose one for all.",
        )
    i += 1
  shared

/** GPU geometry for a [[Shape]]: one or more vertex buffers (each with an
  * optional index buffer) plus topology and front-face winding. Create via
  * [[Painter.form]]; reassign geometry later with [[set]].
  *
  * `A` is the vertex type, e.g. `Form[(position: Vec3, uv: Vec2)]`. A form can
  * hold more attributes than a shade reads: every shade takes the ones it needs
  * by name, so one form, uploaded once, serves many shades. [[Painter.shape]]
  * checks at compile time that the form has them. If `A` has no names (a
  * plain tuple), a shade has to list all fields in their order instead.
  *
  * A form holding several buffers draws them in sequence with the same
  * pipeline, bind groups, topology and front face — one shape, N geometry
  * chunks. That is what a split polyline needs: `line2d` cuts a stroke into
  * fragments at sharp corners, and all fragments stay one drawable.
  *
  * Uploads are grow-only: the GPU buffer is reused while the new data fits and
  * only reallocated when it exceeds the current capacity, so per-frame geometry
  * updates don't thrash the allocator.
  */
class Form[A] private[painter] (
    private[painter] val painter: Painter,
    private[painter] val layout: VertexLayout,
):
  private[painter] val buffers: Arr[FormBuffers] = Arr()
  private[painter] var activeBuffers: Int = 0

  /** The topology the form is drawn with, see [[refreshTopology]]. */
  private[painter] var topology: PrimitiveTopology =
    PrimitiveTopology.TriangleList
  private[painter] var frontFace: FrontFace = FrontFace.CCW

  /** The topology set on the form itself, `null` to take the one of the
    * geometry.
    */
  private var ownTopology: Opt[PrimitiveTopology] = null

  /** The index format shared by all indexed buffers of this form, or `null`
    * when nothing is indexed. A strip-topology pipeline has to declare it (see
    * `stripIndexFormat` in `Painter.getPipeline`), which is why all buffers are
    * normalized to one format on upload.
    */
  private[painter] var indexFormat: Opt[String] = null

  /** (Re)upload geometry and set topology/front-face; returns `this`. Only
    * provided args change. The vertex type stays: new geometry has the same
    * `A`.
    *
    * Geometry comes as either a `BufferedGeometry` (from the geometry/mesh
    * helpers, may include indices) or a raw `VertexArray` (from
    * `allocateAttribs`), singly or as an `Arr` of buffers drawn in sequence.
    * The plural forms win over the singular ones, and buffers left over from a
    * previous, longer upload become inactive.
    *
    * A vertex-only upload (`vertices` / `verticesAll`) clears the index buffer
    * of the buffers it writes — vertices and indices are always set together.
    *
    * The topology comes from the geometry, and is a triangle list if that has
    * none, as with raw vertices. A `topology` set on the form, here or in an
    * earlier call, wins over it and stays for all later geometry, until
    * `topology = null` goes back to the one of the geometry.
    */
  def set(
      geometry: Maybe[BufferedGeometry[A]] = Maybe.Not,
      vertices: Maybe[VertexArray[A]] = Maybe.Not,
      geometries: Maybe[Arr[BufferedGeometry[A]]] = Maybe.Not,
      verticesAll: Maybe[Arr[VertexArray[A]]] = Maybe.Not,
      topology: Maybe[Opt[PrimitiveTopology]] = Maybe.Not,
      frontFace: Maybe[FrontFace] = Maybe.Not,
  ): this.type =
    topology.foreach(v => ownTopology = v)
    frontFace.foreach(v => this.frontFace = v)
    geometry.foreach: geo =>
      upload(0, geo.vertices, geo.indices, geo.topology, false)
      activeBuffers = 1
      refreshIndexFormat()
    vertices.foreach: verts =>
      upload(0, verts, null, null, false)
      activeBuffers = 1
      refreshIndexFormat()
    geometries.foreach: geos =>
      // One form draws all its buffers through one pipeline, and a
      // strip-topology pipeline declares a single index format — so if any
      // geometry needs 32-bit indices, they all get widened to 32 bit.
      var use32 = false
      var i = 0
      while i < geos.length do
        val idx = geos(i).indices
        if idx != null && idx.isInstanceOf[Uint32Array] then use32 = true
        i += 1
      i = 0
      while i < geos.length do
        val geo = geos(i)
        upload(i, geo.vertices, geo.indices, geo.topology, use32)
        i += 1
      activeBuffers = geos.length
      refreshIndexFormat()
    verticesAll.foreach: all =>
      var i = 0
      while i < all.length do
        upload(i, all(i), null, null, false)
        i += 1
      activeBuffers = all.length
      refreshIndexFormat()
    refreshTopology()
    this

  /** The form's own topology, or else the one of its geometry, or else a
    * triangle list.
    */
  private def refreshTopology(): Unit =
    val own = ownTopology
    if own != null then topology = own
    else
      topology = sharedTopology(buffers, activeBuffers)
        .getOr(PrimitiveTopology.TriangleList)

  /** The format of the first indexed active buffer — they all share one after
    * `set` (see the widening above), so the first one speaks for the form.
    */
  private def refreshIndexFormat(): Unit =
    var format: Opt[String] = null
    var i = 0
    while i < activeBuffers do
      val b = buffers(i)
      if format == null && b.indexCount > 0 then format = b.indexFormat
      i += 1
    indexFormat = format

  private def upload[A](
      index: Int,
      verts: VertexArray[A],
      indices: Opt[Uint16Array | Uint32Array],
      topology: Opt[PrimitiveTopology],
      widenTo32: Boolean,
  ): Unit =
    while buffers.length <= index do buffers.push(FormBuffers())
    val b = buffers(index)
    b.topology = topology
    uploadVertices(b, verts)
    if indices != null then uploadIndices(b, indices, widenTo32)
    else
      b.indexCount = 0
      b.indexBufferCurrentSize = 0

  private def uploadVertices[A](
      b: FormBuffers,
      verts: VertexArray[A],
  ): Unit =
    val data = verts.data.buffer
    val size = data.byteLength
    val padded = paddedBufferSize(size)
    if b.vertexBuffer == null || b.vertexBufferMaxSize < padded then
      if b.vertexBuffer != null then b.vertexBuffer.get.destroy()
      b.vertexBuffer = painter.device.createBuffer(
        Obj.literal(
          size = padded,
          usage = GPUBufferUsage.VERTEX | GPUBufferUsage.COPY_DST,
        ),
      )
      b.vertexBufferMaxSize = padded
    painter.queue.writeBuffer(b.vertexBuffer.get, 0.0, alignedData(data))
    b.vertexBufferCurrentSize = size
    b.vertexCount = verts.length

  private def uploadIndices(
      b: FormBuffers,
      raw: Uint16Array | Uint32Array,
      widenTo32: Boolean,
  ): Unit =
    var count = 0
    val data: ArrayBuffer =
      if raw.isInstanceOf[Uint16Array] && widenTo32 then
        val u16 = raw.asInstanceOf[Uint16Array]
        val u32 = new Uint32Array(u16.length)
        var i = 0
        while i < u16.length do
          u32(i) = u16(i)
          i += 1
        count = u32.length
        b.indexFormat = "uint32"
        u32.buffer
      else if raw.isInstanceOf[Uint16Array] then
        val u16 = raw.asInstanceOf[Uint16Array]
        count = u16.length
        b.indexFormat = "uint16"
        u16.buffer
      else
        val u32 = raw.asInstanceOf[Uint32Array]
        count = u32.length
        b.indexFormat = "uint32"
        u32.buffer
    val size = data.byteLength
    val padded = paddedBufferSize(size)
    if b.indexBuffer == null || b.indexBufferMaxSize < padded then
      if b.indexBuffer != null then b.indexBuffer.get.destroy()
      b.indexBuffer = painter.device.createBuffer(
        Obj.literal(
          size = padded,
          usage = GPUBufferUsage.INDEX | GPUBufferUsage.COPY_DST,
        ),
      )
      b.indexBufferMaxSize = padded
    painter.queue.writeBuffer(b.indexBuffer.get, 0.0, alignedData(data))
    b.indexBufferCurrentSize = size
    b.indexCount = count

  /** A write must cover a whole multiple of 4 bytes — an odd `uint16` index
    * count is padded into an aligned copy.
    */
  private def alignedData(data: ArrayBuffer): ArrayBuffer =
    val size = data.byteLength
    if (size & 3) == 0 then data
    else
      val out = new ArrayBuffer(paddedBufferSize(size))
      new Uint8Array(out).set(new Uint8Array(data))
      out
