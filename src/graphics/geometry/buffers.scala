package trivalibs.graphics.geometry

import trivalibs.graphics.buffers.F32Array
import trivalibs.graphics.buffers.F32Layout
import trivalibs.graphics.buffers.PrimitiveTopology
import trivalibs.graphics.buffers.VertexArray
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.Vec2Tuple
import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.Vec3Tuple
import trivalibs.graphics.shader.F32Type
import trivalibs.utils.ClassFields
import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given

import scala.NamedTuple.AnyNamedTuple
import scala.compiletime.*
import scala.scalajs.js
import scala.scalajs.js.typedarray.Uint16Array
import scala.scalajs.js.typedarray.Uint32Array

// ===========================================================================
// WithNormal — append (normal: Vec3) to a vertex schema
// ===========================================================================

/** Append `(normal: Vec3)` to a vertex-attribs named tuple — the vertex type of
  * geometry built with a `…WithNormal` [[MeshBufferType]] or
  * [[facesToBufferedGeometryWithNormal]]. E.g. for
  * `type V = (position: Vec3, uv: Vec2)` it is `WithNormal[V]` =
  * `(position: Vec3, uv: Vec2, normal: Vec3)`.
  */
type WithNormal[T] = T match
  case NamedTuple.NamedTuple[names, values] =>
    NamedTuple.NamedTuple[
      Tuple.Append[names, "normal"],
      Tuple.Append[values, Vec3],
    ]

// ===========================================================================
// BufferedGeometry + builders
// ===========================================================================

/** Packed geometry on the CPU: the vertices of schema `A` in one typed array,
  * plus optional indices. No GPU state. The output of the geometry library and
  * the exchange format with everything outside, such as
  * `painter.form(geometry = …)`, which uploads it. Built by
  * [[facesToBufferedGeometry]], [[facesToBufferedGeometryWithNormal]],
  * [[toBufferedGeometry]] and `Line.toBufferedGeometry`.
  *
  * `topology` says how the vertices form triangles, lines or points. All
  * builders here set it. `null` leaves it open: a new form then takes a triangle
  * list.
  */
class BufferedGeometry[A](
    val vertices: VertexArray[A],
    val indices: Opt[Uint16Array | Uint32Array],
    val topology: Opt[PrimitiveTopology] = null,
)

// ---------------------------------------------------------------------------
// MeshBufferType — phantom-typed strategy tag. The Extra type parameter
// says which fields the buffer appends to the vertex schema. Both
// MeshBufferType and the Extra markers are opaque, so user code cannot
// construct new values; the inline match below is closed by the named vals.
// ---------------------------------------------------------------------------

/** How [[toBufferedGeometry]] turns a [[Mesh]] into vertex + index buffers. The
  * `Extra` type param tracks any extra buffer fields (e.g. a generated normal),
  * which become part of the vertex type (see [[WithNormal]]).
  */
opaque type MeshBufferType[Extra <: Tuple] = Int

object MeshBufferType:
  opaque type NoExtra <: Tuple = EmptyTuple
  opaque type WithNormal <: Tuple = Vec3 *: EmptyTuple

  /** One vertex per face-corner (faces don't share vertices); indexed by
    * triangulating each face. The common default.
    */
  val FaceVertices: MeshBufferType[NoExtra] = 0

  /** De-duplicated vertices shared between faces (smaller buffer, smooth
    * shading); indexed.
    */
  val CompactVertices: MeshBufferType[NoExtra] = 1

  /** [[FaceVertices]] plus a generated per-face (flat) normal appended to each
    * vertex — pair the shader attribs with [[WithNormal]].
    */
  val FaceVerticesWithFaceNormal: MeshBufferType[WithNormal] = 2

  /** [[FaceVertices]] plus a per-vertex (smoothed) normal. */
  val FaceVerticesWithVertexNormal: MeshBufferType[WithNormal] = 3

  /** [[CompactVertices]] plus a per-vertex normal. */
  val CompactVerticesWithNormal: MeshBufferType[WithNormal] = 4

/** Writes one vertex `T` at a word offset of the array. A JS function: built at
  * the call site, where the schema is known, so its body is plain stores.
  */
type VertexWriter[T] = js.Function3[T, F32Array, Int, Unit]

/** [[VertexWriter]] that also writes a normal after the vertex's own fields. */
type VertexNormalWriter[T] = js.Function4[T, Vec3, F32Array, Int, Unit]

/** [[WithNormal]] for a vertex without names that has its own [[Pos3d]], such
  * as a plain tuple: the normal is the last field, without a name too, so a
  * shade reads all of them by order.
  */
type UnnamedWithNormal[T] = T match
  case Tuple => Tuple.Append[T & Tuple, Vec3]
  case _     => (T, Vec3)

// Three kinds of vertices, told apart in this order wherever the type decides:
//
//   1. tuples, with names or without, which `F32Layout` knows;
//   2. a single value with an `F32Type`, such as `Vec4`. Before the classes: a
//      vector is a class with public fields too;
//   3. a plain class. Only its vertices are classes, in the buffer it is the
//      named tuple of its fields, `ClassFields.AsTuple`.

/** The geometry with the names its vertices have once packed. A vertex that is
  * only a position (a bare vector, a tuple of two or three numbers) becomes the
  * field `position`, the name [[Pos2d]] and [[Pos3d]] use too. A plain class
  * becomes the named tuple of its fields. All others keep their type. Changes
  * the type only.
  */
private[geometry] transparent inline def named[T](
    geometry: BufferedGeometry[T],
): Any =
  inline erasedValue[T] match
    case _: (Vec2 | Vec2Tuple) =>
      geometry.asInstanceOf[BufferedGeometry[(position: Vec2)]]
    case _: (Vec3 | Vec3Tuple) =>
      geometry.asInstanceOf[BufferedGeometry[(position: Vec3)]]
    case _: AnyNamedTuple => geometry
    case _: Tuple         => geometry
    case _                =>
      summonFrom:
        case _: F32Type[T]     => geometry
        case c: ClassFields[T] =>
          geometry.asInstanceOf[BufferedGeometry[c.AsTuple]]
        case _ => noVertex[T]

/** [[named]] for vertices with a normal after their own fields. */
private[geometry] transparent inline def namedWithNormal[T](
    geometry: BufferedGeometry[T],
): Any =
  inline erasedValue[T] match
    case _: AnyNamedTuple =>
      geometry.asInstanceOf[BufferedGeometry[WithNormal[T]]]
    case _: (Vec3 | Vec3Tuple) =>
      geometry.asInstanceOf[BufferedGeometry[(position: Vec3, normal: Vec3)]]
    case _: Tuple =>
      geometry.asInstanceOf[BufferedGeometry[UnnamedWithNormal[T]]]
    case _ =>
      summonFrom:
        case _: F32Type[T] =>
          geometry.asInstanceOf[BufferedGeometry[UnnamedWithNormal[T]]]
        case c: ClassFields[T] =>
          geometry.asInstanceOf[BufferedGeometry[WithNormal[c.AsTuple]]]
        case _ => noVertex[T]

/** f32 words of one vertex. */
private[geometry] inline def vertexStride[T]: Int =
  inline erasedValue[T] match
    case _: AnyNamedTuple => F32Layout.stride[T]
    case _: Tuple         => F32Layout.stride[T]
    case _                =>
      summonFrom:
        case _: F32Type[T]     => F32Layout.stride[T]
        case c: ClassFields[T] => F32Layout.stride[c.AsTuple]
        case _                 => noVertex[T]

/** Writes the fields of a vertex at word `off`. */
private[geometry] inline def writeVertex[T](a: F32Array, off: Int, v: T): Unit =
  inline erasedValue[T] match
    case _: AnyNamedTuple => F32Layout.write[T](a, off, v)
    case _: Tuple         => F32Layout.write[T](a, off, v)
    case _                =>
      summonFrom:
        case _: F32Type[T]     => F32Layout.write[T](a, off, v)
        case c: ClassFields[T] =>
          writeClassFields[T, NamedTuple.DropNames[c.AsTuple]](a, off, v, 0)
        case _ => noVertex[T]

private[geometry] inline def writeClassFields[T, Ts <: Tuple](
    a: F32Array,
    off: Int,
    v: T,
    inline i: Int,
): Unit =
  inline erasedValue[Ts] match
    case _: EmptyTuple => ()
    case _: (h *: t)   =>
      summonInline[F32Type[h]].write(a, off, ClassFields.read[T, h](v, i))
      writeClassFields[T, t](a, off + F32Layout.floatsOf[h], v, i + 1)

private inline def noVertex[T]: Nothing =
  ClassFields.refuse[T](
    "cannot be a vertex",
    "",
    "A vertex is a vector, a tuple, or a class whose fields are Float, Double, Vec2, Vec3 or Vec4.",
  )

// ---------------------------------------------------------------------------
// Public entry point
// ---------------------------------------------------------------------------

/** Convert a [[Mesh]] of `Quad`/`Triangle` faces into a [[BufferedGeometry]]
  * (vertex data + index buffer). For everything that needs shared positions:
  * smooth normals and compact vertices.
  * Plain faces need no mesh, see [[facesToBufferedGeometry]] and
  * [[facesToBufferedGeometryWithNormal]]. `bufferType` picks the vertex
  * strategy and optional generated normals (see [[MeshBufferType]]). The vertex
  * type `T` must have a [[Pos3d]] (any named tuple with a `position: Vec3`
  * field qualifies). A bare `Vec3` becomes the field `position`:
  * {{{
  * val mesh = sphereMesh(14, 20)((pos, uv) => (position = pos, uv = uv))
  * // has the fields (position: Vec3, uv: Vec2, normal: Vec3)
  * toBufferedGeometry(mesh, MeshBufferType.FaceVerticesWithVertexNormal)
  * }}}
  * Each vertex is written field by field at compile-time offsets; nothing is
  * allocated per vertex.
  */
transparent inline def toBufferedGeometry[T: Pos3d, Extra <: Tuple](
    mesh: Mesh[T],
    bufferType: MeshBufferType[Extra],
): Any =
  inline erasedValue[Extra] match
    case _: MeshBufferType.NoExtra =>
      val write: VertexWriter[T] = (v, a, off) => writeVertex[T](a, off, v)
      val stride = vertexStride[T]
      if bufferType == MeshBufferType.FaceVertices then
        named[T](buildFaceVertices[T, T](mesh, stride, write))
      else named[T](buildCompactVertices[T, T](mesh, stride, write))

    case _: MeshBufferType.WithNormal =>
      val stride = vertexStride[T] + 3
      val write = vertexNormalWriter[T]
      namedWithNormal[T](buildWithNormal[T, T](mesh, bufferType, stride, write))

/** Triangulate a list of [[Quad]]s / [[Triangle]]s straight into a
  * [[BufferedGeometry]], one vertex per face corner. The default for plain
  * faces; with a normal per face it is
  * [[facesToBufferedGeometryWithNormal]]. The vertex type needs no position:
  * any vertex schema works, including a bare `Vec2` for 2D drawing. A bare
  * vector becomes the field `position`. For a single face use
  * `quad.toBufferedGeometry` / `triangle.toBufferedGeometry`.
  * {{{
  * val quads: Arr[Quad[Vec2]] = …
  * // has the field (position: Vec2)
  * facesToBufferedGeometry(quads)
  * }}}
  */
transparent inline def facesToBufferedGeometry[T](
    faces: Arr[? <: Face[T]],
): Any =
  named[T](
    buildFaceList[T, T](
      faces,
      vertexStride[T],
      (v, a, off) => writeVertex[T](a, off, v),
    ),
  )

/** [[facesToBufferedGeometry]] plus the normal of its face on every vertex, as
  * a last field `normal: Vec3`, calculated from the corners. The default for
  * plain 3D faces with hard edges. The vertex type must have a [[Pos3d]]; the
  * vertex type of the geometry is [[WithNormal]] of it:
  * {{{
  * type V = (position: Vec3, uv: Vec2)
  * val quads: Arr[Quad[V]] = …
  * // has the fields (position: Vec3, uv: Vec2, normal: Vec3)
  * facesToBufferedGeometryWithNormal(quads)
  * }}}
  * Bare `Vec3` corners, as in `box.faces`, give
  * `(position: Vec3, normal: Vec3)`. A plain tuple works with an own [[Pos3d]]
  * and stays without names, see [[UnnamedWithNormal]].
  *
  * Smooth normals need shared positions: [[toBufferedGeometry]] of a [[Mesh]].
  */
transparent inline def facesToBufferedGeometryWithNormal[T: Pos3d](
    faces: Arr[? <: Face[T]],
): Any =
  val stride = vertexStride[T] + 3
  val write = vertexNormalWriter[T]
  namedWithNormal[T](buildFaceListWithNormal[T, T](faces, stride, write))

/** Writes the fields of a vertex and a normal after them. */
private[geometry] inline def vertexNormalWriter[T]: VertexNormalWriter[T] =
  val own = vertexStride[T]
  (v, n, a, off) =>
    writeVertex[T](a, off, v)
    a(off + own) = n.x
    a(off + own + 1) = n.y
    a(off + own + 2) = n.z

/** [[facesToBufferedGeometry]] for the 3 or 4 corners of a single face. For
  * `quad.toBufferedGeometry` / `triangle.toBufferedGeometry`, which are inlined
  * from where a face is an array.
  */
private[geometry] transparent inline def cornersToBufferedGeometry[T](
    corners: Arr[T],
): Any =
  named[T](
    buildFaceList[T, T](
      Arr(Polygon(corners)),
      vertexStride[T],
      (v, a, off) => writeVertex[T](a, off, v),
    ),
  )

// ---------------------------------------------------------------------------
// Strategy implementations — plain functions; only the writer is inlined at
// the call site.
// ---------------------------------------------------------------------------

/** [[MeshBufferType.FaceVertices]]: one vertex per face corner. */
def buildFaceVertices[T: Pos3d, A](
    mesh: Mesh[T],
    stride: Int,
    write: VertexWriter[T],
): BufferedGeometry[A] =
  buildFaceList[T, A](mesh.faces, stride, write)

/** The [[MeshBufferType.FaceVertices]] strategy over a plain face list — no
  * [[Mesh]], so no [[Pos3d]] needed. One vertex per face corner; triangles only
  * → no index buffer, any quad → every face indexed (a quad as two triangles
  * `0-1-2`, `0-2-3`). Every polygon must have 3 or 4 vertices.
  */
def buildFaceList[T, A](
    faces: Arr[? <: Polygon[T]],
    stride: Int,
    write: VertexWriter[T],
): BufferedGeometry[A] =
  val vertexCount = countCorners(faces)
  val data = new F32Array(vertexCount * stride)
  var vi = 0
  var fi = 0
  while fi < faces.length do
    val arr = faces(fi).vertices
    var si = 0
    while si < arr.length do
      write(arr(si), data, vi * stride)
      vi += 1
      si += 1
    fi += 1
  BufferedGeometry(
    new VertexArray[A](data, vertexCount),
    faceIndices(faces, vertexCount),
    PrimitiveTopology.TriangleList,
  )

/** [[buildFaceList]] plus a normal per face: the one in `known`, or else
  * calculated from the corners.
  */
def buildFaceListWithNormal[T: Pos3d, A](
    faces: Arr[? <: Face[T]],
    stride: Int,
    write: VertexNormalWriter[T],
    known: Opt[Arr[FaceData]] = null,
): BufferedGeometry[A] =
  val vertexCount = countCorners(faces)
  val data = new F32Array(vertexCount * stride)
  var vi = 0
  var fi = 0
  while fi < faces.length do
    val face: Face[T] = faces(fi)
    val stored = if known == null then null else known(fi).normal
    val normal = if stored == null then faceNormal(face) else stored
    val arr = face.vertices
    var si = 0
    while si < arr.length do
      write(arr(si), normal, data, vi * stride)
      vi += 1
      si += 1
    fi += 1
  BufferedGeometry(
    new VertexArray[A](data, vertexCount),
    faceIndices(faces, vertexCount),
    PrimitiveTopology.TriangleList,
  )

/** The three `…WithNormal` strategies, picked by `bufferType`. */
def buildWithNormal[T: Pos3d, A](
    mesh: Mesh[T],
    bufferType: MeshBufferType[MeshBufferType.WithNormal],
    stride: Int,
    write: VertexNormalWriter[T],
): BufferedGeometry[A] =
  if bufferType == MeshBufferType.FaceVerticesWithFaceNormal then
    buildFaceVerticesWithFaceNormal[T, A](mesh, stride, write)
  else if bufferType == MeshBufferType.FaceVerticesWithVertexNormal then
    buildFaceVerticesWithVertexNormal[T, A](mesh, stride, write)
  else buildCompactVerticesWithNormal[T, A](mesh, stride, write)

/** [[MeshBufferType.FaceVerticesWithFaceNormal]]. */
def buildFaceVerticesWithFaceNormal[T: Pos3d, A](
    mesh: Mesh[T],
    stride: Int,
    write: VertexNormalWriter[T],
): BufferedGeometry[A] =
  mesh.ensureFaceNormals()
  buildFaceListWithNormal[T, A](mesh.faces, stride, write, mesh.faceData)

/** [[MeshBufferType.FaceVerticesWithVertexNormal]]. */
def buildFaceVerticesWithVertexNormal[T: Pos3d, A](
    mesh: Mesh[T],
    stride: Int,
    write: VertexNormalWriter[T],
): BufferedGeometry[A] =
  mesh.ensureFaceNormals()
  val faces = mesh.faces
  val vertexCount = countCorners(faces)
  val data = new F32Array(vertexCount * stride)
  var vi = 0
  var fi = 0
  while fi < faces.length do
    val arr = faces(fi).vertices
    val section = mesh.faceData(fi).section
    var si = 0
    while si < arr.length do
      val v = arr(si)
      write(v, calcVertexNormal(mesh, v.pos, section), data, vi * stride)
      vi += 1
      si += 1
    fi += 1
  BufferedGeometry(
    new VertexArray[A](data, vertexCount),
    faceIndices(faces, vertexCount),
    PrimitiveTopology.TriangleList,
  )

/** [[MeshBufferType.CompactVertices]]: one vertex per distinct position. */
def buildCompactVertices[T: Pos3d, A](
    mesh: Mesh[T],
    stride: Int,
    write: VertexWriter[T],
): BufferedGeometry[A] =
  val vertexCount = mesh.positions.length
  val data = new F32Array(vertexCount * stride)
  var pi = 0
  while pi < vertexCount do
    val ref = mesh.positions(pi).faces(0)
    val v = mesh.faces(ref.faceIndex).vertices(ref.vertexSlot)
    write(v, data, pi * stride)
    pi += 1
  BufferedGeometry(
    new VertexArray[A](data, vertexCount),
    compactIndices(mesh, vertexCount),
    PrimitiveTopology.TriangleList,
  )

/** [[MeshBufferType.CompactVerticesWithNormal]]. */
def buildCompactVerticesWithNormal[T: Pos3d, A](
    mesh: Mesh[T],
    stride: Int,
    write: VertexNormalWriter[T],
): BufferedGeometry[A] =
  mesh.ensureFaceNormals()
  val vertexCount = mesh.positions.length
  val data = new F32Array(vertexCount * stride)
  var pi = 0
  while pi < vertexCount do
    val vp = mesh.positions(pi)
    val ref = vp.faces(0)
    val v = mesh.faces(ref.faceIndex).vertices(ref.vertexSlot)
    val normal =
      calcVertexNormal(mesh, vp.position, mesh.faceData(ref.faceIndex).section)
    write(v, normal, data, pi * stride)
    pi += 1
  BufferedGeometry(
    new VertexArray[A](data, vertexCount),
    compactIndices(mesh, vertexCount),
    PrimitiveTopology.TriangleList,
  )

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

private def countCorners[T](faces: Arr[? <: Polygon[T]]): Int =
  var count = 0
  var fi = 0
  while fi < faces.length do
    count += faces(fi).vertices.length
    fi += 1
  count

/** Triangles only → no index buffer; any quad → every face indexed, a quad as
  * two triangles `0-1-2`, `0-2-3`.
  */
private def faceIndices[T](
    faces: Arr[? <: Polygon[T]],
    vertexCount: Int,
): Opt[Uint16Array | Uint32Array] =
  var hasQuads = false
  var fi = 0
  while fi < faces.length do
    if faces(fi).vertices.length == 4 then hasQuads = true
    fi += 1
  if !hasQuads then null
  else
    val idxBuf = Arr[Int]()
    var base = 0
    fi = 0
    while fi < faces.length do
      val n = faces(fi).vertices.length
      if n == 3 then idxBuf.push(base, base + 1, base + 2)
      else
        idxBuf.push(base, base + 1, base + 2)
        idxBuf.push(base, base + 2, base + 3)
      base += n
      fi += 1
    makeIndexArray(idxBuf, vertexCount)

private def compactIndices[T: Pos3d](
    mesh: Mesh[T],
    vertexCount: Int,
): Opt[Uint16Array | Uint32Array] =
  val idxBuf = Arr[Int]()
  var fi = 0
  while fi < mesh.faces.length do
    val arr = mesh.faces(fi).vertices
    val i0 = mesh.positionMap.at(posKey(arr(0).pos))
    val i1 = mesh.positionMap.at(posKey(arr(1).pos))
    val i2 = mesh.positionMap.at(posKey(arr(2).pos))
    idxBuf.push(i0, i1, i2)
    if arr.length == 4 then
      idxBuf.push(i0, i2, mesh.positionMap.at(posKey(arr(3).pos)))
    fi += 1
  makeIndexArray(idxBuf, vertexCount)

private def calcVertexNormal[T: Pos3d](
    mesh: Mesh[T],
    p: Vec3,
    section: Int,
): Vec3 =
  import trivalibs.graphics.math.cpu.given
  var sx = 0.0
  var sy = 0.0
  var sz = 0.0
  val vp = mesh.getPosition(p)
  if vp != null then
    var i = 0
    while i < vp.faces.length do
      val ref = vp.faces(i)
      if mesh.faceData(ref.faceIndex).section == section then
        val n = mesh.faceData(ref.faceIndex).normal
        if n != null then
          sx += n.x
          sy += n.y
          sz += n.z
      i += 1
  val len = (sx * sx + sy * sy + sz * sz).sqrt
  if len < 1e-10 then Vec3(0, 0, 0)
  else Vec3(sx / len, sy / len, sz / len)

private[geometry] def makeIndexArray(
    idxBuf: Arr[Int],
    vertexCount: Int,
): Opt[Uint16Array | Uint32Array] =
  if idxBuf.length == 0 then null
  else if vertexCount <= 65535 then
    val ua = new Uint16Array(idxBuf.length)
    var i = 0
    while i < idxBuf.length do
      ua(i) = idxBuf(i)
      i += 1
    ua
  else
    val ua = new Uint32Array(idxBuf.length)
    var i = 0
    while i < idxBuf.length do
      ua(i) = idxBuf(i)
      i += 1
    ua
