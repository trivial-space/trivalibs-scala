// Link check over a per-class module directory (`smallestmodules` output):
// `examples/out` after `bun run examples:inspect`, or a sketch's
// `dev-out/<path>/` after `bun run sketch:dev <path> --full` in the consuming
// repo. Reports what the runtime-performance plan's exit criteria are judged
// on:
//
// - bytes by top-level package, raw and gzipped;
// - every `scala.*` module, and the non-stdlib modules that pull it in;
// - code outside the stdlib that reaches Scala's generic `==`, the default
//   `js.Array` operations or `js.JavaScriptException`, each of which links a
//   large part of the collections;
// - op functions of `trivalibs.graphics.math*` that call through `$thiz` or a
//   given parameter instead of being monomorphic, and who calls them;
// - classes whose constructor runs `Object.defineProperty` (`js.Object`
//   subclasses built at runtime);
// - `RTLong` references outside the Long runtime itself.
//
// Usage: bun check-link.ts [dir] [--strict]
//        bun check-link.ts [dir] --entries name,name   (bundle sizes)
// `--strict` exits 1 when any of the last five lists is non-empty.

import { gzipSync } from 'bun'
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'

const args = process.argv.slice(2)
const strict = args.includes('--strict')
const entriesArg = args.indexOf('--entries')
const entries =
	entriesArg >= 0 ? (args[entriesArg + 1] ?? '').split(',').filter(Boolean) : []
const dir =
	args.find(
		(a, i) => !a.startsWith('--') && (entriesArg < 0 || i !== entriesArg + 1),
	) ?? 'examples/out'

if (!existsSync(dir)) {
	console.error(`No such directory: ${dir}`)
	process.exit(2)
}

// `--entries a,b`: bundle size of each entry module and everything it
// imports, raw and gzipped. Works on any split style (`examples:build` output
// is the shipped one).
if (entries.length > 0) {
	const moduleImport = /\b(?:from|import)\s*\(?\s*"\.\/([^"]+\.js)"/g
	console.log('| Entry | Modules | Bytes | gzip |')
	console.log('| --- | ---: | ---: | ---: |')
	for (const entry of entries) {
		const reached = new Set<string>()
		const queue = [`${entry}.js`]
		while (queue.length > 0) {
			const file = queue.pop()!
			if (reached.has(file)) continue
			reached.add(file)
			const src = readFileSync(join(dir, file), 'utf8')
			for (const m of src.matchAll(moduleImport)) queue.push(m[1])
		}
		const srcs = [...reached].map((f) => readFileSync(join(dir, f), 'utf8'))
		const bytes = srcs.reduce((n, s) => n + s.length, 0)
		const gzBytes = gzipSync(srcs.join('\n')).length
		console.log(
			`| ${entry} | ${reached.size} | ${(bytes / 1024).toFixed(1)} KB | ${(gzBytes / 1024).toFixed(1)} KB |`,
		)
	}
	process.exit(0)
}

const moduleImport = /\b(?:from|import)\s*\(?\s*"\.\/([^"]+\.js)"/g

// Entry modules are named by module ID (`main.js`, `geometry3d_scene.js`),
// class modules by their qualified name. The linker never deletes a module
// that dropped out of the link, so only what the entries reach is counted.
const allFiles = readdirSync(dir).filter((f) => f.endsWith('.js'))
const code = new Map<string, string>()
const reachQueue = allFiles.filter((f) => !f.slice(0, -3).includes('.'))
while (reachQueue.length > 0) {
	const f = reachQueue.pop()!
	if (code.has(f) || !existsSync(join(dir, f))) continue
	const src = readFileSync(join(dir, f), 'utf8')
	code.set(f, src)
	for (const m of src.matchAll(moduleImport)) reachQueue.push(m[1])
}
const files = [...code.keys()].sort()
if (files.length < 20) {
	console.error(
		`${dir} reaches ${files.length} modules: not a per-class link. Build with smallestmodules first.`,
	)
	process.exit(2)
}
const stale = allFiles.length - files.length

/** Module file → class / package name: `trivalibs.graphics.-Vec3$.js` → `trivalibs.graphics.Vec3$`. */
const nameOf = (file: string) =>
	file
		.replace(/\.js$/, '')
		.replace(/(^|\.)-/g, '$1')
		.replace(/-/g, '')

const isStdlib = (file: string) =>
	file.startsWith('scala.') || file.startsWith('java.')
const isRuntime = (file: string) => file.startsWith('org.scalajs.')

// ---- import graph ----

const imports = new Map<string, Set<string>>()
const importedBy = new Map<string, Set<string>>()
for (const f of files) importedBy.set(f, new Set())
for (const [f, src] of code) {
	const deps = new Set<string>()
	for (const m of src.matchAll(moduleImport)) deps.add(m[1])
	imports.set(f, deps)
	for (const d of deps) importedBy.get(d)?.add(f)
}

/** The nearest modules outside the stdlib whose imports lead to `file`. */
const nonStdlibRoots = (file: string): string[] => {
	const roots = new Set<string>()
	const seen = new Set<string>([file])
	const queue = [file]
	while (queue.length > 0) {
		const cur = queue.shift()!
		for (const by of importedBy.get(cur) ?? []) {
			if (seen.has(by)) continue
			seen.add(by)
			if (isStdlib(by) || isRuntime(by)) queue.push(by)
			else roots.add(by)
		}
	}
	return [...roots].sort()
}

// ---- sizes ----

const kb = (n: number) => `${(n / 1024).toFixed(1)} KB`
const groupOf = (file: string) => {
	const top = file.split('.')[0]
	if (top === 'trivalibs' || top === 'scala' || top === 'java') return top
	if (top === 'org') return 'org.scalajs (runtime)'
	if (top === 'main') return 'entry'
	return 'consumer'
}
const groups = new Map<
	string,
	{ modules: number; bytes: number; src: string[] }
>()
let totalBytes = 0
for (const [f, src] of code) {
	const g = groupOf(f)
	const entry = groups.get(g) ?? { modules: 0, bytes: 0, src: [] }
	entry.modules++
	entry.bytes += src.length
	entry.src.push(src)
	groups.set(g, entry)
	totalBytes += src.length
}
const gz = (parts: string[]) => gzipSync(parts.join('\n')).length

console.log(`# Link check: ${dir}\n`)
if (stale > 0) {
	console.log(`(${stale} stale modules not reached from an entry: skipped)\n`)
}
console.log('## Bytes by package\n')
console.log('| Package | Modules | Bytes | gzip | Share |')
console.log('| --- | ---: | ---: | ---: | ---: |')
for (const [g, e] of [...groups].sort((a, b) => b[1].bytes - a[1].bytes)) {
	const share = ((e.bytes / totalBytes) * 100).toFixed(0)
	console.log(
		`| ${g} | ${e.modules} | ${kb(e.bytes)} | ${kb(gz(e.src))} | ${share} % |`,
	)
}
console.log(
	`| total | ${files.length} | ${kb(totalBytes)} | ${kb(gz([...code.values()]))} | |`,
)

// ---- scala.* modules ----

const scalaModules = files.filter((f) => f.startsWith('scala.')).sort()
console.log(`\n## scala.* modules: ${scalaModules.length}\n`)
const byRoots = new Map<string, string[]>()
for (const f of scalaModules) {
	const key = nonStdlibRoots(f).map(nameOf).join(', ') || '(stdlib only)'
	byRoots.set(key, [...(byRoots.get(key) ?? []), nameOf(f)])
}
for (const [roots, mods] of [...byRoots].sort(
	(a, b) => b[1].length - a[1].length,
)) {
	console.log(`- pulled in by ${roots}:`)
	console.log(`  ${mods.join(', ')}`)
}

// ---- collection leaks ----

// Small calls that link a large part of the Scala collections; see "Known
// stdlib-leak traps" in CLAUDE.md for what to write instead.
const leaks: { what: string; call: RegExp }[] = [
	{
		what: 'generic `==`',
		call: /\$m_sr_BoxesRunTime\$\(\)\.|\$dp_equals__O__Z\(/,
	},
	{ what: 'default `js.Array` operation', call: /\$m_sjs_js_ArrayOps\$\(\)\./ },
	{
		what: '`js.JavaScriptException`',
		call: /\bnew (?:\$j_[\w$]+\.)?\$c_sjs_js_JavaScriptException\(/,
	},
]
const leakLines: string[] = []
for (const f of files) {
	if (isStdlib(f) || isRuntime(f)) continue
	for (const line of code.get(f)!.split('\n')) {
		for (const { what, call } of leaks) {
			const at = line.search(call)
			if (at < 0) continue
			// The statement around the call, without the module aliases.
			const text = line
				.slice(Math.max(0, at - 80), at + 160)
				.replace(/\$j_[\w$]+\./g, '')
				.trim()
			leakLines.push(`- ${what} in ${nameOf(f)}: \`${text}\``)
		}
	}
}
console.log(`\n## Collection leaks: ${leakLines.length}\n`)
for (const l of leakLines) console.log(l)

// ---- dispatching op functions ----

const fnDecl = /function (\$f_[\w$]+)\(([^)]*)\)\s*\{/g

/** Body of the function whose `{` is at `open`, by brace matching. */
const bodyAt = (src: string, open: number) => {
	let depth = 0
	for (let i = open; i < src.length; i++) {
		if (src[i] === '{') depth++
		else if (src[i] === '}' && --depth === 0) return src.slice(open + 1, i)
	}
	return src.slice(open + 1)
}
const escapeRe = (s: string) => s.replace(/[$]/g, '\\$')

type Dispatch = { fn: string; module: string; through: string[] }
const dispatching: Dispatch[] = []
for (const [f, src] of code) {
	if (!f.startsWith('trivalibs.graphics.math')) continue
	for (const m of src.matchAll(fnDecl)) {
		const params = m[2]
			.split(',')
			.map((p) => p.trim())
			.filter((p) => p.length > 0)
		const body = bodyAt(src, m.index! + m[0].length - 1)
		const through = params.filter((p) =>
			new RegExp(
				`(?:^|[^\\w$.])(?:\\$n\\()?${escapeRe(p)}\\)?\\.[\\w$]+\\(`,
			).test(body),
		)
		if (through.length > 0) dispatching.push({ fn: m[1], module: f, through })
	}
}
const shortFn = (fn: string) =>
	fn
		.replace(/^\$f_L?trivalibs_graphics_math_/, '')
		.replace(/__.*$/, (rest) => '.' + rest.split('__')[1])

console.log(`\n## Dispatching op functions: ${dispatching.length}\n`)
for (const d of dispatching.sort((a, b) => a.fn.localeCompare(b.fn))) {
	const callers = [...(importedBy.get(d.module) ?? [])]
		.filter((c) => code.get(c)!.includes(d.fn + '('))
		.map(nameOf)
		.sort()
	console.log(
		`- ${shortFn(d.fn)} through ${d.through.join(', ')}; called from ${callers.join(', ') || '(same module)'}`,
	)
}

// ---- defineProperty constructors ----

// A per-class split still groups some classes into one module, so this looks
// at each JS class body (`$b_L…`), not at whole modules.
const jsClass = /= class \$b_L([\w$]+) extends [^{]*\{/g
const defineProp: string[] = []
for (const src of code.values()) {
	for (const m of src.matchAll(jsClass)) {
		const body = bodyAt(src, m.index! + m[0].length - 1)
		if (body.includes('Object.defineProperty(this,')) {
			defineProp.push(m[1].replace(/_/g, '.'))
		}
	}
}
defineProp.sort()
console.log(`\n## Object.defineProperty constructors: ${defineProp.length}\n`)
for (const c of defineProp) console.log(`- ${c}`)

// ---- RTLong ----

// The Long runtime sits in the core module (`java.lang.Object` when split per
// class); a module that defines it is not a user of it.
const definesLong = (src: string) => /function \$m_RTLong\$\(/.test(src)
const longRefs = files
	.filter((f) => {
		const src = code.get(f)!
		return /RTLong/.test(src) && !definesLong(src)
	})
	.map(nameOf)
	.sort()
console.log(`\n## RTLong references: ${longRefs.length}\n`)
for (const c of longRefs) console.log(`- ${c}`)

// ---- known wrappers ----

const wrappers = [
	'scala.scalajs.js.-Wrapped-Array.js',
	'scala.scalajs.js.-Wrapped-Dictionary.js',
	'scala.scalajs.runtime.-Wrapped-Var-Args.js',
	'scala.runtime.-Tuples$.js',
].filter((f) => code.has(f))
console.log(`\n## Known wrappers present: ${wrappers.length}\n`)
for (const w of wrappers) {
	console.log(`- ${nameOf(w)} ← ${nonStdlibRoots(w).map(nameOf).join(', ')}`)
}

if (
	strict &&
	(scalaModules.length > 0 ||
		leakLines.length > 0 ||
		dispatching.length > 0 ||
		defineProp.length > 0 ||
		longRefs.length > 0)
) {
	process.exit(1)
}
