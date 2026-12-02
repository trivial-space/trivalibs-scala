package bench

// CPU math and buffer throughput, called from bench/math.bench.ts. Each export
// runs `n` iterations of its workload and returns a checksum, so the work stays
// live and the measurement is the loop, not the JS → Scala call.
//
// The file links every math representation on purpose (class, tuple,
// `StructRef`, `Vec3Ref`), as a large program does: that is the situation in
// which shared op functions stop being monomorphic
// (documents/done/runtime-performance-plan.md §1).

import trivalibs.bufferdata.*
import trivalibs.bufferdata.math.given
import trivalibs.bufferdata.math.{Mat4Buffer, Vec3Buffer, Vec4Buffer}
import trivalibs.graphics.buffers.{*, given}
import trivalibs.graphics.geometry.{*, given}
import trivalibs.graphics.math.cpu.{*, given}
import trivalibs.graphics.scene.*
import trivalibs.graphics.shader.{*, given}
import trivalibs.utils.js.Arr
import trivalibs.utils.numbers.NumExt.given

import scala.scalajs.js
import scala.scalajs.js.annotation.*
import scala.scalajs.js.typedarray.*

private inline val Particles = 1000

// ---- vec3 mix ----

@JSExportTopLevel("mixOps", moduleID = "math_bench")
def mixOps(n: Int): Double =
  var a = Vec3(1.0, 2.0, 3.0)
  val b = Vec3(4.0, 5.0, 6.0)
  var i = 0
  while i < n do
    a = a.mix(b, 0.001) + b * 0.0001
    i += 1
  a.x + a.y + a.z

@JSExportTopLevel("mixHand", moduleID = "math_bench")
def mixHand(n: Int): Double =
  var ax = 1.0
  var ay = 2.0
  var az = 3.0
  val bx = 4.0
  val by = 5.0
  val bz = 6.0
  val t = 0.001
  var i = 0
  while i < n do
    ax = ax * (1.0 - t) + bx * t + bx * 0.0001
    ay = ay * (1.0 - t) + by * t + by * 0.0001
    az = az * (1.0 - t) + bz * t + bz * 0.0001
    i += 1
  ax + ay + az

@JSExportTopLevel("mixInPlaceClass", moduleID = "math_bench")
def mixInPlaceClass(n: Int): Double =
  val a = Vec3(1.0, 2.0, 3.0)
  val b = Vec3(4.0, 5.0, 6.0)
  val tmp = new Vec3()
  var i = 0
  while i < n do
    a *= 0.999
    b.mulTo(tmp, 0.001)
    a += tmp
    i += 1
  a.x + a.y + a.z

@JSExportTopLevel("mixInPlaceOps", moduleID = "math_bench")
def mixInPlaceOps(n: Int): Double =
  val a = Vec3(1.0, 2.0, 3.0)
  val b = Vec3(4.0, 5.0, 6.0)
  var i = 0
  while i < n do
    a *= 0.999
    a += b * 0.001
    i += 1
  a.x + a.y + a.z

@JSExportTopLevel("mixInPlaceStructRef", moduleID = "math_bench")
def mixInPlaceStructRef(n: Int): Double =
  val arr = StructArray.allocate[Vec3Buffer](2)
  val a = arr(0)
  val b = arr(1)
  a.x = 1.0
  a.y = 2.0
  a.z = 3.0
  b.x = 4.0
  b.y = 5.0
  b.z = 6.0
  var i = 0
  while i < n do
    a *= 0.999
    a += b * 0.001
    i += 1
  a.x + a.y + a.z

// ---- operand combinations ----

@JSExportTopLevel("vec2Ops", moduleID = "math_bench")
def vec2Ops(n: Int): Double =
  var p = Vec2(0.5, 0.25)
  val d = Vec2(0.001, -0.002)
  var i = 0
  while i < n do
    p = (p + d * 0.5 - Vec2(0.0001, 0.0)) / 1.0001
    i += 1
  p.x + p.y

@JSExportTopLevel("vec3Normalize", moduleID = "math_bench")
def vec3Normalize(n: Int): Double =
  var s = 0.0
  val axis = Vec3(0.3, 0.4, 0.5)
  var i = 0
  while i < n do
    val v = Vec3(i * 0.001, 1.0, -0.5).normalize
    s += v.dot(axis) + v.cross(axis).length
    i += 1
  s

@JSExportTopLevel("vec3Tuple", moduleID = "math_bench")
def vec3Tuple(n: Int): Double =
  var p: Vec3Tuple = (1.0, 2.0, 3.0)
  val d: Vec3Tuple = (0.001, 0.002, 0.003)
  var i = 0
  while i < n do
    p = p * 0.999 + d
    i += 1
  p.x + p.y + p.z

@JSExportTopLevel("vec4Set", moduleID = "math_bench")
def vec4Set(n: Int): Double =
  val dst = new Vec4()
  val ref = StructArray.allocate[Vec4Buffer](1)(0)
  var i = 0
  while i < n do
    dst := Vec4(i, 1.0, 2.0, 3.0)
    ref.set[Vec4](dst)
    i += 1
  dst.x + ref.x

// ---- particles ----

final class Particle(val pos: Vec3, val vel: Vec3)

private val gravityDt = Vec3(0.0, -9.81 * 0.016, 0.0)

private val particleObjs: Arr[Particle] =
  val a = Arr[Particle]()
  var i = 0
  while i < Particles do
    a.push(Particle(Vec3(i, 0.0, 0.0), Vec3(1.0, 2.0, i * 0.01)))
    i += 1
  a

/** `n` particle updates, in-place on the class. */
@JSExportTopLevel("particlesClass", moduleID = "math_bench")
def particlesClass(n: Int): Double =
  val tmp = new Vec3()
  var k = 0
  while k < n do
    val p = particleObjs(k % Particles)
    p.vel *= 0.99
    p.vel += gravityDt
    p.vel.mulTo(tmp, 0.016)
    p.pos += tmp
    k += 1
  particleObjs(0).pos.y

/** `n` particle updates, in place on the class, operator form. */
@JSExportTopLevel("particlesClassInPlaceOps", moduleID = "math_bench")
def particlesClassInPlaceOps(n: Int): Double =
  var k = 0
  while k < n do
    val p = particleObjs(k % Particles)
    p.vel *= 0.99
    p.vel += gravityDt
    p.pos += p.vel * 0.016
    k += 1
  particleObjs(0).pos.y

/** `n` particle updates, operators allocating on the class. */
@JSExportTopLevel("particlesClassOps", moduleID = "math_bench")
def particlesClassOps(n: Int): Double =
  var k = 0
  while k < n do
    val p = particleObjs(k % Particles)
    val vel = p.vel * 0.99 + gravityDt
    p.vel := vel
    p.pos := p.pos + vel * 0.016
    k += 1
  particleObjs(0).pos.y

type PackedParticle = (Vec3Buffer, Vec3Buffer)

private val packed: StructArray[PackedParticle] =
  val a = StructArray.allocate[PackedParticle](Particles)
  var i = 0
  while i < Particles do
    a(i).set0((i.toFloat, 0f, 0f))
    a(i).set1((1f, 2f, (i * 0.01).toFloat))
    i += 1
  a

private val packedGravity =
  val g = StructArray.allocate[Vec3Buffer](1)(0)
  g.y = -9.81 * 0.016
  g

/** `n` particle updates through `StructArray` element access. */
@JSExportTopLevel("particlesPacked", moduleID = "math_bench")
def particlesPacked(n: Int): Double =
  var k = 0
  while k < n do
    val p = packed(k % Particles)
    val pos = p(0)
    val vel = p(1)
    vel *= 0.99
    vel += packedGravity
    pos += vel * 0.016
    k += 1
  packed(0)(0).y

type ParticleAttribs = (pos: Vec3, vel: Vec3)

private val verts: VertexArray[ParticleAttribs] =
  val a = VertexArray.allocate[ParticleAttribs](Particles)
  var i = 0
  while i < Particles do
    a(i).set0(i, 0.0, 0.0)
    a(i).set1(1.0, 2.0, i * 0.01)
    i += 1
  a

private val vertsTmp =
  val a = VertexArray.allocate[Vec3](2)
  a(0).set0(0.0, -9.81 * 0.016, 0.0)
  a
private val vertsGravity = vertsTmp(0)(0)
private val vertsScaled = vertsTmp(1)(0)

/** `n` particle updates through `VertexArray` element and field refs. */
@JSExportTopLevel("particlesVertexArray", moduleID = "math_bench")
def particlesVertexArray(n: Int): Double =
  var k = 0
  while k < n do
    val p = verts(k % Particles)
    val pos = p(0)
    val vel = p(1)
    vel *= 0.99
    vel += vertsGravity
    vel.mulTo(vertsScaled, 0.016)
    pos += vertsScaled
    k += 1
  verts(0)(0).y

/** As above, operator form. */
@JSExportTopLevel("particlesVertexArrayOps", moduleID = "math_bench")
def particlesVertexArrayOps(n: Int): Double =
  var k = 0
  while k < n do
    val p = verts(k % Particles)
    val pos = p(0)
    val vel = p(1)
    vel *= 0.99
    vel += vertsGravity
    pos += vel * 0.016
    k += 1
  verts(0)(0).y

/** `n` particle updates, whole passes over the `VertexArray` with `foreach`. */
@JSExportTopLevel("particlesVertexArrayForeach", moduleID = "math_bench")
def particlesVertexArrayForeach(n: Int): Double =
  val gravity = vertsGravity
  val scaled = vertsScaled
  var k = 0
  while k < n do
    for p <- verts do
      val vel = p(1)
      vel *= 0.99
      vel += gravity
      vel.mulTo(scaled, 0.016)
      p(0) += scaled
    k += Particles
  verts(0)(0).y

/** As above, operator form, in place. */
@JSExportTopLevel("particlesVertexArrayForeachOps", moduleID = "math_bench")
def particlesVertexArrayForeachOps(n: Int): Double =
  val gravity = vertsGravity
  var k = 0
  while k < n do
    for p <- verts do
      val vel = p(1)
      vel *= 0.99
      vel += gravity
      p(0) += vel * 0.016
    k += Particles
  verts(0)(0).y

/** As above, operator form, the velocity computed once and written once. */
@JSExportTopLevel("particlesVertexArrayForeachOnce", moduleID = "math_bench")
def particlesVertexArrayForeachOnce(n: Int): Double =
  val gravity = vertsGravity
  var k = 0
  while k < n do
    for p <- verts do
      val vel = p(1) * 0.99 + gravity
      p(1) := vel
      p(0) += vel * 0.016
    k += Particles
  verts(0)(0).y

/** The `verts` layout by hand through the `F32Array` facade, as library code
  * writes it (no `Math.fround`).
  */
@JSExportTopLevel("particlesHandF32Array", moduleID = "math_bench")
def particlesHandF32Array(n: Int): Double =
  val a = verts.data
  val gy = -9.81 * 0.016
  var k = 0
  while k < n do
    var o = 0
    while o < Particles * 6 do
      val vx = a(o + 3) * 0.99
      val vy = a(o + 4) * 0.99 + gy
      val vz = a(o + 5) * 0.99
      a(o + 3) = vx
      a(o + 4) = vy
      a(o + 5) = vz
      a(o) = a(o) + vx * 0.016
      a(o + 1) = a(o + 1) + vy * 0.016
      a(o + 2) = a(o + 2) + vz * 0.016
      o += 6
    k += Particles
  a(1)

private val packedF32 = new Float32Array(packed.arrayBuffer)
private val packedDv = packed.dataView

/** The packed layout written by hand through a `Float32Array`. */
@JSExportTopLevel("particlesPackedHandArray", moduleID = "math_bench")
def particlesPackedHandArray(n: Int): Double =
  val a = packedF32
  val gy = -9.81 * 0.016
  var k = 0
  while k < n do
    val o = (k % Particles) * 6
    val vx = a(o + 3) * 0.99
    val vy = a(o + 4) * 0.99 + gy
    val vz = a(o + 5) * 0.99
    a(o + 3) = vx.toFloat
    a(o + 4) = vy.toFloat
    a(o + 5) = vz.toFloat
    a(o) = (a(o) + vx * 0.016).toFloat
    a(o + 1) = (a(o + 1) + vy * 0.016).toFloat
    a(o + 2) = (a(o + 2) + vz * 0.016).toFloat
    k += 1
  a(1)

/** The packed layout written by hand through the `DataView`. */
@JSExportTopLevel("particlesPackedHandDataView", moduleID = "math_bench")
def particlesPackedHandDataView(n: Int): Double =
  val dv = packedDv
  val gy = -9.81 * 0.016
  var k = 0
  while k < n do
    val o = (k % Particles) * 24
    val vx = dv.getFloat32(o + 12, true) * 0.99
    val vy = dv.getFloat32(o + 16, true) * 0.99 + gy
    val vz = dv.getFloat32(o + 20, true) * 0.99
    dv.setFloat32(o + 12, vx.toFloat, true)
    dv.setFloat32(o + 16, vy.toFloat, true)
    dv.setFloat32(o + 20, vz.toFloat, true)
    dv.setFloat32(o, (dv.getFloat32(o, true) + vx * 0.016).toFloat, true)
    dv.setFloat32(o + 4, (dv.getFloat32(o + 4, true) + vy * 0.016).toFloat, true)
    dv.setFloat32(o + 8, (dv.getFloat32(o + 8, true) + vz * 0.016).toFloat, true)
    k += 1
  dv.getFloat32(4, true)

// ---- matrices, scene ----

@JSExportTopLevel("mat4MulVec4", moduleID = "math_bench")
def mat4MulVec4(n: Int): Double =
  val m = Mat4.perspective(0.8, 1.5, 0.1, 100.0) * Mat4.fromRotationY(0.3)
  var s = 0.0
  var i = 0
  while i < n do
    val v = m * Vec4(i * 0.001, 1.0, -2.0, 1.0)
    s += v.x + v.w
    i += 1
  s

@JSExportTopLevel("mat4MulMat4", moduleID = "math_bench")
def mat4MulMat4(n: Int): Double =
  var m = Mat4.identity
  val r = Mat4.fromRotationY(0.0001)
  var i = 0
  while i < n do
    m = m * r
    i += 1
  m.m00

@JSExportTopLevel("mat4MulMat4InPlace", moduleID = "math_bench")
def mat4MulMat4InPlace(n: Int): Double =
  val m = Mat4.identity
  val r = Mat4.fromRotationY(0.0001)
  var i = 0
  while i < n do
    m *= r
    i += 1
  m.m00

private val mvpUniform = new F32Array(16)

/** Model-view-projection written to a uniform, as `binding.set(vp * model)`. */
@JSExportTopLevel("mvpSetProduct", moduleID = "math_bench")
def mvpSetProduct(n: Int): Double =
  val vp = Mat4.perspective(0.8, 1.5, 0.1, 100.0) * Mat4.fromRotationY(0.3)
  val model = Mat4.identity
  var s = 0.0
  var i = 0
  while i < n do
    model.m30 = i * 0.001
    val mvp = vp * model
    F32Type[Mat4].writeUniform(mvpUniform, 0, mvp)
    s += mvpUniform(12)
    i += 1
  s

/** The same, as `binding.set(vp.mulTo(scratch, model))`. */
@JSExportTopLevel("mvpSetMulTo", moduleID = "math_bench")
def mvpSetMulTo(n: Int): Double =
  val vp = Mat4.perspective(0.8, 1.5, 0.1, 100.0) * Mat4.fromRotationY(0.3)
  val model = Mat4.identity
  val scratch = Mat4.identity
  var s = 0.0
  var i = 0
  while i < n do
    model.m30 = i * 0.001
    F32Type[Mat4].writeUniform(mvpUniform, 0, vp.mulTo(scratch, model))
    s += mvpUniform(12)
    i += 1
  s

@JSExportTopLevel("mat4Inverse", moduleID = "math_bench")
def mat4Inverse(n: Int): Double =
  val m = Mat4.perspective(0.8, 1.5, 0.1, 100.0) * Mat4.fromRotationY(0.3)
  var s = 0.0
  var i = 0
  while i < n do
    s += m.inverse.m00
    i += 1
  s

private val swayCam = PerspectiveCamera(pos = Vec3(0.0, 1.6, 4.0))
private val swayUniform = new F32Array(16)

/** 64 swaying paintings per iteration: a transform per painting, its model
  * matrix, model-view-projection, written to a uniform buffer the way
  * `BufferBinding.set` writes it.
  */
@JSExportTopLevel("sway64", moduleID = "math_bench")
def sway64(n: Int): Double =
  val vp = swayCam.viewProjMat
  val t = Transform()
  var s = 0.0
  var k = 0
  while k < n do
    var i = 0
    while i < 64 do
      val angle = (k * 0.016 + i * 0.3).sin * 0.05
      t.translation = Vec3(i % 8, i / 8, 0.0)
      t.rotation = Quat.fromRotationZ(angle)
      val mvp = vp * t.matrix
      F32Type[Mat4].writeUniform(swayUniform, 0, mvp)
      s += mvp.m30
      i += 1
    k += 1
  s

/** [[sway64]] with the product written into a reused matrix. */
@JSExportTopLevel("sway64MulTo", moduleID = "math_bench")
def sway64MulTo(n: Int): Double =
  val vp = swayCam.viewProjMat
  val t = Transform()
  val mvp = Mat4.identity
  var s = 0.0
  var k = 0
  while k < n do
    var i = 0
    while i < 64 do
      val angle = (k * 0.016 + i * 0.3).sin * 0.05
      t.translation = Vec3(i % 8, i / 8, 0.0)
      t.rotation = Quat.fromRotationZ(angle)
      vp.mulTo(mvp, t.matrix)
      F32Type[Mat4].writeUniform(swayUniform, 0, mvp)
      s += mvp.m30
      i += 1
    k += 1
  s

/** A first-person camera step: move, then the view-projection matrix. */
@JSExportTopLevel("cameraStep", moduleID = "math_bench")
def cameraStep(n: Int): Double =
  val cam = PerspectiveCamera(pos = Vec3(0.0, 1.6, 4.0))
  var s = 0.0
  var i = 0
  while i < n do
    cam.move(forward = 0.01, left = 0.002, deltaH = 0.001, deltaV = 0.0005)
    s += cam.viewProjMat.m00
    i += 1
  s

// ---- buffers, geometry ----

type FillAttribs = (position: Vec3, uv: Vec2)

/** `n` vertices written through `allocateAttribs` + `set0` / `set1`. */
@JSExportTopLevel("vertexFill", moduleID = "math_bench")
def vertexFill(n: Int): Double =
  val v = allocateAttribs[FillAttribs](n)
  var i = 0
  while i < n do
    val r = v(i)
    r.set0(i * 0.001, 1.0, 2.0)
    r.set1(0.5, i * 0.0001)
    i += 1
  v(n - 1)(1).y

type SphereVertex = (position: Vec3, uv: Vec2)

/** `n` `toBufferedGeometry` conversions of a 24×32 sphere mesh. */
@JSExportTopLevel("meshToBuffered", moduleID = "math_bench")
def meshToBuffered(n: Int): Double =
  val mesh = sphereMesh[SphereVertex](24, 32)((p, uv) => (position = p, uv = uv))
  var s = 0.0
  var i = 0
  while i < n do
    val g = toBufferedGeometry(mesh, MeshBufferType.FaceVertices)
    s += g.vertices.length
    i += 1
  s

/** `n` stroke geometries of a 200-point 2D line. */
@JSExportTopLevel("line2dStroke", moduleID = "math_bench")
def line2dStroke(n: Int): Double =
  val line = Line(4.0)
  var k = 0
  while k < 200 do
    line.add(Vec2(k * 3.0, (k * 0.2).sin * 20.0))
    k += 1
  var s = 0.0
  var i = 0
  while i < n do
    val g = line.toBufferedGeometry()
    s += g.vertices.length
    i += 1
  s
