import { serve } from './common.js';
import { Bash } from 'just-bash/browser';

serve(async ({ code, input }, out, err, ready) => {
  const none = Number.MAX_SAFE_INTEGER;
  const bash = new Bash({ cwd: '/home/user', env: { HOME: '/home/user', LANG: 'C.UTF-8' }, executionLimits: { maxCommandCount: none, maxLoopIterations: none } });
  // The output comes command by command. Many small pieces go together, and the last ones go out also while the script sleeps.
  let held = [], last = 0, timer = 0, state;
  const flush = () => { clearTimeout(timer); timer = 0; last = performance.now(); for (const [put, text] of held) put(text); held = []; };
  const hold = (put, text) => { if (!text) return; if (held.length && held[held.length - 1][0] === put) held[held.length - 1][1] += text; else held.push([put, text]); };
  // The errors of the shell itself tell their line, the way bash does.
  const named = text => text.replace(/^bash: syntax error: Parse error at (\d+):\d+: /, 'main.sh: line $1: syntax error: ').replace(/^bash: /gm, state?.currentLine && !state.sourceDepth ? `main.sh: line ${state.currentLine}: ` : 'main.sh: ');
  const live = (good, bad, now) => { state = now; hold(out, good); hold(err, named(bad)); if (!held.length) return; if (performance.now() - last > 60) flush(); else timer ||= setTimeout(flush, 60); };
  ready();
  const result = await bash.exec(code, { stdin: input || '', rawScript: true, live });
  hold(out, result.stdout); hold(err, named(result.stderr)); flush();
  if (result.exitCode) err(`Exit code ${result.exitCode}\n`);
  return result.exitCode !== 0;
});
