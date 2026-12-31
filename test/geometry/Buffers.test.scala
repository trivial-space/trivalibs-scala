package trivalibs.graphics.geometry

import munit.FunSuite
import trivalibs.graphics.buffers.*
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.Vec3
import trivalibs.graphics.math.cpu.given
import trivalibs.graphics.shader.given
import trivalibs.utils.js.*

class BuffersTest extends FunSuite:

  // Vertex layout: position only, three words.
  val writePos: VertexWriter[Vec3] = (v, a, o) =>
    a(o) = v.x
    a(o + 1) = v.y
    a(o + 2) = v.z

  val writePosNorm: VertexNormalWriter[Vec3] = (v, n, a, o) =>
    a(o) = v.x
    a(o + 1) = v.y
    a(o + 2) = v.z
    a(o + 3) = n.x
    a(o + 4) = n.y
    a(o + 5) = n.z

  // A simple unit-square mesh: 2 triangles sharing 4 vertices
  //   (0,1)----(1,1)
  //     |  \    |
  //     |   \   |
  //   (0,0)----(1,0)
  def squareMesh(): Mesh[Vec3] =
    val m = new Mesh[Vec3]()
    m.addFace(Triangle(Vec3(0, 0, 0), Vec3(1, 0, 0), Vec3(1, 1, 0)))
    m.addFace(Triangle(Vec3(0, 0, 0), Vec3(1, 1, 0), Vec3(0, 1, 0)))
    m

  def quadMesh(): Mesh[Vec3] =
    val m = new Mesh[Vec3]()
    m.addFace(Quad(Vec3(0, 1, 0), Vec3(0, 0, 0), Vec3(1, 0, 0), Vec3(1, 1, 0)))
    m

  // ---------------------------------------------------------------------------
  // Plain faces, no Mesh / Position (2D)
  // ---------------------------------------------------------------------------

  test("Quad[Vec2] corners need no Position"):
    val q = Quad(Vec2(0, 1), Vec2(0, 0), Vec2(1, 0), Vec2(1, 1))
    assertEquals((q.tl.y, q.bl.y, q.br.x, q.tr.x), (1.0, 0.0, 1.0, 1.0))
    val (t1, t2) = q.toTriangles
    assertEquals((t1.a.y, t1.c.x, t2.b.x, t2.c.y), (1.0, 1.0, 1.0, 1.0))

  test("Quad[Vec2].toBufferedGeometry: 4 vertices, indices 0-1-2 0-2-3"):
    val q = Quad(Vec2(0, 1), Vec2(0, 0), Vec2(1, 0), Vec2(1, 1))
    val bg = q.toBufferedGeometry
    assertEquals(bg.vertices.length, 4)
    val br = bg.vertices(2)(0)
    assertEquals((br.x, br.y), (1.0, 0.0))
    val indices = bg.indices
    assert(indices != null)
    val ui = indices.asInstanceOf[scala.scalajs.js.typedarray.Uint16Array]
    assertEquals(ui.toArray.toList, List(0, 1, 2, 0, 2, 3))

  test("Triangle[Vec2].toBufferedGeometry: 3 vertices, no index buffer"):
    val bg = Triangle(Vec2(0, 0), Vec2(1, 0), Vec2(0, 1)).toBufferedGeometry
    assertEquals(bg.vertices.length, 3)
    assert(bg.indices == null)

  test("facesToBufferedGeometry: many quads in one geometry"):
    val quads = Arr(
      Quad(Vec2(0, 1), Vec2(0, 0), Vec2(1, 0), Vec2(1, 1)),
      Quad(Vec2(2, 1), Vec2(2, 0), Vec2(3, 0), Vec2(3, 1)),
    )
    val bg = facesToBufferedGeometry(quads)
    assertEquals(bg.vertices.length, 8)
    val ui = bg.indices.asInstanceOf[scala.scalajs.js.typedarray.Uint16Array]
    assertEquals(ui.toArray.toList.drop(6), List(4, 5, 6, 4, 6, 7))

  test("faces and meshes are packed as a triangle list"):
    val list: Opt[PrimitiveTopology] = PrimitiveTopology.TriangleList
    val mesh = quadMesh()
    assertEquals(facesToBufferedGeometry(mesh.faces).topology, list)
    assertEquals(facesToBufferedGeometryWithNormal(mesh.faces).topology, list)
    assertEquals(
      toBufferedGeometry(mesh, MeshBufferType.CompactVertices).topology,
      list,
    )
    assertEquals(
      toBufferedGeometry(
        mesh,
        MeshBufferType.FaceVerticesWithVertexNormal,
      ).topology,
      list,
    )
    assertEquals(
      toBufferedGeometry(
        mesh,
        MeshBufferType.CompactVerticesWithNormal,
      ).topology,
      list,
    )

  // ---------------------------------------------------------------------------
  // facesToBufferedGeometryWithNormal
  // ---------------------------------------------------------------------------

  type V = (position: Vec3, uv: Vec2)

  def quadV(shift: Double): Quad[V] =
    Quad.fromDimensionsCenter(
      w = 2.0,
      h = 3.0,
      n = Vec3(1.0, shift, 0.5),
      center = Vec3(shift, 0.0, 1.0),
    )((pos, uv) => (position = pos, uv = uv))

  def triangleV(shift: Double): Triangle[V] =
    val q = quadV(shift)
    Triangle(q.tr, q.tl, q.br)

  def words(bg: BufferedGeometry[?]): List[Double] =
    val out = List.newBuilder[Double]
    var i = 0
    while i < bg.vertices.data.length do
      out += bg.vertices.data(i).toDouble
      i += 1
    out.result()

  def indices(bg: BufferedGeometry[?]): List[Double] =
    if bg.indices == null then Nil
    else
      bg.indices
        .asInstanceOf[scala.scalajs.js.typedarray.Uint16Array]
        .toArray
        .toList
        .map(_.toDouble)

  def sameAsMesh(faces: Arr[Face[V]])(using munit.Location): Unit =
    val direct = facesToBufferedGeometryWithNormal(faces)
    val viaMesh = toBufferedGeometry(
      Mesh(faces),
      MeshBufferType.FaceVerticesWithFaceNormal,
    )
    assertEquals(direct.vertices.length, viaMesh.vertices.length)
    assertEquals(words(direct), words(viaMesh))
    assertEquals(indices(direct), indices(viaMesh))

  test("facesToBufferedGeometryWithNormal: the same data as through a Mesh"):
    sameAsMesh(Arr(quadV(0.0), quadV(1.0), quadV(-2.0)))
    sameAsMesh(Arr(triangleV(0.0), triangleV(1.0)))
    sameAsMesh(Arr(triangleV(0.0), quadV(1.0), triangleV(2.0), quadV(3.0)))

  test("facesToBufferedGeometryWithNormal: one normal per face, as last field"):
    val quads = Arr(quadV(0.0), quadV(1.0))
    val bg: BufferedGeometry[(position: Vec3, uv: Vec2, normal: Vec3)] =
      facesToBufferedGeometryWithNormal(quads)
    var i = 0
    while i < 8 do
      val expected = quads(i / 4).normal
      val n = bg.vertices(i)(2)
      assertEqualsDouble(n.x, expected.x, 1e-6)
      assertEqualsDouble(n.y, expected.y, 1e-6)
      assertEqualsDouble(n.z, expected.z, 1e-6)
      i += 1

  test("facesToBufferedGeometryWithNormal: plain vectors, and the faces of a box"):
    val box = Box(Vec3(1.0, 2.0, 3.0), 1.0, 2.0, 3.0)
    val direct = facesToBufferedGeometryWithNormal(box.faces)
    // the mesh gets the known normals of a box here
    val normals = Arr(
      Vec3.Z,
      -Vec3.Z,
      -Vec3.X,
      Vec3.X,
      Vec3.Y,
      -Vec3.Y,
    )
    val mesh = new Mesh[Vec3]()
    var i = 0
    while i < 6 do
      mesh.addFace(box.faces(i), normals(i))
      i += 1
    val viaMesh =
      toBufferedGeometry(mesh, MeshBufferType.FaceVerticesWithFaceNormal)
    assertEquals(words(direct).map(_ + 0.0), words(viaMesh).map(_ + 0.0))
    assertEquals(indices(direct), indices(viaMesh))

  test("facesToBufferedGeometryWithNormal: needs a 3D position"):
    val flat = Arr(Quad.rectFromCenter(Vec2(0.0, 0.0), Vec2(1.0, 1.0)))
    assertEquals(flat.length, 1)
    assertEquals(compileErrors("facesToBufferedGeometry(flat)"), "")
    assert(compileErrors("facesToBufferedGeometryWithNormal(flat)").nonEmpty)

  test("facesToBufferedGeometryWithNormal: an own Pos3d without names"):
    given Pos3d[(Vec3, Vec2)]:
      extension (v: (Vec3, Vec2)) def pos: Vec3 = v._1
    val faces = Arr(
      Triangle(
        (Vec3(0.0, 0.0, 0.0), Vec2(0.0, 0.0)),
        (Vec3(1.0, 0.0, 0.0), Vec2(1.0, 0.0)),
        (Vec3(1.0, 1.0, 0.0), Vec2(1.0, 1.0)),
      ),
    )
    val bg: BufferedGeometry[(Vec3, Vec2, Vec3)] =
      facesToBufferedGeometryWithNormal(faces)
    assertEquals(
      words(bg).drop(8),
      List(1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0) ++
        List(1.0, 1.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0),
    )

  // ---------------------------------------------------------------------------
  // FaceVertices
  // ---------------------------------------------------------------------------

  test("FaceVertices: pure triangles — no index buffer"):
    val m = squareMesh()
    val bg = buildFaceVertices[Vec3, Vec3](m, 3, writePos)
    assertEquals(bg.vertices.length, 6) // 2 triangles × 3 verts
    assert(bg.indices == null)

  test("FaceVertices: quad mesh — emits index buffer"):
    val m = quadMesh()
    val bg = buildFaceVertices[Vec3, Vec3](m, 3, writePos)
    assertEquals(bg.vertices.length, 4) // 1 quad = 4 verts
    assert(bg.indices != null)

  test("FaceVertices: quad index buffer has 6 entries (2 triangles)"):
    val m = quadMesh()
    val bg = buildFaceVertices[Vec3, Vec3](m, 3, writePos)
    val indices = bg.indices
    assert(indices != null)
    val ui = indices.asInstanceOf[scala.scalajs.js.typedarray.Uint16Array]
    assertEquals(ui.length, 6)

  test("FaceVertices: mixed tri+quad index buffer"):
    val m = new Mesh[Vec3]()
    m.addFace(Triangle(Vec3(0, 0, 0), Vec3(1, 0, 0), Vec3(0, 1, 0)))
    m.addFace(Quad(Vec3(0, 1, 1), Vec3(0, 0, 1), Vec3(1, 0, 1), Vec3(1, 1, 1)))
    val bg = buildFaceVertices[Vec3, Vec3](m, 3, writePos)
    assertEquals(bg.vertices.length, 7) // 3 + 4
    val indices = bg.indices
    assert(indices != null)
    val ui = indices.asInstanceOf[scala.scalajs.js.typedarray.Uint16Array]
    assertEquals(ui.length, 9) // 3 + 6

  // ---------------------------------------------------------------------------
  // FaceVerticesWithFaceNormal
  // ---------------------------------------------------------------------------

  test("FaceVerticesWithFaceNormal: vertex count"):
    val m = squareMesh()
    val bg = buildFaceVerticesWithFaceNormal[Vec3, (Vec3, Vec3)](m, 6, writePosNorm)
    assertEquals(bg.vertices.length, 6)

  test("FaceVerticesWithFaceNormal: normals point +Z"):
    val m = squareMesh()
    val bg = buildFaceVerticesWithFaceNormal[Vec3, (Vec3, Vec3)](m, 6, writePosNorm)
    // Normal z component is at word 5
    assertEqualsDouble(bg.vertices.data(5), 1.0, 1e-5)

  // ---------------------------------------------------------------------------
  // CompactVertices
  // ---------------------------------------------------------------------------

  test("CompactVertices: deduplicates shared positions"):
    val m = squareMesh()
    val bg = buildCompactVertices[Vec3, Vec3](m, 3, writePos)
    assertEquals(bg.vertices.length, 4) // 4 unique corners

  test("CompactVertices: always has index buffer"):
    val m = squareMesh()
    val bg = buildCompactVertices[Vec3, Vec3](m, 3, writePos)
    assert(bg.indices != null)

  test("CompactVertices: 2 triangles → 6 indices"):
    val m = squareMesh()
    val bg = buildCompactVertices[Vec3, Vec3](m, 3, writePos)
    val indices = bg.indices
    assert(indices != null)
    val ui = indices.asInstanceOf[scala.scalajs.js.typedarray.Uint16Array]
    assertEquals(ui.length, 6)

  test("CompactVertices: quad → 4 vertices, 6 indices"):
    val m = quadMesh()
    val bg = buildCompactVertices[Vec3, Vec3](m, 3, writePos)
    assertEquals(bg.vertices.length, 4)
    val indices = bg.indices
    assert(indices != null)
    val ui = indices.asInstanceOf[scala.scalajs.js.typedarray.Uint16Array]
    assertEquals(ui.length, 6)

  // ---------------------------------------------------------------------------
  // toBufferedGeometry dispatch
  // ---------------------------------------------------------------------------

  test("toBufferedGeometry dispatches to FaceVertices"):
    val m = squareMesh()
    val bg = toBufferedGeometry(m, MeshBufferType.FaceVertices)
    assertEquals(bg.vertices.length, 6)

  test("toBufferedGeometry dispatches to CompactVertices"):
    val m = squareMesh()
    val bg = toBufferedGeometry(m, MeshBufferType.CompactVertices)
    assertEquals(bg.vertices.length, 4)

  // ---------------------------------------------------------------------------
  // Named-tuple vertices: fields written at their compile-time offsets
  // ---------------------------------------------------------------------------

  type PosUv = (position: Vec3, uv: Vec2)

  def uvMesh(): Mesh[PosUv] =
    val m = new Mesh[PosUv]()
    m.addFace(
      Triangle(
        (position = Vec3(0, 0, 0), uv = Vec2(0, 0)),
        (position = Vec3(1, 0, 0), uv = Vec2(1, 0)),
        (position = Vec3(1, 1, 0), uv = Vec2(1, 1)),
      ),
    )
    m

  test("named-tuple vertices are written field after field, five words each"):
    val bg = toBufferedGeometry(uvMesh(), MeshBufferType.FaceVertices)
    assertEquals(bg.vertices.length, 3)
    assertEquals(bg.vertices.stride, 5)
    val v2 = bg.vertices(2)
    assertEquals((v2(0).x, v2(0).y, v2(0).z), (1.0, 1.0, 0.0))
    assertEquals((v2(1).x, v2(1).y), (1.0, 1.0))

  test("WithNormal appends the face normal after the vertex's own fields"):
    val bg =
      toBufferedGeometry(uvMesh(), MeshBufferType.FaceVerticesWithFaceNormal)
    val _: BufferedGeometry[WithNormal[PosUv]] = bg
    assertEquals(bg.vertices.stride, 8)
    val n = bg.vertices(1)(2)
    assertEquals((n.x, n.y, n.z), (0.0, 0.0, 1.0))
