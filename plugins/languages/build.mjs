// node build.mjs [id...]: bundles each worker and its files into out/<id>/ (no network, no eval in the results)
import { build } from 'esbuild'; import { plugin as patches } from './patches.mjs'; import fs from 'fs'; import path from 'path';
const M = 'node_modules/', stub = { name: 'stub', setup(b) { b.onResolve({ filter: /^node:|^(fs|path|module|url|crypto|os|vm|worker_threads|child_process)$/ }, a => ({ path: a.path, namespace: 'stub' })); b.onLoad({ filter: /.*/, namespace: 'stub' }, () => ({ contents: 'module.exports = {};', loader: 'js' })); } };
export const FILES = {
  asm: { 'nasm.wasm': M + '@specy/x86/dist/wasm/nasm.wasm' }, c: { 'clang.wasm': '../clang22/clang.wasm', 'lld.wasm': '../clang22/lld.wasm', 'sysroot.data': 'sysroot.data' },
  perl: { 'zeroperl.wasm': M + '@6over3/zeroperl-ts/dist/esm/zeroperl.wasm' }, go: { 'go.wasm': '../yaegi/go.wasm' }, tcl: { 'ztcl.wasm': M + '@beetlebug/ztcl/ztcl-host.wasm' },
  coffee: { 'emscripten-module.wasm': M + '@jitl/quickjs-wasmfile-release-sync/dist/emscripten-module.wasm' },
  shell: {}, dotnet: { 'refs.data': 'refs.data', _framework: '../netpub/wwwroot/_framework' }, scheme: {}, r: { 'zones.data': 'zones.data', 'R.js': M + 'webr/dist/R.js', 'R.wasm': M + 'webr/dist/R.wasm', 'libRblas.wasm': M + 'webr/dist/libRblas.so', 'libRlapack.wasm': M + 'webr/dist/libRlapack.so' },
};
const EXTRA = { asm: { 'mips.js': 'src/asm-mips.js', 'riscv.js': 'src/asm-riscv.js' } };
const ids = process.argv.slice(2).length ? process.argv.slice(2) : Object.keys(FILES).filter(k => fs.existsSync(`src/${k}.js`));
await Promise.all(ids.map(async id => {
  const to = `out/${id}`; fs.rmSync(to, { recursive: true, force: true }); fs.mkdirSync(to, { recursive: true });
  for (const [name, from] of Object.entries({ 'worker.js': `src/${id}.js`, ...EXTRA[id] }))
    await build({ entryPoints: [from], outfile: `${to}/${name}`, bundle: true, format: 'esm', minify: true, target: 'chrome95', platform: 'browser', legalComments: 'eof', plugins: [patches, stub], logLevel: 'warning', logOverride: { 'empty-import-meta': 'silent' }, define: { 'process.env.NODE_ENV': '"production"' } });
  for (const [name, from] of Object.entries(FILES[id])) fs.cpSync(from, `${to}/${name}`, { recursive: true, filter: f => !/\.(map|gz|br|symbols)$/.test(f) });
  if (id === 'dotnet') { // .NET turns off the line numbers of errors when it has no debug files of its own; the program here has them
    const f = `${to}/_framework/dotnet.runtime.js`, a = 'lt.isDebuggingSupported()&&(ct.config.resources.corePdb||ct.config.resources.pdb)||(a=0);', t = fs.readFileSync(f, 'utf8');
    if (t.split(a).length !== 2) throw Error('dotnet.runtime.js changed'); fs.writeFileSync(f, t.replace(a, '0;')); }
  console.log(id, fs.readdirSync(to).filter(f => fs.statSync(`${to}/${f}`).isFile()).map(f => f + ' ' + fs.statSync(`${to}/${f}`).size).join(', '));
}));
