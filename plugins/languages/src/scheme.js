import { serve } from './common.js';
import './window.js';
import BiwaScheme from 'biwascheme/release/biwascheme.mjs';

serve(async ({ code, input }, out, err, ready) => {
  const lines = (input || '').split('\n');
  const port = put => new BiwaScheme.Port.CustomOutput(put);
  BiwaScheme.Port.current_output = port(out); BiwaScheme.Port.current_error = port(err);
  BiwaScheme.Port.current_input = new BiwaScheme.Port.StringInput(input || '');
  let failed = false;
  const machine = new BiwaScheme.Interpreter(x => { failed = true; err('Error: ' + (x?.message || String(x)) + '\n'); });
  ready();
  await new Promise(done => { machine.evaluate(code, done); if (failed) done(); });
  return failed;
});
