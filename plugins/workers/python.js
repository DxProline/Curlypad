serve(async ({ code, input = '' }, out, err, ready) => {
  const { loadPyodide } = await import(here('pyodide.mjs'));
  const python = await loadPyodide({ indexURL: here('.') });
  const writer = put => { const text = new TextDecoder(); return { write: bytes => { put(text.decode(bytes, { stream: true })); return bytes.length; } }; };
  python.setStdout(writer(out)); python.setStderr(writer(err));
  const lines = input ? input.replace(/\r\n?/g, '\n').replace(/\n$/, '').split('\n') : [];
  python.setStdin({ stdin: () => lines.length ? lines.shift() : null });
  ready();
  const flush = () => python.runPython('import sys; sys.stdout.flush(); sys.stderr.flush()');
  try { await python.runPythonAsync(code, { filename: 'main.py' }); flush(); }
  catch (x) {
    try { flush(); } catch { }
    if (x.type === 'SystemExit') {
      const why = String(x.message).match(/SystemExit: ([^]*?)\s*$/)?.[1] ?? '0';
      if (!/^(-?\d+|None|True|False)$/.test(why)) err(why + '\n');
      return !/^(0|None|False)$/.test(why);
    }
    // The lines of the interpreter itself would only confuse.
    const all = String(x.message).replace(/\nThe module '[^]*$/, '\nOnly the standard library comes with the plugin.\n'), at = all.indexOf('  File "main.py"');
    err(at > 0 && all.startsWith('Traceback') ? all.slice(0, all.indexOf('\n') + 1) + all.slice(at) : all);
    return true;
  }
});
