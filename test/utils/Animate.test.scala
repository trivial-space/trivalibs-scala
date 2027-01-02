package trivalibs.utils.animation

import munit.FunSuite
import trivalibs.utils.js.*

import scala.scalajs.js

class AnimateTest extends FunSuite:

  // Runs `start` with a fake `requestAnimationFrame` and calls the frames at
  // `times`.
  private def runFrames(times: Double*)(start: => Animator): Unit =
    val global = js.Dynamic.global.globalThis
    val before = global.requestAnimationFrame
    var next: js.Function1[Double, Unit] = _ => ()
    val request: js.Function1[js.Function1[Double, Unit], Unit] = f => next = f
    global.requestAnimationFrame = request
    try
      val animator = start
      times.foreach(t => next(t))
      animator.stop()
    finally global.requestAnimationFrame = before

  test("tpf is the time since the last frame, at most 125 ms"):
    val tpfs = Arr[Double]()
    runFrames(1000.0, 1016.0, 1116.0, 9000.0, 9020.0):
      animate: tpf =>
        tpfs.push(tpf)
    assertEquals(tpfs.toSeq, Seq(0.0, 16.0, 100.0, 125.0, 20.0))

  test("maxFrameTime sets another limit"):
    val tpfs = Arr[Double]()
    runFrames(1000.0, 1200.0, 9000.0):
      animate(maxFrameTime = 250.0): tpf =>
        tpfs.push(tpf)
    assertEquals(tpfs.toSeq, Seq(0.0, 200.0, 250.0))

  test("an infinite maxFrameTime follows the clock"):
    val tpfs = Arr[Double]()
    runFrames(1000.0, 9000.0):
      animate(maxFrameTime = Double.PositiveInfinity): tpf =>
        tpfs.push(tpf)
    assertEquals(tpfs.toSeq, Seq(0.0, 8000.0))
