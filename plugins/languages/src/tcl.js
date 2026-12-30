import { serve, here } from './common.js';
import { Interp, tclList } from '@beetlebug/ztcl';

const word = text => '{' + text + '}';

serve(async ({ code, input }, out, err, ready) => {
  const module = await WebAssembly.compileStreaming(fetch(here('ztcl.wasm')));
  const tcl = await Interp.create(module, { tcl: '9.1', onOutput: out });
  // This build has no standard input, so gets reads the text that the app gives.
  const list = tclList((input || '').replace(/\n$/, '').split('\n'));
  tcl.eval(`namespace eval ::curlypad { variable lines ${input ? '[list {*}' + word(list) + ']' : '{}'} }
proc gets {channel args} {
  if {$channel ne "stdin"} { error "can not find channel named \\"$channel\\"" }
  set end [expr {[llength $::curlypad::lines] == 0}]
  set line [lindex $::curlypad::lines 0]; set ::curlypad::lines [lrange $::curlypad::lines 1 end]
  if {[llength $args]} { upvar 1 [lindex $args 0] result; set result $line; return [expr {$end ? -1 : [string length $line]}] }
  return $line
}
proc eof {channel} { expr {[llength $::curlypad::lines] == 0} }`);
  ready();
  const result = tcl.eval(code);
  if (!result.ok) {
    const trace = tcl.eval('set ::errorInfo').result || result.result;
    err(trace.replace(/\n*$/, '\n')); return true;
  }
});
