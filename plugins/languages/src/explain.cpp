// Curlypad: says which C++ exception nobody caught, as other systems do. Compiled into the sysroot of the plugin.
#include <cxxabi.h>
#include <cstdio>
#include <cstdlib>
#include <exception>
#include <typeinfo>
extern "C" void __curlypad_explain(void *thrown) {
  std::fflush(stdout);
  abi::__cxa_begin_catch(thrown);
  const std::type_info *type = abi::__cxa_current_exception_type();
  int status = 1;
  char *name = type ? abi::__cxa_demangle(type->name(), nullptr, nullptr, &status) : nullptr;
  std::fprintf(stderr, "terminate called after throwing an instance of '%s'\n", status == 0 ? name : type ? type->name() : "unknown");
  try { throw; }
  catch (const std::exception &e) { std::fprintf(stderr, "  what():  %s\n", e.what()); }
  catch (...) {}
  std::fflush(stderr);
}
