// Every run has a new empty database in memory.
serve(async ({ code }, out, err, ready) => {
  const sqlite = await init({ locateFile: name => here(name), print: s => out(s + '\n'), printErr: s => err(s + '\n') });
  const c = sqlite.capi, w = sqlite.wasm, db = new sqlite.oo1.DB(':memory:');
  ready();
  const stack = w.scopedAllocPush();
  try {
    const begin = w.scopedAllocCString(code), end = begin + w.cstrlen(begin);
    const statement = w.scopedAllocPtr(), rest = w.scopedAllocPtr();
    const line = at => { let n = 1; for (let i = begin; i < at; i++) if (w.peek8(i) === 10) n++; return n; };
    const fail = at => { err('Error on line ' + line(at) + ': ' + c.sqlite3_errmsg(db.pointer) + '\n'); return true; };
    // The start of a statement without the spaces and lines before it.
    const start = at => { while (at < end && [9, 10, 13, 32].includes(w.peek8(at))) at++; return at; };
    let at = begin, tables = 0;
    while (at < end) {
      if (c.sqlite3_prepare_v3(db.pointer, at, -1, 0, statement, rest)) {
        const inside = c.sqlite3_error_offset(db.pointer);
        return fail(inside >= 0 ? at + inside : start(at));
      }
      const one = w.peekPtr(statement), from = start(at);
      at = w.peekPtr(rest);
      if (!one) continue;
      const columns = Array.from({ length: c.sqlite3_column_count(one) }, (_, i) => i);
      if (columns.length) out((tables++ ? '\n' : '') + columns.map(i => c.sqlite3_column_name(one, i)).join(' | ') + '\n');
      let step;
      while ((step = c.sqlite3_step(one)) === c.SQLITE_ROW) out(columns.map(i => c.sqlite3_column_text(one, i) ?? 'NULL').join(' | ') + '\n');
      if (step !== c.SQLITE_DONE) return fail(from);
      c.sqlite3_finalize(one);
    }
  } finally { w.scopedAllocPop(stack); }
});
