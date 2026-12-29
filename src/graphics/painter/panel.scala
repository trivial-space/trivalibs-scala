package trivalibs.graphics.painter

import trivalibs.graphics.buffers.BufferBinding
import trivalibs.graphics.math.cpu.Vec4
import trivalibs.graphics.painter.*
import trivalibs.graphics.shader.F32Type
import trivalibs.utils.js.*
import trivalibs.utils.numbers.IntExt.given
import trivalibs.utils.numbers.NumExt.given

import scala.compiletime.summonInline
import scala.scalajs.js

/** RGBA clear color for a render pass. A `(r, g, b, a)` tuple converts
  * implicitly, so `clearColor = (0.5, 0.6, 0.7, 1.0)` is still accepted
  * alongside `clearColor = Vec4(...)` or a shared `Vec4` constant.
  */
type ClearColor = Vec4

/** The eager view bundle for one panel texture:
  *   - `perMip` — one single-level view per mip level (length = `mipCount`).
  *     `perMip(0)` (aliased [[attach]]) is the render-attachment view; higher
  *     entries feed hand-built mip chains and `generateMipmaps`.
  *   - `sampling` — a full-chain view for shader sampling
  *     (`textureSampleLevel`).
  * Built once alongside the texture; travels with it through swaps.
  *
  * `blitGroup` is the `show` blit's bind group for this texture, built on first
  * use. It travels with the bundle too, so pong swaps keep one group per
  * texture and a reallocation (new bundles) starts empty — no keys or epochs.
  */
private[painter] final class TextureViewBundle(
    val perMip: Arr[GPUTextureView],
    val sampling: GPUTextureView,
):
  var blitGroup: Opt[GPUBindGroup] = null
  inline def attach: GPUTextureView = perMip(0)

/** A reference to one texture view of a [[Panel]], used as a shader input. Pick
  * which view via `panel.binding(index = …, mipLevel = …, depth = …)`:
  *   - `index` — render-target index (for MRT panels with multiple `formats`).
  *   - `mipLevel` — a specific mip (`-1` = the full sampling view / base).
  *   - `depth = true` — bind the panel's depth texture instead of color.
  *
  * A bare `Panel` passed as a binding value is shorthand for `panel.binding()`.
  */
final class PanelBinding(
    val panel: Panel,
    val index: Int = 0,
    val mipLevel: Int = -1,
    val depth: Boolean = false,
)

type PanelBindingValue = BufferBinding[?] | GPUSampler | Panel | PanelBinding

/** A render target: owns one or more GPU textures and renders its ordered
  * [[shapes]] then ordered [[layers]] into them when passed to
  * [[Painter.paint]]. Create via [[Painter.panel]]; mutate later with [[set]].
  * Its output texture can be sampled by other passes (bind the panel itself, or
  * [[binding]] for a specific view). Present it with [[Painter.show]].
  *
  * Ping-pong (auto-pong layers) uses a second texture slot; slot 0 always holds
  * the live result, so samplers, `show()`, and mip generation read it directly.
  * MRT panels can't host auto-pong layers (ping-pong is single-target) — see
  * the gotchas guide.
  *
  * MSAA + auto-pong load semantics: the multisample shape pass resolves into
  * slot 0, then pong layers read/write and swap. On the next paint, if
  * `clearColor` is `null` (load), the shape pass loads the *previous frame's
  * post-layer* slot 0 — the same "load from last frame's result" semantic as a
  * no-pong load. Set a `clearColor` to start each frame fresh.
  */
class Panel private[painter] (val painter: Painter):
  private[painter] var specWidth: Int = 0
  private[painter] var specHeight: Int = 0
  private[painter] var clearColor: Opt[ClearColor] = null
  private[painter] var depthTest: Boolean = false
  private[painter] var multisample: Boolean = false
  private[painter] var mipLevels: Int = 1
  // Never holds `TextureFormat.Surface`: `set` resolves it.
  private[painter] var formats: Arr[TextureFormat] = Arr()
  private[painter] var shapes: Arr[AnyShape] = Arr()
  private[painter] var layers: Arr[AnyLayer] = Arr()
  private[painter] var sourceBlend: Opt[BlendState] = null
  private[painter] var followSurface: Boolean = false
  private[painter] var flipY: Boolean = false
  private[painter] var premultipliedAlpha: Boolean = false
  // Public (not private[painter]) because the inline `bind` expands into
  // sketch code and references this field directly. Written only through
  // `setRuntimeBinding`.
  val runtimeBindings: Dict[PanelBindingValue] = Dict[PanelBindingValue]()

  /** Bumped by [[setRuntimeBinding]] when a name of [[runtimeBindings]] now
    * refers to a different object. A value written into a bound buffer does
    * not bump it. Cached bind groups that read a runtime binding of this panel
    * compare it. Zero while the panel has no runtime bindings.
    */
  private[painter] var runtimeVersion: Int = 0

  /** Changes whenever a view that a bind group could hold for this panel is
    * replaced or destroyed: color views of any slot or mip level, the depth
    * view, the resolved depth view. Cached bind groups that sample this panel
    * compare it to the value they were built with and rebuild on a mismatch.
    *
    * **Contract:** every change to `Panel` that replaces, swaps, moves or
    * destroys a texture or view must call [[viewsChanged]]. A missed call fails
    * silently: cached bind groups keep sampling the stale or destroyed texture.
    * Current call sites: `swapPair`, `reallocate`, `allocDepth`,
    * `adoptSlot0AsSource`, `freeze`.
    */
  private[painter] var bindEpoch: Int = 0

  // Slot-indexed render textures + their view bundles, lockstep. Length is
  // `formats.length` for a plain/MRT panel; a panel with auto-pong layers gets
  // one extra slot (index 1, the pong scratch — MRT + pong is forbidden, so pong
  // panels are always single-format, slot 0 = live result, slot 1 = scratch).
  private var textures: Arr[GPUTexture] = Arr()
  private[painter] var views: Arr[TextureViewBundle] = Arr()
  private var depthTexture: Opt[GPUTexture] = null
  private var depthAttachmentView: Opt[GPUTextureView] = null
  private var depthSamplable: Boolean = false
  // MSAA depth can't be sampled as `texture_depth_2d`; when a multisample panel's
  // depth is sampled, an internal pass resolves it into this single-sample
  // texture (see `Painter.resolvePanelDepth`).
  private var resolvedDepthTexture: Opt[GPUTexture] = null
  private var resolvedDepthView: Opt[GPUTextureView] = null
  private var depthResolvePending: Boolean = false
  private var msaaTextures: Arr[GPUTexture] = Arr()
  private var msaaViews: Arr[GPUTextureView] = Arr()
  private[painter] var allocatedWidth: Int = 0
  private[painter] var allocatedHeight: Int = 0
  // Usage bits the color slots were allocated with. A source needs the copy
  // bits on top; only a missing bit reallocates.
  private var allocatedUsage: Int = 0
  // Raised by `set` when a property that shapes the allocation changes; the
  // next `ensureSize` reallocates even at an unchanged size.
  private var needsRealloc: Boolean = false
  // Set by `freeze`: only the sampleable textures remain, and painting or
  // reconfiguring throws.
  private[painter] var frozen: Boolean = false

  // The texture source: its intrinsic size, the format of its pixels, and
  // where those pixels live. On the direct path they are in
  // slot 0 (`sourceInSlot0`); otherwise in `sourceTexture`, which the shape
  // pass draws first.
  private var hasSource: Boolean = false
  private var sourceWidth: Int = 0
  private var sourceHeight: Int = 0
  // The panel's format when it has no explicit `formats`: a `PixelImage`'s own
  // format, `Rgba8Unorm` for an external image.
  private var sourceDefaultFormat: TextureFormat = TextureFormat.Rgba8Unorm
  private[painter] var sourcePixelFormat: TextureFormat =
    TextureFormat.Rgba8Unorm
  private var sourceInSlot0: Boolean = false
  private var sourceTexture: Opt[GPUTexture] = null
  private[painter] var sourceView: Opt[GPUTextureView] = null
  // The source draw's bind group, built by the painter on first use; reset
  // whenever `sourceView` changes.
  private[painter] var sourceGroup: Opt[GPUBindGroup] = null

  /** Width in pixels at the next `paint`: the one it was given, else the
    * source's own unless `followSurface`, else the painter's current
    * [[Painter.width]]. So it is right before the first paint and directly
    * after a resize. A frozen panel keeps the size it was painted at.
    *
    * An `Int`, like the `width` parameter of [[set]]: `p.panel(width =
    * other.width)`. For an aspect ratio, convert one side first
    * (`panel.width.toDouble / panel.height`).
    */
  def width: Int =
    if frozen then allocatedWidth
    else if specWidth > 0 then specWidth
    else if hasSource && !followSurface then sourceWidth
    else painter.width.toInt

  /** Height in pixels at the next `paint`, see [[width]]. */
  def height: Int =
    if frozen then allocatedHeight
    else if specHeight > 0 then specHeight
    else if hasSource && !followSurface then sourceHeight
    else painter.height.toInt

  /** Effective number of mip levels: an explicit `mipLevels`, or — when
    * `mipLevels == 0` (set via `mips = true`) — the full chain computed from
    * the panel size.
    */
  private[painter] def mipLevelCount: Int =
    if mipLevels == 0 then
      val maxDim = allocatedWidth.max(allocatedHeight)
      if maxDim <= 0 then 1
      else maxDim.toDouble.log2.toInt + 1
    else mipLevels

  private[painter] def effectiveFormats: Arr[TextureFormat] =
    if formats.length > 0 then formats
    else if hasSource then Arr(sourceDefaultFormat)
    else painter.defaultFormats

  /** The content depends on the source alone: nothing drawn or composed over
    * it, no surface tracking. `set` produces it and `paint` skips the panel.
    */
  private[painter] def sourceOnly: Boolean =
    hasSource && shapes.length == 0 && layers.length == 0 &&
      sourceBlend == null && !followSurface

  /** Direct path: a source-only panel at the source's own size and format. The
    * pixels live in slot 0 and nothing is rendered. Any other size or format,
    * or anything that is not source-only, takes the drawn path instead.
    */
  private[painter] def directSource: Boolean =
    sourceOnly &&
      (specWidth == 0 || specWidth == sourceWidth) &&
      (specHeight == 0 || specHeight == sourceHeight) &&
      formats.length <= 1 &&
      effectiveFormats(0).asString == sourcePixelFormat.asString

  /** Drawn path: the source texture is drawn first in the shape pass. */
  private[painter] def drawsSource: Boolean = hasSource && !directSource

  private[painter] def targetCount: Int = effectiveFormats.length

  // The live result view (slot 0). External samplers, `show()`, and mip
  // generation all read slot 0, so a per-pong-layer `swapPair` keeping slot 0
  // authoritative is all that's needed — no output-routing override.
  private[painter] def textureView: GPUTextureView = views(0).attach
  // The pong scratch render target (slot 1). Valid only on pong-configured
  // panels; read exclusively inside the ping-pong branch, which runs only when
  // a layer auto-pongs (⇒ `needsPong` ⇒ slot 1 allocated).
  private[painter] def pongTargetView: GPUTextureView = views(1).attach
  private[painter] def depthView: GPUTextureView = depthAttachmentView.get
  // True when this panel's (multisample) depth must be resolved to a sampleable
  // single-sample texture after the shape pass. The render-target depth view to
  // read is [[depthView]]; the resolve target is [[resolvedDepthTarget]].
  private[painter] def needsDepthResolve: Boolean = depthResolvePending
  private[painter] def resolvedDepthTarget: GPUTextureView =
    resolvedDepthView.get
  private[painter] def msaaView: GPUTextureView = msaaViews(0)
  private[painter] def msaaViewAt(index: Int): GPUTextureView = msaaViews(
    index,
  )

  /** Rotate slot 0 ↔ slot 1 (texture + view bundle together) after a ping-pong
    * layer pass, so the just-written pong scratch (slot 1) becomes the live
    * result (slot 0). The view bundles travel with their textures. Called per
    * pong layer, keeping slot 0 authoritative at every point — the next layer,
    * external samplers, `show()`, and mip generation all read slot 0.
    */
  private[painter] def swapPair(): Unit =
    val t = textures(0)
    textures(0) = textures(1)
    textures(1) = t
    val sv = views(0)
    views(0) = views(1)
    views(1) = sv
    viewsChanged()

  /** Bump [[bindEpoch]]; see its contract. */
  private[painter] def viewsChanged(): Unit =
    bindEpoch += 1

  /** Set a runtime binding — what `panel.bind` does, for a name known only at
    * runtime. The only way to write [[runtimeBindings]]: a direct write leaves
    * the panel's draws without it. Bumps [[runtimeVersion]] unless `value` is
    * the bound object already (or a [[PanelBinding]] to the same view).
    */
  def setRuntimeBinding(name: String, value: PanelBindingValue): Unit =
    val bindings = runtimeBindings
    if !bindings.has(name) || !sameRuntimeValue(bindings.at(name), value) then
      bindings.set(name, value)
      runtimeVersion += 1

  private def sameRuntimeValue(
      a: PanelBindingValue,
      b: PanelBindingValue,
  ): Boolean =
    if js.special.strictEquals(a, b) then true
    else if a.isInstanceOf[PanelBinding] && b.isInstanceOf[PanelBinding] then
      val pa = a.asInstanceOf[PanelBinding]
      val pb = b.asInstanceOf[PanelBinding]
      js.special.strictEquals(pa.panel, pb.panel) && pa.index == pb.index &&
      pa.mipLevel == pb.mipLevel && pa.depth == pb.depth
    else false

  // (Re)allocate the depth render texture (and, for a sampled MSAA panel, the
  // single-sample resolve texture). Shared by `ensureSize` and the lazy upgrade
  // in `depthSamplingView`.
  private def allocDepth(): Unit =
    viewsChanged()
    if depthTexture != null then depthTexture.get.destroy()
    if resolvedDepthTexture != null then resolvedDepthTexture.get.destroy()
    val depthUsage =
      if depthSamplable then
        GPUTextureUsage.RENDER_ATTACHMENT | GPUTextureUsage.TEXTURE_BINDING
      else GPUTextureUsage.RENDER_ATTACHMENT
    val depthTex = painter.device.createTexture(
      Obj.literal(
        size = Obj.literal(width = allocatedWidth, height = allocatedHeight),
        format = "depth24plus",
        usage = depthUsage,
        sampleCount = if multisample then 4 else 1,
      ),
    )
    depthTexture = depthTex
    depthAttachmentView = depthTex.createView()
    if depthSamplable && multisample then
      val resTex = painter.device.createTexture(
        Obj.literal(
          size = Obj.literal(width = allocatedWidth, height = allocatedHeight),
          format = "depth24plus",
          usage =
            GPUTextureUsage.RENDER_ATTACHMENT | GPUTextureUsage.TEXTURE_BINDING,
          sampleCount = 1,
        ),
      )
      resolvedDepthTexture = resTex
      resolvedDepthView = resTex.createView()
      depthResolvePending = true
    else
      resolvedDepthTexture = null
      resolvedDepthView = null
      depthResolvePending = false

  // Return a depth view usable as a `texture_depth_2d` shader input. The first
  // time a panel's depth is sampled it's re-allocated with TEXTURE_BINDING; for
  // a multisample panel that also allocates the single-sample resolve texture
  // (filled by `Painter.resolvePanelDepth` each frame) and we hand that back.
  private[painter] def depthSamplingView: GPUTextureView =
    if frozen && !depthSamplable then
      throw jsError(
        "Panel: a frozen panel keeps its depth only if it was sampled before " +
          "freeze(). Bind binding(depth = true) before freezing.",
      )
    if !depthSamplable && depthTexture != null then
      depthSamplable = true
      allocDepth()
    if resolvedDepthView != null then resolvedDepthView.get
    else depthAttachmentView.get

  /** Make a [[PanelBinding]] selecting one view of this panel to feed another
    * pass as a texture: a render-target `index`, a specific `mipLevel` (`-1` =
    * sampling view), or the `depth` texture. A bare panel binds `binding()`.
    */
  def binding(
      index: Int = 0,
      mipLevel: Int = -1,
      depth: Boolean = false,
  ): PanelBinding =
    new PanelBinding(this, index, mipLevel, depth)

  /** Reconfigure this panel (same options as [[Painter.panel]]); returns `this`
    * for chaining. Only provided args change. `mips = true` sets
    * `mipLevels = 0` (full auto chain); the singular `shape`/`layer`/`format`
    * are sugar and the plural forms take precedence.
    *
    * A change of format, MSAA, depth, mips or pong need reallocates the
    * textures on the next paint (or right away on a source-only panel), which
    * drops their pixels. Clear color, shapes and non-pong layers keep them.
    *
    * `source = …` uploads right away, and is the only upload: set it again
    * after changing the image's pixels. A source-only panel (no shapes, layers,
    * `sourceBlend` or `followSurface`) is complete after `set` and needs no
    * paint. `source = null` removes it; the pixels already in the panel stay,
    * and so does the panel's format.
    */
  def set[S <: AnyShape, L <: AnyLayer](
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
  ): this.type =
    if frozen then throw jsError("Panel.set: the panel is frozen")
    val allocationBefore = allocationKey
    width.foreach(v => this.specWidth = v)
    height.foreach(v => this.specHeight = v)
    // Copied, not aliased: `Vec4` is mutable, so retaining the caller's
    // instance would let a later `someColor.x = …` silently change this
    // panel's clear color.
    clearColor.foreach: v =>
      this.clearColor =
        if v == null then null
        else Vec4(v.x, v.y, v.z, v.w)
    depthTest.foreach(v => this.depthTest = v)
    multisample.foreach(v => this.multisample = v)
    mips.foreach(v => if v then this.mipLevels = 0)
    mipLevels.foreach(v => if v > 0 then this.mipLevels = v)
    formats
      .orElse(format.map(f => Arr(f)))
      .foreach: v =>
        this.formats = v.map(f => f.resolve(painter.preferredFormat))
    shapes
      .orElse(shape.map(s => Arr(s)))
      .foreach(v => this.shapes = v.asInstanceOf[Arr[AnyShape]])
    layers
      .orElse(layer.map(l => Arr(l)))
      .foreach(v => this.layers = v.asInstanceOf[Arr[AnyLayer]])
    sourceBlend.foreach(v => this.sourceBlend = v)
    followSurface.foreach(v => this.followSurface = v)
    flipY.foreach(v => this.flipY = v)
    premultipliedAlpha.foreach(v => this.premultipliedAlpha = v)
    source.foreach: v =>
      if v == null then
        // Keep the format the pixels already have.
        if hasSource && this.formats.length == 0 then
          this.formats = Arr(sourceDefaultFormat)
        hasSource = false
      else noteSource(v)
    // MRT panels can't host auto-pong layers: ping-pong is single-target by
    // design (one color attachment), so it can't post-process multiple render
    // targets. Compose a chain of single-format panels instead. Checked here —
    // the choke point for both initial construction and later reconfiguration.
    if this.formats.length > 1 && needsPong then
      throw jsError(
        "Panel: MRT (multiple formats) cannot host auto-pong layers. " +
          "Chain a single-format panel for post-processing instead.",
      )
    if this.formats.length > 1 && hasSource then
      throw jsError(
        "Panel: MRT (multiple formats) cannot have a source. Bind the source " +
          "panel as a texture of the MRT shapes instead.",
      )
    if allocationKey != allocationBefore then needsRealloc = true
    source.foreach: v =>
      if v == null then releaseSource()
      else uploadSource(v)
    // A source-only panel's size doesn't depend on the surface, so its content
    // is complete here instead of on a paint that may never come.
    if sourceOnly then
      ensureSize()
      if !directSource then painter.renderPanel(this)
    this

  /** Keep only what shaders sample, for a panel whose content is final — a
    * one-shot bake. Frees everything that exists only for painting.
    *
    * Stays: every target's color texture with its mips, and the depth if it was
    * bound with `binding(depth = true)` before the freeze (for a multisample
    * panel, its resolved single-sample copy). Freed: the MSAA color textures,
    * the pong scratch, the drawn-path source texture, and any other depth.
    *
    * One-way: [[set]] and `paint` throw on a frozen panel, and a surface-sized
    * panel stops following the surface. Call it right after the `paint` that
    * produced the content; the GPU frees the textures once that work is done.
    */
  def freeze(): this.type =
    if !frozen then
      frozen = true
      var d = 0
      while d < msaaTextures.length do
        msaaTextures(d).destroy()
        d += 1
      msaaTextures = Arr()
      msaaViews = Arr()
      while textures.length > targetCount do
        textures.pop().destroy()
        views.pop()
      val keepDepth = depthSamplable && resolvedDepthTexture == null
      if depthTexture != null && !keepDepth then
        depthTexture.get.destroy()
        depthTexture = null
        depthAttachmentView = null
      depthResolvePending = false
      releaseSourceTexture()
      viewsChanged()
    this

  private inline def processPanelEntry[N <: String & Singleton, V](
      pair: BindPair[N, V],
  ): Unit =
    inline pair.value match
      case sampler: GPUSampler =>
        setRuntimeBinding(pair.name, sampler)
      case bb: BufferBinding[?] =>
        setRuntimeBinding(pair.name, bb)
      case pb: PanelBinding =>
        setRuntimeBinding(pair.name, pb)
      case p: Panel =>
        setRuntimeBinding(pair.name, p)
      // A uniform array bound as bare values. Unlike shape/layer bindings there
      // is no schema here to read a capacity from, so the buffer is sized from
      // the values: the array must be the full length the consuming shades
      // declare. Bind `values.asUniform[N]` instead to fill fewer than N.
      case values: Arr[t] =>
        val elem = summonInline[F32Type[t]]
        val existing = runtimeBindings.at(pair.name)
        if runtimeBindings.has(pair.name)
          && existing.isInstanceOf[BufferBinding[?]]
        then
          BufferBinding.writeValues(
            existing.asInstanceOf[BufferBinding[Arr[t]]],
            values,
            elem,
          )
        else
          setRuntimeBinding(
            pair.name,
            BufferBinding.forValues(painter.device, values, elem),
          )
      case rawValue =>
        if runtimeBindings.has(pair.name)
          && runtimeBindings.at(pair.name).isInstanceOf[BufferBinding[?]]
        then
          runtimeBindings
            .at(pair.name)
            .asInstanceOf[BufferBinding[V]]
            .set(rawValue)
        else
          setRuntimeBinding(
            pair.name,
            BufferBinding[V](painter.device, rawValue)(using
              summonInline[F32Type[V]],
            ),
          )

  /** Bind values shared by all of this panel's shapes/layers, by uniform/panel
    * field name: `panel.bind("name" := value, …)`. Values may be a
    * `BufferBinding`, a raw uniform value (auto-boxed), a `GPUSampler`, a
    * `Panel`, or a [[PanelBinding]]. Overloads take 1–8 pairs; chain `.bind`
    * for more. (Per-shape bindings still go on the shape; these are defaults.)
    */
  inline def bind[N1 <: String & Singleton, V1](
      e1: BindPair[N1, V1],
  ): this.type =
    processPanelEntry(e1)
    this

  inline def bind[N1 <: String & Singleton, V1, N2 <: String & Singleton, V2](
      e1: BindPair[N1, V1],
      e2: BindPair[N2, V2],
  ): this.type =
    processPanelEntry(e1)
    processPanelEntry(e2)
    this

  inline def bind[
      N1 <: String & Singleton,
      V1,
      N2 <: String & Singleton,
      V2,
      N3 <: String & Singleton,
      V3,
  ](
      e1: BindPair[N1, V1],
      e2: BindPair[N2, V2],
      e3: BindPair[N3, V3],
  ): this.type =
    processPanelEntry(e1)
    processPanelEntry(e2)
    processPanelEntry(e3)
    this

  inline def bind[
      N1 <: String & Singleton,
      V1,
      N2 <: String & Singleton,
      V2,
      N3 <: String & Singleton,
      V3,
      N4 <: String & Singleton,
      V4,
  ](
      e1: BindPair[N1, V1],
      e2: BindPair[N2, V2],
      e3: BindPair[N3, V3],
      e4: BindPair[N4, V4],
  ): this.type =
    processPanelEntry(e1)
    processPanelEntry(e2)
    processPanelEntry(e3)
    processPanelEntry(e4)
    this

  inline def bind[
      N1 <: String & Singleton,
      V1,
      N2 <: String & Singleton,
      V2,
      N3 <: String & Singleton,
      V3,
      N4 <: String & Singleton,
      V4,
      N5 <: String & Singleton,
      V5,
  ](
      e1: BindPair[N1, V1],
      e2: BindPair[N2, V2],
      e3: BindPair[N3, V3],
      e4: BindPair[N4, V4],
      e5: BindPair[N5, V5],
  ): this.type =
    processPanelEntry(e1)
    processPanelEntry(e2)
    processPanelEntry(e3)
    processPanelEntry(e4)
    processPanelEntry(e5)
    this

  inline def bind[
      N1 <: String & Singleton,
      V1,
      N2 <: String & Singleton,
      V2,
      N3 <: String & Singleton,
      V3,
      N4 <: String & Singleton,
      V4,
      N5 <: String & Singleton,
      V5,
      N6 <: String & Singleton,
      V6,
  ](
      e1: BindPair[N1, V1],
      e2: BindPair[N2, V2],
      e3: BindPair[N3, V3],
      e4: BindPair[N4, V4],
      e5: BindPair[N5, V5],
      e6: BindPair[N6, V6],
  ): this.type =
    processPanelEntry(e1)
    processPanelEntry(e2)
    processPanelEntry(e3)
    processPanelEntry(e4)
    processPanelEntry(e5)
    processPanelEntry(e6)
    this

  inline def bind[
      N1 <: String & Singleton,
      V1,
      N2 <: String & Singleton,
      V2,
      N3 <: String & Singleton,
      V3,
      N4 <: String & Singleton,
      V4,
      N5 <: String & Singleton,
      V5,
      N6 <: String & Singleton,
      V6,
      N7 <: String & Singleton,
      V7,
  ](
      e1: BindPair[N1, V1],
      e2: BindPair[N2, V2],
      e3: BindPair[N3, V3],
      e4: BindPair[N4, V4],
      e5: BindPair[N5, V5],
      e6: BindPair[N6, V6],
      e7: BindPair[N7, V7],
  ): this.type =
    processPanelEntry(e1)
    processPanelEntry(e2)
    processPanelEntry(e3)
    processPanelEntry(e4)
    processPanelEntry(e5)
    processPanelEntry(e6)
    processPanelEntry(e7)
    this

  inline def bind[
      N1 <: String & Singleton,
      V1,
      N2 <: String & Singleton,
      V2,
      N3 <: String & Singleton,
      V3,
      N4 <: String & Singleton,
      V4,
      N5 <: String & Singleton,
      V5,
      N6 <: String & Singleton,
      V6,
      N7 <: String & Singleton,
      V7,
      N8 <: String & Singleton,
      V8,
  ](
      e1: BindPair[N1, V1],
      e2: BindPair[N2, V2],
      e3: BindPair[N3, V3],
      e4: BindPair[N4, V4],
      e5: BindPair[N5, V5],
      e6: BindPair[N6, V6],
      e7: BindPair[N7, V7],
      e8: BindPair[N8, V8],
  ): this.type =
    processPanelEntry(e1)
    processPanelEntry(e2)
    processPanelEntry(e3)
    processPanelEntry(e4)
    processPanelEntry(e5)
    processPanelEntry(e6)
    processPanelEntry(e7)
    processPanelEntry(e8)
    this

  // Allocate a pong scratch iff some layer may auto-pong (`Layer.mayPong`, a
  // superset of the per-frame `Layer.pongsOn`).
  private def needsPong: Boolean =
    var i = 0
    while i < layers.length do
      if layers(i).mayPong then return true
      i += 1
    false

  // Build the eager per-slot view bundle for a freshly-allocated texture: one
  // single-level view per mip level plus one full-chain sampling view.
  private def buildViews(tex: GPUTexture, mipCount: Int): TextureViewBundle =
    val perMip = Arr[GPUTextureView]()
    var m = 0
    while m < mipCount do
      perMip.push(
        tex.createView(Obj.literal(baseMipLevel = m, mipLevelCount = 1)),
      )
      m += 1
    new TextureViewBundle(perMip, tex.createView())

  // What the color slots are allocated from, apart from size and usage: the
  // formats (a source's default one when none are set; the painter's default
  // never changes), MSAA, depth, the mip setting and the pong slot. `set`
  // compares it before and after, and raises `needsRealloc` on a difference.
  private def allocationKey: String =
    val formatKey =
      if formats.length > 0 then formats.asInstanceOf[Arr[String]].join(",")
      else if hasSource then sourceDefaultFormat.asString
      else "default"
    s"$formatKey|$multisample|$depthTest|$mipLevels|$needsPong"

  // Every color slot of a source panel can trade places with the source
  // texture, so all of them get the copy bits.
  private def colorUsage: Int =
    val base =
      GPUTextureUsage.RENDER_ATTACHMENT | GPUTextureUsage.TEXTURE_BINDING
    if hasSource then base | GPUTextureUsage.COPY_SRC | GPUTextureUsage.COPY_DST
    else base

  private def allocationStale(w: Int, h: Int): Boolean =
    w != allocatedWidth || h != allocatedHeight || needsRealloc ||
      (allocatedUsage & colorUsage) != colorUsage

  /** Bring the allocation to [[width]] × [[height]]: reallocate when the size
    * or an allocation input changed. Keeps a source's pixels across the
    * reallocation, and moves them between slot 0 and the source texture when
    * the path changes.
    */
  private[painter] def ensureSize(): Unit =
    val w = width
    val h = height
    val direct = directSource
    if sourceInSlot0 && (!direct || allocationStale(w, h)) then
      adoptSlot0AsSource()
    if allocationStale(w, h) then reallocate(w, h)
    if direct && !sourceInSlot0 && sourceTexture != null then
      restoreSourceToSlot0()

  private def reallocate(w: Int, h: Int): Unit =
    // Destroy old textures (pong scratch, if any, lives in `textures`).
    var d = 0
    while d < textures.length do
      textures(d).destroy()
      d += 1
    d = 0
    while d < msaaTextures.length do
      msaaTextures(d).destroy()
      d += 1
    // Depth textures are (re)allocated by `allocDepth()` below.
    if !depthTest && depthTexture != null then
      depthTexture.get.destroy()
      depthTexture = null
      depthAttachmentView = null

    allocatedWidth = w
    allocatedHeight = h
    allocatedUsage = colorUsage
    needsRealloc = false

    val mipCount = mipLevelCount
    val fmts = effectiveFormats
    val hasPong = needsPong

    textures = Arr()
    views = Arr()
    msaaTextures = Arr()
    msaaViews = Arr()

    var i = 0
    while i < fmts.length do
      val fmt = fmts(i)
      val tex = painter.device.createTexture(
        Obj.literal(
          size = Obj.literal(width = w, height = h),
          format = fmt.toJs,
          usage = allocatedUsage,
          mipLevelCount = mipCount,
        ),
      )
      textures.push(tex)
      views.push(buildViews(tex, mipCount))

      if multisample then
        val msaaTex = painter.device.createTexture(
          Obj.literal(
            size = Obj.literal(width = w, height = h),
            format = fmt.toJs,
            sampleCount = 4,
            usage = GPUTextureUsage.RENDER_ATTACHMENT,
          ),
        )
        msaaTextures.push(msaaTex)
        msaaViews.push(msaaTex.createView())

      i += 1

    // Pong scratch (slot 1). MRT + pong is forbidden, so a pong panel is
    // single-format ⇒ this appends index 1 alongside the single main slot 0.
    if hasPong then
      val pongTex = painter.device.createTexture(
        Obj.literal(
          size = Obj.literal(width = w, height = h),
          format = fmts(0).toJs,
          usage = allocatedUsage,
          mipLevelCount = mipCount,
        ),
      )
      textures.push(pongTex)
      views.push(buildViews(pongTex, mipCount))

    if depthTest then allocDepth()

    viewsChanged()

  // Records a new source's size and formats; the upload follows once the
  // allocation inputs are settled.
  private def noteSource(source: TextureSource): Unit =
    hasSource = true
    if TextureSource.isPixelImage(source) then
      val image = source.asInstanceOf[PixelImage]
      PixelTarget.validate(image, "Panel.set(source)")
      sourceWidth = image.width
      sourceHeight = image.height
      sourceDefaultFormat = image.format.textureFormat
      sourcePixelFormat = sourceDefaultFormat
    else
      val external = source.asInstanceOf[ExternalImage]
      sourceWidth = TextureSource.width(external)
      sourceHeight = TextureSource.height(external)
      if sourceWidth <= 0 || sourceHeight <= 0 then
        throw jsError(
          "Panel.set(source): the image has no size yet — an <img> still " +
            "loading, or a <video> before its first frame",
        )
      sourceDefaultFormat = TextureFormat.Rgba8Unorm
      sourcePixelFormat = effectiveFormats(0)

  private def uploadSource(source: TextureSource): Unit =
    if directSource then
      // Straight into slot 0. The old pixels there are being replaced, so a
      // reallocation must not keep them as the source.
      releaseSourceTexture()
      sourceInSlot0 = false
      ensureSize()
      TextureSource.upload(
        painter.queue,
        source,
        textures(0),
        sourceWidth,
        sourceHeight,
        flipY,
        premultipliedAlpha,
      )
      sourceInSlot0 = true
      if mipLevelCount > 1 then painter.generateMipmaps(this)
    else
      // Into the source texture; paint draws it into slot 0.
      sourceInSlot0 = false
      val current = sourceTexture
      if current == null || current.width != sourceWidth ||
        current.height != sourceHeight ||
        current.format != sourcePixelFormat.asString
      then
        releaseSourceTexture()
        val tex = painter.device.createTexture(
          Obj.literal(
            size = Obj.literal(width = sourceWidth, height = sourceHeight),
            format = sourcePixelFormat.toJs,
            usage = GPUTextureUsage.RENDER_ATTACHMENT |
              GPUTextureUsage.TEXTURE_BINDING | GPUTextureUsage.COPY_SRC |
              GPUTextureUsage.COPY_DST,
          ),
        )
        sourceTexture = tex
        sourceView = tex.createView()
      TextureSource.upload(
        painter.queue,
        source,
        sourceTexture.get,
        sourceWidth,
        sourceHeight,
        flipY,
        premultipliedAlpha,
      )

  // `set(source = null)`: the pixels already in slot 0 stay.
  private def releaseSource(): Unit =
    releaseSourceTexture()
    sourceInSlot0 = false

  private def releaseSourceTexture(): Unit =
    if sourceTexture != null then sourceTexture.get.destroy()
    sourceTexture = null
    sourceView = null
    sourceGroup = null

  // Slot 0 holds the source's pixels but is about to be reallocated, or the
  // panel left the direct path: slot 0 becomes the source texture, and the
  // reallocation that follows gives the panel a fresh one.
  private def adoptSlot0AsSource(): Unit =
    releaseSourceTexture()
    sourceTexture = textures.shift()
    sourceView = views.shift().attach
    sourceInSlot0 = false
    needsRealloc = true
    viewsChanged()

  // Back on the direct path: copy the source texture into slot 0, which has
  // its size and format, and free it.
  private def restoreSourceToSlot0(): Unit =
    val encoder = painter.device.createCommandEncoder()
    encoder.copyTextureToTexture(
      Obj.literal(texture = sourceTexture.get),
      Obj.literal(texture = textures(0)),
      Obj.literal(width = sourceWidth, height = sourceHeight),
    )
    painter.queue.submit(Arr(encoder.finish()))
    releaseSourceTexture()
    sourceInSlot0 = true
    if mipLevelCount > 1 then painter.generateMipmaps(this)
