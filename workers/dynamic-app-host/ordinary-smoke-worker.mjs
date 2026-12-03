// Synthetic only: real ordinary DO, shared generated code, independent SQLite.
import {RpcTarget} from 'cloudflare:workers';
import {AppRunner,AppInstance as Instance} from './worker.mjs';
import {compiledBackendSource} from '../../apps/assistant-lite/backend-source.mjs';
import {oneShot,versionOf} from './contract.mjs';
export {AppRunner};
export class AppInstance extends Instance{
 probe(){const n=(this.ctx.storage.kv.get('probe')??0)+1;this.ctx.storage.kv.put('probe',n);return n}
}
class FakeCapability extends RpcTarget{
 #c=oneShot(()=>Response.json({data:'synthetic'}));
 invoke(){return this.#c.invoke()}
 close(){this.#c.close()}
}
const pkg=marker=>({appId:'assistant-lite',profile:'assistant-lite.v1',code:compiledBackendSource,assets:{'/index.html':'<html>'+marker+'</html>','/app.js':'// example','/style.css':'body{}','/tokens.css':':root{}'}});
function check(c,m){if(!c)throw Error(m)}
export default {async fetch(req,env){
 if(new URL(req.url).pathname!=='/run'||req.method!=='POST')return new Response('ready');
 try{
  const id=env.RUNNERS.idFromName('synthetic-'+crypto.randomUUID()),otherId=env.RUNNERS.idFromName('synthetic-'+crypto.randomUUID());
  const runner=env.RUNNERS.get(id),other=env.RUNNERS.get(otherId);
  const instance=env.INSTANCES.getByName(id.toString()),otherInstance=env.INSTANCES.getByName(otherId.toString());
  const a=pkg('a'),b=pkg('b');
  check((await runner.publish({...a,code:'unreviewed code'})).incompatible,'reject uncompiled code');
  const va=(await runner.publish(a)).version,vb=(await runner.publish(b)).version;
  check(va===await versionOf(a)&&va!==vb,'hash');
  check((await runner.dispatch({},null)).status===503,'inactive');
  check((await runner.activate(va)).active===va,'activate A');
  check((await runner.status()).runtime==='ordinary-do','runtime');
  const asset=()=>runner.dispatch({kind:'asset',path:'/',method:'GET'},null);
  check(await (await asset()).text()==='<html>a</html>','asset A');
  const cap=new FakeCapability();
  try{const result=await runner.dispatch({kind:'api',path:'/api/task',method:'GET'},cap);check((await result.json()).data==='synthetic','RPC');check((await cap.invoke()).status===403,'one shot')}finally{cap.close()}
  check(await instance.probe()===1,'state A');
  check((await runner.activate(vb)).active===vb,'activate B');
  check(await (await asset()).text()==='<html>b</html>'&&await instance.probe()===2,'UI update, retained SQLite');
  check((await runner.activate(va)).active===va&&await (await asset()).text()==='<html>a</html>'&&await instance.probe()===3,'rollback');
  await other.publish(a);await other.activate(va);check(await otherInstance.probe()===1,'isolated state');
  await runner.disable();check((await asset()).status===503,'disabled');
  return Response.json({ok:true});
 }catch(e){return Response.json({ok:false,error:String(e)},{status:500})}
}};
