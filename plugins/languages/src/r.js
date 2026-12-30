import { serve, here } from './common.js';

serve(async ({ code, input }, out, err, ready) => {
  const bytes = new TextEncoder().encode(input || ''); let at = 0, status = 0;
  const show = put => { let line = [], decoder = new TextDecoder(); const flush = () => { if (line.length) put(decoder.decode(Uint8Array.from(line), { stream: true })); line = []; }; return { add: c => { if (c === null) return flush(); line.push(c & 255); if (c === 10 || line.length > 4000) flush(); }, flush }; };
  // At its end R tries to delete its temporary folder with a command of a system, which is not here. That warning helps nobody.
  let held = '';
  const quiet = text => {
    if (/^\s*system call failed: Function not implemented\s*$/.test(text)) { held = ''; return; }
    if (/^Warning message:\n$/.test(text) || (held && /^In \.Internal\(quit/.test(text))) { held += text; return; }
    err(held + text); held = '';
  };
  const good = show(out), bad = show(quiet);
  let started, broke; const start = new Promise((yes, no) => { started = yes; broke = no; });
  const Module = globalThis.Module = {
    noInitialRun: true, noExitRuntime: false, noImageDecoding: true, noAudioDecoding: true, noWasmDecoding: true, webr: { UnwindProtectException: class extends Error {}, canvas: {}, readConsole: () => 0, resolveInit() {}, handleEvents() {}, evalJs() { return 0; } },
    // The two libraries for matrices are WebAssembly too, the package only names them so.
    locateFile: name => here(name.replace(/^.*\//, '').replace(/\.so$/, '.wasm')),
    preRun: [() => {
      const { FS, ENV } = Module;
      FS.init(() => at < bytes.length ? bytes[at++] : null, c => good.add(c), c => bad.add(c));
      FS.mkdirTree('/home/user'); FS.chdir('/home/user'); FS.writeFile('/home/user/main.R', code.replace(/\r\n?/g, '\n').replace(/\n*$/, '\n'));
      FS.writeFile('/home/user/.Rprofile', 'options(device = function(...) stop("Curlypad has no window for plots.", call. = FALSE))\n');
      const size = new DataView(zones).getUint32(0, true);
      for (const [path, from, length] of JSON.parse(new TextDecoder().decode(new Uint8Array(zones, 4, size)))) { FS.mkdirTree(path.replace(/\/[^/]*$/, '')); FS.writeFile(path, new Uint8Array(zones, 4 + size + from, length)); }
      Object.assign(ENV, { HOME: '/home/user', R_HOME: '/usr/lib/R', TZ: Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC', LANG: 'en_US.UTF-8', R_ENABLE_JIT: '0' });
    }],
    onRuntimeInitialized: () => started(), onAbort: what => broke(new Error(String(what))), quit: code => { status = code; throw { exit: code }; },
  };
  const zones = await fetch(here('zones.data')).then(r => r.arrayBuffer());
  await import(here('R.js'));
  await start;
  ready();
  try {
    const list = ['R', '--no-save', '--no-restore', '--no-readline', '--no-echo', '--quiet', '--file=main.R'], p = Module._malloc(4 * (list.length + 1));
    list.forEach((text, i) => Module.setValue(p + 4 * i, Module.allocateUTF8 ? Module.allocateUTF8(text) : Module.stringToNewUTF8(text), '*'));
    Module._Rf_initialize_R(list.length, p);
    Module._setup_Rmainloop();
    Module._run_Rmainloop();
  } catch (x) {
    if (x?.exit === undefined && x?.name !== 'ExitStatus') { good.flush(); bad.flush(); err(String(x?.message || x) + '\n'); return true; }
    status = x.status ?? x.exit;
  }
  good.flush(); bad.flush();
  return status !== 0;
});
