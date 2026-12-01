package benchcompile

import trivalibs.prelude.core.{*, given}
import trivalibs.prelude.painter.{*, given}

// 10 shades from raw WGSL bodies: the schema derivation alone, no DSL body.
def shadesWgsl(p: Painter): Arr[AnyRef] =
  val v = "  out.position = vec4(0.0, 0.0, 0.0, 1.0);"
  val f = "  out.color = vec4(1.0);"
  Arr(
    p.shade[MeshAttribs, MeshVaryings, MeshUniforms](v, f),
    p.shade[MeshAttribs, MeshVaryings, MeshUniforms](v, f),
    p.shade[MeshAttribs, MeshVaryings, MeshUniforms](v, f),
    p.shade[MeshAttribs, MeshVaryings, MeshUniforms](v, f),
    p.shade[FlatAttribs, FlatVaryings, FlatUniforms](v, f),
    p.shade[FlatAttribs, FlatVaryings, FlatUniforms](v, f),
    p.shade[FlatAttribs, FlatVaryings, FlatUniforms](v, f),
    p.shade[LineAttribs, LineVaryings, LineUniforms](v, f),
    p.shade[LineAttribs, LineVaryings, LineUniforms](v, f),
    p.shade[LineAttribs, LineVaryings, LineUniforms](v, f),
  )
