package trivalibs.graphics.scene

import munit.FunSuite
import org.scalajs.dom
import trivalibs.graphics.math.cpu.{*, given}
import trivalibs.utils.events.CanvasInput
import trivalibs.utils.events.DragGesture
import trivalibs.utils.events.HoldGesture
import trivalibs.utils.events.InputState
import trivalibs.utils.events.Key
import trivalibs.utils.js.*

import scala.scalajs.js

class CameraControllerTest extends FunSuite:

  // `InputState` listens on `window` and `document`, which node does not have.
  override def beforeAll(): Unit =
    js.Dynamic.global.globalThis.window = newTarget()
    js.Dynamic.global.globalThis.document = newTarget()

  override def afterAll(): Unit =
    js.special.delete(js.Dynamic.global.globalThis, "window")
    js.special.delete(js.Dynamic.global.globalThis, "document")

  private def newTarget(): js.Dynamic =
    js.Dynamic.newInstance(js.Dynamic.global.EventTarget)()

  // Moves for one second with `keys` held, from height 1.7.
  private def walk(fly: Boolean, keys: Key*): Vec3 =
    val target = newTarget().asInstanceOf[dom.EventTarget]
    val state = new InputState(target, target)
    val input = CanvasInput(state, new DragGesture(state), new HoldGesture(state))
    keys.foreach(key => state.keysDown.set(key.code, 0.0))
    val cam = PerspectiveCamera(pos = Vec3(0.0, 1.7, 0.0))
    val controller =
      BasicFirstPersonCameraController(cam, input, speed = 2.0, fly = fly)
    controller.update(1000.0)
    cam.pos

  test("with fly, Space and Shift change the height"):
    assertEqualsDouble(walk(true, Key.Space).y, 3.7, 1e-9)
    assertEqualsDouble(walk(true, Key.ShiftLeft).y, -0.3, 1e-9)

  test("without fly, the camera keeps its height and still walks"):
    assertEqualsDouble(walk(false, Key.Space).y, 1.7, 0.0)
    assertEqualsDouble(walk(false, Key.ShiftLeft).y, 1.7, 0.0)
    val walked = walk(false, Key.KeyW, Key.Space)
    assertEqualsDouble(walked.y, 1.7, 0.0)
    assertEqualsDouble(walked.z, -2.0, 1e-9)
