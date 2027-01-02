package trivalibs.graphics.painter

import munit.FunSuite
import org.scalajs.dom.HTMLCanvasElement
import trivalibs.graphics.geometry.BufferedGeometry
import trivalibs.graphics.geometry.Line
import trivalibs.graphics.geometry.LineAttribs
import trivalibs.graphics.geometry.Triangle
import trivalibs.graphics.geometry.facesToBufferedGeometry
import trivalibs.utils.js.throwError
import trivalibs.prelude.core.{*, given}
import trivalibs.prelude.painter.{*, given}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js
import scala.scalajs.js.Thenable.Implicits.*
import scala.scalajs.js.typedarray.*

class PaintedCorner(val position: Vec2, val color: Vec3)

/** GPU integration tests: render offscreen through node-webgpu and assert on
  * the read-back pixels. `webgpu` is a dev dependency, loaded with a dynamic
  * import; without it, or without an adapter, the tests are skipped.
  *
  * `TRIVALIBS_WEBGPU_ADAPTER` / `TRIVALIBS_WEBGPU_BACKEND` pass Dawn's
  * `adapter=` / `backend=` options to `create`, e.g. to pin lavapipe / llvmpipe
  * in CI (list the exact names with `node
  * examples/headless_triangle/render.node.ts --list-adapters`).
  */
class HeadlessPainterTest extends FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(60, "s")

  private lazy val gpu: Future[Opt[GPU]] =
    val env = js.Dynamic.global.process.env
    val options = Arr[String]()
    if !js.isUndefined(env.TRIVALIBS_WEBGPU_ADAPTER) then
      options.push(s"adapter=${env.TRIVALIBS_WEBGPU_ADAPTER}")
    if !js.isUndefined(env.TRIVALIBS_WEBGPU_BACKEND) then
      options.push(s"backend=${env.TRIVALIBS_WEBGPU_BACKEND}")
    // The linked test module runs from a temp dir, so a bare `webgpu` import
    // would not find the repo's node_modules: resolve it from the cwd.
    val loaded = for
      module <- js.`import`[js.Dynamic]("node:module").toFuture
      url <- js.`import`[js.Dynamic]("node:url").toFuture
      cwd = js.Dynamic.global.process.cwd().asInstanceOf[String]
      path = module.createRequire(cwd + "/").resolve("webgpu")
      webgpu <- js
        .`import`[js.Dynamic](
          url.pathToFileURL(path).href.asInstanceOf[String],
        )
        .toFuture
    yield webgpu.create(options).asInstanceOf[GPU]: Opt[GPU]
    loaded.recover(_ => null)

  private def gpuOrSkip: Future[GPU] =
    gpu.map: g =>
      assume(g != null, "node-webgpu not available")
      g.get

  private def painterOn(
      target: PixelTarget,
      features: Arr[String] = Arr(),
      panelFormat: Maybe[TextureFormat] = Maybe.Not,
  ): Future[Painter] =
    gpuOrSkip.flatMap: g =>
      Painter
        .init(
          target,
          g,
          requiredFeatures = features,
          panelFormat = panelFormat,
        )
        .toFuture
        .recover:
          case e =>
            assume(false, s"no WebGPU adapter: $e")
            throw e

  private def channel(image: PixelImage, x: Int, y: Int, c: Int): Double =
    image.data.asInstanceOf[js.Array[Double]]((y * image.width + x) * 4 + c)

  private def valueShade(p: Painter) =
    p.layerShade[(value: Float)]: program =>
      program.frag: ctx =>
        ctx.out.color := vec4(ctx.bindings.value, 0.0, 0.0, 1.0)

  test("clear color reads back exactly into rgba8unorm"):
    val image = PixelImage(5, 3)
    painterOn(image).flatMap: p =>
      p.paintAndShow(p.panel(clearColor = (0.2, 0.4, 0.6, 1.0)))
      p.awaitReadback()
        .toFuture
        .map: _ =>
          val data = image.data.asInstanceOf[Uint8Array]
          var i = 0
          while i < 5 * 3 do
            assertEquals(
              (data(i * 4), data(i * 4 + 1), data(i * 4 + 2), data(i * 4 + 3)),
              (51.toShort, 102.toShort, 153.toShort, 255.toShort),
            )
            i += 1

  test("rows are top row first, sampled at pixel centers"):
    val image = PixelImage(4, 2)
    painterOn(image).flatMap: p =>
      val shade = p.layerShade[GPUNone]: program =>
        program.frag: ctx =>
          ctx.out.color := vec4(ctx.in.uv.x, ctx.in.uv.y, 0.0, 1.0)
      p.paintAndShow(p.panel(layer = p.layer(shade)))
      p.awaitReadback()
        .toFuture
        .map: _ =>
          def expected(v: Double) = (v * 255.0).round.toDouble
          var x = 0
          while x < 4 do
            assertEqualsDouble(
              channel(image, x, 0, 0),
              expected((x + 0.5) / 4),
              1.0,
            )
            x += 1
          assertEqualsDouble(channel(image, 0, 0, 1), expected(0.25), 1.0)
          assertEqualsDouble(channel(image, 0, 1, 1), expected(0.75), 1.0)

  test("rgba16float keeps HDR values above 1"):
    val image = PixelImage(4, 4, PixelFormat.Rgba16Float)
    painterOn(image).flatMap: p =>
      p.paintAndShow(p.panel(clearColor = (4.0, 0.5, -2.0, 1.0)))
      p.awaitReadback()
        .toFuture
        .map: _ =>
          assertEquals(channel(image, 3, 3, 0), 4.0)
          assertEquals(channel(image, 3, 3, 1), 0.5)
          assertEquals(channel(image, 3, 3, 2), -2.0)

  test("rgba32float pixel target fails fast without float32-filterable"):
    gpuOrSkip.flatMap: g =>
      WebGPU
        .requestAdapter(g)
        .flatMap(a => WebGPU.requestDevice(a))
        .toFuture
        .map: device =>
          val image = PixelImage(2, 2, PixelFormat.Rgba32Float)
          val error = intercept[js.JavaScriptException]:
            Painter.init(image, device)
          assert(error.getMessage.contains("float32-filterable"))

  test("init routes a raw canvas to a CanvasSurface"):
    gpuOrSkip.flatMap: g =>
      WebGPU
        .requestAdapter(g)
        .flatMap(a => WebGPU.requestDevice(a))
        .toFuture
        .map: device =>
          val getContext: js.Function1[String, Any] =
            kind => throwError(s"getContext($kind)")
          val canvasLike = Obj
            .literal(width = 4, height = 4, getContext = getContext)
            .asInstanceOf[HTMLCanvasElement]
          val error = intercept[js.JavaScriptException]:
            Painter.init(canvasLike, device)
          assert(error.getMessage.contains("getContext(webgpu)"))

  test("PixelFrames gets one frame per show, in show order"):
    val frames = PixelFrames(2, 2)
    painterOn(frames).flatMap: p =>
      val value = p.binding(0.0)
      val panel = p.panel(layer = p.layer(valueShade(p)).bind("value" := value))
      for v <- Seq(0.2, 0.4, 0.6) do
        value.set(v)
        p.paintAndShow(panel)
      p.awaitReadback()
        .toFuture
        .map: _ =>
          assertEquals(frames.frames.length, 3)
          val reds = frames.frames.map(f => f.asInstanceOf[Uint8Array](0).toInt)
          assertEquals(reds.toSeq, Seq(51, 102, 153))

  test("PixelImage keeps the last of several in-flight shows"):
    val image = PixelImage(2, 2)
    painterOn(image).flatMap: p =>
      val value = p.binding(0.0)
      val panel = p.panel(layer = p.layer(valueShade(p)).bind("value" := value))
      for v <- Seq(0.2, 0.4, 0.6, 0.8, 1.0) do
        value.set(v)
        p.paintAndShow(panel)
      p.awaitReadback()
        .toFuture
        .map: _ =>
          assertEquals(channel(image, 1, 1, 0), 255.0)

  test("showTo resolves with its target, scaled to its size"):
    val image = PixelImage(8, 8)
    painterOn(image).flatMap: p =>
      val panel = p.panel(clearColor = (0.2, 0.4, 0.6, 1.0))
      p.paint(panel)
      val small = PixelImage(3, 2)
      val sequence = PixelFrames(4, 4)
      val both = js.Promise.all(
        Arr[js.Promise[Any]](p.showTo(panel, small), p.showTo(panel, sequence)),
      )
      both.toFuture.map: results =>
        assert(js.special.strictEquals(results(0), small))
        assert(js.special.strictEquals(results(1), sequence))
        assertEquals(channel(small, 2, 1, 1), 102.0)
        assertEquals(sequence.frames.length, 1)

  test("showTo caches, works uncached, and survives freeCaptureCache"):
    val image = PixelImage(8, 8)
    painterOn(image).flatMap: p =>
      val red = p.panel(clearColor = (1.0, 0.0, 0.0, 1.0))
      val green = p.panel(clearColor = (0.0, 1.0, 0.0, 1.0))
      p.paint(red, green)
      val first = PixelImage(4, 4)
      val second = PixelImage(4, 4)
      val oneOff = PixelImage(5, 3)
      val all = js.Promise.all(
        Arr[js.Promise[Any]](
          p.showTo(red, first),
          p.showTo(green, second),
          p.showTo(red, oneOff, cache = false),
        ),
      )
      // Freed while those reads are in flight: they still land.
      p.freeCaptureCache()
      val afterFree = PixelImage(4, 4)
      val again = p.showTo(green, afterFree)
      js.Promise
        .all(Arr[js.Promise[Any]](all, again))
        .toFuture
        .map: _ =>
          assertEquals(channel(first, 3, 3, 0), 255.0)
          assertEquals(channel(second, 3, 3, 1), 255.0)
          assertEquals(channel(second, 3, 3, 0), 0.0)
          assertEquals(channel(oneOff, 4, 2, 0), 255.0)
          assertEquals(channel(afterFree, 3, 3, 1), 255.0)

  test("showTo validates its target"):
    val image = PixelImage(4, 4)
    painterOn(image).map: p =>
      val panel = p.panel(clearColor = (0.0, 0.0, 0.0, 1.0))
      p.paint(panel)
      val bad = Obj
        .literal(
          width = 4,
          height = 4,
          format = "rgba8unorm",
          data = new Uint8Array(3),
        )
        .asInstanceOf[PixelImage]
      val error = intercept[js.JavaScriptException]:
        p.showTo(panel, bad)
      assert(error.getMessage.contains("Painter.showTo"))

  test("PixelTarget.validate is public, and passes a well-formed target"):
    val target: PixelTarget = PixelImage(4, 4)
    PixelTarget.validate(target)
    val bad = Obj
      .literal(
        width = 0,
        height = 4,
        format = "rgba8unorm",
        data = new Uint8Array(0),
      )
      .asInstanceOf[PixelImage]
    val error = intercept[js.JavaScriptException]:
      PixelTarget.validate(bad)
    assert(
      error.getMessage.contains(
        "PixelTarget.validate: invalid pixel target size",
      ),
    )

  test("atSize overrides the target size and restores it"):
    val image = PixelImage(8, 8)
    painterOn(image).flatMap: p =>
      val sizes = Arr[String]()
      p.onResize((w, h) => sizes.push(s"${w.toInt}x${h.toInt}"))
      val shade = p.layerShade[GPUNone]: program =>
        program.frag: ctx =>
          ctx.out.color := vec4(ctx.in.uv.x, 0.0, 0.0, 1.0)
      val panel = p.panel(layer = p.layer(shade))
      val shot = PixelImage(2, 3)
      var insideWidth = 0.0
      val saved = p.atSize(2, 3):
        insideWidth = p.width
        p.paint(panel)
        p.showTo(panel, shot)
      assertEquals(insideWidth, 2.0)
      assertEquals(p.width, 8.0)
      assertEquals(sizes.toSeq, Seq("8x8", "2x3", "8x8"))
      saved.toFuture.map: _ =>
        // Painted at 2×3, so each of the two columns is one exact texel.
        assertEqualsDouble(
          channel(shot, 0, 0, 0),
          (0.25 * 255).round.toDouble,
          1.0,
        )
        assertEqualsDouble(
          channel(shot, 1, 2, 0),
          (0.75 * 255).round.toDouble,
          1.0,
        )

  // ---- texture sources ----

  private def pixels(image: PixelImage): Seq[Double] =
    val data = image.data.asInstanceOf[js.Array[Double]]
    (0 until image.width * image.height * 4).map(i => data(i))

  // Distinct, deterministic RGBA bytes per pixel, alpha 255.
  private def checker(w: Int, h: Int): PixelImage =
    val image = PixelImage(w, h)
    val data = image.data.asInstanceOf[Uint8Array]
    var i = 0
    while i < w * h do
      data(i * 4) = ((i * 37 + 11) % 256).toShort
      data(i * 4 + 1) = ((i * 91 + 7) % 256).toShort
      data(i * 4 + 2) = ((i * 13 + 200) % 256).toShort
      data(i * 4 + 3) = 255.toShort
      i += 1
    image

  private def solid(w: Int, h: Int, r: Int, g: Int, b: Int, a: Int) =
    val image = PixelImage(w, h)
    val data = image.data.asInstanceOf[Uint8Array]
    var i = 0
    while i < w * h do
      data(i * 4) = r.toShort
      data(i * 4 + 1) = g.toShort
      data(i * 4 + 2) = b.toShort
      data(i * 4 + 3) = a.toShort
      i += 1
    image

  private def inverted(image: PixelImage): Seq[Double] =
    pixels(image).zipWithIndex.map((v, i) => if i % 4 == 3 then v else 255 - v)

  private def invertLayer(p: Painter) =
    val shade = p.layerShade[(samp: Sampler), (src: FragmentPanel)]: program =>
      program.frag: ctx =>
        val c = ctx.textures.src(ctx.in.uv, ctx.bindings.samp)
        ctx.out.color := vec4(1.0 - c.x, 1.0 - c.y, 1.0 - c.z, 1.0)
    p.layer(shade).bind("samp" := p.samplerNearest)

  private def fullscreenShape(p: Painter, color: Vec3) =
    type Attribs = (position: Vec2)
    type Uniforms = (color: Vec3)
    val shade = p.shade[Attribs, EmptyTuple, Uniforms](
      vertWgsl = """
        out.position = vec4<f32>(in.position, 0.5, 1.0);
        """,
      fragWgsl = """
        out.color = vec4<f32>(color, 1.0);
        """,
    )
    val vertices = allocateAttribs[Attribs](3)
    vertices(0).set0(-1.0, -1.0)
    vertices(1).set0(3.0, -1.0)
    vertices(2).set0(-1.0, 3.0)
    p.shape(p.form(vertices = vertices), shade).bind("color" := color)

  test("a PixelImage source is shown exactly, without painting"):
    val out = PixelImage(4, 3)
    val src = checker(4, 3)
    painterOn(out).flatMap: p =>
      val panel = p.panel(source = src)
      p.show(panel)
      p.paint(panel)
      p.show(panel)
      p.awaitReadback().toFuture.map(_ => assertEquals(pixels(out), pixels(src)))

  test("an rgba16float source keeps HDR values"):
    val out = PixelImage(2, 2, PixelFormat.Rgba16Float)
    val data = new Float16Array(16)
    var i = 0
    while i < 16 do
      data(i) = if i % 4 == 3 then 1.0 else i * 0.5
      i += 1
    val src = PixelImage(2, 2, data)
    painterOn(out).flatMap: p =>
      p.show(p.panel(source = src))
      p.awaitReadback().toFuture.map(_ => assertEquals(pixels(out), pixels(src)))

  test("layers process the source fresh on every paint"):
    val out = PixelImage(4, 3)
    val src = checker(4, 3)
    painterOn(out).flatMap: p =>
      val panel = p.panel(source = src, layer = invertLayer(p))
      p.paint(panel)
      p.paint(panel)
      p.show(panel)
      p.awaitReadback().toFuture.map(_ => assertEquals(pixels(out), inverted(src)))

  test("a source scales to an explicit size, without painting"):
    val out = PixelImage(6, 4)
    painterOn(out).flatMap: p =>
      val panel =
        p.panel(source = solid(2, 2, 10, 120, 240, 255), width = 6, height = 4)
      val first = p.showTo(panel, PixelImage(6, 4))
      panel.set(source = solid(2, 2, 1, 2, 3, 255))
      val second = p.showTo(panel, PixelImage(6, 4))
      for
        f <- first.toFuture
        s <- second.toFuture
      yield
        assertEquals(
          pixels(f),
          Seq.fill(6 * 4)(Seq(10.0, 120.0, 240.0, 255.0)).flatten,
        )
        assertEquals(pixels(s), Seq.fill(6 * 4)(Seq(1.0, 2.0, 3.0, 255.0)).flatten)

  test("sourceBlend blends the source over the clear color"):
    val out = PixelImage(2, 2)
    painterOn(out).flatMap: p =>
      p.paintAndShow(
        p.panel(
          source = solid(2, 2, 255, 0, 0, 128),
          sourceBlend = BlendState.Alpha,
          clearColor = (0.0, 0.0, 1.0, 1.0),
        ),
      )
      p.awaitReadback().toFuture.map: _ =>
        assertEqualsDouble(channel(out, 1, 1, 0), 128.0, 2.0)
        assertEqualsDouble(channel(out, 1, 1, 2), 127.0, 2.0)

  test("shapes land on top of the source, with depth and MSAA"):
    val out = PixelImage(4, 4)
    painterOn(out).flatMap: p =>
      p.paintAndShow(
        p.panel(
          source = checker(4, 4),
          depthTest = true,
          multisample = true,
          shape = fullscreenShape(p, Vec3(0.0, 1.0, 0.0)),
        ),
      )
      p.awaitReadback().toFuture.map: _ =>
        assertEquals(
          pixels(out),
          Seq.fill(16)(Seq(0.0, 255.0, 0.0, 255.0)).flatten,
        )

  test("a pong layer and MSAA added after the first paint reallocate"):
    val out = PixelImage(2, 2)
    painterOn(out).flatMap: p =>
      val panel = p.panel(clearColor = (0.2, 0.4, 0.6, 1.0))
      p.paint(panel)
      panel.set(layer = invertLayer(p))
      p.paint(panel)
      panel.set(
        multisample = true,
        layers = Arr[AnyLayer](),
        shape = fullscreenShape(p, Vec3(1.0, 0.0, 0.0)),
      )
      p.paint(panel)
      val afterPong = PixelImage(2, 2)
      p.showTo(panel, afterPong)
      p.awaitReadback().toFuture.map: _ =>
        assertEquals(pixels(afterPong).take(4), Seq(255.0, 0.0, 0.0, 255.0))

  test("path switches and unsetting the source keep its pixels"):
    val out = PixelImage(4, 3)
    val src = checker(4, 3)
    painterOn(out).flatMap: p =>
      val panel = p.panel(source = src)
      panel.set(layer = invertLayer(p))
      p.paint(panel)
      val drawn = p.showTo(panel, PixelImage(4, 3))
      panel.set(layers = Arr[AnyLayer]())
      val direct = p.showTo(panel, PixelImage(4, 3))
      panel.set(source = null)
      p.paint(panel)
      val unset = p.showTo(panel, PixelImage(4, 3))
      for
        d <- drawn.toFuture
        r <- direct.toFuture
        u <- unset.toFuture
      yield
        assertEquals(pixels(d), inverted(src))
        assertEquals(pixels(r), pixels(src))
        assertEquals(pixels(u), pixels(src))

  test("pixelsAt turns a frame into a source"):
    val out = PixelImage(2, 2)
    val frames = PixelFrames(2, 2)
    frames.frames.push(checker(2, 2).data)
    frames.frames.push(solid(2, 2, 1, 2, 3, 4).data)
    painterOn(out).flatMap: p =>
      p.show(p.panel(source = frames.pixelsAt(1)))
      val error = intercept[js.JavaScriptException]:
        frames.pixelsAt(2)
      assert(error.getMessage.contains("PixelFrames.pixelsAt"))
      p.awaitReadback().toFuture.map: _ =>
        assertEquals(pixels(out), Seq.fill(4)(Seq(1.0, 2.0, 3.0, 4.0)).flatten)

  test("a source on an MRT panel throws"):
    val out = PixelImage(2, 2)
    painterOn(out).map: p =>
      val error = intercept[js.JavaScriptException]:
        p.panel(
          formats = Arr(TextureFormat.Rgba8Unorm, TextureFormat.Rgba8Unorm),
          source = checker(2, 2),
        )
      assert(error.getMessage.contains("cannot have a source"))

  test("followSurface stretches the source over the surface size"):
    val out = PixelImage(5, 3)
    painterOn(out).flatMap: p =>
      val panel =
        p.panel(source = solid(2, 2, 40, 80, 160, 255), followSurface = true)
      p.paint(panel)
      assertEquals((panel.allocatedWidth, panel.allocatedHeight), (5, 3))
      p.show(panel)
      p.awaitReadback().toFuture.map: _ =>
        assertEquals(
          pixels(out),
          Seq.fill(15)(Seq(40.0, 80.0, 160.0, 255.0)).flatten,
        )

  // ---- panel format ----

  private def formatOf(panel: Panel): String =
    panel.painter.paint(panel)
    panel.effectiveFormats(0).asString

  // Doubles 1.0 in a first panel and halves it in a second one.
  private def doubledAndHalved(p: Painter): Future[Double] =
    val bright = p.panel(clearColor = (2.0, 0.0, 0.0, 1.0))
    val shade = p.layerShade[EmptyTuple, (tex: FragmentPanel)]: program =>
      program.frag: ctx =>
        ctx.out.color := ctx.textures.tex.load(ivec2(ctx.fragCoord.xy)) * 0.5
    val halved = p.panel(layer = p.layer(shade).bind("tex" := bright))
    p.paint(bright, halved)
    val out = PixelImage(1, 1, PixelFormat.Rgba16Float)
    p.showTo(halved, out).toFuture.map(image => channel(image, 0, 0, 0))

  test("panels are float by default and keep values above 1"):
    painterOn(PixelImage(1, 1)).flatMap: p =>
      assertEquals(p.panelFormat.asString, "rgba16float")
      assertEquals(p.preferredFormat.asString, "rgba8unorm")
      assertEquals(formatOf(p.panel(clearColor = Vec4(1.0))), "rgba16float")
      doubledAndHalved(p).map(red => assertEqualsDouble(red, 1.0, 1e-3))

  test("panelFormat = Surface gives panels the surface format"):
    painterOn(
      PixelImage(1, 1),
      panelFormat = TextureFormat.Surface,
    ).flatMap: p =>
      assertEquals(p.panelFormat.asString, "rgba8unorm")
      assertEquals(formatOf(p.panel(clearColor = Vec4(1.0))), "rgba8unorm")
      doubledAndHalved(p).map(red => assertEqualsDouble(red, 0.5, 0.01))

  test("a single panel can ask for the surface format"):
    painterOn(PixelImage(1, 1)).map: p =>
      val single =
        p.panel(clearColor = Vec4(1.0), format = TextureFormat.Surface)
      assertEquals(formatOf(single), "rgba8unorm")
      val mrt = p.panel(
        formats = Arr(TextureFormat.Surface, TextureFormat.Rgba16Float),
      )
      assertEquals(
        mrt.effectiveFormats.map(_.asString).toSeq,
        Seq("rgba8unorm", "rgba16float"),
      )

  test("a source keeps its own format whatever the painter's default is"):
    painterOn(PixelImage(2, 2)).map: p =>
      val source = p.panel(source = solid(2, 2, 40, 80, 160, 255))
      assertEquals(formatOf(source), "rgba8unorm")

  test("panels on an rgba32float target default to rgba32float"):
    val target = PixelImage(1, 1, PixelFormat.Rgba32Float)
    painterOn(target, Arr("float32-filterable")).map: p =>
      assertEquals(p.panelFormat.asString, "rgba32float")

  test("init on a device takes a panelFormat"):
    painterOn(PixelImage(1, 1)).map: host =>
      val p = Painter.init(
        PixelImage(1, 1),
        host.device,
        panelFormat = TextureFormat.Surface,
      )
      assertEquals(p.panelFormat.asString, "rgba8unorm")

  // ---- panel size ----

  private def assertSize(panel: Panel, width: Int, height: Int): Unit =
    assertEquals((panel.width, panel.height), (width, height))

  // The size a panel reports is the one the next paint allocates.
  private def assertPaintedAt(panel: Panel, width: Int, height: Int): Unit =
    assertSize(panel, width, height)
    panel.painter.paint(panel)
    assertEquals(
      (panel.allocatedWidth, panel.allocatedHeight),
      (width, height),
    )

  test("a panel knows its size before the first paint"):
    painterOn(PixelImage(8, 6)).map: p =>
      val image = solid(2, 3, 40, 80, 160, 255)
      assertPaintedAt(p.panel(), 8, 6)
      assertPaintedAt(p.panel(width = 5), 5, 6)
      assertPaintedAt(p.panel(width = 5, height = 4), 5, 4)
      assertPaintedAt(p.panel(source = image), 2, 3)
      assertPaintedAt(p.panel(source = image, height = 7), 2, 7)
      assertPaintedAt(p.panel(source = image, followSurface = true), 8, 6)

  test("a panel without its own size follows the painter's, until frozen"):
    painterOn(PixelImage(8, 6)).map: p =>
      val panel = p.panel(clearColor = (1.0, 0.0, 0.0, 1.0))
      p.paint(panel)
      val frozen = p.panel(clearColor = (1.0, 0.0, 0.0, 1.0))
      p.paint(frozen)
      frozen.freeze()
      p.atSize(4, 2):
        assertPaintedAt(panel, 4, 2)
        assertSize(frozen, 8, 6)
      assertSize(panel, 8, 6)
      panel.set(width = 3)
      assertPaintedAt(panel, 3, 6)

  // ---- clip position as a varying ----

  test("a clip position gives the place on the screen, in perspective"):
    painterOn(PixelImage(8, 6)).flatMap: p =>
      // The vertices differ in `w`, so the triangle is seen in perspective.
      val shade =
        p.shade[(position: Vec4), (clip: Vec4), EmptyTuple]: program =>
          program.vert: ctx =>
            Block(
              ctx.out.clip := ctx.in.position,
              ctx.out.position := ctx.in.position,
            )
          program.frag: ctx =>
            val clip = ctx.in.clip
            val screenUv = (clip.xy / clip.w).fit1101.flipY
            ctx.out.color := vec4(screenUv, 0.0, 1.0)
      val vertices = allocateAttribs[(position: Vec4)](3)
      vertices(0).set0(-1.0, -1.0, 0.5, 1.0)
      vertices(1).set0(12.0, -4.0, 2.0, 4.0)
      vertices(2).set0(-2.0, 6.0, 1.0, 2.0)
      val panel = p.panel(shape = p.shape(p.form(vertices = vertices), shade))
      p.paint(panel)
      p.showTo(panel, PixelImage(8, 6))
        .toFuture
        .map: image =>
          var y = 0
          while y < 6 do
            var x = 0
            while x < 8 do
              assertEqualsDouble(channel(image, x, y, 0), (x + 0.5) / 8 * 255, 1.0)
              assertEqualsDouble(channel(image, x, y, 1), (y + 0.5) / 6 * 255, 1.0)
              x += 1
            y += 1

  // ---- math on both sides ----

  test("transpose, cross and perp give the same on the GPU as on the CPU"):
    painterOn(PixelImage(1, 1)).flatMap: p =>
      val m = Mat4.fromTranslation(Vec3(0.2, 0.4, 0.6))
      val v = Vec4(1.0, 0.0, 0.0, 0.5)
      val a = Vec2(0.9, -0.3)
      val b = Vec2(0.4, 0.7)
      val shade =
        p.layerShade[(m: Mat4, v: Vec4, a: Vec2, b: Vec2)]: program =>
          program.frag: ctx =>
            ctx.out.color := vec4(
              (ctx.bindings.m.transpose * ctx.bindings.v).w,
              ctx.bindings.a.cross(ctx.bindings.b),
              ctx.bindings.a.perp,
            )
      val layer =
        p.layer(shade).bind("m" := m, "v" := v, "a" := a, "b" := b)
      val panel = p.panel(layer = layer, format = TextureFormat.Rgba16Float)
      p.paint(panel)
      p.showTo(panel, PixelImage(1, 1, PixelFormat.Rgba16Float))
        .toFuture
        .map: image =>
          assertEqualsDouble(channel(image, 0, 0, 0), (m.transpose * v).w, 1e-3)
          assertEqualsDouble(channel(image, 0, 0, 1), a.cross(b), 1e-3)
          assertEqualsDouble(channel(image, 0, 0, 2), a.perp.x, 1e-3)
          assertEqualsDouble(channel(image, 0, 0, 3), a.perp.y, 1e-3)

  // ---- binding resolution ----

  private def redOf(p: Painter, panel: Panel): Future[Double] =
    p.paint(panel)
    p.showTo(panel, PixelImage(1, 1)).toFuture.map(img => channel(img, 0, 0, 0))

  test("bindings resolve instance over layer over panel runtime"):
    painterOn(PixelImage(1, 1)).flatMap: p =>
      val layerOverRuntime =
        p.panel(layer = p.layer(valueShade(p)).bind("value" := p.binding(0.2)))
      layerOverRuntime.bind("value" := p.binding(0.9))

      val runtimeFills = p.panel(layer = p.layer(valueShade(p)))
      runtimeFills.bind("value" := p.binding(0.9))

      val instanced = p.layer(valueShade(p)).bind("value" := p.binding(0.2))
      instanced.instances.add("value" := p.binding(0.6))
      val instanceOverAll = p.panel(layer = instanced)
      instanceOverAll.bind("value" := p.binding(0.9))

      for
        a <- redOf(p, layerOverRuntime)
        b <- redOf(p, runtimeFills)
        c <- redOf(p, instanceOverAll)
      yield
        assertEqualsDouble(a, 51.0, 1.0)
        assertEqualsDouble(b, 229.5, 1.0)
        assertEqualsDouble(c, 153.0, 1.0)

  test("an unbound uniform throws, naming it"):
    painterOn(PixelImage(1, 1)).map: p =>
      val panel = p.panel(layer = p.layer(valueShade(p)))
      val error = intercept[js.JavaScriptException]:
        p.paint(panel)
      assert(error.getMessage.contains("'value' is not bound"))

  private def additiveSampleLayer(p: Painter) =
    val shade = p.layerShade[(samp: Sampler), (src: FragmentPanel)]: program =>
      program.frag: ctx =>
        ctx.out.color := ctx.textures.src(ctx.in.uv, ctx.bindings.samp)
    p.layer(shade, blendState = BlendState.Additive)
      .bind("samp" := p.samplerNearest)

  test("a layer whose instances all bind slot 0 composites onto the result"):
    painterOn(PixelImage(1, 1)).flatMap: p =>
      val layer = additiveSampleLayer(p)
      layer.instances.add("src" := p.panel(source = solid(1, 1, 0, 64, 0, 255)))
      layer.instances.add("src" := p.panel(source = solid(1, 1, 0, 0, 64, 255)))
      val panel =
        p.panel(clearColor = (64.0 / 255.0, 0.0, 0.0, 1.0), layer = layer)
      p.paint(panel)
      p.showTo(panel, PixelImage(1, 1)).toFuture.map: img =>
        assertEquals(pixels(img), Seq(64.0, 64.0, 64.0, 255.0))

  test("a pong layer with mixed instances sums its draws over black"):
    painterOn(PixelImage(1, 1)).flatMap: p =>
      val layer = additiveSampleLayer(p)
      layer.instances.add("src" := p.panel(source = solid(1, 1, 0, 64, 0, 255)))
      layer.instances.add()
      val panel =
        p.panel(clearColor = (64.0 / 255.0, 0.0, 0.0, 1.0), layer = layer)
      p.paint(panel)
      p.paint(panel)
      p.showTo(panel, PixelImage(1, 1)).toFuture.map: img =>
        assertEquals(pixels(img), Seq(64.0, 64.0, 0.0, 255.0))

  // ---- bind-group cache ----

  private def copyLayer(p: Painter, src: Panel) =
    val shade = p.layerShade[(samp: Sampler), (src: FragmentPanel)]: program =>
      program.frag: ctx =>
        ctx.out.color := ctx.textures.src(ctx.in.uv, ctx.bindings.samp)
    p.layer(shade).bind("src" := src, "samp" := p.samplerNearest)

  test("a static layer follows a sampled pong panel across swaps"):
    val out = PixelImage(4, 3)
    val src = checker(4, 3)
    painterOn(out).flatMap: p =>
      val pong = p.panel(source = src, layer = invertLayer(p))
      val copy = p.panel(layer = copyLayer(p, pong))
      p.paint(pong)
      p.paint(copy)
      p.paint(pong)
      p.paint(copy)
      p.showTo(copy, PixelImage(4, 3)).toFuture.map: img =>
        assertEquals(pixels(img), inverted(src))

  private class Counter:
    var n = 0

  // Count the device's calls of `method` (one argument) from here on.
  private def countCalls(p: Painter, method: String): Counter =
    val counter = Counter()
    val device = p.device.asInstanceOf[js.Dynamic]
    val original = device.selectDynamic(method).bind(device)
    device.updateDynamic(method)(((descriptor: js.Dynamic) =>
      counter.n += 1
      original(descriptor)
    ): js.Function1[js.Dynamic, js.Dynamic])
    counter

  private def countBindGroups(p: Painter): Counter =
    countCalls(p, "createBindGroup")

  // ---- one form, many shades ----

  // A triangle over the whole target, the same other values on every vertex.
  private type Wide = (color: Vec3, position: Vec2, weight: Double, tint: Vec4)
  private type Narrow = (position: Vec2, color: Vec3)

  private def targetCorners =
    Arr(Vec2(-1.0, -1.0), Vec2(3.0, -1.0), Vec2(-1.0, 3.0))

  private def wideVertices(color: Vec3): VertexArray[Wide] =
    val vertices = allocateAttribs[Wide](3)
    val corners = targetCorners
    var i = 0
    while i < 3 do
      val vertex: Wide = (color, corners(i), 1.0, Vec4(0.0, 0.0, 1.0, 1.0))
      vertices(i) := vertex
      i += 1
    vertices

  private def narrowVertices(color: Vec3): VertexArray[Narrow] =
    val vertices = allocateAttribs[Narrow](3)
    val corners = targetCorners
    var i = 0
    while i < 3 do
      val vertex: Narrow = (corners(i), color)
      vertices(i) := vertex
      i += 1
    vertices

  private def colorShade(p: Painter) =
    p.shade[(position: Vec2, color: Vec3), (color: Vec3), EmptyTuple]:
      program =>
        program.vert: ctx =>
          Block(
            ctx.out.color := ctx.in.color,
            ctx.out.position := vec4(ctx.in.position, 0.0, 1.0),
          )
        program.frag: ctx =>
          ctx.out.color := vec4(ctx.in.color, 1.0)

  private def tintShade(p: Painter) =
    p.shade[(tint: Vec4, position: Vec2), (tint: Vec4), EmptyTuple]:
      program =>
        program.vert: ctx =>
          Block(
            ctx.out.tint := ctx.in.tint,
            ctx.out.position := vec4(ctx.in.position, 0.0, 1.0),
          )
        program.frag: ctx =>
          ctx.out.color := ctx.in.tint

  test("two shades read different attributes of one form, by name"):
    painterOn(PixelImage(2, 2)).flatMap: p =>
      val form = p.form(vertices = wideVertices(Vec3(1.0, 0.0, 0.0)))
      val first = p.panel(shape = p.shape(form, colorShade(p)))
      val second = p.panel(shape = p.shape(form, tintShade(p)))
      p.paint(first, second)
      for
        a <- p.showTo(first, PixelImage(2, 2)).toFuture
        b <- p.showTo(second, PixelImage(2, 2)).toFuture
      yield
        assertEquals(
          pixels(a),
          Seq.fill(4)(Seq(255.0, 0.0, 0.0, 255.0)).flatten,
        )
        assertEquals(
          pixels(b),
          Seq.fill(4)(Seq(0.0, 0.0, 255.0, 255.0)).flatten,
        )

  test("forms with the same layout share a pipeline, others do not"):
    painterOn(PixelImage(2, 2)).flatMap: p =>
      val shade = colorShade(p)
      val narrow = narrowVertices(Vec3(0.0, 1.0, 0.0))
      def panelOf(shape: AnyShape) = p.panel(shape = shape)
      val a = panelOf(
        p.shape(p.form(vertices = wideVertices(Vec3(1.0, 0.0, 0.0))), shade),
      )
      val b = panelOf(
        p.shape(p.form(vertices = wideVertices(Vec3(0.0, 0.0, 1.0))), shade),
      )
      val c = panelOf(p.shape(p.form(vertices = narrow), shade))
      val counter = countCalls(p, "createRenderPipeline")
      p.paint(a, b)
      assertEquals(counter.n, 1)
      p.paint(c)
      assertEquals(counter.n, 2)
      p.paint(a, b, c)
      assertEquals(counter.n, 2)
      p.showTo(c, PixelImage(2, 2)).toFuture.map: img =>
        assertEquals(
          pixels(img),
          Seq.fill(4)(Seq(0.0, 255.0, 0.0, 255.0)).flatten,
        )

  test("a class vertex draws like the named tuple of its fields"):
    painterOn(PixelImage(2, 2)).flatMap: p =>
      val shade = colorShade(p)
      val corners = targetCorners
      val green = Vec3(0.0, 1.0, 0.0)
      val face = Triangle(
        PaintedCorner(corners(0), green),
        PaintedCorner(corners(1), green),
        PaintedCorner(corners(2), green),
      )
      val a = p.panel(
        shape = p.shape(p.form(geometry = face.toBufferedGeometry), shade),
      )
      val b = p.panel(
        shape = p.shape(p.form(vertices = narrowVertices(green)), shade),
      )
      val counter = countCalls(p, "createRenderPipeline")
      p.paint(a, b)
      assertEquals(counter.n, 1)
      p.showTo(a, PixelImage(2, 2)).toFuture.map: img =>
        assertEquals(
          pixels(img),
          Seq.fill(4)(Seq(0.0, 255.0, 0.0, 255.0)).flatten,
        )

  // The line fills the target. Its vertices drawn as a triangle list would
  // leave half of it empty.
  test("a form takes the topology of its geometry, unless it has its own"):
    painterOn(PixelImage(2, 2)).flatMap: p =>
      val shade = p.shade[(position: Vec2), EmptyTuple, EmptyTuple]: program =>
        program.vert: ctx =>
          ctx.out.position := vec4(ctx.in.position, 0.0, 1.0)
        program.frag: ctx =>
          ctx.out.color := vec4(0.0, 1.0, 0.0, 1.0)
      val line = Line
        .fromPoints(2.0, Arr(Vec2(-1.0, 0.0), Vec2(1.0, 0.0)))
        .toBufferedGeometry()
      val filledLater = p.form[LineAttribs]()
      filledLater.set(geometries = Arr(line))
      val overridden =
        p.form[LineAttribs](topology = PrimitiveTopology.TriangleList)
      overridden.set(geometry = line)
      assert(overridden.topology == PrimitiveTopology.TriangleList)
      val face = facesToBufferedGeometry(
        Arr(Triangle(Vec2(0.0, 0.0), Vec2(1.0, 0.0), Vec2(0.0, 1.0))),
      )
      val strip = BufferedGeometry(
        face.vertices,
        face.indices,
        PrimitiveTopology.TriangleStrip,
      )
      intercept[js.JavaScriptException](p.form(geometries = Arr(face, strip)))
      p.form(
        geometries = Arr(face, strip),
        topology = PrimitiveTopology.TriangleList,
      )
      val changing = p.form(geometry = strip)
      assert(changing.topology == PrimitiveTopology.TriangleStrip)
      changing.set(geometry = face)
      assert(changing.topology == PrimitiveTopology.TriangleList)
      changing.set(topology = PrimitiveTopology.LineStrip)
      changing.set(geometry = strip)
      assert(changing.topology == PrimitiveTopology.LineStrip)
      changing.set(topology = null)
      assert(changing.topology == PrimitiveTopology.TriangleStrip)
      changing.set(geometry = face)
      assert(changing.topology == PrimitiveTopology.TriangleList)
      changing.set(geometry = strip)
      changing.set(vertices = face.vertices)
      assert(changing.topology == PrimitiveTopology.TriangleList)
      val a = p.panel(shape = p.shape(p.form(geometry = line), shade))
      val b = p.panel(shape = p.shape(filledLater, shade))
      val c = p.panel(shape = p.shape(overridden, shade))
      p.paint(a, b, c)
      val full = Seq.fill(4)(Seq(0.0, 255.0, 0.0, 255.0)).flatten
      for
        imageA <- p.showTo(a, PixelImage(2, 2)).toFuture
        imageB <- p.showTo(b, PixelImage(2, 2)).toFuture
        imageC <- p.showTo(c, PixelImage(2, 2)).toFuture
      yield
        assertEquals(pixels(imageA), full)
        assertEquals(pixels(imageB), full)
        assertNotEquals(pixels(imageC), full)

  test("bind groups are built once and survive raw uniform updates"):
    painterOn(PixelImage(1, 1)).map: p =>
      val shape = fullscreenShape(p, Vec3(1.0, 0.0, 0.0))
      val value = p.binding(0.0)
      val layer = p.layer(valueShade(p), blendState = BlendState.Additive)
      layer.bind("value" := value)
      val panel = p.panel(shape = shape, layer = layer)
      val counter = countBindGroups(p)
      p.paint(panel)
      assertEquals(counter.n, 2)
      var frame = 0
      while frame < 3 do
        shape.bind("color" := Vec3(0.0, frame * 0.25, 0.0))
        value.set(frame * 0.25)
        p.paint(panel)
        frame += 1
      assertEquals(counter.n, 2)
      shape.bind("color" := p.binding(Vec3(0.0, 0.0, 1.0)))
      p.paint(panel)
      p.paint(panel)
      assertEquals(counter.n, 3)

  test("runtime bindings are cached per panel and follow rebinds"):
    painterOn(PixelImage(1, 1)).flatMap: p =>
      val shared = p.layer(valueShade(p))
      val a = p.panel(layer = shared).bind("value" := p.binding(0.2))
      val b = p.panel(layer = shared).bind("value" := p.binding(0.6))
      val counter = countBindGroups(p)
      p.paint(a)
      p.paint(b)
      assertEquals(counter.n, 2)
      var frame = 0
      while frame < 3 do
        a.bind("value" := 0.4)
        p.paint(a)
        p.paint(b)
        frame += 1
      assertEquals(counter.n, 2)
      a.bind("value" := p.binding(0.8))
      p.paint(a)
      p.paint(b)
      assertEquals(counter.n, 3)
      for
        redA <- redOf(p, a)
        redB <- redOf(p, b)
      yield
        assertEqualsDouble(redA, 204.0, 1.0)
        assertEqualsDouble(redB, 153.0, 1.0)

  test("a panel bound at runtime is followed across its swaps"):
    val src = checker(4, 3)
    painterOn(PixelImage(4, 3)).flatMap: p =>
      val pong = p.panel(source = src, layer = invertLayer(p))
      val shade = p.layerShade[(samp: Sampler), (src: FragmentPanel)]:
        program =>
          program.frag: ctx =>
            ctx.out.color := ctx.textures.src(ctx.in.uv, ctx.bindings.samp)
      val copy = p
        .panel(layer = p.layer(shade).bind("samp" := p.samplerNearest))
        .bind("src" := pong)
      p.paint(pong)
      p.paint(copy)
      p.paint(pong)
      p.paint(copy)
      p.showTo(copy, PixelImage(4, 3)).toFuture.map: img =>
        assertEquals(pixels(img), inverted(src))

  test("texture groups rebuild only when a sampled panel changes"):
    painterOn(PixelImage(4, 3)).map: p =>
      val pong = p.panel(source = checker(4, 3), layer = invertLayer(p))
      val stable = p.panel(source = checker(4, 3))
      val copyPong = p.panel(layer = copyLayer(p, pong))
      val copyStable = p.panel(layer = copyLayer(p, stable))
      def frame() =
        p.paint(pong)
        p.paint(copyPong)
        p.paint(copyStable)
      frame()
      val counter = countBindGroups(p)
      frame()
      frame()
      // per frame: the pong layer's own source view, and the copy sampling it
      assertEquals(counter.n, 4)
      counter.n = 0
      stable.set(source = checker(2, 2))
      frame()
      assertEquals(counter.n, 3)
      counter.n = 0
      frame()
      assertEquals(counter.n, 2)

  test("each view change of a panel bumps its bind epoch"):
    painterOn(PixelImage(2, 2)).map: p =>
      val pong = p.panel(source = checker(2, 2), layer = invertLayer(p))
      p.paint(pong)
      val beforeSwap = pong.bindEpoch
      p.paint(pong)
      assert(pong.bindEpoch != beforeSwap, "swapPair")

      val sized = p.panel(width = 2, height = 2)
      p.paint(sized)
      val beforeResize = sized.bindEpoch
      sized.set(width = 3)
      p.paint(sized)
      assert(sized.bindEpoch != beforeResize, "reallocate")

      val scene = p.panel(
        depthTest = true,
        clearColor = (0.0, 0.0, 0.0, 1.0),
        shape = fullscreenShape(p, Vec3(1.0, 0.0, 0.0)),
      )
      p.paint(scene)
      val beforeDepthUpgrade = scene.bindEpoch
      val depthShade = p.layerShade[EmptyTuple, (depth: FragmentDepthPanel)]:
        program =>
          program.frag: ctx =>
            val d = ctx.textures.depth.load(ivec2(ctx.fragCoord.xy))
            ctx.out.color := vec4(d, 0.0, 0.0, 1.0)
      val reader = p.panel(
        layer =
          p.layer(depthShade).bind("depth" := scene.binding(depth = true)),
      )
      val counter = countBindGroups(p)
      p.paint(reader)
      assert(scene.bindEpoch != beforeDepthUpgrade, "allocDepth")
      p.paint(reader)
      // the panel group, and the painter's shared empty group 0 for a shade
      // without uniforms
      assertEquals(counter.n, 2)
      p.paint(scene)
      p.paint(reader)
      assertEquals(counter.n, 2)

  test("a layer without uniforms reads its panels"):
    val out = PixelImage(4, 3)
    val src = checker(4, 3)
    painterOn(out).flatMap: p =>
      val source = p.panel(source = src)
      val shade = p.layerShade[EmptyTuple, (src: FragmentPanel)]: program =>
        program.frag: ctx =>
          ctx.out.color := ctx.textures.src.load(ivec2(ctx.fragCoord.xy))
      p.paintAndShow(p.panel(layer = p.layer(shade).bind("src" := source)))
      p.awaitReadback().toFuture.map(_ => assertEquals(pixels(out), pixels(src)))

  // ---- freeze ----

  private def depthReader(p: Painter, scene: Panel) =
    val shade = p.layerShade[(scale: Float), (depth: FragmentDepthPanel)]:
      program =>
        program.frag: ctx =>
          val d = ctx.textures.depth.load(ivec2(ctx.fragCoord.xy))
          ctx.out.color := vec4(d * ctx.bindings.scale, 0.0, 0.0, 1.0)
    p.panel(
      layer = p
        .layer(shade)
        .bind("scale" := 1.0, "depth" := scene.binding(depth = true)),
    )

  test("a frozen MSAA panel stays sampleable; paint and set throw"):
    val out = PixelImage(2, 2)
    painterOn(out).flatMap: p =>
      val baked = p.panel(
        width = 2,
        height = 2,
        clearColor = (0.0, 0.0, 0.0, 1.0),
        multisample = true,
        mips = true,
        shape = fullscreenShape(p, Vec3(1.0, 0.0, 0.0)),
      )
      p.paint(baked)
      val beforeFreeze = baked.bindEpoch
      baked.freeze()
      assert(baked.bindEpoch != beforeFreeze, "freeze")
      p.paintAndShow(p.panel(layer = copyLayer(p, baked)))
      val paintError = intercept[js.JavaScriptException](p.paint(baked))
      assert(paintError.getMessage.contains("frozen"))
      val setError = intercept[js.JavaScriptException](baked.set(width = 4))
      assert(setError.getMessage.contains("frozen"))
      p.awaitReadback().toFuture.map: _ =>
        assertEquals(pixels(out).take(4), Seq(255.0, 0.0, 0.0, 255.0))

  test("a frozen pong panel keeps its result"):
    val out = PixelImage(4, 3)
    val src = checker(4, 3)
    painterOn(out).flatMap: p =>
      val pong = p.panel(source = src, layer = invertLayer(p))
      p.paint(pong)
      pong.freeze()
      p.paintAndShow(p.panel(layer = copyLayer(p, pong)))
      p.awaitReadback().toFuture.map(_ => assertEquals(pixels(out), inverted(src)))

  test("depth sampled before freeze survives it, with MSAA"):
    val out = PixelImage(2, 2)
    painterOn(out).flatMap: p =>
      val scene = p.panel(
        depthTest = true,
        multisample = true,
        clearColor = (0.0, 0.0, 0.0, 1.0),
        shape = fullscreenShape(p, Vec3(1.0, 0.0, 0.0)),
      )
      val reader = depthReader(p, scene)
      p.paint(scene)
      p.paint(reader)
      p.paint(scene)
      scene.freeze()
      p.paintAndShow(reader)
      p.awaitReadback().toFuture.map: _ =>
        assertEqualsDouble(channel(out, 1, 1, 0), 128.0, 1.0)

  test("depth bound only after freeze throws"):
    painterOn(PixelImage(2, 2)).map: p =>
      val scene = p.panel(
        depthTest = true,
        clearColor = (0.0, 0.0, 0.0, 1.0),
        shape = fullscreenShape(p, Vec3(1.0, 0.0, 0.0)),
      )
      p.paint(scene)
      scene.freeze()
      val error = intercept[js.JavaScriptException]:
        p.paint(depthReader(p, scene))
      assert(error.getMessage.contains("frozen"))
