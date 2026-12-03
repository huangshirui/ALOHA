// Synthetic local workerd integration only. Not a deployment entry point.
import {RpcTarget} from 'cloudflare:workers';
import {AppRunner} from './facet-worker.mjs';
import {oneShot,versionOf} from './contract.mjs';
export {AppRunner};
class FakeCapability extends RpcTarget {
 #c=oneShot(()=>Response.json({data:'synthetic'}));
 invoke(){return this.#c.invoke()}
 close(){this.#c.close()}
}
const packages=(marker)=>({appId:'assistant-lite',profile:'assistant-lite.v1',assets:{'/index.html':'<html>Example</html>','/app.js':'// example','/style.css':'body{}','/tokens.css':':root{}'},code:`
import {DurableObject} from 'cloudflare:workers';
export class App extends DurableObject {
 async dispatch(input,cap){
  const n=(this.ctx.storage.kv.get('count')??0)+1;
  this.ctx.storage.kv.put('count',n);
  let denied=false;try{await fetch('https://example.com')}catch{denied=true}
  const first=await cap.invoke();const second=await cap.invoke();
  return Response.json({marker:${JSON.stringify(marker)},count:n,denied,first:await first.json(),second:second.status,envKeys:Object.keys(this.env)});
 }
}`});
function assert(condition,message){if(!condition)throw Error(message)}
export default {async fetch(req,env){
 if(new URL(req.url).pathname!=='/run'||req.method!=='POST')return new Response('ready');
 try{
 const runner=env.RUNNERS.getByName('synthetic-'+crypto.randomUUID());
 const other=env.RUNNERS.getByName('synthetic-'+crypto.randomUUID());
 const a=packages('a'),b=packages('b');
 const va=(await runner.publish(a)).version,vb=(await runner.publish(b)).version;
 assert(va===await versionOf(a)&&va!==vb,'hash');
 assert((await runner.dispatch({},null)).status===503,'inactive');
 assert((await runner.activate(va)).active===va,'activate A');
 async function call(r){const cap=new FakeCapability();try{return await (await r.dispatch({kind:'api'},cap)).json()}finally{cap.close()}}
 const first=await call(runner);
 assert(first.marker==='a'&&first.count===1&&first.denied&&first.first.data==='synthetic'&&first.second===403&&first.envKeys.length===0,'first invocation/isolation');
 assert((await runner.activate(vb)).active===vb,'activate B');
 const next=await call(runner);assert(next.marker==='b'&&next.count===2,'upgrade preserves state');
 assert((await runner.activate(va)).active===va,'rollback');
 const old=await call(runner);assert(old.marker==='a'&&old.count===3,'rollback preserves state');
 await other.publish(a);await other.activate(va);assert((await call(other)).count===1,'separate runner state');
 await runner.disable();assert((await runner.dispatch({},null)).status===503,'disabled');
 return Response.json({ok:true});
 }catch(e){return Response.json({ok:false,error:String(e)},{status:500})}
}};
