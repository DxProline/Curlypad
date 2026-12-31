// The app forbids eval and new Function in plugins. These libraries build small functions from text, here they get the same functions written directly.
// Each patch must match exactly once, otherwise the build stops.
import fs from 'fs';
const once = (text, from, to) => { const parts = text.split(from); if (parts.length !== 2) throw new Error(`patch matches ${parts.length - 1} times: ${String(from).slice(0, 60)}`); return parts.join(to); };
const between = (text, a, b, to) => { const i = text.indexOf(a), j = text.indexOf(b, i); if (i < 0 || j < 0 || text.indexOf(a, i + 1) >= 0) throw new Error('patch does not match: ' + a.slice(0, 60)); return text.slice(0, i) + to + text.slice(j + b.length); };
const embind = s => {
  s = once(s, 'invokerFnBody+="}\\n";return new Function(args1,invokerFnBody)', `return (humanName,throwBindingError,invoker,fn,runDestructors,fromRetWire,toClassParamWire,...rest)=>{const first=isClassMethodFunc?1:0;return function(...given){
const destructors=needsDestructorStack?[]:null,wired=[fn];if(first)wired.push(toClassParamWire(destructors,this));for(let i=0;i<argCount;++i)wired.push(rest[i](destructors,given[i]));const rv=invoker(...wired);
if(destructors)runDestructors(destructors);else{let k=argCount;for(let i=first?1:2;i<argTypes.length;++i)if(argTypes[i].destructorFunction!==null)rest[k++](wired[i===1?1:i-1+first])}if(returns)return fromRetWire(rv)}}`);
  return between(s, 'var invokerFunction=new Function(Object.keys(captures),functionBody)', '(...Object.values(captures));', `var invokerFunction=(handle,methodName,destructorsRef,args)=>{const list=argFromPtr.map((read,i)=>read(args+i*GenericWireTypeSize));let v;
switch(kind){case 0:v=Emval.toValue(handle)(...list);break;case 1:v=Emval.toValue(handle)[getStringOrSymbol(methodName)](...list);break;case 2:v=new(Emval.toValue(handle))(...list);break;case 3:v=list[list.length-1];break}
if(!retType.isVoid)return emval_returnValue(toReturnWire,destructorsRef,v)};`);
};
// The emulator works in small parts, so that a page can draw between them. A worker has nothing to draw.
const slices = s => once(s, 'Math.min(5e4, limit - executed) : 5e4', 'Math.min(5e6, limit - executed) : 5e6');
// just-bash gives the whole output at the end. Here a pipeline whose output nobody else takes hands it over as soon as it ends, also inside loops, groups and functions.
const live = s => {
  s = once(s, 'var Za=class{ctx;', 'var quiet=async(t,taken,run)=>{const live=t.state.live;if(!live||!taken)return run();t.state.live=void 0;try{return await run()}finally{t.state.live=live}},taken=list=>!!list?.some(one=>!/^<(<.*)?$/.test(one.operator)),Za=class{ctx;');
  s = once(s, 'n.appendResult(f,Xu(f)),r=f.exitCode,s=l,i=c.negated', 'n.appendResult(f,Xu(f));const live=this.ctx.state.live;if(live&&!this.ctx.substitutionDepth){live(WD(n.stdout),WD(n.stderr),this.ctx.state);n.stdoutChunks=[];n.stderrChunks=[];n.stdoutBytes=n.stderrBytes=0}r=f.exitCode,s=l,i=c.negated');
  s = once(s, 'async executePipeline(e){return vD(this.ctx,e,(n,r,s)=>this.executeCommand(n,r,s))}', 'async executePipeline(e){return quiet(this.ctx,e.commands.length>1,()=>vD(this.ctx,e,(n,r,s)=>this.executeCommand(n,r,s)))}');
  s = once(s, 'async executeCommand(e,n,r=!1){', 'async executeCommand(e,n,r=!1){return quiet(this.ctx,taken(e.redirections),()=>this.executeCommandOpen(e,n,r))}async executeCommandOpen(e,n,r=!1){');
  s = once(s, 'm=await t.executeCommand(e.body,d,h)', 'm=await quiet(t,taken(e.redirections),()=>t.executeCommand(e.body,d,h))');
  return once(s, 'signal:f.signal,extraArgs:f.args}', 'signal:f.signal,extraArgs:f.args,live:f.live}');
};
export const patches = [[/just-bash\/dist\/bundle\/browser\.js$/, live], [/x86\/dist\/index\.mjs$/, slices], [/blinkenlib\.js$/, embind], [/zeroperl-ts\/dist\/esm\/index\.js$/, s => once(once(s, 'if(Ee())a=', 'if(true)a='), 'withStdIo:{stdout:', 'withStdIo:{stdin:e.stdin,stdout:')]];
export const plugin = { name: 'patches', setup(b) { for (const [filter, edit] of patches) b.onLoad({ filter }, a => ({ contents: edit(fs.readFileSync(a.path, 'utf8')), loader: 'js' })); } };
