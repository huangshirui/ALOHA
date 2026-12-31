import {NotionRawStore,StoreError,sha256} from './raw-store.mjs';
import {reconstruct} from '../../../apps/trace/src/reconstruct.mjs';
const MAX=4*1024*1024;
const json=(value,status=200,headers={})=>Response.json(value,{status,headers:{'Cache-Control':'no-store','X-Content-Type-Options':'nosniff',...headers}});
const fail=e=>json({error:e instanceof StoreError?e.code:'unavailable'},e instanceof StoreError?e.status:503,e.retryAfter?{'Retry-After':e.retryAfter}:{});
const bad=(code='invalid_capture')=>new StoreError(400,code);
const idOk=v=>typeof v==='string'&&/^[A-Za-z0-9_-]{1,128}$/.test(v);
const iso=v=>typeof v==='string'&&Number.isFinite(Date.parse(v))&&v.includes('T');
async function auth(request,env){
 const token=request.headers.get('Authorization')?.match(/^Bearer ([^\s]+)$/)?.[1];
 if(!token||token.length<32)return null;
 const digest=await sha256(new TextEncoder().encode(token));
 for(const [role,secret] of [['owner',env.OWNER_TOKEN],['device',env.DEVICE_TOKEN]]){
   if(typeof secret!=='string'||secret.length<32)continue;
   const wanted=await sha256(new TextEncoder().encode(secret));let diff=0;
   for(let i=0;i<digest.length;i++)diff|=digest.charCodeAt(i)^wanted.charCodeAt(i);
   if(!diff)return role;
 }
 return null;
}
async function readBounded(request){
 const reader=request.body?.getReader(); if(!reader)throw bad();
 let size=0,parts=[];
 try{while(true){const {done,value}=await reader.read();if(done)break;size+=value.length;if(size>MAX){await reader.cancel();throw new StoreError(413,'too_large');}parts.push(value);}}
 finally{reader.releaseLock();}
 const bytes=new Uint8Array(size);let offset=0;for(const p of parts){bytes.set(p,offset);offset+=p.length;}return bytes;
}
function traceRows(bytes){
 let rows;try{rows=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(bytes));}catch{throw bad('invalid_trace');}
 if(!Array.isArray(rows)||rows.length<1||rows.length>500)throw bad('invalid_trace');
 const seen=new Set();
 for(const r of rows){if(!r||!idOk(r.id)||seen.has(r.id)||!['fix','event','confirmation'].includes(r.kind)||!Number.isFinite(r.observedAtEpochMs??r.epochMs??r.timestamp))throw bad('invalid_trace');seen.add(r.id);}
 return rows;
}
export async function parseCapture(request){
 const id=request.headers.get('X-Capture-Id'),source=request.headers.get('X-Source'),kind=request.headers.get('X-Kind'),from=request.headers.get('X-Captured-From'),to=request.headers.get('X-Captured-To')??from,mediaType=request.headers.get('Content-Type')??'application/octet-stream';
 if(!idOk(id)||!idOk(source)||!idOk(kind)||!iso(from)||!iso(to)||Date.parse(to)<Date.parse(from)||mediaType.length>128)throw bad();
 const bytes=await readBounded(request);if(!bytes.length)throw bad();
 const hash=await sha256(bytes);
 const rows=kind==='trace'?traceRows(bytes):null;
 if(rows&&rows.some(r=>{const t=r.observedAtEpochMs??r.epochMs??r.timestamp;return t<Date.parse(from)||t>Date.parse(to);}))throw bad('invalid_trace_time');
 return {meta:{id,source,kind,from:new Date(from).toISOString(),to:new Date(to).toISOString(),mediaType,sha256:hash,bytes:bytes.length},bytes,ack:rows?.map(r=>r.id)??[]};
}
const equalMeta=(a,b)=>['id','source','kind','from','to','mediaType','sha256','bytes'].every(k=>a[k]===b[k]);
export class RawCapture {
 constructor(storage,store){this.storage=storage;this.store=store;this.queue=Promise.resolve();}
 capture(data){const work=this.queue.then(()=>this.save(data));this.queue=work.catch(()=>{});return work;}
 async save({meta,bytes,ack}){
   const key='capture:'+meta.id;
   const state=await this.storage.get(key);
   if(state&&!equalMeta(state.meta,meta))throw new StoreError(409,'immutable_conflict');
   let existing=await this.store.lookup(meta.id);
   if(existing&&!equalMeta(existing,meta))throw new StoreError(409,'immutable_conflict');
   if(!existing){
     // Persist uncertain create marker before sending. Never auto-create a second
     // page after an ambiguous response, even if the provider query is stale.
     if(state?.phase==='creating'||state?.phase==='complete')throw new StoreError(503,'reconciliation_required','30');
     const uploadId=await this.store.upload(meta,bytes);
     await this.storage.put(key,{meta,phase:'creating'});
     existing=await this.store.create(meta,uploadId);
   }
   await this.store.read(existing);
   await this.storage.put(key,{meta,phase:'complete'});
   return {captureId:meta.id,sha256:meta.sha256,ack,durable:true};
 }
}
export class CaptureLedger{
 constructor(ctx,env){this.capture=new RawCapture(ctx.storage,new NotionRawStore(env));}
 async fetch(request){try{return json(await this.capture.capture(await parseCapture(request)));}catch(e){return fail(e);}}
}
export default {async fetch(request,env){
 try{
  const url=new URL(request.url),path=url.pathname;
  if(path==='/healthz'&&request.method==='GET')return json({service:'perception',version:1});
  const role=await auth(request,env);
  if(!role)return json({error:'unauthorized'},401);
  if(path==='/v1/capture'&&request.method==='POST'){
    if(role==='device'&&(request.headers.get('X-Source')!==env.DEVICE_SOURCE||request.headers.get('X-Kind')!=='trace'))return json({error:'forbidden'},403);
    return env.CAPTURE.get(env.CAPTURE.idFromName('owner-v1')).fetch(request);
  }
  if(role!=='owner')return json({error:'forbidden'},403);
  const store=new NotionRawStore(env);
  if(path==='/v1/raw'&&request.method==='GET'){
    const source=url.searchParams.get('source');if(!idOk(source))throw bad('source_required');
    const r=await store.query({property:'Source',rich_text:{equals:source}},url.searchParams.get('cursor'));
    return json(r);
  }
  const match=path.match(/^\/v1\/raw\/([A-Za-z0-9_-]{1,128})$/);
  if(match&&request.method==='GET'){
    const meta=await store.lookup(match[1]);if(!meta)return json({error:'not_found'},404);
    const bytes=await store.read(meta);return new Response(bytes,{headers:{'Content-Type':'application/octet-stream','Content-Disposition':'attachment','Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}});
  }
  if(path==='/v1/trace/reconstruct'&&request.method==='GET'){
    const source=url.searchParams.get('source');if(!idOk(source))throw bad('source_required');
    let cursor=null,records=new Map(),batches=0,totalBytes=0;
    do{
      const result=await store.query({and:[{property:'Source',rich_text:{equals:source}},{property:'Kind',rich_text:{equals:'trace'}}]},cursor);
      for(const meta of result.items){
        totalBytes+=meta.bytes;if(++batches>40||totalBytes>16*1024*1024)throw new StoreError(413,'reconstruction_limit');
        for(const row of traceRows(await store.read(meta))){
          const prev=records.get(row.id);if(prev&&JSON.stringify(prev)!==JSON.stringify(row))throw new StoreError(409,'immutable_observation_conflict');records.set(row.id,row);
        }
      }cursor=result.cursor;
    }while(cursor);
    const rows=[...records.values()].sort((a,b)=>a.id.localeCompare(b.id));
    return json({revision:await sha256(new TextEncoder().encode(JSON.stringify(rows))),...reconstruct(rows)});
  }
  return json({error:'not_found'},404);
 }catch(e){return fail(e);}
}};
