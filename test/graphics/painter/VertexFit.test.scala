package trivalibs.graphics.painter

import munit.FunSuite
import trivalibs.graphics.buffers.*
import trivalibs.graphics.geometry.*
import trivalibs.graphics.math.cpu.{*, given}
import trivalibs.graphics.shader.*
import trivalibs.graphics.shader.given
import trivalibs.utils.js.*

import scala.compiletime.testing.typeChecks
import scala.scalajs.js

/** `Painter.shape` checks at compile time that a form has the attributes of a
  * shade, and the pipeline takes their offsets from the form. Negative cases
  * assert the intended message, so they cannot pass on an unrelated error.
  */
class VertexFitTest extends FunSuite:

  type Wall = (position: Vec3, uv: Vec2, normal: Vec3, edgeInfo: Vec4)
  type E = EmptyTuple

  private def p: Painter = ???
  private def form[A]: Form[A] = ???
  private def shade[A]: Shade[A, E, E] = ???

  // ---- by name ----

  test("fewer attributes, in any order, fit"):
    assert(typeChecks("p.shape(form[Wall], shade[Wall])"))
    assert(typeChecks("p.shape(form[Wall], shade[(position: Vec3, uv: Vec2)])"))
    assert(typeChecks("p.shape(form[Wall], shade[(uv: Vec2, position: Vec3)])"))
    assert(typeChecks("p.shape(form[Wall], shade[(edgeInfo: Vec4)])"))
    assert(typeChecks("p.shape(form[Wall], shade[E])"))

  test("a missing attribute does not compile"):
    val errs = compileErrors(
      "p.shape(form[Wall], shade[(position: Vec3, color: Vec3)])",
    )
    assert(
      errs.contains(
        "The shade needs the attribute \"color\", the form does not have it",
      ),
      errs,
    )

  test("an attribute of another type does not compile"):
    val errs = compileErrors(
      "p.shape(form[Wall], shade[(position: Vec3, uv: Vec3)])",
    )
    assert(
      errs.contains(
        "The attribute \"uv\" has another type in the form than in the shade",
      ),
      errs,
    )

  test("names count, also for equal layouts"):
    val errs = compileErrors(
      "p.shape(form[(position: Vec3, uv: Vec2)], shade[(pos: Vec3, uv: Vec2)])",
    )
    assert(errs.contains("needs the attribute \"pos\""), errs)

  test("Float and Double are the same format"):
    assert(
      typeChecks("p.shape(form[(width: Double)], shade[(width: Float)])"),
    )
    assert(
      typeChecks("p.shape(form[(width: Float)], shade[(width: Double)])"),
    )

  // ---- by order ----

  test("vertices without names fit by order and completely"):
    assert(typeChecks("p.shape(form[Vec2], shade[(position: Vec2)])"))
    assert(
      typeChecks(
        "p.shape(form[(Vec3, Vec3)], shade[(position: Vec3, normal: Vec3)])",
      ),
    )

  test("vertices without names must match exactly"):
    val fewer = compileErrors(
      "p.shape(form[Vec3], shade[(position: Vec3, normal: Vec3)])",
    )
    assert(fewer.contains("needs the attribute \"normal\""), fewer)
    val more = compileErrors(
      "p.shape(form[(Vec3, Vec3)], shade[(position: Vec3)])",
    )
    assert(more.contains("more fields than the shade has attributes"), more)
    val other = compileErrors("p.shape(form[Vec3], shade[(position: Vec2)])")
    assert(other.contains("\"position\" has another type"), other)

  test("without names a wrong order is only found by the types"):
    assert(
      !typeChecks(
        "p.shape(form[(Vec3, Vec2)], shade[(uv: Vec2, position: Vec3)])",
      ),
    )
    // Not detected: documented in `Painter.shape` and the sketch guide.
    assert(
      typeChecks(
        "p.shape(form[(Vec3, Vec3)], shade[(normal: Vec3, position: Vec3)])",
      ),
    )

  // ---- types that are not known ----

  test("a function for any form is inline"):
    val errs = compileErrors(
      "def draw[A](f: Form[A]) = p.shape(f, shade[(position: Vec3)])",
    )
    assert(errs.contains("vertex type of the form is not known here"), errs)
    assert(
      typeChecks(
        """inline def draw[A](f: Form[A]) = p.shape(f, shade[(position: Vec3)])
           draw(form[Wall])""",
      ),
    )

  test("an empty form names its vertex type"):
    val errs = compileErrors(
      "p.form(topology = PrimitiveTopology.TriangleStrip)",
    )
    assert(errs.contains("needs its vertex type"), errs)
    assert(
      typeChecks(
        "p.form[LineAttribs](topology = PrimitiveTopology.TriangleStrip)",
      ),
    )

  test("set takes geometry of the form's vertex type only"):
    assert(
      typeChecks("form[Vec2].set(vertices = (??? : VertexArray[Vec2]))"),
    )
    assert(
      !typeChecks("form[Vec2].set(vertices = (??? : VertexArray[Vec3]))"),
    )

  // ---- topology ----

  test("the geometries of a form share one topology"):
    def buffers(topology: Opt[PrimitiveTopology]) =
      val b = FormBuffers()
      b.topology = topology
      b
    val open = buffers(null)
    val list = buffers(PrimitiveTopology.TriangleList)
    val strip = buffers(PrimitiveTopology.TriangleStrip)
    val stripTopology: Opt[PrimitiveTopology] = PrimitiveTopology.TriangleStrip
    assert(sharedTopology(Arr(open, open), 2) == null)
    assertEquals(sharedTopology(Arr(open, strip, strip), 3), stripTopology)
    assertEquals(sharedTopology(Arr(strip, list), 1), stripTopology)
    val error = intercept[js.JavaScriptException]:
      sharedTopology(Arr(list, strip), 2)
    assert(error.getMessage.contains("triangle-list and triangle-strip"))

  // ---- geometry with a generated normal ----

  type V = (position: Vec3, uv: Vec2)
  type VN = (position: Vec3, uv: Vec2, normal: Vec3)

  // Compiled, not run. Plain code instead of `typeChecks`: what these guard
  // against only fails after the typer, when inline code is typed again.
  private def annotated(p: Painter, faces: Arr[Quad[V]]): Form[VN] =
    p.form(geometry = facesToBufferedGeometryWithNormal(faces))

  private def annotatedMesh(
      p: Painter,
      faces: Arr[Quad[V]],
  ): Form[WithNormal[V]] =
    p.form(geometry =
      toBufferedGeometry(
        Mesh(faces),
        MeshBufferType.FaceVerticesWithFaceNormal,
      ),
    )

  private def drawnInferred(p: Painter, faces: Arr[Quad[V]]) =
    p.shape(
      p.form(geometry = facesToBufferedGeometryWithNormal(faces)),
      shade[(normal: Vec3, position: Vec3)],
    )

  // ---- the vertex type comes from the geometry, without annotations ----

  private inline def hasType[E] = [A] => (f: Form[A]) => (ev: A =:= E) ?=> ()

  private def inferredFromFaces(p: Painter, faces: Arr[Quad[V]]) =
    hasType[V](p.form(geometry = facesToBufferedGeometry(faces)))
    hasType[V](p.form(geometry = faces(0).toBufferedGeometry))
    hasType[VN](p.form(geometry = facesToBufferedGeometryWithNormal(faces)))

  private def inferredFromMesh(p: Painter, faces: Arr[Quad[V]]) =
    val geometry =
      toBufferedGeometry(Mesh(faces), MeshBufferType.CompactVerticesWithNormal)
    hasType[VN](p.form(geometry = geometry))

  // Bare vectors get the default names.
  private def namedFromBare3d(p: Painter, faces: Arr[Quad[Vec3]]) =
    type P = (position: Vec3)
    type PN = (position: Vec3, normal: Vec3)
    val mesh = Mesh(faces)
    hasType[P](p.form(geometry = facesToBufferedGeometry(faces)))
    hasType[P](p.form(geometry = faces(0).toBufferedGeometry))
    hasType[P](
      p.form(geometry = toBufferedGeometry(mesh, MeshBufferType.FaceVertices)),
    )
    hasType[PN](
      p.form(geometry = facesToBufferedGeometryWithNormal(faces)),
    )
    hasType[PN](
      p.form(geometry =
        toBufferedGeometry(mesh, MeshBufferType.CompactVerticesWithNormal),
      ),
    )
    p.shape(
      p.form(geometry = facesToBufferedGeometryWithNormal(faces)),
      shade[(normal: Vec3, position: Vec3)],
    )
    p.shape(
      p.form(geometry = facesToBufferedGeometryWithNormal(faces)),
      shade[(position: Vec3)],
    )

  private def namedFromBare2d(p: Painter, faces: Arr[Quad[Vec2]]) =
    type P = (position: Vec2)
    hasType[P](p.form(geometry = facesToBufferedGeometry(faces)))
    hasType[P](p.form(geometry = faces(0).toBufferedGeometry))
    hasType[P](
      p.form(geometries =
        Arr(
          facesToBufferedGeometry(faces),
          faces(0).toTriangles._1.toBufferedGeometry,
        ),
      ),
    )

  private def namedFromNumbers(
      p: Painter,
      flat: Arr[Quad[(Double, Double)]],
      faces: Arr[Quad[(Double, Double, Double)]],
  ) =
    hasType[(position: Vec2)](
      p.form(geometry = facesToBufferedGeometry(flat)),
    )
    hasType[(position: Vec3, normal: Vec3)](
      p.form(geometry = facesToBufferedGeometryWithNormal(faces)),
    )

  // Other vertices without names keep their type, and match by order.
  private def unnamedStays(p: Painter, faces: Arr[Quad[(Vec3, Vec2)]]) =
    hasType[(Vec3, Vec2)](p.form(geometry = facesToBufferedGeometry(faces)))
    given Pos3d[(Vec3, Vec2)]:
      extension (v: (Vec3, Vec2)) def pos: Vec3 = v._1
    type WithNormal = (Vec3, Vec2, Vec3)
    hasType[WithNormal](
      p.form(geometry = facesToBufferedGeometryWithNormal(faces)),
    )
    hasType[WithNormal](
      p.form(geometries =
        Arr(
          facesToBufferedGeometryWithNormal(faces),
          toBufferedGeometry(
            Mesh(faces),
            MeshBufferType.CompactVerticesWithNormal,
          ),
        ),
      ),
    )

  private def inferredFromVertices(p: Painter) =
    hasType[V](p.form(vertices = allocateAttribs[V](3)))

  private def inferredFromSeveral(p: Painter, faces: Arr[Quad[V]]) =
    hasType[VN](
      p.form(geometries =
        Arr(
          facesToBufferedGeometryWithNormal(faces),
          toBufferedGeometry(
            Mesh(faces),
            MeshBufferType.FaceVerticesWithFaceNormal,
          ),
        ),
      ),
    )

  // ---- the buffer layout ----

  private def attributes(layout: js.Dynamic): Seq[(Int, Int, String)] =
    layout.attributes
      .asInstanceOf[js.Array[js.Dynamic]]
      .toSeq
      .map: a =>
        (
          a.shaderLocation.asInstanceOf[Int],
          a.offset.asInstanceOf[Int],
          a.format.asInstanceOf[String],
        )

  test("locations come from the shade, offsets and stride from the form"):
    val layout = schemaGen.vertexBufferLayout(
      SchemaFields.attribs[(edgeInfo: Vec4, uv: Vec2)],
      SchemaFields.vertex[Wall],
    )
    assertEquals(layout.arrayStride.asInstanceOf[Int], 48)
    assertEquals(
      attributes(layout),
      Seq((0, 32, "float32x4"), (1, 12, "float32x2")),
    )

  test("without names the offsets go by order"):
    val layout = schemaGen.vertexBufferLayout(
      SchemaFields.attribs[(position: Vec3, normal: Vec3)],
      SchemaFields.vertex[(Vec3, Vec3)],
    )
    assertEquals(layout.arrayStride.asInstanceOf[Int], 24)
    assertEquals(
      attributes(layout),
      Seq((0, 0, "float32x3"), (1, 12, "float32x3")),
    )
    val single = schemaGen.vertexBufferLayout(
      SchemaFields.attribs[(position: Vec2)],
      SchemaFields.vertex[Vec2],
    )
    assertEquals(attributes(single), Seq((0, 0, "float32x2")))
