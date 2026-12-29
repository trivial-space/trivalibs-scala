package trivalibs.graphics.geometry

import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.given
import trivalibs.utils.js.*

import scala.scalajs.js

/** A mesh face: either a [[Triangle]] or a [[Quad]] of vertices `T`. */
type Face[T] = Triangle[T] | Quad[T]

private[geometry] def faceNormal[T: Pos3d](face: Face[T]): Vec3 =
  if face.vertices.length == 3 then face.asInstanceOf[Triangle[T]].normal
  else face.asInstanceOf[Quad[T]].normal

class PositionFaceRef(val faceIndex: Int, val vertexSlot: Int)

class VertexPosition[T](val position: Vec3, val faces: Arr[PositionFaceRef])

class FaceData(var normal: Opt[Vec3], val section: Int)

/** A collection of [[Face]]s (triangles/quads) that knows which of them share a
  * position. Needed for smooth normals, compact vertices, [[map]] / [[flatMap]]
  * over faces and sections. Plain faces go into a form without it, see
  * [[facesToBufferedGeometry]]. Construct from faces with
  * `Mesh(faces)` / `Mesh.apply`, transform with [[map]] / [[flatMap]], then hand
  * to [[toBufferedGeometry]] for `painter.form`. The vertex type `T` needs a
  * [[Pos3d]] (any named tuple with a `position: Vec3` field). Generators like
  * [[Box]] and [[sphereMesh]] / [[Grid]] produce faces or meshes directly.
  */
class Mesh[T: Pos3d]:
  val faces: Arr[Face[T]] = Arr()
  val faceData: Arr[FaceData] = Arr()
  val positions: Arr[VertexPosition[T]] = Arr()
  val positionMap: Dict[Int] = Dict()

  /** Add a [[Face]] (triangle/quad). `normal` is **optional** — pass it if you
    * already know it (a cheap shortcut) or want another one than that of the
    * front; otherwise [[toBufferedGeometry]] computes face/vertex normals itself
    * when a `…WithNormal` buffer type is requested. It is used as it is, for
    * smooth normals too, and not checked against the order of the points, which
    * alone decides the front. `section` tags faces for [[newFromSection]].
    */
  def addFace(face: Face[T], normal: Opt[Vec3] = null, section: Int = 0): Unit =
    val faceIdx = faces.length
    faces.push(face)
    faceData.push(FaceData(normal, section))
    val arr = face.vertices
    val n = arr.length
    var slot = 0
    while slot < n do
      val v = arr(slot)
      val key = posKey(v.pos)
      if positionMap.has(key) then
        positions(positionMap.at(key)).faces.push(PositionFaceRef(faceIdx, slot))
      else
        val idx = positions.length
        positionMap.set(key, idx)
        positions.push(
          VertexPosition(v.pos, Arr(PositionFaceRef(faceIdx, slot))),
        )
      slot += 1

  def removeFace(faceIdx: Int): Unit =
    // Unregister position refs for the face being removed
    val arr = faces(faceIdx).vertices
    val n = arr.length
    var slot = 0
    while slot < n do
      val key = posKey(arr(slot).pos)
      if positionMap.has(key) then
        val vp = positions(positionMap.at(key))
        var i = 0
        while i < vp.faces.length do
          val ref = vp.faces(i)
          if ref.faceIndex == faceIdx && ref.vertexSlot == slot then
            vp.faces.splice(i, 1)
          else i += 1
      slot += 1

    val lastIdx = faces.length - 1
    if faceIdx != lastIdx then
      // Rewrite refs for the last face (it will be moved to faceIdx)
      val lastArr = faces(lastIdx).vertices
      val lN = lastArr.length
      var ls = 0
      while ls < lN do
        val key = posKey(lastArr(ls).pos)
        if positionMap.has(key) then
          val vp = positions(positionMap.at(key))
          var i = 0
          while i < vp.faces.length do
            val ref = vp.faces(i)
            if ref.faceIndex == lastIdx && ref.vertexSlot == ls then
              vp.faces(i) = PositionFaceRef(faceIdx, ls)
            i += 1
        ls += 1
      faces(faceIdx) = faces(lastIdx)
      faceData(faceIdx) = faceData(lastIdx)

    faces.pop()
    faceData.pop()

  def getPosition(v: Vec3): Opt[VertexPosition[T]] =
    val key = posKey(v)
    if positionMap.has(key) then
      positions(positionMap.at(key))
    else null

  def adjacentFaces(v: Vec3): Arr[Face[T]] =
    val vp = getPosition(v)
    if vp == null then Arr()
    else
      val result = Arr[Face[T]]()
      var i = 0
      while i < vp.faces.length do
        result.push(faces(vp.faces(i).faceIndex))
        i += 1
      result

  // Compute and cache face normals for any face that doesn't have one yet.
  // Returns true if the mesh contains any quads.
  def ensureFaceNormals(): Boolean =
    var hasQuads = false
    var i = 0
    while i < faces.length do
      if faceData(i).normal == null then
        if faces(i).vertices.length == 4 then hasQuads = true
        faceData(i).normal = faceNormal(faces(i))
      i += 1
    hasQuads

  /** A new mesh with each face mapped by `f`, in the same sections. Normals given
    * to [[addFace]] are not carried over, because `f` may turn or bend a face;
    * they are calculated from the new points when needed.
    */
  def map[U: Pos3d](f: Face[T] => Face[U]): Mesh[U] =
    val m = new Mesh[U]()
    var i = 0
    while i < faces.length do
      m.addFace(f(faces(i)), null, faceData(i).section)
      i += 1
    m

  /** A new mesh where each face expands to zero or more faces (e.g.
    * subdivision). */
  def flatMap[U: Pos3d](f: Face[T] => Arr[Face[U]]): Mesh[U] =
    val m = new Mesh[U]()
    var i = 0
    while i < faces.length do
      val newFaces = f(faces(i))
      var j = 0
      while j < newFaces.length do
        m.addFace(newFaces(j), null, faceData(i).section)
        j += 1
      i += 1
    m

  def newFromSection(section: Int): Mesh[T] =
    val m = new Mesh[T]()
    var i = 0
    while i < faces.length do
      if faceData(i).section == section then
        m.addFace(faces(i), faceData(i).normal, section)
      i += 1
    m

extension [T: Pos3d](m: Mesh[T])
  /** [[Mesh.addFace]] for a list. A given `normal` is used for every face in it.
    */
  def addFaces[F <: Face[T]](
      faces: Arr[F],
      normal: Opt[Vec3] = null,
      section: Int = 0,
  ): Unit =
    var i = 0
    while i < faces.length do
      m.addFace(faces(i), normal, section)
      i += 1

object Mesh:
  /** Build a mesh from an array of faces (the usual constructor):
    * `Mesh(box.faces(...))` or `Mesh(grid.quads)`. Optionally tag them with a
    * face `normal`, see [[addFaces]], and a `section` id. */
  def apply[T: Pos3d, F <: Face[T]](
      faces: Arr[F],
      normal: Opt[Vec3] = null,
      section: Int = 0,
  ): Mesh[T] =
    val m = new Mesh[T]()
    m.addFaces(faces, normal, section)
    m
