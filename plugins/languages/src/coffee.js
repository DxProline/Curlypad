import { serve } from './common.js';
import CoffeeScript from 'coffeescript/lib/coffeescript-browser-compiler-modern/coffeescript.js';
import { runScript } from './quick.js';

serve(async ({ code }, out, err, ready) => {
  let made;
  try { made = CoffeeScript.compile(code, { bare: true, sourceMap: true, filename: 'main.coffee' }); }
  catch (x) { err(`main.coffee:${x.location ? x.location.first_line + 1 + ':' + (x.location.first_column + 1) : 1}: error: ${x.message}\n`); return true; }
  const back = text => text.replace(/main\.js:(\d+)(?::(\d+))?/g, (all, line, column) => {
    const from = made.sourceMap.sourceLocation([line - 1, (column || 1) - 1]) || made.sourceMap.lines?.[line - 1]?.columns.find(Boolean) && [made.sourceMap.lines[line - 1].columns.find(Boolean).sourceLine, 0];
    return from ? `main.coffee:${from[0] + 1}` : all;
  });
  return runScript(made.js, 'main.js', out, err, ready, undefined, back);
});
