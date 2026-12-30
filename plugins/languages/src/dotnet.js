import { serve, here } from './common.js';

serve(async ({ code, language, input }, out, err, ready) => {
  self.dotnetSidecar = true; // .NET runs whole in this worker
  globalThis.curlypadPut = (kind, text) => { if (kind === 2) ready(); else (kind ? err : out)(text); };
  const { dotnet } = await import(here('_framework/dotnet.js'));
  let status = null, left; const exited = new Promise(done => { left = done; }); // Environment.Exit ends .NET, not the call of Run
  const [runtime, references] = await Promise.all([
    dotnet.withConfig({ debugLevel: 1 }).withModuleConfig({ onExit: code => { status = code; left(code); }, print: text => out(text + '\n'), printErr: text => err(text + '\n') }).create(),
    fetch(here('refs.data')).then(r => r.arrayBuffer()),
  ]);
  const { Runner } = await runtime.getAssemblyExports(runtime.getConfig().mainAssemblyName);
  try { status = await Promise.race([Runner.Run(code, language, input || '', new Uint8Array(references)), exited.then(code => { if (code) err(`Exit code ${code}\n`); return code; })]); }
  catch (x) {
    if (status === null && typeof x?.status !== 'number') { err(String(x?.message || x) + '\n'); return true; }
    status = x?.status ?? status;
    if (status) err(`Exit code ${status}\n`);
  }
  return status !== 0;
});
