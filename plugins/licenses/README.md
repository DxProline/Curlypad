# Licenses of the plugin packages

Each package carries the license texts from its folder here and names its source code in `plugin.json`.

| Package | Runtime | Language |
|---|---|---|
| js | quickjs-emscripten 0.32 (MIT), sucrase 3.35 (MIT), ts-interface-checker (Apache-2.0) | QuickJS (MIT) |
| sql | @sqlite.org/sqlite-wasm 3.55 (Apache-2.0) | SQLite (public domain) |
| lua | wasmoon 1.16 (MIT) | Lua 5.4 (MIT) |
| python | pyodide 314.0.8 (MPL-2.0), [source](https://github.com/pyodide/pyodide/tree/f37a18559ae11c5f371beb1c9462a13a663fc461) | CPython 3.14 (PSF) |
| ruby | ruby.wasm 2.11 (MIT) | Ruby 3.4 (BSD-2-Clause) with OpenSSL 3 (Apache-2.0) |
| asm | @specy/x86 7 with the Blink emulator (ISC), @specy/mips and @specy/risc-v 4 (MIT, TeaVM Apache-2.0) | NASM (BSD-2-Clause), MARS and RARS (MIT) |
| c | Clang and LLD 22, libc++ (Apache-2.0 with LLVM exception), browser_wasi_shim (MIT) | wasi-libc and musl (MIT) |
| dotnet | .NET 10 (MIT) | Roslyn 5 (MIT) |
| go | Yaegi 0.16.3 (Apache-2.0) | Go (BSD-3-Clause) |
| perl | zeroperl (Apache-2.0, MIT) | Perl 5.42 (Artistic or GPL), the sources are next to the package in the release |
| r | webR 0.6.1 (GPL-3.0 and more permissive ones) | R (GPL-2.0 or GPL-3.0), the sources are next to the package in the release |
| shell | just-bash 3 (Apache-2.0) and its libraries | its own |
| tcl | ztcl (BSD-2-Clause) and parts of Tcl | its own |
| scheme | BiwaScheme 0.8 (MIT) | its own |
| coffee | quickjs-emscripten 0.32 (MIT) | CoffeeScript 2 (MIT) |
| php, not published | @php-wasm 3.1.73 (GPL-2.0-or-later), [source](https://github.com/WordPress/wordpress-playground/tree/f608811275c6af9581a722069b05c0bfe49a7ff0) | PHP 8.4 (PHP License) |

The workers in `plugins/workers` and `plugins/languages` and the scripts that make the packages are part of Curlypad, GPL-3.0-or-later.
