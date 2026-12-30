serve(async ({ code, language }, out, err, ready) => {
  if (language === 'typescript') try { code = transform(code, { transforms: ['typescript'] }).code; }
  catch (x) { err(String(x.message).replace(/^Error transforming [^:]*: /, '').replace(/ \((\d+):(\d+)\)$/, '\n    at main.ts:$1:$2') + '\n'); return true; }
  const module = await newQuickJSWASMModuleFromVariant(newVariant(variant, { wasmLocation: here('emscripten-module.wasm') }));
  const vm = module.newContext(), runtime = vm.runtime;
  runtime.setMemoryLimit(256 * 1024 * 1024);
  const text = handle => {
    const value = vm.dump(handle);
    if (value && typeof value === 'object') {
      if (value.stack !== undefined && value.message !== undefined) return value.name + ': ' + value.message;
      return JSON.stringify(value, (k, v) => typeof v === 'bigint' ? v + 'n' : v);
    }
    return String(value);
  };
  const global = (name, use) => vm.newFunction(name, use).consume(f => vm.setProp(vm.global, name, f));
  const console = vm.newObject();
  for (const [name, put] of [['log', out], ['info', out], ['debug', out], ['warn', err], ['error', err]])
    vm.newFunction(name, (...all) => { put(all.map(text).join(' ') + '\n'); }).consume(f => vm.setProp(console, name, f));
  vm.setProp(vm.global, 'console', console);
  const timers = new Map(); let next = 1;
  const timer = every => (call, wait, ...more) => {
    const ms = Math.max(0, wait ? Number(vm.dump(wait)) || 0 : 0);
    timers.set(next, { call: call.dup(), more: more.map(one => one.dup()), due: performance.now() + ms, every: every ? Math.max(1, ms) : 0 });
    return vm.newNumber(next++);
  };
  const clear = id => { if (id) timers.delete(vm.dump(id)); };
  global('setTimeout', timer(false)); global('setInterval', timer(true)); global('clearTimeout', clear); global('clearInterval', clear);
  const problem = handle => {
    const e = vm.dump(handle);
    if (!e || typeof e !== 'object') return 'Uncaught ' + String(e) + '\n';
    return e.name + ': ' + e.message + '\n' + (e.stack || '');
  };
  const jobs = () => { const done = runtime.executePendingJobs(); if (done.error) throw new Error(problem(done.error)); };
  ready();
  const result = vm.evalCode(code, language === 'typescript' ? 'main.ts' : 'main.js');
  if (result.error) { err(problem(result.error)); return true; }
  const rejected = () => {
    if (vm.typeof(result.value) !== 'object') return null;
    const state = vm.getPromiseState(result.value);
    return state.type === 'rejected' ? state.error : null;
  };
  jobs();
  while (timers.size && !rejected()) {
    const [id, one] = [...timers].reduce((a, b) => b[1].due < a[1].due ? b : a);
    const rest = one.due - performance.now();
    if (rest > 0) await new Promise(r => setTimeout(r, rest));
    if (one.every) one.due = performance.now() + one.every; else timers.delete(id);
    const answer = vm.callFunction(one.call, vm.undefined, ...one.more);
    if (answer.error) { err(problem(answer.error)); return true; }
    jobs();
  }
  const lost = rejected();
  if (lost) { err(problem(lost)); return true; }
});
