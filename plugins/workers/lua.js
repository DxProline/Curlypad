serve(async ({ code }, out, err, ready) => {
  const lua = await new LuaFactory(here('glue.wasm')).createEngine();
  lua.global.set('__out', s => { out(s); }); lua.global.set('__err', s => { err(s); }); lua.global.set('__code', code);
  ready();
  const good = await lua.doString(`
    local out, err, code = __out, __err, __code
    __out, __err, __code = nil, nil, nil
    print = function(...)
      local all = table.pack(...)
      for i = 1, all.n do all[i] = tostring(all[i]) end
      out(table.concat(all, "\\t") .. "\\n")
    end
    local function file(put)
      local one = {}
      function one:write(...)
        for i = 1, select("#", ...) do put(tostring((select(i, ...)))) end
        return self
      end
      function one:flush() return self end
      function one:setvbuf() return true end
      function one:close() end
      return one
    end
    io.stdout, io.stderr = file(out), file(err)
    io.write = function(...) return io.stdout:write(...) end
    local stop = {}
    os.exit = function(code) stop.good = code == nil or code == true or code == 0 error(stop, 0) end
    local run, wrong = load(code, "=main.lua")
    if not run then err(wrong .. "\\n") return false end
    local done, problem = xpcall(run, function(e) return e == stop and stop or debug.traceback(tostring(e), 2) end)
    if problem == stop then return stop.good end
    if not done then err(problem .. "\\n") end
    return done`);
  return !good;
});
