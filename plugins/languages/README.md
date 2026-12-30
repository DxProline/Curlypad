# The plugins of Curlypad 2.1

Assembly, C and C++, C# and Visual Basic, Go, Perl, R, Shell, Tcl, Scheme and CoffeeScript. The first plugins are made by `../build.py`.

1. `npm ci` installs the runtimes with the versions of `package-lock.json`.
2. Clang and its libraries come from wasi-sdk, `sysroot.py` packs what a program needs. `yaegi/` is compiled by Go to `go.wasm`, `net/` is published by .NET 10, `refs.py` packs its reference assemblies and `rshare.py` the time zones of R.
3. `node build.mjs` bundles each worker from `src/` with its files into `out/<id>/`. The paths in `FILES` belong to the computer where the packages were made. `patches.mjs` replaces the parts of the libraries that make functions from text, the app does not allow that.
4. `python -I pack.py out ../licenses <output>` makes the packages. The same input always gives the same bytes, so the sizes and the hashes in `PluginInfo.kt` can be checked.

The programs that test them on a phone are in `app/src/androidTest/assets/languages.json`.

The files here are a part of Curlypad, GPL-3.0-or-later, except `src/wasm_exec.js` from Go (BSD-3-Clause). The runtimes have their own licenses, see `../licenses`.
