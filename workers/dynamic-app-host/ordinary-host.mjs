import {RpcTarget} from 'cloudflare:workers';
import {authorize} from './identity.mjs';
import {resolve,instanceName,requestAllowed} from './app-contract.mjs';
import {fail,boundedText,sanitizeResponse} from './contract.mjs';
class Capability extends RpcTarget{
 #scope;#manifest;#remaining=12;
 constructor(scope,manifest){super();this.#scope=scope;this.#manifest=manifest}
 async request(path,init={}){
  if(!this.#scope||this.#remaining--<=0||!requestAllowed(this.#manifest,path,init))return fail('capability_denied',403);
  return this.#scope.call(this.#scope.base+path,init);
 }
 close(){this.#scope=null}
}
export function createHost(registry,authenticate=authorize){
 return {async fetch(req,env){
  const u=new URL(req.url),found=resolve(registry,u.pathname);
  if(!found)return fail('not_found',404);
  const {app,path}=found;
  if(found.redirect)return ['GET','HEAD'].includes(req.method)?new Response(null,{status:308,headers:{Location:app.manifest.mount,'Cache-Control':'no-store'}}):fail('method_not_allowed',405);
  if(req.method!=='GET'&&req.method!=='HEAD'&&req.headers.get('Origin')!==u.origin)return fail('origin_forbidden',403);
  const asset=path==='/'?'/index.html':path;
  const kind=Object.hasOwn(app.assets,asset)&&['GET','HEAD'].includes(req.method)?'asset':path.startsWith('/api/')&&['GET','POST','PATCH','DELETE'].includes(req.method)?'api':null;
  if(!kind)return fail('not_found',404);
  try{
   const scope=await authenticate(req,env);if(scope instanceof Response)return scope;
   const runner=env.RUNNERS.getByName(instanceName(app.manifest.appId,scope));
   const input={appId:app.manifest.appId,version:app.version,kind,path,search:u.search,method:req.method,contentType:req.headers.get('Content-Type'),body:null};
   if(!['GET','HEAD','DELETE'].includes(req.method)){try{if(!input.contentType?.startsWith('application/json'))throw Error();input.body=await boundedText(req,20000)}catch{return fail('invalid_body',422)}}
   const cap=kind==='api'?new Capability(scope,app.manifest):null;
   try{return sanitizeResponse(await runner.runRelease(input,{personId:scope.person,userId:scope.userId,spaceId:scope.spaceId},cap),kind,path,req.method)}finally{cap?.close()}
  }catch{return fail('host_unavailable',503)}
 }};
}
