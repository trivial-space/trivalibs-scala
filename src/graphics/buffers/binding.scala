package trivalibs.graphics.buffers

import trivalibs.graphics.painter.GPUBuffer
import trivalibs.graphics.painter.GPUBufferUsage
import trivalibs.graphics.painter.GPUDevice
import trivalibs.graphics.shader.F32Type
import trivalibs.utils.js.Arr
import trivalibs.utils.js.Obj
import trivalibs.utils.js.jsError
import trivalibs.utils.numbers.IntExt.given

import scala.compiletime.summonInline

/** A typed uniform buffer: the CPU-side value as f32 words plus its GPU
  * buffer, kept in sync. Create via
  * [[trivalibs.graphics.painter.Painter.binding]], then update with [[set]] /
  * [[:=]] (each re-uploads to the GPU). Pass the binding directly as a
  * shape/layer binding value (`"mvp" := binding`). `T` is the CPU value type
  * (`Mat4`, `Vec3`, `Double`, a `UniformArray`, …); its [[F32Type]] says how
  * it is laid out.
  *
  * `set` and `get` take the `F32Type` at the call site, where `T` is known, so
  * `binding.set(mat)` links to sixteen stores and one upload.
  */
final class BufferBinding[T] private[trivalibs] (
    private[trivalibs] val data: F32Array,
    private val device: GPUDevice,
):

  /** The underlying GPU uniform buffer. Exposed for advanced raw-WebGPU interop
    * (e.g. building a bind group by hand); idiomatic code passes the
    * `BufferBinding` itself as a binding value instead.
    */
  val gpuBuffer: GPUBuffer = device.createBuffer(
    Obj.literal(
      size = data.byteLength,
      usage = GPUBufferUsage.UNIFORM | GPUBufferUsage.COPY_DST,
    ),
  )

  /** Write `value` to the CPU buffer and upload it to the GPU. */
  inline def set(value: T): Unit =
    summonInline[F32Type[T]].writeUniform(data, 0, value)
    upload()

  /** Write the values of a [[UniformArray]] binding straight from an `Arr`,
    * without naming the capacity again — it is already part of this binding's
    * type. Only compiles when `T` really is a `UniformArray[E, N]`.
    */
  inline def set[E, N <: Int](values: Arr[E])(using
      ev: T =:= UniformArray[E, N],
  ): Unit = set(ev.flip(new UniformArray[E, N](values)))

  /** Alias for [[set]]: `binding := value`. */
  inline def :=(value: T): Unit = set(value)

  /** Alias for [[set]]: `binding := values`. */
  inline def :=[E, N <: Int](values: Arr[E])(using
      ev: T =:= UniformArray[E, N],
  ): Unit = set(values)

  /** Read the value from the CPU buffer (does NOT read back from the GPU). */
  inline def get: T = summonInline[F32Type[T]].readUniform(data, 0)

  /** Change the value in place: `f` gets the current value as a `T` (read
    * from the CPU buffer, so f32-rounded), its changes are written back and
    * uploaded. For the mutable math types:
    * {{{
    * tint.update: c =>
    *   c.r = 0.5
    * rotation.update(_.rotateSelf(0.01))
    * }}}
    */
  inline def update(inline f: T => Unit): Unit =
    val ft = summonInline[F32Type[T]]
    val value = ft.readUniform(data, 0)
    f(value)
    ft.writeUniform(data, 0, value)
    upload()

  /** Upload the current CPU buffer contents to the GPU. */
  private[trivalibs] def upload(): Unit =
    device.queue.writeBuffer(gpuBuffer, 0.0, data.buffer)

object BufferBinding:
  /** A zero-filled binding for one `T`. */
  inline def apply[T: F32Type as ft](device: GPUDevice): BufferBinding[T] =
    ofFloats[T](device, ft.uniformFloats)

  /** A zero-filled binding of `floats` f32 words, rounded up to whole rows. */
  private[trivalibs] def ofFloats[T](
      device: GPUDevice,
      floats: Int,
  ): BufferBinding[T] =
    new BufferBinding[T](allocate(floats), device)

  /** A binding for one `T`, set to `initialValue`. */
  inline def apply[T: F32Type](
      device: GPUDevice,
      initialValue: T,
  ): BufferBinding[T] =
    val b = BufferBinding[T](device)
    b.set(initialValue)
    b

  /** A binding over bare array values, sized from the values themselves rather
    * than from a capacity in the type — for `panel.bind("name" := arr)`, which
    * binds by name with no shade schema in scope. Every later write must fit
    * that size.
    */
  private[trivalibs] def forValues[E](
      device: GPUDevice,
      values: Arr[E],
      elem: F32Type[E],
  ): BufferBinding[Arr[E]] =
    val b = new BufferBinding[Arr[E]](
      allocate(UniformArray.floatsFor(values.length, elem)),
      device,
    )
    writeValues(b, values, elem)
    b

  /** Write bare array values into a [[forValues]] binding and upload. */
  private[trivalibs] def writeValues[E](
      b: BufferBinding[Arr[E]],
      values: Arr[E],
      elem: F32Type[E],
  ): Unit =
    if UniformArray.floatsFor(values.length, elem) > b.data.length then
      throw jsError(
        s"UniformArray: ${values.length} values given for a buffer sized for fewer — a panel binding is sized by its first value",
      )
    UniformArray.writeValues(b.data, 0, values, elem)
    b.upload()

  /** f32 words rounded up to whole 16-byte rows — WebGPU's minimum binding
    * size, and the size every uniform type occupies.
    */
  private def allocate(floats: Int): F32Array =
    new F32Array(((floats.max(1) + 3) / 4) * 4)

extension [T](t: T)
  /** This value as a new [[BufferBinding]] on `device`. */
  inline def asBinding(device: GPUDevice)(using F32Type[T]): BufferBinding[T] =
    BufferBinding[T](device, t)
