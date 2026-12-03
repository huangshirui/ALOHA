import {DurableObject,RpcTarget} from 'cloudflare:workers';
import {authorize,executeAuthorized} from '../../apps/assistant-lite/handler.mjs';
import {APP_ID,PROFILE,fail,boundedText,validatePackage,versionOf,runnerName,routeFor,oneShot,sanitizeResponse} from './contract.mjs';
class RequestCapability extends RpcTarget{
 #grant;
 constructor(req,scope){super();this.#grant=oneShot(()=>executeAuthorized(req,scope))}
 invoke(){return this.#grant.invoke()}
 close(){this.#grant.close()}
}
function isAdmin(req,env,scope){
 // Separate deployment credential + exact verified user, never a browser cookie alone.
 const supplied=req.headers.get('X-App-Publish-Key')??'';
 const expected=env.APP_PUBLISH_KEY??'';
 return typeof expected==='string'&&expected.length>=32&&supplied.length===expected.length&&scope.userId===env.APP_OWNER_USER_ID&&crypto.subtle.timingSafeEqual(new TextEncoder().encode(supplied),new TextEncoder().encode(expected));
}
export class AppRunner extends DurableObject{
 #busy=0;
 #changing=false;
 async status(){const active=this.ctx.storage.kv.get('active')??null;return {appId:APP_ID,active,versions:this.ctx.storage.kv.get('versions')??[]}}
 async publish(input){
  const p=validatePackage(input),version=await versionOf(p);
  const versions=this.ctx.storage.kv.get('versions')??[];
  if(!versions.includes(version)){
   if(versions.length>=8)throw Error('version limit');
   this.ctx.storage.kv.put('pkg:'+version,JSON.stringify(p));
   this.ctx.storage.kv.put('versions',[...versions,version]);
  }
  return {version};
 }
 async activate(version){
  if(this.#busy||this.#changing)return {conflict:true};
  if(typeof version!=='string'||!this.ctx.storage.kv.get('pkg:'+version))return {missing:true};
  this.#changing=true;
  try{
   this.ctx.facets.abort('app','version_changed');
   this.ctx.storage.kv.put('active',version);return {active:version};
  }finally{this.#changing=false}
 }
 async disable(){
  if(this.#busy||this.#changing)return {conflict:true};
  this.#changing=true;
  try{this.ctx.facets.abort('app','disabled');this.ctx.storage.kv.delete('active');return {active:null}}finally{this.#changing=false}
 }
 async dispatch(input,capability){
  if(this.#changing)return fail('app_updating',409);
  const version=this.ctx.storage.kv.get('active');if(!version)return fail('app_not_active',503);
  const raw=this.ctx.storage.kv.get('pkg:'+version);if(!raw)return fail('package_missing',503);
  this.#busy++;
  try{
   const p=validatePackage(JSON.parse(raw));
   const facet=this.ctx.facets.get('app',async()=>{
    const worker=this.env.LOADER.get(APP_ID+':'+version,async()=>({
     compatibilityDate:'2026-12-03',mainModule:'app.js',
     modules:{'app.js':p.code,'assets.json':{json:p.assets}},
     globalOutbound:null,env:{}
    }));
    return {class:worker.getDurableObjectClass('App')};
   });
   return await facet.dispatch(input,capability);
  }catch{return fail('facet_unavailable',503)}finally{this.#busy--}
 }
}
export default {
 async fetch(req,env){
  const u=new URL(req.url),kind=routeFor(u.pathname,req.method);
  if(!kind)return fail('not_found',404);
  if(req.method!=='GET'&&req.method!=='HEAD'&&req.headers.get('Origin')!==u.origin)return fail('origin_forbidden',403);
  try{
   const scope=await authorize(req,env);
   if(scope instanceof Response)return scope;
   const runner=env.RUNNERS.getByName(runnerName(scope));
   if(['status','publish','activate','disable'].includes(kind)){
    if(!isAdmin(req,env,scope))return fail('forbidden',403);
    if(kind==='status')return Response.json({data:await runner.status()},{headers:{'Cache-Control':'no-store'}});
    if(kind==='publish'){
     let p;try{p=validatePackage(JSON.parse(await boundedText(req)))}catch{return fail('invalid_package',422)}
     return Response.json({data:await runner.publish(p)},{headers:{'Cache-Control':'no-store'}});
    }
    let result;
    if(kind==='activate'){
     let version;try{const b=JSON.parse(await boundedText(req,1024));version=b.version;if(!/^[a-f0-9]{64}$/.test(version))throw Error()}catch{return fail('invalid_version',422)}
     result=await runner.activate(version);
    }else result=await runner.disable();
    if(result.conflict)return fail('app_busy',409);if(result.missing)return fail('version_not_found',404);
    return Response.json({data:result},{headers:{'Cache-Control':'no-store'}});
   }
   const input={kind,path:u.pathname,method:req.method};
   const cap=kind==='api'?new RequestCapability(req,scope):null;
   try{return sanitizeResponse(await runner.dispatch(input,cap),kind,u.pathname,req.method)}finally{cap?.close()}
  }catch{return fail('host_unavailable',503)}
 }
};
