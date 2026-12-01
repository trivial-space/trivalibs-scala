package benchcompile

import trivalibs.prelude.core.{*, given}
import trivalibs.prelude.painter.{*, given}

// 6 layer shades: four post-processing passes over two panels, two with a
// uniform array.
def layerShades(p: Painter): Arr[AnyRef] =
  val post1 = p.layerShade[PostUniforms, PostPanels]: program =>
    program.frag: ctx =>
      ctx.out.color := ctx.textures.source.sample(ctx.in.uv, ctx.bindings.blurSampler)

  val post2 = p.layerShade[PostUniforms, PostPanels]: program =>
    program.frag: ctx =>
      ctx.out.color :=
        ctx.textures.source.sample(ctx.in.uv, ctx.bindings.blurSampler) *
          ctx.bindings.tint

  val post3 = p.layerShade[PostUniforms, PostPanels]: program =>
    program.frag: ctx =>
      ctx.out.color :=
        ctx.textures.mask.sample(ctx.in.uv, ctx.bindings.blurSampler) *
          ctx.bindings.strength

  val post4 = p.layerShade[PostUniforms, PostPanels]: program =>
    program.frag: ctx =>
      ctx.out.color := vec4(ctx.in.uv / ctx.bindings.resolution, 0.0, 1.0)

  val arr1 = p.layerShade[ArrUniforms]: program =>
    program.frag: ctx =>
      ctx.out.color := ctx.bindings.stops(0)

  val arr2 = p.layerShade[ArrUniforms]: program =>
    program.frag: ctx =>
      ctx.out.color := ctx.bindings.stops(1) * ctx.bindings.count

  Arr(post1, post2, post3, post4, arr1, arr2)
