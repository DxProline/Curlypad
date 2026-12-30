import { serve, here } from './common.js';
import { WASI, File, OpenFile, PreopenDirectory, ConsoleStdout, Directory } from '@bjorn3/browser_wasi_shim';

const encoder = new TextEncoder();
// The newer exceptions of WebAssembly (Chrome 137). C++ needs them, C only for setjmp.
const EXCEPTIONS = () => WebAssembly.validate(new Uint8Array([0, 97, 115, 109, 1, 0, 0, 0, 1, 4, 1, 96, 0, 0, 3, 2, 1, 0, 10, 8, 1, 6, 0, 31, 64, 0, 11, 11]));

function unpack(tar) {
  const root = new Map(), text = new TextDecoder(), word = (a, n) => { let e = a; while (e < a + n && tar[e]) e++; return text.decode(tar.subarray(a, e)); };
  for (let at = 0; at + 512 <= tar.length && tar[at];) {
    const size = parseInt(word(at + 124, 12), 8) || 0, before = word(at + 345, 155), path = (before ? before + '/' : '') + word(at, 100), parts = path.split('/').filter(Boolean);
    let here = root;
    const last = parts.pop(), folder = tar[at + 156] === 53;
    for (const part of parts) { if (!here.has(part)) here.set(part, new Directory(new Map())); here = here.get(part).contents; }
    if (!folder) here.set(last, new File(tar.subarray(at + 512, at + 512 + size), { readonly: true }));
    at += 512 + Math.ceil(size / 512) * 512;
  }
  return root;
}

async function start(module, args, folder, input, out, err, lost) {
  const show = put => { const decoder = new TextDecoder(); return new ConsoleStdout(bytes => put(decoder.decode(bytes, { stream: true }))); };
  const wasi = new WASI(args, [], [new OpenFile(new File(encoder.encode(input))), show(out), show(err), new PreopenDirectory('/', folder)], { debug: false });
  const instance = await WebAssembly.instantiate(module, { wasi_snapshot_preview1: wasi.wasiImport });
  try { return wasi.start(instance); } catch (x) { if (lost?.(x, instance.exports)) return null; throw x; }
}

serve(async ({ code, language, input }, out, err, ready) => {
  const plus = language === 'cpp', name = plus ? 'main.cpp' : 'main.c', jump = !plus && /<\s*setjmp\.h\s*>/.test(code);
  if ((plus || jump) && !EXCEPTIONS()) { err('This needs a newer Android System WebView (137 or later). Update it in Google Play.\n'); return true; }
  const wasm = file => WebAssembly.compileStreaming(fetch(here(file)));
  const [clang, lld, tar] = await Promise.all([wasm('clang.wasm'), wasm('lld.wasm'), fetch(here('sysroot.data')).then(r => r.arrayBuffer())]);
  const files = unpack(new Uint8Array(tar)), say = text => err(text.replace(/(^|[\s'"])\/(main\.c)/g, '$1$2'));
  files.set(name, new File(encoder.encode(code)));
  const headers = '/include/wasm32-wasip1', exceptions = ['-target-feature', '+exception-handling', '-target-feature', '+multivalue', '-target-feature', '+reference-types', '-mllvm', '-wasm-use-legacy-eh=false'];
  let status = await start(clang, ['clang', '-cc1', '-triple', 'wasm32-unknown-wasip1', '-O1', '-emit-obj', '-disable-free', '-disable-llvm-verifier', '-discard-value-names',
    '-main-file-name', name, '-mrelocation-model', 'static', '-mframe-pointer=none', '-ffp-contract=on', '-fno-rounding-math', '-mconstructor-aliases', '-target-cpu', 'generic',
    '-fvisibility=hidden', '-resource-dir', '/res', '-isysroot', '/', ...(plus ? ['-internal-isystem', headers + '/eh/c++/v1'] : []), '-internal-isystem', '/res/include', '-internal-isystem', headers,
    '-ferror-limit', '19', '-fgnuc-version=4.2.1', '-fmessage-length=0', '-Wall', '-Wno-unused', '-D_WASI_EMULATED_SIGNAL', '-D_WASI_EMULATED_PROCESS_CLOCKS', '-D_WASI_EMULATED_MMAN', '-D_WASI_EMULATED_GETPID',
    ...(plus ? [...exceptions, '-exception-model=wasm', '-mllvm', '-wasm-enable-eh', '-fexceptions', '-fcxx-exceptions', '-std=c++23', '-fdeprecated-macro', '-x', 'c++']
      : [...(jump ? [...exceptions, '-exception-model=wasm', '-mllvm', '-wasm-enable-sjlj'] : []), '-std=gnu23', '-x', 'c']), '-o', '/main.o', '/' + name], files, '', say, say);
  if (status) return true;
  const libraries = '/lib/wasm32-wasip1';
  status = await start(lld, ['wasm-ld', '-m', 'wasm32', '-z', 'stack-size=8388608', '--stack-first', '-L' + libraries + '/eh', '-L' + libraries, libraries + '/crt1-command.o', '/main.o',
    ...(plus ? [libraries + '/explain.o', '--export=__curlypad_explain', '--export=__cpp_exception', '-lc++', '-lc++abi', '-lunwind'] : []), ...(jump ? ['-lsetjmp'] : []), '-lwasi-emulated-signal', '-lwasi-emulated-process-clocks', '-lwasi-emulated-mman', '-lwasi-emulated-getpid',
    '-lm', '-lc', '/res/lib/wasi/libclang_rt.builtins-wasm32.a', '-o', '/main.wasm'], files, '', say, say);
  if (status) return true;
  const program = await WebAssembly.compile(files.get('main.wasm').data);
  ready();
  // A C++ exception that nobody caught: the program itself says which one.
  const lost = (x, { __cpp_exception: tag, __curlypad_explain: explain }) => {
    if (!(x instanceof WebAssembly.Exception) || !tag || !x.is(tag)) return false;
    try { explain(x.getArg(tag, 0)); return true; } catch { return false; }
  };
  try { status = await start(program, ['main'], new Map(), input || '', out, err, lost); }
  catch (x) {
    if (x instanceof WebAssembly.Exception) err('terminate called: the program threw an exception that nobody caught\n');
    else if (x instanceof WebAssembly.RuntimeError || x instanceof RangeError) {
      const inside = [...String(x.stack).matchAll(/wasm-function\[\d+\]|at ([^\s(]+) \(wasm/g)].map(m => m[1]).filter(n => n && !/^(_start|__|wasm)/.test(n)).slice(0, 5);
      err((/Maximum call stack/.test(x.message) ? 'Stack overflow: ' : /memory access out of bounds/.test(x.message) ? 'Segmentation fault: ' : /unreachable/.test(x.message) ? 'Aborted: ' : '') + x.message + '\n' + inside.map(n => `    in ${n.replace(/^main\.wasm\./, '')}\n`).join(''));
    } else err(String(x?.message || x) + '\n');
    return true;
  }
  if (status === null) return true;
  if (status) { err(`Exit code ${status}\n`); return true; }
});
