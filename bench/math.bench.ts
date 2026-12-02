// CPU math and buffer benchmark: trivalibs' ops against hand-written loops.
// Run with `bun run bench:math` (builds bench/MathBench.scala, full link, first),
// or under node: `node bench/math.bench.ts` after the build.
// Prints ns per iteration, best of ROUNDS.

import * as tl from './math_bench.out.js'

const ROUNDS = 7

function measure(name: string, run: (n: number) => number, n: number) {
	run(Math.max(1, n / 10)) // warm-up / JIT
	let best = Infinity
	let checksum = 0
	for (let r = 0; r < ROUNDS; r++) {
		const t0 = performance.now()
		checksum += run(n)
		const dt = performance.now() - t0
		best = Math.min(best, dt)
	}
	const ns = (best * 1e6) / n
	const value = ns < 1000 ? ns.toFixed(1) : ns.toFixed(0)
	console.log(
		`${name.padEnd(30)} ${value.padStart(9)} ns/iter   (checksum ${checksum.toPrecision(6)})`,
	)
}

const M = 2_000_000

console.log('--- vec3 mix ---')
measure('mix, operators', tl.mixOps, M)
measure('mix, hand-written', tl.mixHand, M)
measure('mix, scratch target class', tl.mixInPlaceClass, M)
measure('mix, in-place operators', tl.mixInPlaceOps, M)
measure('mix, operators StructRef', tl.mixInPlaceStructRef, M)
console.log('--- operand combos ---')
measure('vec2 operators', tl.vec2Ops, M)
measure('vec3 normalize/dot/cross', tl.vec3Normalize, M)
measure('vec3 tuple operators', tl.vec3Tuple, M)
measure('vec4 := (class, StructRef)', tl.vec4Set, M)
console.log('--- particles (per particle) ---')
measure('class, scratch target', tl.particlesClass, M)
measure('class, in-place operators', tl.particlesClassInPlaceOps, M)
measure('class, operators', tl.particlesClassOps, M)
measure('packed StructArray', tl.particlesPacked, M / 10)
measure('VertexArray, scratch ref', tl.particlesVertexArray, M)
measure('VertexArray, operators', tl.particlesVertexArrayOps, M)
measure('VA foreach, scratch ref', tl.particlesVertexArrayForeach, M)
measure('VA foreach, operators', tl.particlesVertexArrayForeachOps, M)
measure('VA foreach, computed once', tl.particlesVertexArrayForeachOnce, M)
measure('VA foreach, hand F32Array', tl.particlesHandF32Array, M)
measure('packed, hand Float32Array', tl.particlesPackedHandArray, M)
measure('packed, hand DataView', tl.particlesPackedHandDataView, M)
console.log('--- matrices, scene ---')
measure('mat4 * vec4', tl.mat4MulVec4, M)
measure('mat4 * mat4', tl.mat4MulMat4, M)
measure('mat4 *= mat4', tl.mat4MulMat4InPlace, M)
measure('mvp set, vp * model', tl.mvpSetProduct, M)
measure('mvp set, vp.mulTo(scratch)', tl.mvpSetMulTo, M)
measure('mat4 inverse', tl.mat4Inverse, M)
measure('sway, 64 paintings (frame)', tl.sway64, 2_000)
measure('sway, 64 paintings, mulTo', tl.sway64MulTo, 2_000)
measure('camera move + viewProj', tl.cameraStep, 200_000)
console.log('--- mat4 storage: Float64Array prototype, column-wise fields ---')
measure('f64 mat4 * vec4', tl.f64MulVec4, M)
measure('f64 mat4 * mat4', tl.f64MulMat4, M)
measure('f64 mat4 *= mat4', tl.f64MulMat4InPlace, M)
measure('f64 mvp mulTo + set()', tl.f64MvpSetMulTo, M)
measure('f64 mat4 inverse', tl.f64Inverse, M)
measure('cols mat4 * mat4', tl.colsMulMat4, M)
measure('cols mat4 *= mat4', tl.colsMulMat4InPlace, M)
console.log('--- buffers, geometry ---')
measure('vertex fill (per vertex)', tl.vertexFill, 100_000)
measure('sphere 24x32 toBuffered', tl.meshToBuffered, 50)
measure('line2d 200 pts stroke', tl.line2dStroke, 200)
