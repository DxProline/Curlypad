import { serve, here } from './common.js';
import './wasm_exec.js';

serve(async ({ code, input }, out, err, ready) => {
  const show = put => { const decoder = new TextDecoder(); return bytes => put(decoder.decode(bytes, { stream: true })); };
  // The standard library reads and writes through these calls, as in Node.
  const bytes = new TextEncoder().encode(input || ''), streams = [null, show(out), show(err)]; let at = 0;
  fs.read = (fd, buffer, offset, length, position, done) => {
    if (fd) return done(Object.assign(new Error('bad file'), { code: 'EBADF' }));
    const part = bytes.subarray(at, at + length); buffer.set(part, offset); at += part.length; done(null, part.length);
  };
  fs.writeSync = (fd, buffer) => { streams[fd]?.(buffer); return buffer.length; };
  const go = new Go();
  const { instance } = await WebAssembly.instantiateStreaming(fetch(here('go.wasm')), go.importObject);
  let failed = false, exit = 0;
  go.exit = code => { exit = code; };
  Object.assign(globalThis, { __goCode: code, __goReady: ready });
  await go.run(instance);
  return failed || exit !== 0;
});
