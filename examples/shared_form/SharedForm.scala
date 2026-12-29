package examples.shared_form

import org.scalajs.dom.HTMLCanvasElement
import org.scalajs.dom.document
import trivalibs.graphics.geometry.{*, given}
import trivalibs.graphics.scene.{*, given}
import trivalibs.prelude.core.{*, given}
import trivalibs.prelude.painter.{*, given}

import scala.scalajs.js.annotation.*

/** One form, uploaded once, drawn by two shades. Each shade takes the
  * attributes it needs from the form by name: the order does not matter, and
  * the others are ignored. Left the lit box, right its texture coordinates.
  */
@JSExportTopLevel("main", moduleID = "shared_form")
def main(): Unit =
  val canvas = document.getElementById("canvas").asInstanceOf[HTMLCanvasElement]

  Painter.init(canvas): painter =>
    type BoxVertex = (position: Vec3, uv: Vec2)

    val box = Box(Vec3.zero, 1.4, 1.4, 1.4)
    val faces = box.faces((corner, uvw) =>
      (position = corner, uv = Vec2((uvw.x + uvw.z) / 2.0, uvw.y)): BoxVertex,
    )

    // All attributes of the geometry: position, uv and the generated normal.
    val form: Form[WithNormal[BoxVertex]] =
      painter.form(geometry = facesToBufferedGeometryWithNormal(faces))

    type Uniforms = (mvp: VertexUniform[Mat4])

    // Reads normal and position, in another order than the form has them.
    val litShade =
      painter.shade[
        (normal: Vec3, position: Vec3),
        (normal: Vec3),
        Uniforms,
      ]: program =>
        program.vert: ctx =>
          Block(
            ctx.out.normal := ctx.in.normal,
            ctx.out.position := ctx.bindings.mvp * vec4(ctx.in.position, 1.0),
          )
        program.frag: ctx =>
          val diffuse = LetFloat("diffuse")
          Block(
            diffuse := ctx.in.normal
              .dot(vec3(1.0, 2.0, 1.5).normalize)
              .max(0.0),
            ctx.out.color := vec4(
              vec3(0.75, 0.65, 0.45) * (diffuse * 0.85 + 0.15),
              1.0,
            ),
          )

    // Reads position and uv; an attribute the form does not have would be a
    // compile error at `painter.shape`.
    val uvShade =
      painter.shade[BoxVertex, (uv: Vec2), Uniforms]: program =>
        program.vert: ctx =>
          Block(
            ctx.out.uv := ctx.in.uv,
            ctx.out.position := ctx.bindings.mvp * vec4(ctx.in.position, 1.0),
          )
        program.frag: ctx =>
          ctx.out.color := vec4(ctx.in.uv, 0.4, 1.0)

    val litMvp = painter.binding[Mat4]
    val uvMvp = painter.binding[Mat4]

    val panel = painter.panel(
      clearColor = (0.05, 0.07, 0.12, 1.0),
      depthTest = true,
      multisample = true,
      shapes = Arr(
        painter
          .shape(form, litShade, cullMode = CullMode.Back)
          .bind("mvp" := litMvp),
        painter
          .shape(form, uvShade, cullMode = CullMode.Back)
          .bind("mvp" := uvMvp),
      ),
    )

    val turn = Quat.fromRotationY(0.6)
    val left = Transform(Vec3(-1.3, 0.0, 0.0), turn)
    val right = Transform(Vec3(1.3, 0.0, 0.0), turn)
    val view = Mat4.lookAt(0.0, 2.0, 5.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)

    painter.onResize: (w, h) =>
      val viewProj = Mat4.perspective(Pi / 4.0, w / h, 0.1, 100.0) * view
      litMvp.set(viewProj * left.matrix)
      uvMvp.set(viewProj * right.matrix)
      painter.paint(panel)
      painter.show(panel)
