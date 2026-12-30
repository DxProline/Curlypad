serve(async ({ code }, out, err, ready) => {
  const php = new PHP(await loadPHPRuntime(loader, { locateFile: () => here('php_8_4.wasm') }));
  // Errors in plain text, in their place in the output and only once.
  const ini = '/internal/shared/php.ini';
  php.writeFile(ini, php.readFileAsText(ini).replace('html_errors = 1', 'html_errors = 0').replace('log_errors = 1', 'log_errors = 0'));
  php.mkdir('/code');
  php.writeFile('/code/main.php', code);
  // Straight to the output. The usual way gives it only at the end, so never for a program that has to be stopped.
  const runtime = php[Object.getOwnPropertySymbols(php).find(one => php[one]?.ccall)];
  for (const [name, put] of [['onStdout', out], ['onStderr', err]]) {
    const text = new TextDecoder();
    Object.defineProperty(runtime, name, { get: () => bytes => put(text.decode(bytes, { stream: true })), set: () => { } });
  }
  ready();
  let answer;
  try { answer = await php.run({ scriptPath: '/code/main.php' }); }
  catch (x) { if (!x.response) throw x; answer = x.response; }
  return answer.exitCode !== 0;
});
