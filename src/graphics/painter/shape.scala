package trivalibs.graphics.painter

import trivalibs.graphics.buffers.BufferBinding
import trivalibs.graphics.painter.GPUDevice
import trivalibs.graphics.painter.GPUSampler
import trivalibs.graphics.shader.derive
import trivalibs.utils.js.*

import scala.NamedTuple.AnyNamedTuple
import scala.compiletime.constValue
import scala.compiletime.erasedValue
import scala.compiletime.error
import scala.compiletime.summonFrom
import scala.scalajs.js

type AnyShape = Shape[?, ?]

type BindingSlots =
  Arr[BufferBinding[?] | GPUSampler | Null] // Null = empty slot

/** A name→value binding pair produced by the `"name" := value` syntax and
  * consumed by [[Bindable.bind]] / [[Panel.bind]] / instance `add`. `name` must
  * match a uniform or panel field of the shade's schema.
  */
class BindPair[N <: String & Singleton, V](val name: N, val value: V)

/** Sugar to build a [[BindPair]]: `"mvp" := mat4Binding`. */
extension [N <: String & Singleton](name: N)
  inline def :=[V](value: V): BindPair[N, V] = BindPair(name, value)

/** The bind groups the painter cached for the draws of one [[Bindable]] owner
  * (the instance of an instanced draw, otherwise the shape or layer) on panels
  * without runtime bindings, or on the one panel `runtimePanel` that has them:
  * an owner drawn on several such panels (a scene and its mirror, each binding
  * its own `vp`) keeps one cache per panel. Each group is valid while the
  * owner's (and, for an instance, its parent's) `bindVersion` and the runtime
  * panel's `runtimeVersion` are unchanged; group 1 also needs the `bindEpoch`
  * of every panel it samples, and — when slot 0 fell back to the previous
  * output — the same `srcView`.
  */
private[painter] final class BindCache(val runtimePanel: Opt[Panel]):
  var valueGroup: Opt[GPUBindGroup] = null
  var valueVersion: Int = -1
  var valueParentVersion: Int = -1
  var valueRuntimeVersion: Int = -1
  var panelGroup: Opt[GPUBindGroup] = null
  var panelVersion: Int = -1
  var panelParentVersion: Int = -1
  var panelRuntimeVersion: Int = -1
  // Per group-1 slot: the sampled panel (null for `srcView`) and its epoch.
  val panels: Arr[Opt[Panel]] = Arr()
  val epochs: Arr[Int] = Arr()
  // The `srcView` slot 0 fell back to, or null when slot 0 was bound.
  var srcView: Opt[GPUTextureView] = null

/** Mixin for things that carry shader bindings — [[Shape]], [[Layer]],
  * [[Instance]]. Provides the `bind(...)` overloads (1–8 [[BindPair]]s; chain
  * for more) that assign uniform/panel values by field name. Accepted values: a
  * `BufferBinding`, a raw uniform value (auto-boxed into a `BufferBinding`), a
  * `GPUSampler`, a `Panel`, or a `PanelBinding`.
  */
trait Bindable[U, P]:
  val shade: Shade[?, U, P]
  val painter: Painter
  inline def device: GPUDevice = painter.device
  var bindings: BindingSlots
  var panelBindings: Arr[Opt[PanelBinding]]

  /** Bumped when a slot of this owner now refers to a different object — a
    * first bind, or a different `BufferBinding` / `GPUSampler` / panel view.
    * A raw value written into the slot's existing buffer does not bump it. The
    * painter's bind-group cache compares it.
    */
  private[painter] var bindVersion: Int = 0

  /** The painter's cached bind groups for draws owned by this binder on panels
    * without runtime bindings.
    */
  private[painter] var bindCache: Opt[BindCache] = null

  /** The same, one per panel with runtime bindings this binder is drawn on. */
  private[painter] var runtimeBindCaches: Opt[Arr[BindCache]] = null

  protected def setValueSlot(
      idx: Int,
      value: BufferBinding[?] | GPUSampler,
  ): Unit =
    while bindings.length <= idx do bindings.push(null)
    if !js.special.strictEquals(bindings(idx), value) then
      bindings(idx) = value
      bindVersion += 1

  protected def setPanelSlot(idx: Int, pb: PanelBinding): Unit =
    while panelBindings.length <= idx do panelBindings.push(null)
    val old = panelBindings(idx)
    if old == null || old.panel != pb.panel || old.index != pb.index ||
      old.mipLevel != pb.mipLevel || old.depth != pb.depth
    then
      panelBindings(idx) = pb
      bindVersion += 1

  inline def bind[N1 <: String & Singleton, V1](
      e1: BindPair[N1, V1],
  ): this.type =
    processEntry(e1)
    this

  inline def bind[
      N1 <: String & Singleton,
      V1,
      N2 <: String & Singleton,
      V2,
  ](
      e1: BindPair[N1, V1],
      e2: BindPair[N2, V2],
  ): this.type =
    processEntry(e1)
    processEntry(e2)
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
    processEntry(e1)
    processEntry(e2)
    processEntry(e3)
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
    processEntry(e1)
    processEntry(e2)
    processEntry(e3)
    processEntry(e4)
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
    processEntry(e1)
    processEntry(e2)
    processEntry(e3)
    processEntry(e4)
    processEntry(e5)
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
    processEntry(e1)
    processEntry(e2)
    processEntry(e3)
    processEntry(e4)
    processEntry(e5)
    processEntry(e6)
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
    processEntry(e1)
    processEntry(e2)
    processEntry(e3)
    processEntry(e4)
    processEntry(e5)
    processEntry(e6)
    processEntry(e7)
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
    processEntry(e1)
    processEntry(e2)
    processEntry(e3)
    processEntry(e4)
    processEntry(e5)
    processEntry(e6)
    processEntry(e7)
    processEntry(e8)
    this

  /** One walk over the uniform schema, then the panel schema: the field named
    * `N` is found, the value checked against its type, and the slot written at
    * the field's index — a constant in the linked code, no name lookup.
    */
  protected inline def processEntry[N <: String & Singleton, V](
      pair: BindPair[N, V],
  ): Unit =
    inline erasedValue[U] match
      case _: AnyNamedTuple =>
        bindUniformAt[
          N,
          V,
          NamedTuple.Names[U & AnyNamedTuple],
          NamedTuple.DropNames[U & AnyNamedTuple],
        ](pair, 0)
      case _ => bindPanel(pair)

  private inline def bindUniformAt[
      N <: String & Singleton,
      V,
      Names <: Tuple,
      Types <: Tuple,
  ](pair: BindPair[N, V], inline idx: Int): Unit =
    inline (erasedValue[Names], erasedValue[Types]) match
      case (_: EmptyTuple, _) => bindPanel(pair)
      case (_: (name *: namesRest), _: (field *: typesRest)) =>
        inline constValue[name] match
          case _: N => bindUniformField[field, V](pair.value, idx)
          case _    =>
            bindUniformAt[N, V, namesRest, typesRest](pair, idx + 1)

  private inline def bindUniformField[Field, V](
      value: V,
      inline idx: Int,
  ): Unit =
    inline value match
      case sampler: GPUSampler =>
        derive.checkSamplerField[Field]
        setValueSlot(idx, sampler)
      case bb: BufferBinding[?] =>
        derive.checkFieldValue[derive.UnwrapUniform[Field], V]
        setValueSlot(idx, bb)
      case rawValue =>
        derive.checkFieldValue[derive.UnwrapUniform[Field], V]
        // The schema supplies what the value cannot carry itself — a plain
        // `Arr` bound to a UniformArray field gets its capacity from the
        // field's type. Everything else binds as its own type.
        val existing =
          if idx < bindings.length then
            bindings(idx).asInstanceOf[BufferBinding[?] | Null]
          else null
        setValueSlot(
          idx,
          derive.bindAsField[derive.UnwrapUniform[Field], V](
            device,
            existing,
            rawValue,
          ),
        )

  private inline def bindPanel[N <: String & Singleton, V](
      pair: BindPair[N, V],
  ): Unit =
    inline erasedValue[P] match
      case _: AnyNamedTuple =>
        bindPanelAt[N, V, NamedTuple.Names[P & AnyNamedTuple]](pair, 0)
      case _ => error("Name not found in Uniforms or Panel bindings")

  private inline def bindPanelAt[N <: String & Singleton, V, Names <: Tuple](
      pair: BindPair[N, V],
      inline idx: Int,
  ): Unit =
    inline erasedValue[Names] match
      case _: EmptyTuple =>
        error("Name not found in Uniforms or Panel bindings")
      case _: (name *: namesRest) =>
        inline constValue[name] match
          case _: N =>
            inline pair.value match
              case pb: PanelBinding => setPanelSlot(idx, pb)
              case p: Panel         => setPanelSlot(idx, PanelBinding(p))
              case _                =>
                error(
                  "Panel binding value must be a Panel or PanelBinding instance",
                )
          case _ => bindPanelAt[N, V, namesRest](pair, idx + 1)

/** A drawable: a [[Form]] (geometry) rendered with a [[Shade]], plus its bound
  * uniforms/panels and optional per-instance draws. Create via
  * [[Painter.shape]], bind with `.bind("name" := value, …)`, and add it to a
  * [[Panel]]. Use `instances.add(...)` for instanced draws (e.g. many
  * transforms sharing one form).
  *
  * The vertex type is not part of `Shape`: [[Painter.shape]] has checked that
  * form and shade fit, and nothing needs it afterwards.
  */
class Shape[U, P] private[painter] (
    val painter: Painter,
    private[painter] val form: Form[?],
    val shade: Shade[?, U, P],
) extends Bindable[U, P]:
  /** Internal: cull mode, set via [[set]] / [[Painter.shape]]. */
  private[painter] var cullMode: CullMode = CullMode.None

  /** Internal: blend mode, set via [[set]] / [[Painter.shape]]. */
  private[painter] var blendState: Opt[BlendState] = null
  var bindings: BindingSlots = Arr()
  var panelBindings: Arr[Opt[PanelBinding]] = Arr()

  /** Per-draw-call binding overrides — one rendered instance per added entry,
    * sharing this shape's form/shade. See [[InstanceList]].
    */
  val instances: InstanceList[U, P] = InstanceList[U, P](shade, painter)

  /** Set [[cullMode]] (default [[CullMode.None]]) / [[blendState]] (default
    * `null` — opaque, no blending); returns `this`.
    */
  def set(
      cullMode: Maybe[CullMode] = Maybe.Not,
      blendState: Maybe[Opt[BlendState]] = Maybe.Not,
  ): this.type =
    cullMode.foreach(v => this.cullMode = v)
    blendState.foreach(v => this.blendState = v)
    this
