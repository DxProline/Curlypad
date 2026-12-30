serve(async ({ code }, out, err, ready) => {
  const wasm = await WebAssembly.compileStreaming(fetch(here('ruby.wasm')));
  // The runtime gives what the program writes to these two.
  console.log = s => out(s); console.warn = s => err(s);
  const { vm } = await DefaultRubyVM(wasm, { consolePrint: true });
  ready();
  const hex = Array.from(new TextEncoder().encode(code), b => b.toString(16).padStart(2, '0')).join('');
  return vm.eval(`
    $stdout.sync = $stderr.sync = true
    begin
      $0 = "main.rb"
      eval(["${hex}"].pack("H*").force_encoding("UTF-8"), TOPLEVEL_BINDING.dup, "main.rb")
      false
    rescue SystemExit => e
      !e.success?
    rescue Exception => e
      e.set_backtrace((e.backtrace || []).select { |s| s.match?(/\\Amain\\.rb:\\d/) })
      $stderr.write(e.full_message(highlight: false, order: :top).gsub(/\\e\\[[0-9;]*m/, "").sub(/\\A(eval:\\d+:)?in '[^']*full_message': /, "").chomp + "\\n")
      true
    end`).toString() === 'true';
});
