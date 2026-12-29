package trivalibs.utils.animation

import trivalibs.utils.js.*
import trivalibs.utils.numbers.NumExt.given

import scala.scalajs.js
import scala.scalajs.js.JSNumberOps.*

/** The largest `tpf` that [[animate]] passes on by default, in milliseconds: 8
  * frames per second.
  */
val DefaultMaxFrameTime = 125.0

/** The render loop behind [[animate]]. `frame` gets the milliseconds since the
  * last frame, at most `maxFrameTime`. The logged FPS are the real ones.
  */
class Animator(
    val frame: js.Function1[Double, Unit],
    var onFpsCallback: Opt[js.Function1[Double, Unit]] = null,
    val maxFrameTime: Double = DefaultMaxFrameTime,
):
  private var frameCount = 0
  private var lastFpsTime = 0.0
  private var lastFpsLog = 0.0
  private var lastFrameTime = -1.0
  private var running = false

  def render(time: Double): Unit =
    // FPS calculation
    frameCount += 1
    if lastFpsTime == 0.0 then
      lastFpsTime = time
      lastFpsLog = time
    val fpsElapsed = time - lastFpsTime
    if fpsElapsed >= 1000.0 then
      val fps = frameCount * 1000.0 / fpsElapsed
      if time - lastFpsLog >= 1000.0 then
        log(fps.toFixed(1) + " FPS")
        lastFpsLog = time
        if onFpsCallback != null then onFpsCallback.get(fps)
      frameCount = 0
      lastFpsTime = time

    val delta = if lastFrameTime < 0.0 then 0.0 else time - lastFrameTime
    lastFrameTime = time

    frame(delta.min(maxFrameTime))

    if running then js.Dynamic.global.requestAnimationFrame(t => render(t))

  def start() =
    running = true
    js.Dynamic.global.requestAnimationFrame(t => render(t))

  def stop() =
    running = false
    lastFpsTime = 0.0
    lastFpsLog = 0.0
    lastFrameTime = -1.0
    frameCount = 0

  def onFps(newOnFps: Opt[js.Function1[Double, Unit]]) =
    onFpsCallback = newOnFps

/** Start a `requestAnimationFrame` loop calling `frame(tpf)` each frame, where
  * `tpf` is **milliseconds** since the last frame. Returns the [[Animator]] —
  * keep it if you want to `stop()` later (it logs FPS automatically). The
  * standard per-frame body updates uniforms then `painter.paint(...)` /
  * `painter.show(...)`.
  *
  * `tpf` is never larger than [[DefaultMaxFrameTime]], so nothing jumps after a
  * pause, such as a background tab. `animate(maxFrameTime = …)` changes that.
  */
def animate(frame: js.Function1[Double, Unit]): Animator =
  animate(DefaultMaxFrameTime)(frame)

/** [[animate]] with its own limit for `tpf`, in milliseconds:
  * `animate(maxFrameTime = 250.0): tpf => …`. Frames slower than the limit slow
  * the animation down instead of making it jump. `Double.PositiveInfinity`
  * switches the limit off, for a sum of `tpf` that has to follow the clock.
  */
def animate(maxFrameTime: Double)(frame: js.Function1[Double, Unit]): Animator =
  val animator = Animator(frame, maxFrameTime = maxFrameTime)
  animator.start()
  animator
