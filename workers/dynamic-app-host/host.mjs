import {RpcTarget} from 'cloudflare:workers';
import {authorize,executeAuthorized} from '../../apps/assistant-lite/handler.mjs';
import {APP_ID,PROFILE,fail,boundedText,validatePackage,versionOf,runnerName,routeFor,oneShot,sanitizeResponse,mountPath,mountedRequest} from './contract.mjs';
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
export default {
 async fetch(req,env){
  const external=new URL(req.url),mount=mountPath(external.pathname);
  if(!mount)return fail('not_found',404);
  if(mount.redirect){
   if(!['GET','HEAD'].includes(req.method))return fail('method_not_allowed',405);
   return new Response(null,{status:308,headers:{Location:'/lite/','Cache-Control':'no-store'}});
  }
  const kind=routeFor(mount.path,req.method);
  if(!kind)return fail('not_found',404);
  // Preserve the verified request headers, query and body; strip only our mount prefix.
  req=mountedRequest(req,mount.path);
  const u=new URL(req.url);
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
     const result=await runner.publish(p);if(result.incompatible)return fail('backend_version_incompatible',422);
     return Response.json({data:result},{headers:{'Cache-Control':'no-store'}});
    }
    let result;
    if(kind==='activate'){
     let version;try{const b=JSON.parse(await boundedText(req,1024));version=b.version;if(!/^[a-f0-9]{64}$/.test(version))throw Error()}catch{return fail('invalid_version',422)}
     result=await runner.activate(version);
    }else result=await runner.disable();
    if(result.incompatible)return fail('backend_version_incompatible',409);if(result.conflict)return fail('app_busy',409);if(result.missing)return fail('version_not_found',404);
    return Response.json({data:result},{headers:{'Cache-Control':'no-store'}});
   }
   const input={kind,path:u.pathname,method:req.method};
   const cap=kind==='api'?new RequestCapability(req,scope):null;
   try{return sanitizeResponse(await runner.dispatch(input,cap),kind,u.pathname,req.method)}finally{cap?.close()}
  }catch{return fail('host_unavailable',503)}
 }
};
