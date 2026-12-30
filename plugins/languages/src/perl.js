import { serve, here } from './common.js';
import { ZeroPerl, MemoryFileSystem } from '@6over3/zeroperl-ts';
import { MODULES } from './perl-lib.js';

serve(async ({ code, input }, out, err, ready) => {
  const files = new MemoryFileSystem({ '/': '' });
  // Without this first line Perl would call the program "(eval 2)" in its messages.
  files.addFile('/main.pl', '#line 1 "main.pl"\n' + code);
  for (const [path, text] of Object.entries(MODULES)) files.addFile(path, text);
  const show = put => { const decoder = new TextDecoder(); return data => put(typeof data === 'string' ? data : decoder.decode(data, { stream: true })); };
  const bytes = new TextEncoder().encode(input || ''); let given = false;
  const perl = await ZeroPerl.create({
    fileSystem: files, stdout: show(out), stderr: show(err), env: { HOME: '/', PATH: '/', LANG: 'C.UTF-8' }, fetch: () => fetch(here('zeroperl.wasm')),
    stdin: () => { if (given) return ''; given = true; return bytes; },
  });
  await perl.eval(`unshift @INC, '/lib'; $| = 1; $0 = 'main.pl';`);
  ready();
  const result = await perl.runFile('/main.pl');
  try { perl.flush(); } catch { /* it has ended */ }
  if (result.error) err(result.error.replace(/\n*$/, '\n'));
  else if (result.exitCode) err(`Exit code ${result.exitCode}\n`);
  return !result.success || result.exitCode !== 0;
});
