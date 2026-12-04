import {relationRoute,handleRelation} from './relations.mjs';
import {authorize} from '../../workers/dynamic-app-host/identity.mjs';
import {executeAuthorized} from './business.mjs';
export {authorize,executeAuthorized};
import {query,recordInput,ownField,isId} from './query.mjs';
const security={'Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer'};
const json=(data,status=200)=>Response.json(data,{status,headers:security});
const fail=(error,status)=>json({error},status);
const obj=x=>x&&typeof x==='object'&&!Array.isArray(x);
function origin(s){try{const u=new URL(s);return u.protocol==='https:'&&u.href===u.origin+'/'&&!u.username&&!u.password?u.origin:null}catch{return null}}
async function upstream(base,path,init,fetcher){
  try{const r=await fetcher(base+path,{...init,redirect:'manual'});if(r.status>=300&&r.status<400)return fail('backend_redirect_blocked',502);return r}
  catch{return fail('backend_unavailable',503)}
}
const errorStatus=r=>fail(r.status===401?'not_authenticated':r.status===403?'forbidden':r.status===409?'conflict':r.status===404?'not_found':r.status===400||r.status===422?'invalid_request':'backend_unavailable',[400,401,403,404,409,422,429].includes(r.status)?r.status:503);
async function payload(r){return r.json().catch(()=>null)}
async function readBody(req){if(!req.headers.get('Content-Type')?.startsWith('application/json'))throw Error('json');if(Number(req.headers.get('Content-Length')??0)>20000)throw Error('size');const reader=req.body?.getReader();if(!reader)throw Error('body');let bytes=0,parts=[];for(;;){const {value,done}=await reader.read();if(done)break;bytes+=value.byteLength;if(bytes>20000){await reader.cancel();throw Error('size')}parts.push(value)}const all=new Uint8Array(bytes);let off=0;for(const p of parts){all.set(p,off);off+=p.length}return JSON.parse(new TextDecoder().decode(all))}
export async function handle(req,env,fetcher=fetch,tokens=''){
  const u=new URL(req.url),method=req.method;
  if(!u.pathname.startsWith('/api/')){
    if(!['GET','HEAD'].includes(method))return fail('method_not_allowed',405);
    if(u.pathname==='/tokens.css')return new Response(tokens,{headers:{...security,'Content-Type':'text/css; charset=utf-8'}});
    if(!['/','/index.html','/app.js','/style.css'].includes(u.pathname)||!env.ASSETS)return fail('not_found',404);
    const a=await env.ASSETS.fetch(req);
    const headers=new Headers(a.headers);
    for(const [k,v] of Object.entries(security))headers.set(k,v);
    headers.set('Content-Security-Policy',"default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'");
    return new Response(a.body,{status:a.status,headers});
  }
  const route=/^\/api\/(event|task|activity)(?:\/([A-Za-z][A-Za-z0-9_-]{2,127})(?:\/(complete|reopen|start|reset|cancel))?)?$/.exec(u.pathname);
  const relation=relationRoute(u.pathname,method);
  if(!route&&!relation)return fail('not_found',404);
  if(relation&&!relation.allowed)return fail('method_not_allowed',405);
  const [,model,id,action]=route??[];
  const allowedAction=action&&(model==='task'?['complete','reopen'].includes(action):model==='activity'?['start','reset','complete','reopen','cancel'].includes(action):false);
  if(!relation&&!(method==='GET'&&!id||method==='POST'&&(!id||allowedAction)||method==='PATCH'&&id&&!action))return fail('method_not_allowed',405);
  if(method!=='GET'&&req.headers.get('Origin')!==u.origin)return fail('origin_forbidden',403);
  const scope=await authorize(req,env,fetcher);
  if(scope instanceof Response)return scope;
  return executeAuthorized(req,scope);
}
