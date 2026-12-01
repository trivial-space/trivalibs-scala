package benchcompile

import trivalibs.prelude.core.{*, given}
import trivalibs.prelude.painter.{*, given}

// Schemas shared by the compile-time inputs. Compiled into the library jar the
// inputs are measured against, so only the call sites are timed.

type MeshAttribs = (position: Vec3, normal: Vec3, uv: Vec2)
type MeshVaryings = (normal: Vec3, uv: Vec2)
type MeshUniforms = (
    viewProj: VertexUniform[Mat4],
    model: VertexUniform[Mat4],
    tint: FragmentUniform[Vec4],
    time: FragmentUniform[Double],
)

type FlatAttribs = (position: Vec2, color: Vec3)
type FlatVaryings = (color: Vec3)
type FlatUniforms = (transform: VertexUniform[Mat4], alpha: FragmentUniform[Double])

type LineAttribs = (
    position: Vec2,
    width: Double,
    length: Double,
    uv: Vec2,
    localUv: Vec2,
)
type LineVaryings = (uv: Vec2, width: Double)
type LineUniforms = (
    viewProj: VertexUniform[Mat4],
    color: FragmentUniform[Vec4],
    softness: FragmentUniform[Double],
)

type PostUniforms = (
    resolution: Vec2,
    strength: Double,
    tint: Vec4,
    blurSampler: Sampler,
)
type PostPanels = (source: FragmentPanel, mask: FragmentPanel)

type ArrUniforms = (stops: UniformArray[Vec4, 8], count: Double)
