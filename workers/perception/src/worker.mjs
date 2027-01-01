import {NotionRawStore,StoreError,sha256} from './raw-store.mjs';
import {idOk,parseCapture,traceRows,utf8,stable,encode64} from './contract.mjs';
import {SaveQueue} from './queue.mjs';
import {reconstruct} from '../../../apps/trace/src/reconstruct.mjs';
const json=(value,status=200,headers={})=>Response.json(value,{status,headers:{'Cache-Control':'no-store','X-Content-Type-Options':'nosniff',...headers}});
const fail=e=>json({error:e instanceof StoreError?e.code:'unavailable'},e instanceof StoreError?e.status:503,e.retryAfter?{'Retry-After':e.retryAfter}:{});
async function auth(request,env){
 if(env.OWNER_TOKEN&&env.OWNER_TOKEN===env.DEVICE_TOKEN)return null;
 const token=request.headers.get('Authorization')?.match(/^Bearer ([^\s]+)$/)?.[1];if(!token||token.length<32)return null;
 const digest=await sha256(utf8.encode(token));
 for(const [role,secret] of [['owner',env.OWNER_TOKEN],['device',env.DEVICE_TOKEN]]){
  if(typeof secret!=='string'||secret.length<32)continue;const wanted=await sha256(utf8.encode(secret));let diff=0;for(let i=0;i<digest.length;i++)diff|=digest.charCodeAt(i)^wanted.charCodeAt(i);if(!diff)return {role,source:role==='device'?env.DEVICE_SOURCE:null};
 }return null;
}
export class CaptureLedger{
 constructor(ctx,env){this.env=env;this.store=new NotionRawStore(env,fetch,ctx.storage);this.queue=new SaveQueue(ctx.storage,env.RAW_PENDING,this.store);}
 async alarm(){await this.queue.run();}
 async fetch(request){
  try{
   // DO is private, but re-check the bearer at the trusted boundary.
   const identity=await auth(request,this.env);if(!identity)return json({error:'unauthorized'},401);
   const url=new URL(request.url),path=url.pathname,method=request.method;
   if(path==='/v1/capture'&&method==='POST'){
    const value=await this.queue.accept(await parseCapture(request,identity));
    return json(value,value.stored?200:202);
   }
   const status=path.match(/^\/v1\/capture\/([A-Za-z0-9_-]{1,128})$/);
   if(status&&method==='GET'){const j=await this.queue.get(status[1]);if(!j||identity.role==='device'&&j.meta.source_id!==identity.source)return json({error:'not_found'},404);return json(this.queue.receipt(j));}
   if(identity.role!=='owner')return json({error:'forbidden'},403);
   const resume=path.match(/^\/v1\/capture\/([A-Za-z0-9_-]{1,128})\/resume$/);
   if(resume&&method==='POST')return json(await this.queue.resume(resume[1]));
   const raw=path.match(/^\/v1\/raw\/([A-Za-z0-9_-]{1,128})$/);
   if(raw&&method==='GET'){const j=await this.queue.get(raw[1]);if(!j||j.status!=='stored')return json({error:'not_found'},404);const data=await this.store.read({id:j.blockId,meta:j.meta});return json({envelope:j.meta,payloads:data.map(encode64)});}
   if((path==='/v1/raw'||path==='/v1/trace/reconstruct'||path==='/v1/trace/inputs')&&method==='GET'){
    const source=url.searchParams.get('source'),cursor=url.searchParams.get('cursor'),from=url.searchParams.get('from'),to=url.searchParams.get('to');
    if(!idOk(source)||cursor&&(!cursor.startsWith('job:')||!idOk(cursor.slice(4)))||[from,to].some(x=>x&&(!Number.isFinite(Date.parse(x))||new Date(x).toISOString()!==x))||from&&to&&from>to)throw new StoreError(400,'invalid_query');
    if(path==='/v1/raw'){const r=await this.queue.list(source,cursor,from,to);return json({items:r.items.map(j=>j.meta),cursor:r.cursor});}
    // Private BFF input pages keep each invocation below external subrequest limits.
    if(path==='/v1/trace/inputs'){
     const page=await this.queue.list(source,cursor,from,to,16),rows=[];let bytes=0,batches=0;
     for(const j of page.items){if(j.meta.metadata?.kind!=='trace')continue;bytes+=j.meta.payloads[0].size;batches++;if(bytes>16*1024*1024)throw new StoreError(413,'reconstruction_limit');
      for(const row of traceRows((await this.store.read({id:j.blockId,meta:j.meta}))[0])){const t=new Date(row.observedAtEpochMs??row.epochMs??row.timestamp).toISOString();if(from&&t<from||to&&t>to)continue;rows.push(row);}
     }
     return json({rows,bytes,batches,cursor:page.cursor});
    }
    if(cursor)throw new StoreError(400,'invalid_query');
    let next=null,batches=0,total=0;const rows=new Map();
    do{const r=await this.queue.list(source,next,from,to);for(const j of r.items){if(j.meta.metadata?.kind!=='trace')continue;total+=j.meta.payloads[0].size;if(++batches>40||total>16*1024*1024)throw new StoreError(413,'reconstruction_limit');for(const row of traceRows((await this.store.read({id:j.blockId,meta:j.meta}))[0])){const t=new Date(row.observedAtEpochMs??row.epochMs??row.timestamp).toISOString();if(from&&t<from||to&&t>to)continue;const p=rows.get(row.id);if(p&&stable(p)!==stable(row))throw new StoreError(409,'immutable_observation_conflict');rows.set(row.id,row);}}next=r.cursor;}while(next);
    const list=[...rows.values()].sort((a,b)=>a.id.localeCompare(b.id));return json({revision:await sha256(utf8.encode(stable(list))),...reconstruct(list)});
   }
   return json({error:'not_found'},404);
  }catch(e){return fail(e);}
 }
}
export default {async fetch(request,env){
 const url=new URL(request.url);
 if(url.pathname==='/healthz'&&request.method==='GET')return json({service:'perception',version:1});
 if(!await auth(request,env))return json({error:'unauthorized'},401);
 if(url.pathname==='/v1/trace/inputs')return json({error:'not_found'},404);
 return env.CAPTURE.get(env.CAPTURE.idFromName('owner-v1')).fetch(request);
}};
