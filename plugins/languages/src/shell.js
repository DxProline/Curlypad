import { serve } from './common.js';
import { Bash } from 'just-bash/browser';

serve(async ({ code, input }, out, err, ready) => {
  const none = Number.MAX_SAFE_INTEGER;
  const bash = new Bash({ cwd: '/home/user', env: { HOME: '/home/user', LANG: 'C.UTF-8' }, executionLimits: { maxCommandCount: none, maxLoopIterations: none } });
  ready();
  const result = await bash.exec(code, { stdin: input || '', rawScript: true });
  out(result.stdout); err(result.stderr);
  if (result.exitCode) err(`Exit code ${result.exitCode}\n`);
  return result.exitCode !== 0;
});
