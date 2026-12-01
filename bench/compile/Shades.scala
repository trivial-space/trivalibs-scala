package benchcompile

import trivalibs.prelude.core.{*, given}
import trivalibs.prelude.painter.{*, given}

// 10 DSL shades over three schema sets, as a sketch file has them.
def shades(p: Painter): Arr[AnyRef] =
  val mesh1 = p.shade[MeshAttribs, MeshVaryings, MeshUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.position := ctx.bindings.viewProj * vec4(ctx.in.position, 1.0),
        ctx.out.normal := ctx.in.normal,
        ctx.out.uv := ctx.in.uv,
      )
    program.frag: ctx =>
      val light = vec3(1.0, 2.0, 1.0).normalize
      ctx.out.color := vec4(vec3(ctx.in.normal.normalize.dot(light).max(0.0)), 1.0)

  val mesh2 = p.shade[MeshAttribs, MeshVaryings, MeshUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.position := ctx.bindings.viewProj * vec4(ctx.in.position, 1.0),
        ctx.out.normal := ctx.in.normal,
        ctx.out.uv := ctx.in.uv,
      )
    program.frag: ctx =>
      ctx.out.color := ctx.bindings.tint

  val mesh3 = p.shade[MeshAttribs, MeshVaryings, MeshUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.position := ctx.bindings.viewProj * vec4(ctx.in.position, 1.0),
        ctx.out.normal := ctx.in.normal,
        ctx.out.uv := ctx.in.uv,
      )
    program.frag: ctx =>
      ctx.out.color := vec4(ctx.in.uv, (ctx.bindings.time).sin, 1.0)

  val mesh4 = p.shade[MeshAttribs, MeshVaryings, MeshUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.position := ctx.bindings.viewProj * vec4(ctx.in.position, 1.0),
        ctx.out.normal := ctx.in.normal,
        ctx.out.uv := ctx.in.uv,
      )
    program.frag: ctx =>
      ctx.out.color := vec4(ctx.in.normal * 0.5 + 0.5, 1.0)

  val flat1 = p.shade[FlatAttribs, FlatVaryings, FlatUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.color := ctx.in.color,
        ctx.out.position := ctx.bindings.transform * vec4(ctx.in.position, 0.0, 1.0),
      )
    program.frag: ctx =>
      ctx.out.color := vec4(ctx.in.color, ctx.bindings.alpha)

  val flat2 = p.shade[FlatAttribs, FlatVaryings, FlatUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.color := ctx.in.color,
        ctx.out.position := ctx.bindings.transform * vec4(ctx.in.position, 0.0, 1.0),
      )
    program.frag: ctx =>
      ctx.out.color := vec4(ctx.in.color * 0.5, 1.0)

  val flat3 = p.shade[FlatAttribs, FlatVaryings, FlatUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.color := ctx.in.color,
        ctx.out.position := vec4(ctx.in.position, 0.0, 1.0),
      )
    program.frag: ctx =>
      ctx.out.color := vec4(ctx.in.color, 1.0)

  val line1 = p.shade[LineAttribs, LineVaryings, LineUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.uv := ctx.in.uv,
        ctx.out.width := ctx.in.width,
        ctx.out.position := ctx.bindings.viewProj * vec4(ctx.in.position, 0.0, 1.0),
      )
    program.frag: ctx =>
      ctx.out.color := ctx.bindings.color

  val line2 = p.shade[LineAttribs, LineVaryings, LineUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.uv := ctx.in.uv,
        ctx.out.width := ctx.in.width,
        ctx.out.position := ctx.bindings.viewProj * vec4(ctx.in.position, 0.0, 1.0),
      )
    program.frag: ctx =>
      ctx.out.color := vec4(ctx.in.uv, ctx.bindings.softness, 1.0)

  val line3 = p.shade[LineAttribs, LineVaryings, LineUniforms]: program =>
    program.vert: ctx =>
      Block(
        ctx.out.uv := ctx.in.uv,
        ctx.out.width := ctx.in.width,
        ctx.out.position := vec4(ctx.in.position, 0.0, 1.0),
      )
    program.frag: ctx =>
      ctx.out.color := ctx.bindings.color * ctx.in.uv.x

  Arr(mesh1, mesh2, mesh3, mesh4, flat1, flat2, flat3, line1, line2, line3)
