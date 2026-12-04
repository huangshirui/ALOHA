import {DurableObject} from 'cloudflare:workers';
import {registry} from './registry.generated.mjs';
import {createHost} from './ordinary-host.mjs';
import {fail} from './contract.mjs';
export class AppInstance extends DurableObject{
 get apps(){return registry}
 async dispatch(input,context,capability){
  const app=this.apps[input.appId];if(!app||app.version!==input.version)return fail('release_mismatch',409);
  if(input.kind==='asset'){const p=input.path==='/'?'/index.html':input.path;return Object.hasOwn(app.assets,p)?new Response(input.method==='HEAD'?null:app.assets[p]):fail('not_found',404)}
  if(input.kind!=='api'||!capability)return fail('capability_missing',403);
  // Reviewed compiled code only. Private storage is scoped to this instance.
  const keyOf=k=>{if(typeof k!=='string'||!/^[-\w.:]{1,128}$/.test(k))throw Error('storage key');return 'app:'+k};
  const storage={get:key=>this.ctx.storage.kv.get(keyOf(key)),put:(key,value)=>{if(JSON.stringify(value)?.length>32000)throw Error('storage size');return this.ctx.storage.kv.put(keyOf(key),value)}};
  return app.execute(input,Object.freeze({...context,lifespace:{request:(path,init)=>capability.request(path,init)},storage}));
 }
}
export class AppRunner extends DurableObject{
 get apps(){return registry}
 async runRelease(input,context,capability){
  const app=this.apps[input.appId];if(!app||app.version!==input.version)return fail('release_mismatch',409);
  // Trusted deployed registry, not user supplied executable code. Activation follows Worker release.
  const previous=this.ctx.storage.kv.get('release:'+input.appId);
  if(previous!==app.version)this.ctx.storage.kv.put('release:'+input.appId,app.version);
  return this.env.INSTANCES.getByName(this.ctx.id.toString()).dispatch(input,context,capability);
 }
}
export default createHost(registry);
