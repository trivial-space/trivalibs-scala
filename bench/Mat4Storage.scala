package bench

// Phase 8 of documents/done/runtime-performance-plan.md: `Mat4` as 16 `Double`
// fields against the same ops on a Float64Array-backed prototype. The
// prototype's ops are plain methods on a final class, the most direct form
// that storage allows.

import trivalibs.graphics.buffers.{*, given}
import trivalibs.graphics.math.cpu.{*, given}
import trivalibs.utils.numbers.NumExt.given

import scala.scalajs.js
import scala.scalajs.js.annotation.*
import scala.scalajs.js.typedarray.*

final class Mat4F64(val a: Float64Array):
  @inline def apply(i: Int): Double = a(i)
  @inline def update(i: Int, v: Double): Unit = a(i) = v

  def *(o: Mat4F64): Mat4F64 =
    mulTo(new Mat4F64(new Float64Array(16)), o)

  def mulTo(out: Mat4F64, o: Mat4F64): Mat4F64 =
    val m = a
    val b = o.a
    val r = out.a
    val a00 = m(0)
    val a01 = m(1)
    val a02 = m(2)
    val a03 = m(3)
    val a10 = m(4)
    val a11 = m(5)
    val a12 = m(6)
    val a13 = m(7)
    val a20 = m(8)
    val a21 = m(9)
    val a22 = m(10)
    val a23 = m(11)
    val a30 = m(12)
    val a31 = m(13)
    val a32 = m(14)
    val a33 = m(15)
    var j = 0
    while j < 4 do
      val k = j * 4
      val b0 = b(k)
      val b1 = b(k + 1)
      val b2 = b(k + 2)
      val b3 = b(k + 3)
      r(k) = a00 * b0 + a10 * b1 + a20 * b2 + a30 * b3
      r(k + 1) = a01 * b0 + a11 * b1 + a21 * b2 + a31 * b3
      r(k + 2) = a02 * b0 + a12 * b1 + a22 * b2 + a32 * b3
      r(k + 3) = a03 * b0 + a13 * b1 + a23 * b2 + a33 * b3
      j += 1
    out

  @inline def mulVec4(v: Vec4): Vec4 =
    val m = a
    Vec4(
      m(0) * v.x + m(4) * v.y + m(8) * v.z + m(12) * v.w,
      m(1) * v.x + m(5) * v.y + m(9) * v.z + m(13) * v.w,
      m(2) * v.x + m(6) * v.y + m(10) * v.z + m(14) * v.w,
      m(3) * v.x + m(7) * v.y + m(11) * v.z + m(15) * v.w,
    )

  def inverse: Mat4F64 =
    val m = a
    val a00 = m(0)
    val a01 = m(1)
    val a02 = m(2)
    val a03 = m(3)
    val a10 = m(4)
    val a11 = m(5)
    val a12 = m(6)
    val a13 = m(7)
    val a20 = m(8)
    val a21 = m(9)
    val a22 = m(10)
    val a23 = m(11)
    val a30 = m(12)
    val a31 = m(13)
    val a32 = m(14)
    val a33 = m(15)
    val b00 = a00 * a11 - a01 * a10
    val b01 = a00 * a12 - a02 * a10
    val b02 = a00 * a13 - a03 * a10
    val b03 = a01 * a12 - a02 * a11
    val b04 = a01 * a13 - a03 * a11
    val b05 = a02 * a13 - a03 * a12
    val b06 = a20 * a31 - a21 * a30
    val b07 = a20 * a32 - a22 * a30
    val b08 = a20 * a33 - a23 * a30
    val b09 = a21 * a32 - a22 * a31
    val b10 = a21 * a33 - a23 * a31
    val b11 = a22 * a33 - a23 * a32
    val det = b00 * b11 - b01 * b10 + b02 * b09 + b03 * b08 - b04 * b07 + b05 * b06
    val invDet = 1.0 / det
    val o = new Float64Array(16)
    o(0) = (a11 * b11 - a12 * b10 + a13 * b09) * invDet
    o(1) = (-a01 * b11 + a02 * b10 - a03 * b09) * invDet
    o(2) = (a31 * b05 - a32 * b04 + a33 * b03) * invDet
    o(3) = (-a21 * b05 + a22 * b04 - a23 * b03) * invDet
    o(4) = (-a10 * b11 + a12 * b08 - a13 * b07) * invDet
    o(5) = (a00 * b11 - a02 * b08 + a03 * b07) * invDet
    o(6) = (-a30 * b05 + a32 * b02 - a33 * b01) * invDet
    o(7) = (a20 * b05 - a22 * b02 + a23 * b01) * invDet
    o(8) = (a10 * b10 - a11 * b08 + a13 * b06) * invDet
    o(9) = (-a00 * b10 + a01 * b08 - a03 * b06) * invDet
    o(10) = (a30 * b04 - a31 * b02 + a33 * b00) * invDet
    o(11) = (-a20 * b04 + a21 * b02 - a23 * b00) * invDet
    o(12) = (-a10 * b09 + a11 * b07 - a12 * b06) * invDet
    o(13) = (a00 * b09 - a01 * b07 + a02 * b06) * invDet
    o(14) = (-a30 * b03 + a31 * b01 - a32 * b00) * invDet
    o(15) = (a20 * b03 - a21 * b01 + a22 * b00) * invDet
    new Mat4F64(o)

object Mat4F64:
  def from(m: Mat4): Mat4F64 =
    val a = new Float64Array(16)
    a(0) = m.m00
    a(1) = m.m01
    a(2) = m.m02
    a(3) = m.m03
    a(4) = m.m10
    a(5) = m.m11
    a(6) = m.m12
    a(7) = m.m13
    a(8) = m.m20
    a(9) = m.m21
    a(10) = m.m22
    a(11) = m.m23
    a(12) = m.m30
    a(13) = m.m31
    a(14) = m.m32
    a(15) = m.m33
    new Mat4F64(a)

private val f64Uniform = new F32Array(16)

@JSExportTopLevel("f64MulVec4", moduleID = "math_bench")
def f64MulVec4(n: Int): Double =
  val m = Mat4F64.from(Mat4.perspective(0.8, 1.5, 0.1, 100.0) * Mat4.fromRotationY(0.3))
  var s = 0.0
  var i = 0
  while i < n do
    val v = m.mulVec4(Vec4(i * 0.001, 1.0, -2.0, 1.0))
    s += v.x + v.w
    i += 1
  s

@JSExportTopLevel("f64MulMat4", moduleID = "math_bench")
def f64MulMat4(n: Int): Double =
  var m = Mat4F64.from(Mat4.identity)
  val r = Mat4F64.from(Mat4.fromRotationY(0.0001))
  var i = 0
  while i < n do
    m = m * r
    i += 1
  m(0)

@JSExportTopLevel("f64MulMat4InPlace", moduleID = "math_bench")
def f64MulMat4InPlace(n: Int): Double =
  val m = Mat4F64.from(Mat4.identity)
  val r = Mat4F64.from(Mat4.fromRotationY(0.0001))
  var i = 0
  while i < n do
    m.mulTo(m, r)
    i += 1
  m(0)

/** `vp.mulTo(scratch, model)`, then the uniform upload as one typed-array
  * `set` (converting f64 → f32) instead of 16 stores.
  */
@JSExportTopLevel("f64MvpSetMulTo", moduleID = "math_bench")
def f64MvpSetMulTo(n: Int): Double =
  val vp = Mat4F64.from(Mat4.perspective(0.8, 1.5, 0.1, 100.0) * Mat4.fromRotationY(0.3))
  val model = Mat4F64.from(Mat4.identity)
  val scratch = Mat4F64.from(Mat4.identity)
  val target = f64Uniform.asInstanceOf[js.Dynamic]
  var s = 0.0
  var i = 0
  while i < n do
    model(12) = i * 0.001
    target.set(vp.mulTo(scratch, model).a)
    s += f64Uniform(12)
    i += 1
  s

@JSExportTopLevel("f64Inverse", moduleID = "math_bench")
def f64Inverse(n: Int): Double =
  val m = Mat4F64.from(Mat4.perspective(0.8, 1.5, 0.1, 100.0) * Mat4.fromRotationY(0.3))
  var s = 0.0
  var i = 0
  while i < n do
    s += m.inverse(0)
    i += 1
  s

/** The library's `mulTo` on the field class, reordered like [[Mat4F64.mulTo]]:
  * `m` loaded once, `other` read and `out` written one column at a time, so 20
  * values are live instead of 32.
  */
def fieldsMulToColumns(m: Mat4, out: Mat4, b: Mat4): Mat4 =
  val a00 = m.m00
  val a01 = m.m01
  val a02 = m.m02
  val a03 = m.m03
  val a10 = m.m10
  val a11 = m.m11
  val a12 = m.m12
  val a13 = m.m13
  val a20 = m.m20
  val a21 = m.m21
  val a22 = m.m22
  val a23 = m.m23
  val a30 = m.m30
  val a31 = m.m31
  val a32 = m.m32
  val a33 = m.m33
  var b0 = b.m00
  var b1 = b.m01
  var b2 = b.m02
  var b3 = b.m03
  out.m00 = a00 * b0 + a10 * b1 + a20 * b2 + a30 * b3
  out.m01 = a01 * b0 + a11 * b1 + a21 * b2 + a31 * b3
  out.m02 = a02 * b0 + a12 * b1 + a22 * b2 + a32 * b3
  out.m03 = a03 * b0 + a13 * b1 + a23 * b2 + a33 * b3
  b0 = b.m10
  b1 = b.m11
  b2 = b.m12
  b3 = b.m13
  out.m10 = a00 * b0 + a10 * b1 + a20 * b2 + a30 * b3
  out.m11 = a01 * b0 + a11 * b1 + a21 * b2 + a31 * b3
  out.m12 = a02 * b0 + a12 * b1 + a22 * b2 + a32 * b3
  out.m13 = a03 * b0 + a13 * b1 + a23 * b2 + a33 * b3
  b0 = b.m20
  b1 = b.m21
  b2 = b.m22
  b3 = b.m23
  out.m20 = a00 * b0 + a10 * b1 + a20 * b2 + a30 * b3
  out.m21 = a01 * b0 + a11 * b1 + a21 * b2 + a31 * b3
  out.m22 = a02 * b0 + a12 * b1 + a22 * b2 + a32 * b3
  out.m23 = a03 * b0 + a13 * b1 + a23 * b2 + a33 * b3
  b0 = b.m30
  b1 = b.m31
  b2 = b.m32
  b3 = b.m33
  out.m30 = a00 * b0 + a10 * b1 + a20 * b2 + a30 * b3
  out.m31 = a01 * b0 + a11 * b1 + a21 * b2 + a31 * b3
  out.m32 = a02 * b0 + a12 * b1 + a22 * b2 + a32 * b3
  out.m33 = a03 * b0 + a13 * b1 + a23 * b2 + a33 * b3
  out

@JSExportTopLevel("colsMulMat4InPlace", moduleID = "math_bench")
def colsMulMat4InPlace(n: Int): Double =
  val m = Mat4.identity
  val r = Mat4.fromRotationY(0.0001)
  var i = 0
  while i < n do
    fieldsMulToColumns(m, m, r)
    i += 1
  m.m00

@JSExportTopLevel("colsMulMat4", moduleID = "math_bench")
def colsMulMat4(n: Int): Double =
  var m = Mat4.identity
  val r = Mat4.fromRotationY(0.0001)
  var i = 0
  while i < n do
    m = fieldsMulToColumns(m, new Mat4(), r)
    i += 1
  m.m00
