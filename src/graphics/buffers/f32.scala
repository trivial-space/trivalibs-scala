package trivalibs.graphics.buffers

import scala.scalajs.js
import scala.scalajs.js.annotation.*
import scala.scalajs.js.typedarray.ArrayBuffer
import scala.scalajs.js.typedarray.Float32Array

/** A `Float32Array` seen with `Double` elements — the storage of every GPU
  * buffer the painter writes (uniforms, vertices).
  *
  * The standard facade types its elements as `Float`, so every store from a
  * `Double` would need a `.toFloat` (an `Math.fround` call). Here the value
  * goes to the array as it is and the array rounds it on store, which is what a
  * `Float32Array` does anyway.
  *
  * The same JS object as a `Float32Array`: [[asFloat32Array]] and
  * [[F32Array.from]] convert without a copy, and the casts are between JS
  * types, so they hold under the dev linker's checked casts too.
  */
@js.native
@JSGlobal("Float32Array")
class F32Array(len: Int) extends js.Object:
  def this(buffer: ArrayBuffer) = this(0)
  def this(buffer: ArrayBuffer, byteOffset: Int, length: Int) = this(0)

  @JSBracketAccess
  def apply(index: Int): Double = js.native

  @JSBracketAccess
  def update(index: Int, value: Double): Unit = js.native

  val length: Int = js.native
  val buffer: ArrayBuffer = js.native
  val byteLength: Int = js.native
  val byteOffset: Int = js.native

  /** Copy `source` into this array, starting at `offset`. */
  def set(source: F32Array, offset: Int = js.native): Unit = js.native

  /** Set every element to `value`. */
  def fill(value: Double): F32Array = js.native

object F32Array:
  inline def from(a: Float32Array): F32Array = a.asInstanceOf[F32Array]

extension (a: F32Array)
  inline def asFloat32Array: Float32Array = a.asInstanceOf[Float32Array]
