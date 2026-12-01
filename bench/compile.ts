// Compile time of painter calls in user code: ms per `shade`, `layerShade`,
// `.bind`, measured on a warm bloop.
//
//   bun bench/compile.ts [--runs N] [--warmup N] [--trace] [-- scala-cli args]
//
// The library and bench/compile/Schemas.scala are compiled once into a jar
// (named by a content hash, so a changed library is a new classpath entry).
// Each input file is then recompiled against that jar again and again — a
// comment appended each time, so scalac does the whole file — and the median
// is reported. Per-call cost is (median − median of Base.scala) / calls.
// `--trace` writes a scalac profile trace of the last run of each input to
// bench/compile/out/<Input>.trace.json (chrome://tracing / Perfetto format).

import { createHash } from 'node:crypto'
import {
	copyFileSync,
	existsSync,
	mkdirSync,
	readdirSync,
	readFileSync,
	writeFileSync,
} from 'node:fs'
import { join, resolve } from 'node:path'

const args = process.argv.slice(2)
const dashDash = args.indexOf('--')
const own = dashDash >= 0 ? args.slice(0, dashDash) : args
const extra = dashDash >= 0 ? args.slice(dashDash + 1) : []
const option = (name: string, fallback: number) => {
	const i = own.indexOf(name)
	return i >= 0 ? Number(own[i + 1]) : fallback
}
const runs = option('--runs', 9)
const warmup = option('--warmup', 4)
const trace = own.includes('--trace')

const dir = 'bench/compile'
const out = join(dir, 'out')
// Hidden, so the IDE build (scala-cli over `.`) skips the copies.
const work = join(out, '.work')
mkdirSync(work, { recursive: true })

/** Inputs and the number of calls each makes. */
const inputs: [string, number, string][] = [
	['Base', 0, '—'],
	['ShadesWgsl', 10, 'shade (WGSL body)'],
	['Shades', 10, 'shade (DSL body)'],
	['LayerShades', 6, 'layerShade (DSL body)'],
	['Binds', 20, 'bind call (50 pairs)'],
]

const run = (cmd: string[]) => {
	const p = Bun.spawnSync(cmd, { stdout: 'pipe', stderr: 'pipe' })
	return { ok: p.exitCode === 0, out: p.stdout.toString() + p.stderr.toString() }
}

// ---- library jar ----

const libSources = (): string[] => {
	const files: string[] = ['project.scala', join(dir, 'Schemas.scala')]
	for (const f of readdirSync('src', { recursive: true }) as string[]) {
		if (f.endsWith('.scala')) files.push(join('src', f))
	}
	return files.sort()
}
const hash = createHash('sha256')
for (const f of libSources()) hash.update(f).update(readFileSync(f))
const jar = join(out, `lib-${hash.digest('hex').slice(0, 12)}.jar`)
if (!existsSync(jar)) {
	console.log(`building ${jar}`)
	const r = run([
		'scala-cli',
		'--power',
		'package',
		'--library',
		'src',
		join(dir, 'Schemas.scala'),
		'project.scala',
		'-o',
		jar,
		'-f',
		...extra,
	])
	if (!r.ok) {
		console.error(r.out)
		process.exit(1)
	}
}

// ---- timing ----

const median = (xs: number[]) => {
	const s = [...xs].sort((a, b) => a - b)
	return s[Math.floor(s.length / 2)]
}

const results = new Map<string, number[]>()
for (const [name] of inputs) {
	copyFileSync(join(dir, `${name}.scala`), join(work, `${name}.scala`))
	results.set(name, [])
}

const compile = (name: string, i: number, withTrace: boolean) => {
	const file = join(work, `${name}.scala`)
	writeFileSync(file, `${readFileSync(file, 'utf8')}// run ${i}\n`)
	const traceArgs = withTrace
		? [
				'--scalac-option',
				'-Yprofile-enabled',
				'--scalac-option',
				'-Yprofile-trace',
				'--scalac-option',
				resolve(out, `${name}.trace.json`),
			]
		: []
	const t0 = performance.now()
	const r = run([
		'scala-cli',
		'compile',
		file,
		'project.scala',
		'--jar',
		jar,
		...traceArgs,
		...extra,
	])
	const ms = performance.now() - t0
	if (!r.ok) {
		console.error(`${name} failed:\n${r.out}`)
		process.exit(1)
	}
	return ms
}

// Interleaved, so drift in machine state hits every input alike.
for (let i = 0; i < warmup + runs; i++) {
	for (const [name] of inputs) {
		const ms = compile(name, i, trace && i === warmup + runs - 1)
		if (i >= warmup) results.get(name)!.push(ms)
	}
}

const base = median(results.get('Base')!)
console.log(`\n${runs} runs after ${warmup} warm-up rounds, median wall time:\n`)
console.log('| Input | File ms | − Base | Calls | ms per call |')
console.log('| --- | ---: | ---: | ---: | ---: |')
for (const [name, calls, what] of inputs) {
	const m = median(results.get(name)!)
	const per = calls > 0 ? ((m - base) / calls).toFixed(0) : '—'
	console.log(
		`| ${name} | ${m.toFixed(0)} | ${(m - base).toFixed(0)} | ${calls} | ${per} (${what}) |`,
	)
}
if (trace) console.log(`\ntraces in ${out}/*.trace.json`)
