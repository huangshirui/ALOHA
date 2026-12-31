import {StoreError,sha256} from './raw-store.mjs';
const bad=(code='invalid_capture')=>new StoreError(400,code);
export const idOk=v=>typeof v==='string'&&/^[A-Za-z0-9_-]{1,128}$/.test(v);
export const MAX=4*1024*1024;
export const utf8=new TextEncoder();
export const decode=b=>new TextDecoder('utf-8',{fatal:true,ignoreBOM:true}).decode(b);
export function encode64(bytes){let s='';for(let i=0;i<bytes.length;i+=8192)s+=String.fromCharCode(...bytes.subarray(i,i+8192));return btoa(s);}
export function decode64(s){if(typeof s!=='string'||! /^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(s))throw bad();return Uint8Array.from(atob(s),c=>c.charCodeAt(0));}
export function stable(v){if(v===null||typeof v!=='object')return JSON.stringify(v);if(Array.isArray(v))return '['+v.map(stable).join(',')+']';return '{'+Object.keys(v).sort().map(k=>JSON.stringify(k)+':'+stable(v[k])).join(',')+'}';}
const iso=v=>{if(typeof v!=='string'||!/^\d{4}-\d\d-\d\dT.*(?:Z|[+-]\d\d:\d\d)$/.test(v)||!Number.isFinite(Date.parse(v)))throw bad();return new Date(v).toISOString();};
async function bounded(request){const reader=request.body?.getReader();if(!reader)throw bad();let n=0,parts=[];try{while(true){const {done,value}=await reader.read();if(done)break;n+=value.length;if(n>6*1024*1024){await reader.cancel();throw new StoreError(413,'too_large');}parts.push(value);}}finally{reader.releaseLock();}const b=new Uint8Array(n);let off=0;for(const p of parts){b.set(p,off);off+=p.length;}return b;}
export function traceRows(bytes){let rows;try{rows=JSON.parse(decode(bytes));}catch{throw bad('invalid_trace');}if(!Array.isArray(rows)||rows.length<1||rows.length>500)throw bad('invalid_trace');const seen=new Set();for(const r of rows){if(!r||!idOk(r.id)||seen.has(r.id)||!['fix','event','confirmation'].includes(r.kind)||!Number.isFinite(r.observedAtEpochMs??r.epochMs??r.timestamp))throw bad('invalid_trace');seen.add(r.id);}return rows;}
export async function parseCapture(request,identity){
 const body=await bounded(request);let v;
 if(request.headers.get('Content-Type')?.split(';')[0]==='application/vnd.aloha.capture+json'){
  try{v=JSON.parse(decode(body));}catch{throw bad();}
 }else{
  v={version:1,capture_id:request.headers.get('X-Capture-Id'),source_id:request.headers.get('X-Source'),captured_at:request.headers.get('X-Captured-From'),captured_until:request.headers.get('X-Captured-To')??undefined,metadata:{kind:request.headers.get('X-Kind')??'raw'},payloads:[{media_type:request.headers.get('Content-Type')??'application/octet-stream',data:encode64(body)}]};
 }
 if(!v||v.version!==1||!idOk(v.capture_id)||!idOk(v.source_id)||!Array.isArray(v.payloads)||!v.payloads.length||v.payloads.length>16)throw bad();
 if(identity.role==='device'&&(v.source_id!==identity.source||v.metadata?.kind!=='trace'))throw new StoreError(403,'forbidden');
 const captured_at=iso(v.captured_at),captured_until=v.captured_until==null?undefined:iso(v.captured_until);
 if(captured_until&&captured_until<captured_at)throw bad();
 if(v.metadata!==undefined&&(!v.metadata||typeof v.metadata!=='object'||Array.isArray(v.metadata)||utf8.encode(JSON.stringify(v.metadata)).length>8192))throw bad();
 const payloads=[],data=[];let total=0;
 for(const p of v.payloads){if(!p||typeof p.media_type!=='string'||! /^[\w!#$&^.+-]+\/[\w!#$&^.+-]+(?:;[\x20-\x7e]{1,100})?$/.test(p.media_type)||p.media_type.length>128||p.filename!==undefined&&(typeof p.filename!=='string'||p.filename.length>128||/[\\/\x00-\x1f]/.test(p.filename)))throw bad();
  const b=decode64(p.data);total+=b.length;if(total>MAX)throw new StoreError(413,'too_large');if(!b.length)throw bad();
  const sha=await sha256(b);if(p.sha256!==undefined&&p.sha256!==sha||p.size!==undefined&&p.size!==b.length)throw bad('integrity_failure');
  data.push(p.data);payloads.push({media_type:p.media_type,size:b.length,sha256:sha,...(p.filename===undefined?{}:{filename:p.filename})});
 }
 const meta={version:1,capture_id:v.capture_id,source_id:identity.role==='device'?identity.source:v.source_id,captured_at,...(captured_until?{captured_until}:{}),payloads,...(v.metadata?{metadata:v.metadata}:{})};
 let ack=[];
 if(meta.metadata?.kind==='trace'){if(data.length!==1||!payloads[0].media_type.startsWith('application/json'))throw bad('invalid_trace');const rows=traceRows(decode64(data[0]));if(rows.some(r=>{const t=r.observedAtEpochMs??r.epochMs??r.timestamp;return t<Date.parse(captured_at)||t>Date.parse(captured_until??captured_at);}))throw bad('invalid_trace_time');ack=rows.map(r=>r.id);}
 return {meta,data,ack,fingerprint:await sha256(utf8.encode(stable(meta)))};
}
