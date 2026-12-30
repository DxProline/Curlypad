// A small static linker: one ELF64 object from NASM becomes one Linux x86-64 program for the emulator.
// The program is data for the emulator, the processor of the phone never runs it.
const BASE = 0x400000n, PAGE = 0x1000;
const up = (n, by) => Math.ceil(n / by) * by;
export function link(object) {
  const view = new DataView(object.buffer, object.byteOffset, object.byteLength), u16 = a => view.getUint16(a, true), u32 = a => view.getUint32(a, true), u64 = a => Number(view.getBigUint64(a, true));
  const string = (table, at) => { let end = table + at; while (object[end]) end++; return new TextDecoder().decode(object.subarray(table + at, end)); };
  const start = u64(40), count = u16(60), names = u16(62), sections = [];
  for (let i = 0; i < count; i++) {
    const h = start + i * 64;
    sections.push({ nameAt: u32(h), type: u32(h + 4), flags: u64(h + 8), offset: u64(h + 24), size: u64(h + 32), link: u32(h + 40), info: u32(h + 44), align: u64(h + 48) || 1 });
  }
  for (const one of sections) one.name = string(sections[names].offset, one.nameAt);
  // Segments: code, constants, data, empty data. Each begins on its own page.
  const kind = s => s.flags & 4 ? (s.flags & 1 ? 2 : 0) : s.flags & 1 ? (s.type === 8 ? 3 : 2) : 1;
  const segments = [[], [], [], []];
  for (const s of sections) if (s.flags & 2) { segments[kind(s)].push(s); s.code = !!(s.flags & 4); }
  let at = PAGE; const loads = [];
  const place = (list, flags, from) => {
    const load = { flags, start: from };
    for (const s of list) { at = up(at, s.align); s.at = at; at += s.size; if (s.type !== 8) load.file = at; }
    load.end = at; loads.push(load);
  };
  if (segments[0].length) place(segments[0], 5, at);
  at = up(at, PAGE);
  if (segments[1].length) place(segments[1], 4, at);
  at = up(at, PAGE);
  if (segments[2].length || segments[3].length) place([...segments[2], ...segments[3]], segments[2].some(s => s.code) ? 7 : 6, at);
  const length = Math.max(PAGE, ...loads.map(l => l.file || l.start)), image = new Uint8Array(length), out = new DataView(image.buffer);
  for (const s of sections) if (s.at !== undefined && s.type !== 8) image.set(object.subarray(s.offset, s.offset + s.size), s.at);
  const table = sections.find(s => s.type === 2), strings = sections[table.link].offset, symbols = [], problems = [];
  let entry;
  for (let i = 0; i < table.size / 24; i++) {
    const a = table.offset + i * 24, section = u16(a + 6), name = string(strings, u32(a)), value = view.getBigUint64(a + 8, true);
    const symbol = { name, weak: object[a + 4] >> 4 === 2 };
    if (section === 0xfff1) symbol.value = value;
    else if (section === 0xfff2) problems.push(`common symbol '${name}' is not supported, use section .bss`);
    else if (section && sections[section].at !== undefined) symbol.value = BASE + BigInt(sections[section].at) + value;
    else if (symbol.weak) symbol.value = 0n;
    symbols.push(symbol);
    if (name === '_start' && symbol.value !== undefined) entry = symbol.value;
  }
  const missing = new Set();
  for (const r of sections) if (r.type === 4 && sections[r.info].at !== undefined) {
    const target = sections[r.info];
    for (let a = r.offset; a < r.offset + r.size; a += 24) {
      const place = target.at + u64(a), type = u32(a + 8), symbol = symbols[u32(a + 12)], add = view.getBigInt64(a + 16, true);
      if (symbol.value === undefined) { missing.add(symbol.name); continue; }
      const value = symbol.value + add, near = value - (BASE + BigInt(place));
      const fit = (v, bits, signed) => signed ? BigInt.asIntN(bits, v) === v : BigInt.asUintN(bits, v) === v;
      const no = () => problems.push(`address of '${symbol.name || target.name}' does not fit into the instruction (use lea reg, [rel name] or a 64 bit register)`);
      switch (type) {
        case 1: out.setBigUint64(place, BigInt.asUintN(64, value), true); break;
        case 24: out.setBigInt64(place, near, true); break;
        case 2: case 4: fit(near, 32, true) ? out.setInt32(place, Number(near), true) : no(); break;
        case 10: fit(value, 32, false) ? out.setUint32(place, Number(value), true) : no(); break;
        case 11: fit(value, 32, true) ? out.setInt32(place, Number(value), true) : no(); break;
        case 12: fit(value, 16, false) ? out.setUint16(place, Number(value), true) : no(); break;
        case 13: fit(near, 16, true) ? out.setInt16(place, Number(near), true) : no(); break;
        case 14: fit(value, 8, false) ? out.setUint8(place, Number(value)) : no(); break;
        case 15: fit(near, 8, true) ? out.setInt8(place, Number(near)) : no(); break;
        default: problems.push(`relocation ${type} of '${symbol.name}' is not supported`);
      }
    }
  }
  for (const name of missing) problems.push(`undefined symbol '${name}'. There is no C library here, only Linux system calls`);
  if (entry === undefined) problems.push(`no entry point: add 'global _start' and the label '_start:'`);
  if (problems.length) return { problems: [...new Set(problems)] };
  image.set([0x7f, 0x45, 0x4c, 0x46, 2, 1, 1]);
  out.setUint16(16, 2, true); out.setUint16(18, 62, true); out.setUint32(20, 1, true); out.setBigUint64(24, entry, true); out.setBigUint64(32, 64n, true);
  out.setUint16(52, 64, true); out.setUint16(54, 56, true); out.setUint16(56, loads.length, true); out.setUint16(58, 64, true);
  loads.forEach((l, i) => {
    const h = 64 + i * 56, big = (a, v) => out.setBigUint64(h + a, BigInt(v), true);
    out.setUint32(h, 1, true); out.setUint32(h + 4, l.flags, true); big(8, l.start); big(16, BASE + BigInt(l.start)); big(24, BASE + BigInt(l.start));
    big(32, (l.file || l.start) - l.start); big(40, l.end - l.start); big(48, PAGE);
  });
  return { image, places: Object.fromEntries(sections.filter(s => s.at !== undefined).map(s => [s.name, [BASE + BigInt(s.at), s.size]])) };
}
