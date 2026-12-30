# Licenses of the plugin packages

Each package carries the license texts from its folder here and names its source code in `plugin.json`.

| Package | Runtime | Language |
|---|---|---|
| js | quickjs-emscripten 0.32 (MIT), sucrase 3.35 (MIT), ts-interface-checker (Apache-2.0) | QuickJS (MIT) |
| sql | @sqlite.org/sqlite-wasm 3.55 (Apache-2.0) | SQLite (public domain) |
| lua | wasmoon 1.16 (MIT) | Lua 5.4 (MIT) |
| python | pyodide 314.0.8 (MPL-2.0), [source](https://github.com/pyodide/pyodide/tree/f37a18559ae11c5f371beb1c9462a13a663fc461) | CPython 3.14 (PSF) |
| ruby | ruby.wasm 2.11 (MIT) | Ruby 3.4 (BSD-2-Clause) with OpenSSL 3 (Apache-2.0) |
| php, not published | @php-wasm 3.1.73 (GPL-2.0-or-later), [source](https://github.com/WordPress/wordpress-playground/tree/f608811275c6af9581a722069b05c0bfe49a7ff0) | PHP 8.4 (PHP License) |

The workers in `plugins/workers` and the script `plugins/build.py` are part of Curlypad, GPL-3.0-or-later.
