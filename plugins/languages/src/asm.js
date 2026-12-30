import { serve, here } from './common.js';
import { link } from './asm-link.js';
import createNasm from '../node_modules/@specy/x86/dist/wasm/nasm.mjs';
import { createX86Emulator, END_OF_INPUT } from '@specy/x86';

// Which processor: the first lines can say it (; arch: mips), otherwise the registers and calls tell.
function processor(code) {
  const said = /^[ \t]*[;#][ \t]*arch(?:itecture)?[ \t]*[:=][ \t]*([\w-]+)/im.exec(code)?.[1].toLowerCase();
  if (said) return /mips/.test(said) ? 'mips' : /risc|rv/.test(said) ? 'riscv' : /x86|amd64|nasm|x64/.test(said) ? 'x86' : said;
  const plain = code.replace(/"[^"\n]*"|'[^'\n]*'/g, '').replace(/[;#].*/g, '');
  if (/\$(?:zero|[vatsk]\d|ra|sp|gp|fp)\b/.test(plain)) return 'mips';
  if (/^[ \t]*(?:\w+:[ \t]*)?(?:ecall|(?:li|la|mv|addi|lw|sw|ld|sd)[ \t]+(?:[ast]\d+|ra|sp)\b)/m.test(plain)) return 'riscv';
  return 'x86';
}

// Programs from 32 bit lessons: the old call int 0x80 with the numbers of 32 bit Linux.
const OLD = `
section .text
__curlypad_int80:
  push rcx
  push r11
  push rdi
  push rsi
  push rdx
  mov edi, ebx
  mov esi, ecx
  mov edx, edx
  cmp eax, 4
  je .write
  cmp eax, 3
  je .read
  cmp eax, 1
  je .exit
  mov rax, -38
  jmp .back
.write:
  mov eax, 1
  jmp .go
.read:
  xor eax, eax
  jmp .go
.exit:
  mov eax, 60
.go:
  syscall
.back:
  pop rdx
  pop rsi
  pop rdi
  pop r11
  pop rcx
  ret
`;

async function x86(code, input, out, err, ready) {
  const old = /^([^;"'\n]*?)\bint([ \t]+)(?:0x80|80h|0h80|\$80|128)\b/gim;
  let source = code.replace(/\r\n?/g, '\n');
  if (old.test(source)) source = source.replace(old, '$1call$2__curlypad_int80') + OLD;
  if (!/^[ \t]*_start[ \t]*:?/m.test(source) && /^[ \t]*main[ \t]*:/m.test(source)) source += '\nsection .text\nglobal _start\n_start:\n  call main\n  mov edi, eax\n  mov eax, 60\n  syscall\n';
  const said = [];
  const wasm = await WebAssembly.compileStreaming(fetch(here('nasm.wasm')));
  const nasm = await createNasm({
    noInitialRun: true, print: line => said.push(line), printErr: line => said.push(line),
    instantiateWasm: (imports, done) => { WebAssembly.instantiate(wasm, imports).then(i => done(i, wasm)); return {}; },
  });
  nasm.FS.writeFile('/main.asm', source + '\n');
  const status = nasm.callMain(['-f', 'elf64', '-O1', '-l', '/main.lst', '-o', '/main.o', '/main.asm']);
  for (const line of said) err(line.replace(/^\/?main\.asm:/, 'main.asm:') + '\n');
  if (status || !nasm.FS.analyzePath('/main.o').exists) return true;
  const linked = link(nasm.FS.readFile('/main.o').slice());
  if (linked.problems) { for (const one of linked.problems) err('ld: ' + one + '\n'); return true; }

  const emulator = await createX86Emulator({ mode: { id: 'none', displayName: '', description: '', binaries: {} } });
  const text = [out, err].map(put => { const decoder = new TextDecoder(); return bytes => put(decoder.decode(bytes, { stream: true })); });
  emulator.on('stdout', text[0]); emulator.on('stderr', text[1]);
  emulator.on('unimplementedSyscall', ({ number, name }) => err(`System call ${number}${name ? ' (' + name + ')' : ''} is not available here.\n`));
  await emulator.loadExecutable(linked.image, { argv0: 'main' });
  emulator.initialize(0);
  ready();
  let given = false, stop;
  for (;;) {
    await emulator.run();
    stop = emulator.stopReason ?? emulator.getStopReason?.();
    if (emulator.hasTerminated() || (stop && stop.kind !== 'input')) break;
    if (!given && input) emulator.provideInput(input); else emulator.provideInput(END_OF_INPUT);
    given = true;
  }
  if (stop?.kind === 'exit') { if (stop.exitCode) err(`Exit code ${stop.exitCode}\n`); return stop.exitCode !== 0; }
  const [begin, size] = linked.places['.text'] || [0n, 0], where = stop?.address ?? emulator.getPc();
  let line = 0;
  if (where >= begin && where < begin + BigInt(size)) {
    let section = '.text';
    for (const row of nasm.FS.readFile('/main.lst', { encoding: 'utf8' }).split('\n')) {
      const cut = /^ *(\d+) (?:([0-9A-F]{8}) )?/.exec(row), named = /\bsection[ \t]+(\.\w+)/i.exec(row);
      if (named) section = named[1];
      if (cut?.[2] && section === '.text' && parseInt(cut[2], 16) <= Number(where - begin)) line = +cut[1];
    }
  }
  const lines = code.split('\n').length;
  err(`${stop?.signal ? stop.signal.description + ' (' + stop.signal.name + ')' : stop?.details || 'The program stopped.'}\n${line && line <= lines ? `    at main.asm:${line}\n` : ''}`);
  return true;
}

// MIPS (MARS) and RISC-V (RARS): the simulators have the same shape. Each is loaded only when it is needed.
async function simulator(kind, code, input, out, err, ready) {
  const module = await import(here(kind + '.js'));
  const bytes = new TextEncoder().encode(input); let at = 0;
  const line = () => {
    if (at >= bytes.length) throw new Error('The program wants more input than it got.');
    let end = bytes.indexOf(10, at); if (end < 0) end = bytes.length;
    const text = new TextDecoder().decode(bytes.subarray(at, end)); at = end + 1; return text;
  };
  const machine = module.make({ 'main.asm': code }, 'main.asm');
  const result = machine.assemble();
  const said = result.errors.filter(e => result.hasErrors ? !e.isWarning : true);
  for (const e of said) err(`main.asm:${e.sourceLine}: ${e.isWarning ? 'warning' : 'error'}: ${e.message}\n`);
  if (result.hasErrors) return true;
  const text = new TextDecoder();
  const handlers = {
    printString: out, printChar: out, printInt: v => out(v), printFloat: out, printDouble: out,
    readInt: line, readFloat: line, readDouble: line, readString: line,
    readChar: () => { if (at >= bytes.length) throw new Error('The program wants more input than it got.'); return String.fromCharCode(bytes[at++]); },
    stdOut: b => out(text.decode(Uint8Array.from(b, x => x & 255), { stream: true })), stdErr: b => err(new TextDecoder().decode(Uint8Array.from(b, x => x & 255))),
    stdIn: n => { const part = [...bytes.subarray(at, at + n)]; at += part.length; return [part.length, part]; },
    outputDialog: (...all) => out(all[0] + '\n'), sleep: ms => new Promise(r => setTimeout(r, ms)), log: err,
  };
  for (const [name, call] of Object.entries(handlers)) try { machine.registerHandler(name, call); } catch { /* the other simulator has no such call */ }
  machine.initialize(true);
  ready();
  try {
    while (!machine.terminated) await machine.simulateWithLimit(5000000);
  } catch (x) {
    err(String(x?.message || x).trim() + '\n');
    let at = 0; try { at = machine.getStatementAtAddress(machine.programCounter - 4)?.sourceLine; } catch { /* outside of the program */ }
    if (at && !/line \d+/.test(String(x?.message))) err(`    at main.asm:${at}\n`);
    return true;
  }
  if (machine.exitCode) { err(`Exit code ${machine.exitCode}\n`); return true; }
}

serve(async ({ code, input }, out, err, ready) => {
  const kind = processor(code);
  if (kind === 'x86') return x86(code, input || '', out, err, ready);
  if (kind === 'mips' || kind === 'riscv') return simulator(kind, code, input || '', out, err, ready);
  err(`Unknown processor '${kind}'. This plugin knows x86-64, mips and risc-v.\n`);
  return true;
});
