package trivalibs.graphics.shader.lib.coords

import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.math.cpu.Vec4
import trivalibs.graphics.math.gpu.Vec2Expr
import trivalibs.graphics.math.gpu.Vec4Expr
import trivalibs.graphics.shader.dsl.WgslFn
import trivalibs.graphics.shader.given

/** Coordinate conversions on the GPU.
  *
  * The CPU mirror is `trivalibs.graphics.lib.coords.Polar`; the shared
  * extensions (`p.polarToCart`, `p.cartToPolar`) cover both.
  */
object Polar:

  /** Polar → Cartesian. `pos.x` is the radius, `pos.y` the angle in radians;
    * returns `(radius·cos(angle), radius·sin(angle))`.
    */
  inline def polarToCart(pos: Vec2Expr): Vec2Expr = wgsl.polarToCart(pos)

  /** Cartesian → polar: `(length(pos), atan2(pos.y, pos.x))`, radius in `.x`,
    * angle (radians, range `(-π, π]`) in `.y`.
    */
  inline def cartToPolar(pos: Vec2Expr): Vec2Expr = wgsl.cartToPolar(pos)

  /** The WgslFn definitions — the layer for `.withDeps` and raw WGSL
    * composition (`polarToCart` emits `polar_polar_to_cart`).
    */
  object wgsl:

    lazy val polarToCart: WgslFn[(pos: Vec2), Vec2] =
      WgslFn.raw("polar_polar_to_cart"):
        "  return vec2<f32>(pos.x * cos(pos.y), pos.x * sin(pos.y));"

    lazy val cartToPolar: WgslFn[(pos: Vec2), Vec2] =
      WgslFn.raw("polar_cart_to_polar"):
        "  return vec2<f32>(length(pos), atan2(pos.y, pos.x));"

/** From clip space to the screen. GPU only. */
object Screen:

  /** The place on the screen of a clip-space position, as a `uv`: `(0, 0)` top
    * left, `(1, 1)` bottom right, outside of that off-screen.
    */
  inline def screenUv(clip: Vec4Expr): Vec2Expr = wgsl.screenUv(clip)

  /** The WgslFn definitions — the layer for `.withDeps` and raw WGSL
    * composition.
    */
  object wgsl:

    lazy val screenUv: WgslFn[(clip: Vec4), Vec2] =
      WgslFn.raw("screen_screen_uv"):
        "  return clip.xy / clip.w * vec2<f32>(0.5, -0.5) + 0.5;"

/** The place on the screen of a clip-space position, as a `uv`: reads another
  * panel that was painted with the same view, such as a reflection. Unlike
  * `ctx.fragCoord.xy / size` it needs no uniform with the size of the panel.
  *
  * The vertex shader passes its clip-space position on, and the **fragment**
  * shader calls this; a `uv` calculated per vertex would be bent by the
  * perspective.
  * {{{
  * type Varyings = (clip: Vec4)
  * // vert:
  * clip := ctx.bindings.vp * vec4(ctx.in.position, 1.0),
  * ctx.out.position := clip,
  * ctx.out.clip := clip,
  * // frag:
  * ctx.out.color := ctx.textures.reflection(screenUv(ctx.in.clip), ctx.bindings.samp)
  * }}}
  */
inline def screenUv(clip: Vec4Expr): Vec2Expr = Screen.screenUv(clip)
