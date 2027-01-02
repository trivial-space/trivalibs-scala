package trivalibs.graphics.painter

import org.scalajs.dom.HTMLCanvasElement
import trivalibs.graphics.buffers.*
import trivalibs.graphics.geometry.BufferedGeometry
import trivalibs.graphics.geometry.PrimitiveTopology
import trivalibs.graphics.math.*
import trivalibs.graphics.math.cpu.*
import trivalibs.graphics.math.cpu.Vec2
import trivalibs.graphics.painter.*
import trivalibs.graphics.shader.*
import trivalibs.graphics.shader.dsl.LayerProgram
import trivalibs.graphics.shader.dsl.Program
import trivalibs.utils.events.CanvasInput
import trivalibs.utils.events.interactiveCanvas
import trivalibs.utils.js.*

import scala.compiletime.erasedValue
import scala.scalajs.js
import scala.scalajs.js.annotation.JSExport

private val LAYER_VERT_BODY =
  """  let x = f32((in.vertex_index << 1u) & 2u) * 2.0 - 1.0;
  let y = f32(in.vertex_index & 2u) * 2.0 - 1.0;
  out.uv = vec2f(x * 0.5 + 0.5, 0.5 - y * 0.5);
  out.position = vec4f(x, y, 0.0, 1.0);"""

private val BLIT_WGSL = """
struct VsOut {
  @builtin(position) pos: vec4f,
  @location(0) uv: vec2f,
}

@vertex
fn vs_main(@builtin(vertex_index) vi: u32) -> VsOut {
  let x = f32((vi << 1u) & 2u) * 2.0 - 1.0;
  let y = f32(vi & 2u) * 2.0 - 1.0;
  var out: VsOut;
  out.pos = vec4f(x, y, 0.0, 1.0);
  out.uv = vec2f(x * 0.5 + 0.5, 0.5 - y * 0.5);
  return out;
}

@group(0) @binding(0) var blit_texture: texture_2d<f32>;
@group(0) @binding(1) var blit_sampler: sampler;

@fragment
fn fs_main(in: VsOut) -> @location(0) vec4f {
  return textureSample(blit_texture, blit_sampler, in.uv);
}
"""

// Resolves a multisample depth attachment into a single-sample depth texture so
// it can be sampled as `texture_depth_2d`. Reads subsample 0 (cheap; adequate
// for depth-driven effects) and writes it via `frag_depth`.
private val DEPTH_RESOLVE_WGSL = """
@group(0) @binding(0) var ms_depth: texture_depth_multisampled_2d;

@vertex
fn vs_main(@builtin(vertex_index) vi: u32) -> @builtin(position) vec4f {
  let x = f32((vi << 1u) & 2u) * 2.0 - 1.0;
  let y = f32(vi & 2u) * 2.0 - 1.0;
  return vec4f(x, y, 0.0, 1.0);
}

@fragment
fn fs_main(@builtin(position) pos: vec4f) -> @builtin(frag_depth) f32 {
  return textureLoad(ms_depth, vec2i(pos.xy), 0);
}
"""

/** Central registry and frame driver for WebGPU rendering.
  *
  * A `Painter` owns the GPU device and a [[Surface]] (a browser canvas, or — on
  * an offscreen painter — a [[PixelFrames]] / [[PixelImage]]), and is the
  * factory for every rendering resource: [[shade]]/[[layerShade]] (shaders),
  * [[form]] (geometry), [[shape]] (drawable), [[layer]] (full-screen
  * post-processing pass), [[panel]] (render target), [[binding]] (uniform
  * buffers) and samplers. Per frame you call [[paint]] to render panels
  * off-screen and [[show]] to present one to the surface.
  *
  * Don't construct directly — use [[Painter.init]] in the browser, which sets
  * up the device and runs your code inside a ready painter:
  * {{{
  * Painter.init(canvas): painter =>
  *   val shade = painter.layerShade[(time: Float)]: program => ...
  *   val panel = painter.panel(layer = painter.layer(shade).bind("time" := t))
  *   animate: tpf =>
  *     painter.paint(panel)
  *     painter.show(panel)
  * }}}
  * Offscreen, or with a caller-supplied GPU or device, use the `init(target,
  * gpu, …)` / `init(target, device)` overloads.
  */
class Painter private[painter] (
    val device: GPUDevice,
    val surface: Surface,
    /** The adapter this painter's device came from; null when the painter was
      * handed a device.
      */
    @JSExport val adapter: Opt[GPUAdapter],
    /** The `GPU` this painter's device came from; null when the painter was
      * handed a device. Dawn's device does not keep its `GPU` alive, and
      * node-webgpu crashes once that is collected mid-render, so the painter
      * holds it. Exported because the linker drops fields that are never read.
      */
    @JSExport val gpu: Opt[GPU],
    requestedPanelFormat: Maybe[TextureFormat],
):
  // =========================================================================
  // State
  // =========================================================================

  val queue: GPUQueue = device.queue

  /** [[adapter]]'s info; null when the painter was handed a device. */
  val adapterInfo: Opt[GPUAdapterInfo] =
    if adapter == null then null else adapter.info

  /** The surface's format, which `show` and `draw` render to. Panels use
    * [[panelFormat]].
    */
  val preferredFormat: TextureFormat = surface.format

  /** The format of a panel that gets no `format` and has no `source`: the
    * `panelFormat` given to `Painter.init`, by default `Rgba16Float`. On an
    * `Rgba32Float` surface the default is `Rgba32Float`, so panels are never
    * less precise than the surface.
    */
  val panelFormat: TextureFormat =
    val default =
      if preferredFormat.asString == TextureFormat.Rgba32Float.asString then
        TextureFormat.Rgba32Float
      else TextureFormat.Rgba16Float
    requestedPanelFormat.getOr(default).resolve(preferredFormat)

  // The formats of a panel without explicit ones; never mutated.
  private[painter] val defaultFormats: Arr[TextureFormat] = Arr(panelFormat)

  /** Print the generated WGSL of every shade created while this is true, to the
    * console. Off by default; for a debug session set `p.logShaders = true`
    * at the top of the setup, or around the one shade to inspect.
    */
  var logShaders: Boolean = false

  private var nextShadeId = 0
  private var nextVertexLayoutId = 0

  private val resizeCallbacks = Arr[(Double, Double) => Unit]()
  // `atSize` override of the target size; 0 = none, follow the surface.
  private var overrideWidth = 0
  private var overrideHeight = 0

  private val pipelineCache = Dict[GPURenderPipeline]()
  private val vertexLayouts = Dict[VertexLayout]()
  // The target formats of a pass without explicit ones; never mutated.
  private val preferredFormats: Arr[TextureFormat] = Arr(preferredFormat)
  private val blitPipelines = Dict[GPURenderPipeline]()

  private var readback: Opt[Readback] = null
  // `showTo` capture textures, one per size and format.
  private val captureTextures = Dict[GPUTexture]()

  // =========================================================================
  // Device and surface
  // =========================================================================

  /** The browser canvas this painter presents to. Throws on a painter without a
    * [[CanvasSurface]] (offscreen painters).
    */
  def canvas: HTMLCanvasElement = surface match
    case s: CanvasSurface => s.canvas
    case _ => throw jsError("Painter.canvas: this painter has no canvas")

  /** Convenience: set up a `CanvasInput` for this painter's canvas with the
    * interactive-canvas defaults (focusable, cleared outline, focus on
    * pointer-down, initial focus) and the default drag/hold gesture preset. See
    * `interactiveCanvas`.
    */
  def input(
      initialFocus: Boolean = true,
      holdDelay: Double = 400.0,
      holdRadius: Double = 5.0,
      suppressContextMenu: Boolean = true,
      onActivity: Maybe[js.Function0[Unit]] = Maybe.Not,
      dragGlideHalfLife: Double = 90.0,
      dragGlideMinSpeed: Double = 50.0,
  ): CanvasInput =
    interactiveCanvas(
      canvas,
      initialFocus,
      holdDelay,
      holdRadius,
      suppressContextMenu,
      onActivity,
      dragGlideHalfLife,
      dragGlideMinSpeed,
    )

  // Wires the painter to its surface. Called by the factories right after
  // construction, so `this` never escapes half-built.
  private[painter] def initializeSurface(): Unit =
    surface.configure(this)
    surface.onResize((w, h) => fireResize(w, h))

  // =========================================================================
  // Size
  // =========================================================================

  /** Current target width in physical pixels: the surface's, or the [[atSize]]
    * override inside one. `Double`, to match [[onResize]] — sizes are almost
    * always used in ratios and float math.
    */
  def width: Double =
    if overrideWidth > 0 then overrideWidth else surface.width

  /** Current target height in physical pixels: the surface's, or the [[atSize]]
    * override inside one. `Double`, to match [[onResize]] — sizes are almost
    * always used in ratios and float math.
    */
  def height: Double =
    if overrideHeight > 0 then overrideHeight else surface.height

  /** Register a callback invoked with `(width, height)` **immediately** (with
    * the current target size) and again on every surface resize, and on entry
    * to and exit from an [[atSize]] scope. Use it to update aspect-dependent
    * uniforms (camera aspect, resolution bindings).
    */
  def onResize(cb: (Double, Double) => Unit): Unit =
    resizeCallbacks.push(cb)
    cb(width, height)

  /** Runs `body` with the target size overridden to `width` × `height`: panels
    * without their own size are painted at it, [[width]] / [[height]] report
    * it, and [[onResize]] callbacks fire with it on entry. On exit the previous
    * size is restored and the callbacks fire again. The next `paint` after the
    * scope reallocates the panels back to the surface size, so panels that
    * carry history across frames lose it. Fixed-size panels are unaffected.
    *
    * For renders at another resolution than the canvas, e.g. a 4K screenshot:
    * {{{
    * val shot = PixelImage(3840, 2160)
    * val saved = p.atSize(shot.width, shot.height):
    *   p.paint(scene, final)
    *   p.showTo(final, shot)
    * }}}
    * `body` is synchronous and its result is returned; scopes nest.
    */
  def atSize[A](width: Int, height: Int)(body: => A): A =
    if !(width > 0 && height > 0) then
      throw jsError(s"Painter.atSize: invalid size ${width}×$height")
    val prevWidth = overrideWidth
    val prevHeight = overrideHeight
    overrideWidth = width
    overrideHeight = height
    fireResize(width, height)
    try body
    finally
      overrideWidth = prevWidth
      overrideHeight = prevHeight
      fireResize(this.width, this.height)

  private def fireResize(w: Double, h: Double): Unit =
    var k = 0
    while k < resizeCallbacks.length do
      resizeCallbacks(k)(w, h)
      k += 1

  // =========================================================================
  // Readback
  // =========================================================================

  /** Frees what [[showTo]] caches: the capture texture of every size and format
    * used so far, and the idle staging buffers. Readbacks in flight still land;
    * later calls allocate anew. An offscreen painter's own capture texture is
    * kept.
    */
  def freeCaptureCache(): Unit =
    val keys = captureTextures.keys
    var k = 0
    while k < keys.length do
      captureTextures.at(keys(k)).destroy()
      captureTextures.delete(keys(k))
      k += 1
    if readback != null then readback.get.freeStaging()

  /** Resolves once every pending readback has landed in its [[PixelTarget]];
    * only then is the target complete. Not a step of normal rendering: with
    * nothing to read back it resolves immediately.
    */
  def awaitReadback(): js.Promise[Unit] =
    if readback == null then js.Promise.resolve[Unit](())
    else readback.get.awaitAll()

  private[painter] def ensureReadback(): Readback =
    if readback == null then readback = Readback(device, gpu)
    readback.get

  private def createCaptureTexture(
      width: Int,
      height: Int,
      format: PixelFormat,
  ): GPUTexture =
    device.createTexture(
      Obj.literal(
        size = Obj.literal(width = width, height = height),
        format = format.toJs,
        usage = GPUTextureUsage.RENDER_ATTACHMENT | GPUTextureUsage.COPY_SRC,
      ),
    )

  private def cachedCaptureTexture(
      width: Int,
      height: Int,
      format: PixelFormat,
  ): GPUTexture =
    val key = s"$width|$height|${format.toJs}"
    val cached = captureTextures.at(key)
    if !js.isUndefined(cached.asInstanceOf[js.Any]) then cached
    else
      val texture = createCaptureTexture(width, height, format)
      captureTextures.set(key, texture)
      texture

  // =========================================================================
  // Shared samplers
  // =========================================================================

  /** Create a custom sampler. Use a `mipmapFilter` of `Linear` when sampling a
    * mip-mapped panel texture with trilinear filtering. Set `addressMode` to
    * `AddressMode.Repeat` to seamlessly tile a repeat-sampled texture; it
    * applies to both U and V unless overridden per axis by `addressModeU` /
    * `addressModeV` (when given, those take precedence over `addressMode`).
    *
    * `maxAnisotropy` (1–16, default 1 = off) enables anisotropic filtering:
    * surfaces seen at a grazing angle — a floor, a long wall — pick their mip
    * from the short axis of the pixel footprint instead of the long one, so
    * they stay sharp much further out. WebGPU requires all three filters to be
    * `Linear` when it is above 1; anything else is a validation error.
    */
  def sampler(
      magFilter: FilterMode = FilterMode.Nearest,
      minFilter: FilterMode = FilterMode.Nearest,
      mipmapFilter: FilterMode = FilterMode.Nearest,
      addressMode: AddressMode = AddressMode.ClampToEdge,
      addressModeU: Maybe[AddressMode] = Maybe.Not,
      addressModeV: Maybe[AddressMode] = Maybe.Not,
      maxAnisotropy: Int = 1,
  ): GPUSampler =
    device.createSampler(
      Obj.literal(
        magFilter = magFilter.toJs,
        minFilter = minFilter.toJs,
        mipmapFilter = mipmapFilter.toJs,
        addressModeU = addressModeU.getOr(addressMode).toJs,
        addressModeV = addressModeV.getOr(addressMode).toJs,
        maxAnisotropy = maxAnisotropy,
      ),
    )

  /** Shared nearest-filter sampler. Pass directly as a binding value (`"samp"
    * := painter.samplerNearest`).
    */
  lazy val samplerNearest: GPUSampler = sampler()

  /** Shared linear-filter sampler. Pass directly as a binding value (`"samp" :=
    * painter.samplerLinear`).
    */
  def samplerLinear: GPUSampler = sharedLinearSampler

  /** A new linear-filter sampler (mag, min and mip filters all `Linear`) with
    * anisotropic filtering and address modes — the configuration WebGPU
    * requires for `maxAnisotropy` above 1. Each call creates a sampler: keep it
    * in a `val`. See [[sampler]] for the parameters.
    */
  def samplerLinear(
      maxAnisotropy: Int,
      addressMode: AddressMode = AddressMode.ClampToEdge,
      addressModeU: Maybe[AddressMode] = Maybe.Not,
      addressModeV: Maybe[AddressMode] = Maybe.Not,
  ): GPUSampler =
    sampler(
      FilterMode.Linear,
      FilterMode.Linear,
      FilterMode.Linear,
      addressMode,
      addressModeU,
      addressModeV,
      maxAnisotropy,
    )

  // =========================================================================
  // Shade factory
  // =========================================================================

  /** Build a vertex+fragment shader from the DSL.
    *
    * Type params are named-tuple schemas (field order = layout index, field
    * name = WGSL variable name):
    *   - `A` — vertex attributes, e.g. `(position: Vec3, uv: Vec2)`. List only
    *     those the shader reads: they are taken from the form by name, and it
    *     may have more, in another order. Only for vertices without names the
    *     order counts (see [[shape]])
    *   - `V` — varyings passed vertex→fragment
    *   - `U` — uniforms; wrap fields in `VertexUniform[T]`/`FragmentUniform[T]`
    *     to restrict stage visibility (bare `T` = both stages)
    *
    * Provide the body via the `program` builder
    * (`program.vert`/`program.frag`). Overloads add `P` (panel-texture
    * bindings) and `FO` (custom fragment output / MRT); a separate overload
    * takes raw WGSL strings instead of the DSL.
    */
  inline def shade[A, V, U](
      build: Program[A, V, U, EmptyTuple, FragOut] => Unit,
  ): Shade[A, U, EmptyTuple] =
    val program = new Program[A, V, U, EmptyTuple, FragOut]
    build(program)
    shadeFromWgsl[A, V, U, EmptyTuple](
      program.vertBodyStr,
      program.fragBodyStr,
      program.helperFnsStr,
    )

  /** [[shade]] with panel-texture bindings `P` (a named tuple of
    * `FragmentPanel`/`VertexPanel` markers), read in the shader via
    * `ctx.textures.<name>`.
    */
  inline def shade[A, V, U, P](
      build: Program[A, V, U, P, FragOut] => Unit,
  ): Shade[A, U, P] =
    val program = new Program[A, V, U, P, FragOut]
    build(program)
    shadeFromWgsl[A, V, U, P](
      program.vertBodyStr,
      program.fragBodyStr,
      program.helperFnsStr,
    )

  /** [[shade]] with panels `P` and a custom fragment-output schema `FO` (a
    * named tuple of multiple `Vec4` targets) for multiple-render-target (MRT)
    * passes, e.g. a deferred G-buffer. Each `FO` field maps to a panel format.
    */
  inline def shade[A, V, U, P, FO](
      build: Program[A, V, U, P, FO] => Unit,
  ): Shade[A, U, P] =
    val program = new Program[A, V, U, P, FO]
    build(program)
    shadeFromWgslFO[A, V, U, P, FO](
      program.vertBodyStr,
      program.fragBodyStr,
      program.helperFnsStr,
    )

  /** [[shade]] from raw WGSL strings instead of the DSL. The
    * `@group`/`@binding`/ `@location` decorations and the `in`/`out`/uniform
    * struct declarations are still generated from the `A`/`V`/`U` schemas —
    * write only the body, using `in.<field>`, `out.<field>`, and each uniform
    * field by name.
    */
  inline def shade[A, V, U](
      vertWgsl: String,
      fragWgsl: String,
  ): Shade[A, U, EmptyTuple] =
    shadeFromWgsl[A, V, U, EmptyTuple](vertWgsl, fragWgsl, "")

  private inline def shadeFromWgsl[A, V, U, P](
      vertWgsl: String,
      fragWgsl: String,
      helperFns: String,
  ): Shade[A, U, P] =
    makeShade[A, U, P](
      SchemaFields.attribs[A],
      SchemaFields.vertIn,
      SchemaFields.locations[V],
      SchemaFields.fragOut,
      SchemaFields.uniforms[U](GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT),
      SchemaFields.panels[P],
      vertWgsl,
      fragWgsl,
      helperFns,
    )

  private inline def shadeFromWgslFO[A, V, U, P, FO](
      vertWgsl: String,
      fragWgsl: String,
      helperFns: String,
  ): Shade[A, U, P] =
    makeShade[A, U, P](
      SchemaFields.attribs[A],
      SchemaFields.vertIn,
      SchemaFields.locations[V],
      SchemaFields.locations[FO],
      SchemaFields.uniforms[U](GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT),
      SchemaFields.panels[P],
      vertWgsl,
      fragWgsl,
      helperFns,
    )

  /** Everything a shade derives from its schemas, from their [[SchemaFields]]:
    * the WGSL module, the bind-group and pipeline layouts, the name → slot
    * tables. Where the attributes are in the vertex buffer comes from the form,
    * see [[getPipeline]]. Not inline: a `shade` call site expands only the
    * schema walks and this call.
    */
  private def makeShade[A, U, P](
      attribs: SchemaFields,
      vertBuiltinIn: SchemaBuiltins,
      varyings: SchemaFields,
      fragOut: SchemaFields,
      uniforms: SchemaFields,
      panels: SchemaFields,
      vertWgsl: String,
      fragWgsl: String,
      helperFns: String,
  ): Shade[A, U, P] =
    val id = nextShadeId
    nextShadeId += 1
    val groups = if uniforms.isEmpty then Arr[SchemaFields]() else Arr(uniforms)
    val baseWgsl = schemaGen.shader(
      attribs,
      vertBuiltinIn,
      varyings,
      SchemaFields.vertOut,
      SchemaFields.fragIn,
      fragOut,
      groups,
      helperFns,
      vertWgsl,
      fragWgsl,
    )
    val panelDecls = schemaGen.panelDecls(panels)
    val wgsl =
      if panelDecls.isEmpty then baseWgsl else s"$baseWgsl\n\n$panelDecls"
    if logShaders then log(wgsl)
    val module = device.createShaderModule(Obj.literal(code = wgsl))
    val panelBgl = schemaGen.panelBindGroupLayout(device, panels)
    val valueBgl: Opt[GPUBindGroupLayout] =
      if uniforms.isEmpty then null
      else schemaGen.bindGroupLayouts(device, groups)(0)
    val bgls =
      if valueBgl == null then uniformlessLayouts(panelBgl)
      else if panelBgl != null then Arr[GPUBindGroupLayout](valueBgl, panelBgl)
      else Arr[GPUBindGroupLayout](valueBgl)
    Shade[A, U, P](
      id,
      module,
      attribs,
      valueBgl,
      panelBgl,
      layouts.createPipelineLayout(device, bgls),
      schemaGen.indices(uniforms),
      schemaGen.indices(panels),
    )


  // =========================================================================
  // LayerShade factory — fullscreen triangle with user fragment shader
  // =========================================================================

  /** Build a fragment-only shader for a full-screen pass (used by [[layer]]).
    *
    * There is no user vertex stage — Painter supplies a built-in full-screen
    * triangle and the fragment context exposes `ctx.in.uv` (a `Vec2` in `[0,1]`
    * screen space). This is the simplest overload, with no uniforms or panel
    * inputs, no custom output.
    */
  inline def layerShade(
      build: LayerProgram[EmptyTuple, EmptyTuple, FragOut] => Unit,
  ): Shade[EmptyTuple, EmptyTuple, EmptyTuple] =
    val program = new LayerProgram[EmptyTuple, EmptyTuple, FragOut]
    build(program)
    layerShadeFromWgsl[EmptyTuple, EmptyTuple](
      program.fragBodyStr,
      program.helperFnsStr,
    )

  /** Build a fragment-only shader for a full-screen pass (used by [[layer]]).
    *
    * There is no user vertex stage — Painter supplies a built-in full-screen
    * triangle and the fragment context exposes `ctx.in.uv` (a `Vec2` in `[0,1]`
    * screen space). Because every uniform is fragment-stage by construction,
    * the `U` fields need no `FragmentUniform[_]` wrapper — bare types are
    * auto-wrapped. Overloads add `P` (panel-texture inputs) and `FO` (custom
    * output).
    */
  inline def layerShade[U](
      build: LayerProgram[U, EmptyTuple, FragOut] => Unit,
  ): Shade[EmptyTuple, U, EmptyTuple] =
    val program = new LayerProgram[U, EmptyTuple, FragOut]
    build(program)
    layerShadeFromWgsl[U, EmptyTuple](program.fragBodyStr, program.helperFnsStr)

  /** [[layerShade]] with panel-texture inputs `P` (named tuple of
    * `FragmentPanel`), sampled via `ctx.textures.<name>`. The common
    * post-processing shape: read one or more panels, write a color.
    */
  inline def layerShade[U, P](
      build: LayerProgram[U, P, FragOut] => Unit,
  ): Shade[EmptyTuple, U, P] =
    val program = new LayerProgram[U, P, FragOut]
    build(program)
    layerShadeFromWgsl[U, P](program.fragBodyStr, program.helperFnsStr)

  /** [[layerShade]] with panels `P` and a custom multi-target output schema
    * `FO`.
    */
  inline def layerShade[U, P, FO](
      build: LayerProgram[U, P, FO] => Unit,
  ): Shade[EmptyTuple, U, P] =
    val program = new LayerProgram[U, P, FO]
    build(program)
    layerShadeFromWgslFO[U, P, FO](
      program.fragBodyStr,
      program.helperFnsStr,
    )

  private inline def layerShadeFromWgsl[U, P](
      fragWgsl: String,
      helperFns: String,
  ): Shade[EmptyTuple, U, P] =
    makeShade[EmptyTuple, U, P](
      SchemaFields.empty,
      SchemaFields.layerVertIn,
      SchemaFields.layerVaryings,
      SchemaFields.fragOut,
      SchemaFields.uniforms[U](GPUShaderStage.FRAGMENT),
      SchemaFields.panels[P],
      LAYER_VERT_BODY,
      fragWgsl,
      helperFns,
    )

  private inline def layerShadeFromWgslFO[U, P, FO](
      fragWgsl: String,
      helperFns: String,
  ): Shade[EmptyTuple, U, P] =
    makeShade[EmptyTuple, U, P](
      SchemaFields.empty,
      SchemaFields.layerVertIn,
      SchemaFields.layerVaryings,
      SchemaFields.locations[FO],
      SchemaFields.uniforms[U](GPUShaderStage.FRAGMENT),
      SchemaFields.panels[P],
      LAYER_VERT_BODY,
      fragWgsl,
      helperFns,
    )


  // =========================================================================
  // Form factory
  // =========================================================================

  /** Create a [[Form]] (vertex buffers + topology). Provide geometry as either
    * a `BufferedGeometry` (from the geometry/mesh helpers, supports indices) or
    * a raw `VertexArray` (from `allocateAttribs`). `geometries` / `verticesAll`
    * take an `Arr` of those instead: several geometry buffers drawn in
    * sequence as one shape (see [[Form]]). `topology` defaults to the one of the
    * geometry, or a triangle list if it has none. Passed here, it wins over the
    * one of every geometry, also of later ones, until
    * `form.set(topology = null)`. `frontFace` defaults to CCW.
    * Reassign later with `form.set(...)`, which reuses the GPU buffers while the
    * new data fits.
    *
    * The vertex type `A` comes from the geometry. A form created empty, to be
    * filled later, names it: `painter.form[LineAttribs]()`.
    */
  def form[A](
      geometry: Maybe[BufferedGeometry[A]] = Maybe.Not,
      vertices: Maybe[VertexArray[A]] = Maybe.Not,
      geometries: Maybe[Arr[BufferedGeometry[A]]] = Maybe.Not,
      verticesAll: Maybe[Arr[VertexArray[A]]] = Maybe.Not,
      topology: Maybe[PrimitiveTopology] = Maybe.Not,
      frontFace: Maybe[FrontFace] = Maybe.Not,
  )(using vertex: VertexFields[A]): Form[A] =
    Form[A](this, vertexLayout(vertex.fields)).set(
      geometry,
      vertices,
      geometries,
      verticesAll,
      topology,
      frontFace,
    )

  /** The [[VertexLayout]] of `fields`, the same object for equal fields. */
  private[painter] def vertexLayout(fields: SchemaFields): VertexLayout =
    var key = ""
    var i = 0
    while i < fields.length do
      val format = fields.types(i).asInstanceOf[F32Type[?]].vertexFormat
      key += s"${fields.names(i)}:$format,"
      i += 1
    if vertexLayouts.has(key) then vertexLayouts.at(key)
    else
      val layout = VertexLayout(nextVertexLayoutId, fields)
      nextVertexLayoutId += 1
      vertexLayouts.set(key, layout)
      layout

  // =========================================================================
  // Binding factory
  // =========================================================================

  /** Create a uniform `BufferBinding` pre-set to `value` (e.g.
    * `painter.binding(Vec3(1, 0, 0))`, `painter.binding(0.5)`). Update later
    * with `b.set(v)` / `b := v`; "const-ness" is by convention. Supports any
    * `T` with an [[F32Type]] (Float, Double, Vec2-4, Mat2-4, UniformArrays of
    * those).
    */
  inline def binding[T: F32Type](value: T): BufferBinding[T] =
    BufferBinding[T](device, value)

  /** Create a zero-filled uniform `BufferBinding` of type `T`, e.g.
    * `painter.binding[Mat4]`. Set its value before first render.
    */
  inline def binding[T: F32Type]: BufferBinding[T] =
    BufferBinding[T](device)

  // =========================================================================
  // Shape factory
  // =========================================================================

  /** Create a drawable [[Shape]] from a [[Form]] and a [[Shade]]. Bind its
    * uniforms/panels with `.bind("name" := value, …)` and add per-draw
    * overrides via `shape.instances.add(...)`. `cullMode`/`blendState` are
    * optional — see [[Shape.set]] for their defaults.
    *
    * The form must have every attribute the shade needs, checked at compile
    * time: by name, in any order, further attributes are ignored. Vertices
    * without names (plain tuples) are matched by order instead, and completely:
    * the shade lists all their fields in the order of the data, and two fields
    * of the same type in the wrong order draw wrong without an error. See
    * [[VertexFit]].
    *
    * The check needs both vertex types, so a function that makes a shape from a
    * form of any type is `inline`, or takes the finished shape.
    */
  inline def shape[F, A, U, P](
      form: Form[F],
      shade: Shade[A, U, P],
      cullMode: Maybe[CullMode] = Maybe.Not,
      blendState: Maybe[Opt[BlendState]] = Maybe.Not,
  ): Shape[U, P] =
    VertexFit.check[F, A]
    makeShape[U, P](form, shade, cullMode, blendState)

  private def makeShape[U, P](
      form: Form[?],
      shade: Shade[?, U, P],
      cullMode: Maybe[CullMode],
      blendState: Maybe[Opt[BlendState]],
  ): Shape[U, P] =
    Shape[U, P](this, form, shade).set(cullMode, blendState)

  // =========================================================================
  // Layer factory
  // =========================================================================

  /** Create a [[Layer]] — a full-screen post-processing pass built from a
    * [[layerShade]]. Attach layers to a [[panel]]; they run in order after the
    * panel's shapes, each reading the previous pass's output.
    *
    *   - `blendState` — e.g. `BlendState.Additive` to accumulate (bloom
    *     upsample, deferred lights).
    *   - `mipSource`/`mipTarget` — render this pass into a specific mip level
    *     of the panel's texture (`-1` = disabled). When any layer on a panel
    *     sets `mipTarget`, the painter skips automatic mipmap generation for
    *     that panel, so the layers build the mip chain by hand
    *     (downsample/upsample).
    */
  def layer[U, P](
      shade: Shade[EmptyTuple, U, P],
      blendState: Maybe[Opt[BlendState]] = Maybe.Not,
      mipSource: Maybe[Int] = Maybe.Not,
      mipTarget: Maybe[Int] = Maybe.Not,
  ): Layer[U, P] =
    Layer[U, P](this, shade).set(blendState, mipSource, mipTarget)

  // =========================================================================
  // Panel factory
  // =========================================================================

  /** Create a [[Panel]] — a render target holding ordered shapes then ordered
    * layers, rendered by [[paint]]. Defaults to the canvas size and to
    * [[panelFormat]], a float format unless `Painter.init` got another one; all
    * options are also settable later via `panel.set`.
    *
    *   - `clearColor` — a [[ClearColor]] (`Vec4`); an `(r, g, b, a)` tuple
    *     converts implicitly. Omit to load (not clear) previous contents.
    *   - `shape`/`shapes`, `layer`/`layers` — singular sugar for one item; the
    *     plural form takes precedence.
    *   - `width`/`height` — fixed size; omit to track the canvas.
    *   - `format`/`formats` — a [[TextureFormat]] (e.g.
    *     `TextureFormat.Rgba8Unorm` for half the memory of a float panel, with
    *     values cut off at 0 and 1); `formats` (multiple) declares an MRT
    *     target matching a shader's `FO` output.
    *   - `mips = true` (or `mipLevels = N`) — allocate a mip chain (see
    *     [[layer]] for hand-built chains vs auto-generation).
    *   - `depthTest`, `multisample` — enable depth buffering / MSAA.
    *   - `source` — an image as the panel's background: a [[PixelImage]] or a
    *     browser image ([[ExternalImage]]). It sizes the panel unless `width` /
    *     `height` or `followSurface` say otherwise, and sets its default format
    *     (the `PixelImage`'s, else `Rgba8Unorm`). Uploaded on `set` only.
    *     Shapes and layers paint over it; `sourceBlend` blends it over the
    *     clear color instead of replacing it. Not on MRT panels.
    *   - `followSurface` — track the surface size with a source, which is then
    *     stretched over it.
    *   - `flipY`, `premultipliedAlpha` — upload options for browser images.
    *
    * Bind panel textures as inputs to other passes via `otherPanel`/`layer`
    * bindings and `panel.binding(index/mipLevel/depth)`.
    */
  def panel[S <: AnyShape, L <: AnyLayer](
      width: Maybe[Int] = Maybe.Not,
      height: Maybe[Int] = Maybe.Not,
      clearColor: Maybe[Opt[ClearColor]] = Maybe.Not,
      depthTest: Maybe[Boolean] = Maybe.Not,
      multisample: Maybe[Boolean] = Maybe.Not,
      mipLevels: Maybe[Int] = Maybe.Not,
      mips: Maybe[Boolean] = Maybe.Not,
      format: Maybe[TextureFormat] = Maybe.Not,
      formats: Maybe[Arr[TextureFormat]] = Maybe.Not,
      shape: Maybe[S] = Maybe.Not,
      shapes: Maybe[Arr[S]] = Maybe.Not,
      layer: Maybe[L] = Maybe.Not,
      layers: Maybe[Arr[L]] = Maybe.Not,
      source: Maybe[Opt[TextureSource]] = Maybe.Not,
      sourceBlend: Maybe[Opt[BlendState]] = Maybe.Not,
      followSurface: Maybe[Boolean] = Maybe.Not,
      flipY: Maybe[Boolean] = Maybe.Not,
      premultipliedAlpha: Maybe[Boolean] = Maybe.Not,
  ): Panel = Panel(this).set(
    width = width,
    height = height,
    clearColor = clearColor,
    depthTest = depthTest,
    multisample = multisample,
    mipLevels = mipLevels,
    mips = mips,
    format = format,
    formats = formats,
    shape = shape,
    shapes = shapes,
    layer = layer,
    layers = layers,
    source = source,
    sourceBlend = sourceBlend,
    followSurface = followSurface,
    flipY = flipY,
    premultipliedAlpha = premultipliedAlpha,
  )

  // =========================================================================
  // draw() — direct-to-canvas rendering
  // =========================================================================

  /** Render a single [[Shape]] straight to the canvas, bypassing panels — a
    * shortcut for simple demos. Pass `clearColor` to clear first; omit it on
    * subsequent calls to blend on top of what's already there:
    * {{{
    * painter.draw(shape1, clearColor = (0.1, 0.1, 0.1, 1.0))
    * painter.draw(shape2) // blends over shape1
    * }}}
    * For multi-pass / off-screen rendering use [[panel]] + [[paint]] +
    * [[show]]. On an offscreen painter `draw` output is not read back; draw
    * into a panel and `show` it instead.
    */
  def draw(
      shape: AnyShape,
      clearColor: Opt[ClearColor] = null,
  ): Unit =
    val encoder = device.createCommandEncoder()
    val textureView = surface.currentTexture().createView()

    val colorAttachment =
      if clearColor != null then
        val c = clearColor
        Obj.literal(
          view = textureView,
          loadOp = "clear",
          storeOp = "store",
          clearValue = Obj.literal(r = c.r, g = c.g, b = c.b, a = c.a),
        )
      else
        Obj.literal(
          view = textureView,
          loadOp = "load",
          storeOp = "store",
        )

    val pass = encoder.beginRenderPass(
      Obj.literal(colorAttachments = Arr(colorAttachment)),
    )

    renderShapeOnPass(pass, shape)
    pass.end()

    queue.submit(Arr(encoder.finish()))

  // =========================================================================
  // paint() / show() — Panel-based rendering
  // =========================================================================

  /** Render one or more [[Panel]]s off-screen, in argument order. Each panel
    * draws its shapes then runs its layers into its own texture(s); nothing is
    * presented to the canvas — call [[show]] for that. Pass panels in
    * dependency order when later panels sample earlier ones (e.g.
    * `paint(scene, bloom, canvas)`). This is the varargs form; concrete-arity
    * overloads (1–12) exist for the hot path to avoid varargs allocation.
    */
  def paint(panels: Panel*): Unit =
    var i = 0
    while i < panels.length do
      paintPanel(panels(i))
      i += 1

  // Concrete-arity overloads for the hot path — avoid the Scala varargs
  // pipeline (`ScalaRunTime.wrapRefArray` → `Seq` → `toJSVarArgsImpl`) so a
  // typical per-frame `paint(a, b, …)` call stays allocation-free.
  inline def paint(a: Panel): Unit =
    paintPanel(a)
  inline def paint(a: Panel, b: Panel): Unit =
    paintPanel(a)
    paintPanel(b)
  inline def paint(a: Panel, b: Panel, c: Panel): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
  inline def paint(a: Panel, b: Panel, c: Panel, d: Panel): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
    paintPanel(d)
  inline def paint(a: Panel, b: Panel, c: Panel, d: Panel, e: Panel): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
    paintPanel(d)
    paintPanel(e)
  inline def paint(
      a: Panel,
      b: Panel,
      c: Panel,
      d: Panel,
      e: Panel,
      f: Panel,
  ): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
    paintPanel(d)
    paintPanel(e)
    paintPanel(f)
  inline def paint(
      a: Panel,
      b: Panel,
      c: Panel,
      d: Panel,
      e: Panel,
      f: Panel,
      g: Panel,
  ): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
    paintPanel(d)
    paintPanel(e)
    paintPanel(f)
    paintPanel(g)
  inline def paint(
      a: Panel,
      b: Panel,
      c: Panel,
      d: Panel,
      e: Panel,
      f: Panel,
      g: Panel,
      h: Panel,
  ): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
    paintPanel(d)
    paintPanel(e)
    paintPanel(f)
    paintPanel(g)
    paintPanel(h)
  inline def paint(
      a: Panel,
      b: Panel,
      c: Panel,
      d: Panel,
      e: Panel,
      f: Panel,
      g: Panel,
      h: Panel,
      i: Panel,
  ): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
    paintPanel(d)
    paintPanel(e)
    paintPanel(f)
    paintPanel(g)
    paintPanel(h)
    paintPanel(i)
  inline def paint(
      a: Panel,
      b: Panel,
      c: Panel,
      d: Panel,
      e: Panel,
      f: Panel,
      g: Panel,
      h: Panel,
      i: Panel,
      j: Panel,
  ): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
    paintPanel(d)
    paintPanel(e)
    paintPanel(f)
    paintPanel(g)
    paintPanel(h)
    paintPanel(i)
    paintPanel(j)
  inline def paint(
      a: Panel,
      b: Panel,
      c: Panel,
      d: Panel,
      e: Panel,
      f: Panel,
      g: Panel,
      h: Panel,
      i: Panel,
      j: Panel,
      k: Panel,
  ): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
    paintPanel(d)
    paintPanel(e)
    paintPanel(f)
    paintPanel(g)
    paintPanel(h)
    paintPanel(i)
    paintPanel(j)
    paintPanel(k)
  inline def paint(
      a: Panel,
      b: Panel,
      c: Panel,
      d: Panel,
      e: Panel,
      f: Panel,
      g: Panel,
      h: Panel,
      i: Panel,
      j: Panel,
      k: Panel,
      l: Panel,
  ): Unit =
    paintPanel(a)
    paintPanel(b)
    paintPanel(c)
    paintPanel(d)
    paintPanel(e)
    paintPanel(f)
    paintPanel(g)
    paintPanel(h)
    paintPanel(i)
    paintPanel(j)
    paintPanel(k)
    paintPanel(l)

  /** Present an already-[[paint]]ed panel's output to the surface. Typically
    * the last call each frame: `paint(...)` then `show(finalPanel)`.
    *
    * On a canvas painter this blits to the canvas. On an offscreen painter it
    * reads back right away: one frame appended to a [[PixelFrames]], or a
    * [[PixelImage]]'s `data` overwritten — complete once [[awaitReadback]]
    * resolves. The blit samples the panel, so a panel of another size is scaled
    * and one of another format converted; at equal size it is exact.
    */
  def show(panel: Panel): Unit =
    val encoder = device.createCommandEncoder()
    blitInto(encoder, panel, surface.currentTexture(), preferredFormat)
    surface.present(encoder)

  /** Write an already-[[paint]]ed panel into `into`, by the same rules as
    * [[show]] on an offscreen painter: one frame appended to a [[PixelFrames]],
    * or a [[PixelImage]]'s `data` overwritten. Works on any painter, canvas
    * ones included — screenshots, a second resolution or format, a bake
    * download. The panel is scaled to `into`'s size; combine with [[atSize]] to
    * render at that size instead.
    *
    * Reads back right away and resolves with `into` once this readback has
    * landed, so no [[awaitReadback]] is needed. Other readbacks still in flight
    * are not awaited. An `rgba32float` panel needs the `float32-filterable`
    * device feature; an `rgba32float` `into` does not.
    *
    * `cache` keeps the capture texture and staging buffer for the next `showTo`
    * of the same size and format, for the painter's lifetime. Pass `false` for
    * sizes that vary freely (user-chosen export sizes): both are then allocated
    * for this call only and destroyed once the pixels have landed.
    * [[freeCaptureCache]] empties the cache at any time.
    */
  def showTo[T <: PixelTarget](
      panel: Panel,
      into: T,
      cache: Boolean = true,
  ): js.Promise[T] =
    val image = into.asInstanceOf[PixelImage]
    PixelTarget.validate(into, "Painter.showTo")
    val texture =
      if cache then
        cachedCaptureTexture(image.width, image.height, image.format)
      else createCaptureTexture(image.width, image.height, image.format)
    val encoder = device.createCommandEncoder()
    blitInto(encoder, panel, texture, image.format.textureFormat)
    val landed = ensureReadback().read(encoder, texture, into, pooled = cache)
    // Already submitted; the GPU finishes the copy before freeing.
    if !cache then texture.destroy()
    landed.map(_ => into)

  /** Convenience: [[paint]] then [[show]] a single panel. Use the separate
    * calls when you paint several panels before presenting one.
    */
  def paintAndShow(p: Panel): Unit =
    paint(p)
    show(p)
  // =========================================================================
  // Panel painting — one panel per call, shared by every paint overload
  // =========================================================================

  private def paintPanel(panel: Panel): Unit =
    if panel.frozen then throw jsError("Painter.paint: the panel is frozen")
    panel.ensureSize()
    // Its content was produced by `set`.
    if panel.sourceOnly then return
    renderPanel(panel)

  /** Renders `panel` at its current allocation: clear, source, shapes, layers,
    * mips. `paint` calls it, and `Panel.set` for a source-only panel on the
    * drawn path.
    */
  private[painter] def renderPanel(panel: Panel): Unit =
    val msaa = panel.multisample

    // Step 1: render shapes into main texture(s)
    val encoder = device.createCommandEncoder()
    val panelFormats = panel.effectiveFormats

    val colorAttachments = Arr[js.Dynamic]()
    var t = 0
    while t < panel.targetCount do
      val attachment =
        if panel.clearColor != null then
          val c = panel.clearColor.get
          if msaa then
            Obj.literal(
              view = panel.msaaViewAt(t),
              resolveTarget = panel.views(t).attach,
              loadOp = "clear",
              storeOp = "discard",
              clearValue = Obj.literal(r = c.r, g = c.g, b = c.b, a = c.a),
            )
          else
            Obj.literal(
              view = panel.views(t).attach,
              loadOp = "clear",
              storeOp = "store",
              clearValue = Obj.literal(r = c.r, g = c.g, b = c.b, a = c.a),
            )
        else if msaa then
          Obj.literal(
            view = panel.msaaViewAt(t),
            resolveTarget = panel.views(t).attach,
            loadOp = "load",
            storeOp = "store",
          )
        else
          Obj.literal(
            view = panel.views(t).attach,
            loadOp = "load",
            storeOp = "store",
          )
      colorAttachments.push(attachment)
      t += 1

    val passDesc: js.Dynamic =
      Obj.literal(colorAttachments = colorAttachments)
    if panel.depthTest then
      passDesc.depthStencilAttachment = Obj.literal(
        view = panel.depthView,
        depthLoadOp = "clear",
        depthStoreOp = "store",
        depthClearValue = 1.0,
      )

    // Step 1: Render shapes (with depth/msaa from panel config)
    val shapePass = encoder.beginRenderPass(passDesc)

    if panel.drawsSource then drawSource(shapePass, panel, msaa, panelFormats)

    var i = 0
    while i < panel.shapes.length do
      renderShapeOnPass(
        shapePass,
        panel.shapes(i),
        panel.depthTest,
        msaa,
        panelFormats,
        panel,
      )
      i += 1

    shapePass.end()
    queue.submit(Arr(encoder.finish()))

    // Step 1b: resolve multisample depth → single-sample so it can be sampled.
    if panel.needsDepthResolve then resolvePanelDepth(panel)

    // Step 2: Render layers in order — no depth, no msaa.
    // Layers are fullscreen quads that always render on top.
    // Consecutive non-ping-pong layers share a pass; ping-pong forces a new one.

    // Slot 0 is always the live result. Pong layers read it, write the scratch
    // (slot 1), then `swapPair` so slot 0 holds their output again; non-pong
    // layers load-compose into slot 0 in a shared pass. So every read of
    // `panel.textureView` below is fresh — it reflects all prior layers.

    var curEncoder: Opt[GPUCommandEncoder] = null
    var curPass: Opt[GPURenderPassEncoder] = null

    var j = 0
    while j < panel.layers.length do
      val layer = panel.layers(j)
      val needsPingPong = layer.pongsOn(panel)
      val hasMipTarget = layer.mipTarget >= 0

      if hasMipTarget then
        // Mip-targeted layer: render to a specific mip level, no ping-pong.
        // Flush any open shared pass first so its slot-0 writes are visible.
        if curPass != null then
          curPass.end()
          queue.submit(Arr(curEncoder.get.finish()))
          curPass = null

        val mipDstView = panel.views(0).perMip(layer.mipTarget)
        val mipSrcView =
          if layer.mipSource >= 0 then panel.views(0).perMip(layer.mipSource)
          else panel.textureView

        val enc = device.createCommandEncoder()
        val mipPass = enc.beginRenderPass(
          Obj.literal(
            colorAttachments = Arr(
              Obj.literal(
                view = mipDstView,
                loadOp = "load",
                storeOp = "store",
              ),
            ),
          ),
        )
        renderLayerOnPass(
          mipPass,
          layer,
          formats = panelFormats,
          srcView = mipSrcView,
          panel = panel,
        )
        mipPass.end()
        queue.submit(Arr(enc.finish()))
      else if needsPingPong then
        // Flush any open shared pass so a preceding non-pong blend layer's write
        // to slot 0 is submitted before we sample it here.
        if curPass != null then
          curPass.end()
          queue.submit(Arr(curEncoder.get.finish()))
          curPass = null

        // Ping-pong pass: read slot 0 (auto-injected), write the scratch (slot
        // 1), then swap so slot 0 becomes this layer's output. The scratch is
        // cleared, not loaded: it holds an old result, and blending or partially
        // covering draws would otherwise composite over it.
        val enc = device.createCommandEncoder()
        val ppPass = enc.beginRenderPass(
          Obj.literal(
            colorAttachments = Arr(
              Obj.literal(
                view = panel.pongTargetView,
                loadOp = "clear",
                storeOp = "store",
                clearValue = Obj.literal(r = 0, g = 0, b = 0, a = 0),
              ),
            ),
          ),
        )
        renderLayerOnPass(
          ppPass,
          layer,
          formats = panelFormats,
          srcView = panel.textureView,
          panel = panel,
        )
        ppPass.end()
        queue.submit(Arr(enc.finish()))

        panel.swapPair()
      else
        // Non-pong layer: lazily open a shared pass on slot 0 and load-compose
        // (blend layers stack on top of the live result, which persists there).
        if curPass == null then
          curEncoder = device.createCommandEncoder()
          curPass = curEncoder.beginRenderPass(
            Obj.literal(
              colorAttachments = Arr(
                Obj.literal(
                  view = panel.textureView,
                  loadOp = "load",
                  storeOp = "store",
                ),
              ),
            ),
          )
        renderLayerOnPass(curPass, layer, formats = panelFormats, panel = panel)

      j += 1

    if curPass != null then
      curPass.end()
      queue.submit(Arr(curEncoder.get.finish()))

    // Generate mipmaps if configured — but skip when any layer renders into a
    // mip target: those layers build the mip chain by hand, so auto-generation
    // would clobber it.
    var hasMipTargetLayers = false
    var mi = 0
    while mi < panel.layers.length do
      if panel.layers(mi).mipTarget >= 0 then hasMipTargetLayers = true
      mi += 1
    if panel.mipLevelCount > 1 && !hasMipTargetLayers then
      generateMipmaps(panel)

  // =========================================================================
  // Per-shape render pass helper (shared by draw() and paint())
  // =========================================================================

  private def renderShapeOnPass(
      pass: GPURenderPassEncoder,
      shape: AnyShape,
      depthTest: Boolean = false,
      multisample: Boolean = false,
      formats: Opt[Arr[TextureFormat]] = null,
      panel: Opt[Panel] = null,
  ): Unit =
    val fmts = if formats != null then formats else preferredFormats
    val pipeline = getPipeline(
      shape.shade,
      shape.blendState,
      fmts,
      depthTest,
      multisample,
      shape.form.topology,
      shape.cullMode,
      shape.form.frontFace,
      shape.form.indexFormat,
      vertexLayout = shape.form.layout,
    )

    pass.setPipeline(pipeline)

    val form = shape.form
    val bufferCount = form.activeBuffers
    val instanceCount = shape.instances.length

    // A form can hold several geometry buffers (e.g. the fragments of a split
    // polyline); they are drawn in sequence sharing pipeline and bind groups.
    inline def drawCall(): Unit =
      var b = 0
      while b < bufferCount do
        val buf = form.buffers(b)
        if buf.vertexCount > 0 then
          pass.setVertexBuffer(
            0,
            buf.vertexBuffer.get,
            0.0,
            buf.vertexBufferCurrentSize,
          )
          if buf.indexCount > 0 then
            pass.setIndexBuffer(
              buf.indexBuffer.get,
              buf.indexFormat,
              0.0,
              buf.indexBufferCurrentSize,
            )
            pass.drawIndexed(buf.indexCount)
          else pass.draw(buf.vertexCount)
        b += 1

    val runtimePanel = runtimePanelOf(panel)

    if instanceCount == 0 then
      setBindGroups(pass, shape, null, runtimePanel)
      drawCall()
    else
      var i = 0
      while i < instanceCount do
        setBindGroups(pass, shape, shape.instances.items(i), runtimePanel)
        drawCall()
        i += 1

  // =========================================================================
  // Per-layer render pass helper
  // =========================================================================

  private def renderLayerOnPass(
      pass: GPURenderPassEncoder,
      layer: AnyLayer,
      depthTest: Boolean = false,
      multisample: Boolean = false,
      formats: Opt[Arr[TextureFormat]] = null,
      srcView: Opt[GPUTextureView] = null,
      panel: Opt[Panel] = null,
  ): Unit =
    val fmts = if formats != null then formats else preferredFormats
    val pipeline = getPipeline(
      layer.shade,
      layer.blendState,
      fmts,
      depthTest,
      multisample,
    )

    pass.setPipeline(pipeline)

    val instanceCount = layer.instances.length
    val runtimePanel = runtimePanelOf(panel)

    if instanceCount == 0 then
      setBindGroups(pass, layer, null, runtimePanel, srcView)
      pass.draw(3)
    else
      var i = 0
      while i < instanceCount do
        setBindGroups(
          pass,
          layer,
          layer.instances.items(i),
          runtimePanel,
          srcView,
        )
        pass.draw(3)
        i += 1

  // =========================================================================
  // Binding resolution
  // =========================================================================
  //
  // Every slot resolves from three sources, the more specific winning: the
  // instance, then the shape / layer, then the target panel's runtime bindings.
  // A layer's panel slot 0 falls back to `srcView` (the previous output) only
  // when none of them sets it.

  // The target panel when it has runtime bindings, else null (the common
  // case). Bindings are never removed, so a version above 0 means some exist.
  private def runtimePanelOf(panel: Opt[Panel]): Opt[Panel] =
    if panel != null && panel.runtimeVersion > 0 then panel else null

  private def resolveValueSlot(
      shade: Shade[?, ?, ?],
      i: Int,
      bindings: BindingSlots,
      inst: Opt[Instance[?, ?]],
      runtime: Opt[Dict[PanelBindingValue]],
  ): BufferBinding[?] | GPUSampler | Null =
    val fromInst =
      if inst != null && i < inst.bindings.length then inst.bindings(i)
      else null
    if fromInst != null then fromInst
    else
      val own = if i < bindings.length then bindings(i) else null
      if own != null then own
      else if runtime != null && runtime.has(shade.uniformNames(i)) then
        runtime
          .at(shade.uniformNames(i))
          .asInstanceOf[BufferBinding[?] | GPUSampler]
      else null

  // A panel slot's explicit binding, from the instance or the shape / layer.
  private def boundPanelSlot(
      k: Int,
      panelBindings: Arr[Opt[PanelBinding]],
      inst: Opt[Instance[?, ?]],
  ): Opt[PanelBinding] =
    val fromInst =
      if inst != null && k < inst.panelBindings.length then
        inst.panelBindings(k)
      else null
    if fromInst != null then fromInst
    else if k < panelBindings.length then panelBindings(k)
    else null

  private def panelBindingView(pb: PanelBinding): GPUTextureView =
    if pb.depth then pb.panel.depthSamplingView
    else if pb.mipLevel < 0 then pb.panel.views(pb.index).sampling
    else pb.panel.views(pb.index).perMip(pb.mipLevel)

  // =========================================================================
  // Bind group helpers
  // =========================================================================

  // Set both bind groups for one draw of `x` (a shape or layer), optionally as
  // instance `inst`, on a panel whose runtime bindings are `runtimePanel`'s
  // (null: none). Groups are cached on the draw's owner (the instance, else
  // `x`), per runtime panel, and rebuilt only when stale — see `BindCache`.
  private def setBindGroups(
      pass: GPURenderPassEncoder,
      x: Bindable[?, ?],
      inst: Opt[Instance[?, ?]],
      runtimePanel: Opt[Panel],
      srcView: Opt[GPUTextureView] = null,
  ): Unit =
    val shade = x.shade
    val owner: Bindable[?, ?] = if inst != null then inst else x
    val c = bindCacheOf(owner, runtimePanel)
    val ownVersion = owner.bindVersion
    val parentVersion = if inst != null then x.bindVersion else 0
    val runtime: Opt[Dict[PanelBindingValue]] =
      if runtimePanel != null then runtimePanel.runtimeBindings else null
    val runtimeVersion =
      if runtimePanel != null then runtimePanel.runtimeVersion else 0

    if c.valueVersion != ownVersion || c.valueParentVersion != parentVersion ||
      c.valueRuntimeVersion != runtimeVersion
    then
      c.valueGroup = buildValueBindGroup(shade, x.bindings, inst, runtime)
      c.valueVersion = ownVersion
      c.valueParentVersion = parentVersion
      c.valueRuntimeVersion = runtimeVersion
    val vg = c.valueGroup
    if vg != null then pass.setBindGroup(0, vg)
    else if shade.panelBindGroupLayout != null then
      pass.setBindGroup(0, emptyBindGroup)

    if c.panelVersion != ownVersion || c.panelParentVersion != parentVersion ||
      c.panelRuntimeVersion != runtimeVersion || !panelViewsCurrent(c, srcView)
    then
      c.panelGroup =
        buildPanelBindGroup(shade, x.panelBindings, inst, runtime, srcView, c)
      c.panelVersion = ownVersion
      c.panelParentVersion = parentVersion
      c.panelRuntimeVersion = runtimeVersion
    val pg = c.panelGroup
    if pg != null then pass.setBindGroup(1, pg)

  // The cache of `owner`'s draws on `runtimePanel` (null: a panel without
  // runtime bindings), created on first use.
  private def bindCacheOf(
      owner: Bindable[?, ?],
      runtimePanel: Opt[Panel],
  ): BindCache =
    if runtimePanel == null then
      if owner.bindCache == null then owner.bindCache = BindCache(null)
      owner.bindCache.get
    else
      if owner.runtimeBindCaches == null then owner.runtimeBindCaches = Arr()
      val caches = owner.runtimeBindCaches.get
      var found: Opt[BindCache] = null
      var i = 0
      while found == null && i < caches.length do
        if js.special.strictEquals(caches(i).runtimePanel, runtimePanel) then
          found = caches(i)
        i += 1
      if found != null then found
      else
        val c = BindCache(runtimePanel)
        caches.push(c)
        c

  // Whether every view a cached group 1 was built from is still current.
  private def panelViewsCurrent(
      c: BindCache,
      srcView: Opt[GPUTextureView],
  ): Boolean =
    val builtSrc = c.srcView
    var current = builtSrc == null || js.special.strictEquals(builtSrc, srcView)
    var k = 0
    while current && k < c.panels.length do
      val p = c.panels(k)
      if p != null && p.bindEpoch != c.epochs(k) then current = false
      k += 1
    current

  // Build the group-0 (uniform) bind group, or null when the shade has none.
  // Throws when a declared slot resolves to no binding.
  private def buildValueBindGroup(
      shade: Shade[?, ?, ?],
      bindings: BindingSlots,
      inst: Opt[Instance[?, ?]],
      runtime: Opt[Dict[PanelBindingValue]],
  ): Opt[GPUBindGroup] =
    if shade.valueBindGroupLayout == null then null
    else
      val names = shade.uniformNames
      val entries = Arr[js.Dynamic]()
      var i = 0
      while i < names.length do
        val b = resolveValueSlot(shade, i, bindings, inst, runtime)
        if b == null then throw jsError(missingBindingMessage(names(i)))
        entries.push(bindingEntry(i, b))
        i += 1
      device.createBindGroup(
        Obj.literal(layout = shade.valueBindGroupLayout, entries = entries),
      )

  // Build the group-1 (panel-texture) bind group, or null when the shade has
  // none. Throws when a declared slot resolves to no view. Records in `cache`
  // what the group depends on: the panel each slot samples, or for a slot 0
  // that fell back to the previous output, `srcView`.
  private def buildPanelBindGroup(
      shade: Shade[?, ?, ?],
      panelBindings: Arr[Opt[PanelBinding]],
      inst: Opt[Instance[?, ?]],
      runtime: Opt[Dict[PanelBindingValue]],
      srcView: Opt[GPUTextureView],
      cache: BindCache,
  ): Opt[GPUBindGroup] =
    if shade.panelBindGroupLayout == null then null
    else
      val names = shade.panelNames
      cache.panels.length = names.length
      cache.epochs.length = names.length
      cache.srcView = null
      val entries = Arr[js.Dynamic]()
      var k = 0
      while k < names.length do
        var sampled: Opt[Panel] = null
        var view: Opt[GPUTextureView] = null
        val pb = boundPanelSlot(k, panelBindings, inst)
        if pb != null then
          sampled = pb.panel
          view = panelBindingView(pb)
        else if runtime != null && runtime.has(names(k)) then
          val value = runtime.at(names(k))
          if value.isInstanceOf[PanelBinding] then
            val runtimePb = value.asInstanceOf[PanelBinding]
            sampled = runtimePb.panel
            view = panelBindingView(runtimePb)
          else
            val runtimeP = value.asInstanceOf[Panel]
            sampled = runtimeP
            view = runtimeP.views(0).sampling
        else if k == 0 then view = srcView
        if view == null then throw jsError(missingBindingMessage(names(k)))
        if sampled != null then
          cache.panels(k) = sampled
          cache.epochs(k) = sampled.bindEpoch
        else
          cache.panels(k) = null
          cache.epochs(k) = 0
          cache.srcView = view
        entries.push(Obj.literal(binding = k, resource = view))
        k += 1
      device.createBindGroup(
        Obj.literal(layout = shade.panelBindGroupLayout, entries = entries),
      )

  private def missingBindingMessage(name: String): String =
    s"Painter: '$name' is not bound. Bind it on the shape or layer, its " +
      "instance, or the panel."

  // =========================================================================
  // Bind group creation
  // =========================================================================

  private def bindingEntry(
      i: Int,
      b: BufferBinding[?] | GPUSampler,
  ): js.Dynamic =
    if b.isInstanceOf[BufferBinding[?]] then
      val buffer = b.asInstanceOf[BufferBinding[?]]
      Obj.literal(
        binding = i,
        resource = Obj.literal(buffer = buffer.gpuBuffer),
      )
    else Obj.literal(binding = i, resource = b.asInstanceOf[GPUSampler])

  // =========================================================================
  // Pipeline creation + caching
  // =========================================================================

  private def blendKeyStr(bs: Opt[BlendState]): String =
    if bs == null then "n"
    else
      val c = bs.color
      val a = bs.alpha
      s"${c.srcFactor}.${c.dstFactor}.${c.operation}|${a.srcFactor}.${a.dstFactor}.${a.operation}"

  private def getPipeline(
      shade: Shade[?, ?, ?],
      blendState: Opt[BlendState],
      formats: Arr[TextureFormat],
      depthTest: Boolean,
      multisample: Boolean,
      topology: PrimitiveTopology = PrimitiveTopology.TriangleList,
      cullMode: CullMode = CullMode.None,
      frontFace: FrontFace = FrontFace.CCW,
      indexFormat: Opt[String] = null,
      // A background draw: passes every depth test and writes no depth, so
      // the shapes after it always land on top.
      depthAlways: Boolean = false,
      // The vertices of the form drawn; null for a draw without a form. The
      // shade says which attributes it reads, this says where they are.
      vertexLayout: Opt[VertexLayout] = null,
  ): GPURenderPipeline =
    // Only strip topologies take a stripIndexFormat, and they *must* have one
    // to be drawn indexed — the primitive restart index depends on it.
    val stripIndexFormat: Opt[String] =
      if indexFormat != null &&
        (topology == PrimitiveTopology.TriangleStrip ||
          topology == PrimitiveTopology.LineStrip)
      then indexFormat
      else null
    // Only ever "", "2" or "4" — no separator needed, and it keeps the key
    // this builds on every draw call from growing.
    val stripKey =
      if stripIndexFormat == null then ""
      else if stripIndexFormat == "uint32" then "4"
      else "2"
    val depthKey =
      if !depthTest then "n" else if depthAlways then "a" else "l"
    val layoutId = if vertexLayout == null then -1 else vertexLayout.id
    val key =
      s"${shade.id}|$layoutId|${blendKeyStr(blendState)}|${formats.asInstanceOf[Arr[String]].join(",")}|$depthKey|$multisample|${topology}|${cullMode}|${frontFace}$stripKey"
    // One lookup, not a `has` + `at` pair — this runs per draw call.
    val cached = pipelineCache.at(key)
    if !js.isUndefined(cached.asInstanceOf[js.Any]) then cached
    else
      val targets = Arr[js.Dynamic]()
      var ti = 0
      while ti < formats.length do
        val target =
          if blendState == null then Obj.literal(format = formats(ti).toJs)
          else Obj.literal(format = formats(ti).toJs, blend = blendState)
        targets.push(target)
        ti += 1

      val vertexDescriptor =
        if vertexLayout != null then
          Obj.literal(
            module = shade.shaderModule,
            entryPoint = "vs_main",
            buffers = Arr(
              schemaGen.vertexBufferLayout(shade.attribs, vertexLayout.fields),
            ),
          )
        else
          Obj.literal(
            module = shade.shaderModule,
            entryPoint = "vs_main",
          )

      val desc = Obj.literal(
        layout = shade.pipelineLayout,
        vertex = vertexDescriptor,
        fragment = Obj.literal(
          module = shade.shaderModule,
          entryPoint = "fs_main",
          targets = targets,
        ),
        primitive = Obj.literal(
          topology = topology.toJs,
          cullMode = cullMode.toJs,
          frontFace = frontFace.toJs,
        ),
      )
      if stripIndexFormat != null then
        desc.primitive.stripIndexFormat = stripIndexFormat
      if depthTest then
        desc.depthStencil = Obj.literal(
          format = "depth24plus",
          depthWriteEnabled = !depthAlways,
          depthCompare = if depthAlways then "always" else "less",
        )
      if multisample then desc.multisample = Obj.literal(count = 4)
      val p = device.createRenderPipeline(desc)
      pipelineCache.set(key, p)
      p

  // =========================================================================
  // Blit — the one present algorithm (show) and the mip-chain downsample
  // =========================================================================

  /** Blit slot 0 of `panel` into `dst`: a full-screen triangle sampling the
    * panel with a nearest sampler. Shared by every `show` target. The fragment
    * stage returns `vec4<f32>` and the GPU stores it in `dstFormat`, so scaling
    * and format conversion need no extra code.
    */
  private[painter] def blitInto(
      encoder: GPUCommandEncoder,
      panel: Panel,
      dst: GPUTexture,
      dstFormat: TextureFormat,
  ): Unit =
    val pass = encoder.beginRenderPass(
      Obj.literal(
        colorAttachments = Arr(
          Obj.literal(
            view = dst.createView(),
            loadOp = "clear",
            storeOp = "store",
            clearValue = Obj.literal(r = 0, g = 0, b = 0, a = 0),
          ),
        ),
      ),
    )
    val bundle = panel.views(0)
    var group = bundle.blitGroup
    if group == null then
      group = device.createBindGroup(
        Obj.literal(
          layout = blitBindGroupLayout,
          entries = Arr(
            Obj.literal(binding = 0, resource = bundle.attach),
            Obj.literal(binding = 1, resource = blitSampler),
          ),
        ),
      )
      bundle.blitGroup = group
    pass.setPipeline(blitPipelineFor(dstFormat))
    pass.setBindGroup(0, group)
    pass.draw(3)
    pass.end()

  private lazy val sharedLinearSampler: GPUSampler = samplerLinear(1)

  // A shade without uniforms still declares its panels at group 1, so its
  // pipeline layout needs an empty group 0, and its draws bind an empty group.
  private lazy val emptyBindGroupLayout: GPUBindGroupLayout =
    device.createBindGroupLayout(Obj.literal(entries = Arr[js.Dynamic]()))

  private lazy val emptyBindGroup: GPUBindGroup =
    device.createBindGroup(
      Obj.literal(layout = emptyBindGroupLayout, entries = Arr[js.Dynamic]()),
    )

  private def uniformlessLayouts(
      panelBgl: Opt[GPUBindGroupLayout],
  ): Arr[GPUBindGroupLayout] =
    if panelBgl != null then Arr(emptyBindGroupLayout, panelBgl)
    else Arr[GPUBindGroupLayout]()

  private lazy val blitSampler: GPUSampler =
    device.createSampler(
      Obj.literal(magFilter = "nearest", minFilter = "nearest"),
    )

  private lazy val blitBindGroupLayout: GPUBindGroupLayout =
    device.createBindGroupLayout(
      Obj.literal(
        entries = Arr(
          Obj.literal(
            binding = 0,
            visibility = GPUShaderStage.FRAGMENT,
            texture = Obj.literal(),
          ),
          Obj.literal(
            binding = 1,
            visibility = GPUShaderStage.FRAGMENT,
            sampler = Obj.literal(),
          ),
        ),
      ),
    )

  private lazy val blitModule: GPUShaderModule =
    device.createShaderModule(Obj.literal(code = BLIT_WGSL))

  private lazy val blitPipelineLayout: GPUPipelineLayout =
    device.createPipelineLayout(
      Obj.literal(bindGroupLayouts = Arr(blitBindGroupLayout)),
    )

  /** The blit pipeline for one destination format, created on first use. Shared
    * by `show` (nearest sampler) and mip generation (linear sampler): same
    * shader and layout, only the bind group's sampler differs.
    */
  private def blitPipelineFor(format: TextureFormat): GPURenderPipeline =
    val key = format.asString
    // One lookup, not a `has` + `at` pair — this runs per show.
    val cached = blitPipelines.at(key)
    if !js.isUndefined(cached.asInstanceOf[js.Any]) then cached
    else
      val p = device.createRenderPipeline(
        Obj.literal(
          layout = blitPipelineLayout,
          vertex = Obj.literal(module = blitModule, entryPoint = "vs_main"),
          fragment = Obj.literal(
            module = blitModule,
            entryPoint = "fs_main",
            targets = Arr(Obj.literal(format = format.toJs)),
          ),
          primitive = Obj.literal(topology = "triangle-list"),
        ),
      )
      blitPipelines.set(key, p)
      p

  // =========================================================================
  // Source draw — a panel's texture source as the shape pass's first draw
  // =========================================================================

  // The blit shader as a shade, so the source draw goes through the shape
  // pipeline cache: the key covers the panel's formats, MSAA, depth and the
  // source blend.
  private lazy val sourceShade: Shade[EmptyTuple, EmptyTuple, EmptyTuple] =
    val id = nextShadeId
    nextShadeId += 1
    Shade[EmptyTuple, EmptyTuple, EmptyTuple](
      id,
      blitModule,
      SchemaFields.empty,
      null,
      null,
      blitPipelineLayout,
      Dict[Int](),
      Dict[Int](),
    )

  /** Draw `panel`'s source texture over the whole target, linearly scaled to
    * the panel size. It passes every depth test and writes no depth.
    */
  private def drawSource(
      pass: GPURenderPassEncoder,
      panel: Panel,
      multisample: Boolean,
      formats: Arr[TextureFormat],
  ): Unit =
    var group = panel.sourceGroup
    if group == null then
      if panel.sourcePixelFormat.asString == TextureFormat.Rgba32Float.asString &&
        !device.features.has("float32-filterable")
      then
        throw jsError(
          "Panel: drawing an rgba32float source needs the device feature " +
            "'float32-filterable'. Pass requiredFeatures = " +
            "Arr(\"float32-filterable\") to Painter.init, use rgba16float, or " +
            "keep the panel on the direct path (source size and format, no " +
            "shapes or layers).",
        )
      group = device.createBindGroup(
        Obj.literal(
          layout = blitBindGroupLayout,
          entries = Arr(
            Obj.literal(binding = 0, resource = panel.sourceView.get),
            Obj.literal(binding = 1, resource = samplerLinear),
          ),
        ),
      )
      panel.sourceGroup = group
    pass.setPipeline(
      getPipeline(
        sourceShade,
        panel.sourceBlend,
        formats,
        panel.depthTest,
        multisample,
        depthAlways = true,
      ),
    )
    pass.setBindGroup(0, group)
    pass.draw(3)

  // =========================================================================
  // MSAA depth resolve — single-sample depth from a multisample attachment
  // =========================================================================

  private lazy val depthResolveBindGroupLayout: GPUBindGroupLayout =
    device.createBindGroupLayout(
      Obj.literal(
        entries = Arr(
          Obj.literal(
            binding = 0,
            visibility = GPUShaderStage.FRAGMENT,
            texture = Obj.literal(sampleType = "depth", multisampled = true),
          ),
        ),
      ),
    )

  private lazy val depthResolvePipeline: GPURenderPipeline =
    val module =
      device.createShaderModule(Obj.literal(code = DEPTH_RESOLVE_WGSL))
    val pl = device.createPipelineLayout(
      Obj.literal(bindGroupLayouts = Arr(depthResolveBindGroupLayout)),
    )
    device.createRenderPipeline(
      Obj.literal(
        layout = pl,
        vertex = Obj.literal(module = module, entryPoint = "vs_main"),
        // Depth-only: a fragment stage (writes frag_depth) with no color targets.
        fragment = Obj.literal(
          module = module,
          entryPoint = "fs_main",
          targets = Arr[js.Dynamic](),
        ),
        primitive = Obj.literal(topology = "triangle-list"),
        depthStencil = Obj.literal(
          format = "depth24plus",
          depthWriteEnabled = true,
          depthCompare = "always",
        ),
      ),
    )

  /** Resolve `panel`'s multisample depth into its single-sample sampleable
    * depth texture. Run after the shape pass, before anything samples the
    * depth.
    */
  private def resolvePanelDepth(panel: Panel): Unit =
    val encoder = device.createCommandEncoder()
    val pass = encoder.beginRenderPass(
      Obj.literal(
        colorAttachments = Arr[js.Dynamic](),
        depthStencilAttachment = Obj.literal(
          view = panel.resolvedDepthTarget,
          depthLoadOp = "clear",
          depthStoreOp = "store",
          depthClearValue = 1.0,
        ),
      ),
    )
    val bindGroup = device.createBindGroup(
      Obj.literal(
        layout = depthResolveBindGroupLayout,
        entries = Arr(
          Obj.literal(binding = 0, resource = panel.depthView),
        ),
      ),
    )
    pass.setPipeline(depthResolvePipeline)
    pass.setBindGroup(0, bindGroup)
    pass.draw(3)
    pass.end()
    queue.submit(Arr(encoder.finish()))

  // =========================================================================
  // Mipmap generation
  // =========================================================================

  private lazy val mipBlitSampler: GPUSampler =
    device.createSampler(
      Obj.literal(magFilter = "linear", minFilter = "linear"),
    )

  private[painter] def generateMipmaps(panel: Panel): Unit =
    val mipCount = panel.mipLevelCount
    if mipCount <= 1 then return
    val pipeline = blitPipelineFor(panel.effectiveFormats(0))

    var i = 1
    while i < mipCount do
      val srcView = panel.views(0).perMip(i - 1)
      val dstView = panel.views(0).perMip(i)

      val encoder = device.createCommandEncoder()
      val pass = encoder.beginRenderPass(
        Obj.literal(
          colorAttachments = Arr(
            Obj.literal(
              view = dstView,
              loadOp = "clear",
              storeOp = "store",
              clearValue = Obj.literal(r = 0, g = 0, b = 0, a = 0),
            ),
          ),
        ),
      )

      val bindGroup = device.createBindGroup(
        Obj.literal(
          layout = blitBindGroupLayout,
          entries = Arr(
            Obj.literal(binding = 0, resource = srcView),
            Obj.literal(binding = 1, resource = mipBlitSampler),
          ),
        ),
      )

      pass.setPipeline(pipeline)
      pass.setBindGroup(0, bindGroup)
      pass.draw(3)
      pass.end()
      queue.submit(Arr(encoder.finish()))
      i += 1

object Painter:
  /** Initialise WebGPU for `canvas` and resolve a ready [[Painter]]. Requests
    * an adapter + device, configures the context with the preferred format,
    * sizes the canvas to its client rect, and installs a `ResizeObserver` that
    * drives [[Painter.onResize]]. Rejects if WebGPU is unavailable. Prefer the
    * `init(canvas)(setup)` overload, which runs your setup inside the ready
    * painter.
    */
  def init(canvas: HTMLCanvasElement): js.Promise[Painter] =
    initCanvas(canvas, Maybe.Not)

  /** `init(canvas)` with another format than `Rgba16Float` for the panels that
    * do not name one, see [[Painter.panelFormat]]. `TextureFormat.Surface`
    * gives them the 8-bit format of the canvas: half the memory, and values are
    * cut off at 0 and 1 between two panels.
    */
  def init(
      canvas: HTMLCanvasElement,
      panelFormat: TextureFormat,
  ): js.Promise[Painter] =
    initCanvas(canvas, panelFormat)

  private def initCanvas(
      canvas: HTMLCanvasElement,
      panelFormat: Maybe[TextureFormat],
  ): js.Promise[Painter] =
    val maybeGpu = WebGPU.getGPU()
    if maybeGpu.isEmpty then
      js.Promise.reject(
        js.Error("WebGPU is not supported"),
      )
    else
      val gpu = maybeGpu.get
      // Builds its `CanvasSurface` itself rather than going through the
      // union-typed `init`, so a browser bundle that only uses this overload
      // never links `CaptureSurface`.
      val surface = CanvasSurface(
        canvas,
        format = TextureFormat.of(gpu.getPreferredCanvasFormat()),
      )
      WebGPU
        .requestAdapter(gpu)
        .flatMap: adapter =>
          WebGPU
            .requestDevice(adapter)
            .map: device =>
              createPainter(device, surface, adapter, gpu, panelFormat)

  /** Initialise WebGPU and run `setup` with the ready [[Painter]] — the
    * standard sketch entry point. All resource creation, `onResize`, and the
    * `animate` loop go inside the `setup` closure:
    * {{{
    * Painter.init(canvas): p =>
    *   // create shades, forms, shapes, panels, bindings here
    *   animate: tpf => p.paint(panel); p.show(panel)
    * }}}
    */
  def init(canvas: HTMLCanvasElement)(
      setup: Painter => Unit,
  ): js.Promise[Unit] =
    init(canvas).map(setup)

  /** `init(canvas)(setup)` with a `panelFormat`:
    * {{{
    * Painter.init(canvas, panelFormat = TextureFormat.Surface): p => …
    * }}}
    */
  def init(canvas: HTMLCanvasElement, panelFormat: TextureFormat)(
      setup: Painter => Unit,
  ): js.Promise[Unit] =
    init(canvas, panelFormat).map(setup)

  /** Initialise a painter on `target` with a caller-supplied `gpu` — offscreen
    * (node-webgpu's `create([...])`) or in the browser with adapter options.
    * Unlike `init(canvas)`, never looks the GPU up. The painter keeps `gpu` and
    * the adapter alive.
    *
    *   - `target` — a [[PixelFrames]] / [[PixelImage]] (an offscreen painter:
    *     `show` reads back into it), a canvas, or a [[Surface]] such as
    *     `CanvasSurface(canvas, format = …)`.
    *   - `powerPreference`, `forceFallbackAdapter`, `requireAdapter`,
    *     `logAdapter` — see [[WebGPU.requestAdapter]].
    *   - `requiredFeatures`, `requiredLimits` — see [[WebGPU.requestDevice]].
    *     An `rgba32float` pixel target needs `Arr("float32-filterable")`.
    *   - `panelFormat` — see [[Painter.panelFormat]].
    */
  def init(
      target: PixelTarget | HTMLCanvasElement | Surface,
      gpu: GPU,
      powerPreference: Maybe[PowerPreference] = Maybe.Not,
      forceFallbackAdapter: Boolean = false,
      requireAdapter: Maybe[js.Function1[GPUAdapterInfo, Boolean]] = Maybe.Not,
      requiredFeatures: Maybe[Arr[String]] = Maybe.Not,
      requiredLimits: Maybe[js.Object] = Maybe.Not,
      logAdapter: Boolean = false,
      panelFormat: Maybe[TextureFormat] = Maybe.Not,
  ): js.Promise[Painter] =
    WebGPU
      .requestAdapter(
        gpu,
        powerPreference,
        forceFallbackAdapter,
        requireAdapter,
        logAdapter,
      )
      .flatMap: adapter =>
        WebGPU
          .requestDevice(adapter, requiredFeatures, requiredLimits)
          .map: device =>
            createPainter(
              device,
              surfaceFor(target, gpu),
              adapter,
              gpu,
              panelFormat,
            )

  /** Initialise a painter on `target` with a caller-supplied `device`;
    * synchronous, no adapter or device lookup. For adapter-level control in
    * user code (`WebGPU.requestAdapter` → `WebGPU.requestDevice` → here).
    * `target` as in the `gpu` overload; a raw canvas reads `navigator.gpu` for
    * its preferred format (`bgra8unorm` without one) — pass
    * `CanvasSurface(canvas, format = …)` to avoid that. The caller keeps the
    * `GPU` alive while the painter renders.
    */
  def init(
      target: PixelTarget | HTMLCanvasElement | Surface,
      device: GPUDevice,
  ): Painter =
    createPainter(device, surfaceFor(target, null), null, null, Maybe.Not)

  /** `init(target, device)` with a `panelFormat`, see [[Painter.panelFormat]].
    */
  def init(
      target: PixelTarget | HTMLCanvasElement | Surface,
      device: GPUDevice,
      panelFormat: TextureFormat,
  ): Painter =
    createPainter(device, surfaceFor(target, null), null, null, panelFormat)

  // A pixel target is recognized by its shape, not by `instanceof
  // HTMLCanvasElement`: that global is missing outside browsers, and a
  // NativeScript canvas is not one either.
  private def surfaceFor(
      target: PixelTarget | HTMLCanvasElement | Surface,
      gpu: Opt[GPU],
  ): Surface =
    if target.isInstanceOf[Surface] then target.asInstanceOf[Surface]
    else if PixelTarget.isPixelTarget(target) then
      CaptureSurface(target.asInstanceOf[PixelTarget])
    else
      val canvas = target.asInstanceOf[HTMLCanvasElement]
      if gpu == null then CanvasSurface(canvas)
      else
        CanvasSurface(
          canvas,
          format = TextureFormat.of(gpu.getPreferredCanvasFormat()),
        )

  // `initializeSurface()` hands `this` to the surface, so it runs only after
  // construction.
  private def createPainter(
      device: GPUDevice,
      surface: Surface,
      adapter: Opt[GPUAdapter],
      gpu: Opt[GPU],
      panelFormat: Maybe[TextureFormat],
  ): Painter =
    val painter = new Painter(device, surface, adapter, gpu, panelFormat)
    painter.initializeSurface()
    painter
