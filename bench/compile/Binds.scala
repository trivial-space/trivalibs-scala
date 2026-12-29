package benchcompile

import trivalibs.prelude.core.{*, given}
import trivalibs.prelude.painter.{*, given}

// 20 `.bind` calls of 1–4 pairs (50 pairs): raw values, bindings, a sampler,
// a panel, a uniform array from an Arr.
def binds(
    p: Painter,
    form: Form[MeshAttribs],
    flatForm: Form[FlatAttribs],
    mesh: Shade[MeshAttribs, MeshUniforms, EmptyTuple],
    flat: Shade[FlatAttribs, FlatUniforms, EmptyTuple],
    post: Shade[EmptyTuple, PostUniforms, PostPanels],
    arr: Shade[EmptyTuple, ArrUniforms, EmptyTuple],
    panel: Panel,
): Arr[AnyRef] =
  val vp = p.binding[Mat4]
  val tint = p.binding(Vec4(1.0, 0.5, 0.2, 1.0))
  val m = Mat4.identity
  val out = Arr[AnyRef]()
  var i = 0
  while i < 2 do
    out.push(p.shape(form, mesh).bind("viewProj" := vp, "model" := m, "tint" := tint, "time" := 0.5))
    out.push(p.shape(form, mesh).bind("viewProj" := vp, "model" := m))
    out.push(p.shape(form, mesh).bind("tint" := Vec4(1.0, 0.0, 0.0, 1.0)))
    out.push(p.shape(form, mesh).bind("time" := i * 0.1, "model" := m))
    out.push(p.shape(flatForm, flat).bind("transform" := m, "alpha" := 0.5))
    out.push(p.shape(flatForm, flat).bind("alpha" := 1.0))
    out.push(
      p.layer(post).bind(
        "resolution" := Vec2(800.0, 600.0),
        "strength" := 0.3,
        "tint" := tint,
        "blurSampler" := p.samplerLinear,
      ),
    )
    out.push(p.layer(post).bind("source" := panel, "mask" := panel))
    out.push(p.layer(arr).bind("stops" := Arr(Vec4(1.0), Vec4(0.0)), "count" := 2.0))
    out.push(p.layer(arr).bind("count" := 1.0))
    i += 1
  out
