import test from 'node:test';
import assert from 'node:assert/strict';
import worker,{CaptureLedger} from '../src/worker.mjs';
import {encode64,utf8} from '../src/contract.mjs';

// Synthetic provider protocol fixture. Exercises Worker -> DO -> R2 -> Notion
// adapter -> verified readback, but is not live Notion acceptance.
function provider(){
 const pages=[],children=new Map(),files=new Map();let seq=0;
 const json=v=>Response.json(v);
 function add(block){
  const id='block-'+ ++seq,data={...block[block.type]},items=data.children;
  delete data.children;
  if(block.type==='file'){data.type='file';data.file={url:'https://example.com/file/'+data.file_upload.id};delete data.file_upload;}
  children.set(id,(items??[]).map(add));return {id,type:block.type,[block.type]:data};
 }
 const fetcher=async(url,options={})=>{
  const u=new URL(url),path=u.pathname.replace(/^\/v1\//,''),method=options.method??'GET';
  if(u.hostname==='example.com'&&u.pathname.startsWith('/file/'))return new Response(files.get(u.pathname.slice(6)));
  assert.equal(u.hostname,'api.notion.com');assert.equal(options.headers.Authorization,'Bearer synthetic-provider-token');
  const body=options.body instanceof FormData?options.body:options.body?JSON.parse(options.body):null;
  if(path.endsWith('/query')){
   const filters=body.filter.and??[body.filter];
   const matches=pages.filter(p=>filters.every(f=>p.properties[f.property]?.[Object.keys(f).find(k=>k!=='property')]?.map(x=>x.text.content).join('')===Object.values(f).find(v=>typeof v==='object')?.equals));
   return json({results:matches,has_more:false});
  }
  if(path==='pages'){const id='page-'+ ++seq,p={id,properties:body.properties};pages.push(p);children.set(id,[]);return json(p);}
  if(path==='file_uploads'){const id='file-'+ ++seq;return json({id});}
  if(path.startsWith('file_uploads/')&&path.endsWith('/send')){const id=path.split('/')[1];files.set(id,new Uint8Array(await body.get('file').arrayBuffer()));return json({status:'uploaded'});}
  if(path.startsWith('blocks/')&&path.endsWith('/children')){
   const id=path.split('/')[1];if(method==='GET')return json({results:children.get(id)??[],has_more:false});
   const blocks=body.children.map(add);children.get(id).push(...blocks);return json({results:blocks});
  }
  throw Error('Unexpected synthetic API path');
 };
 return {fetcher,pages,children};
}
function runtime(){
 const kv=new Map(),objects=new Map();let alarm=null;
 const storage={get:async k=>structuredClone(kv.get(k)),put:async(k,v)=>{if(typeof k==='string')kv.set(k,structuredClone(v));else for(const [id,val] of Object.entries(k))kv.set(id,structuredClone(val));},delete:async k=>kv.delete(k),getAlarm:async()=>alarm,setAlarm:async t=>{alarm=t;},deleteAlarm:async()=>{alarm=null;},list:async({prefix='',limit=100,startAfter=''})=>new Map([...kv].filter(([k])=>k.startsWith(prefix)&&k>startAfter).sort(([a],[b])=>a.localeCompare(b)).slice(0,limit).map(([k,v])=>[k,structuredClone(v)]))};
 const r2={get:async k=>objects.has(k)?{text:async()=>objects.get(k)}:null,put:async(k,v)=>{if(!objects.has(k))objects.set(k,v);},delete:async k=>objects.delete(k)};
 return {storage,r2,objects};
}
test('synthetic complete Worker flow: device ACK, attachment, same day, immutable retry, reconstruction',async()=>{
 const p=provider(),rt=runtime(),original=globalThis.fetch;globalThis.fetch=p.fetcher;
 try{
  const source='example-source',owner='synthetic-owner-token-for-local-test',device='synthetic-device-token-for-local-test',date='2026-01-01T00:00:00.000Z';
  const env={NOTION_TOKEN:'synthetic-provider-token',NOTION_DATA_SOURCE_ID:'example-datasource',OWNER_TOKEN:owner,DEVICE_TOKEN:device,DEVICE_SOURCE:source,RAW_PENDING:rt.r2};
  const ledger=new CaptureLedger({storage:rt.storage},env);env.CAPTURE={idFromName:x=>x,get:()=>ledger};
  const call=(path,method='GET',body,token=owner)=>worker.fetch(new Request('https://example.com'+path,{method,headers:{Authorization:'Bearer '+token,...(body?{'Content-Type':'application/vnd.aloha.capture+json'}:{})},...(body?{body:JSON.stringify(body)}:{})}),env);
  const trace={id:'synthetic-fix-1',kind:'fix',observedAtEpochMs:Date.parse(date),latitude:0,longitude:0,accuracyM:10};
  const entries=[{version:1,capture_id:'example-text',source_id:source,captured_at:date,payloads:[{media_type:'text/plain',data:encode64(utf8.encode('Synthetic text 😀 '.repeat(500)))},{media_type:'application/octet-stream',data:encode64(Uint8Array.of(0,1,2,128,255))},{media_type:'image/png',data:'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a1ioAAAAASUVORK5CYII='}]},{version:1,capture_id:'example-trace',source_id:source,captured_at:date,metadata:{kind:'trace'},payloads:[{media_type:'application/json',data:encode64(utf8.encode(JSON.stringify([trace])))}]}];
  assert.equal((await call('/v1/raw?source='+source,'GET',undefined,'invalid')).status,401);
  assert.equal((await call('/v1/raw?source='+source,'GET',undefined,device)).status,403);
  assert.equal((await call('/v1/capture','POST',{...entries[1],source_id:'other-source'},device)).status,403);
  const responses=await Promise.all(entries.map((e,i)=>call('/v1/capture','POST',e,i?device:owner)));
  assert.ok(responses.every(r=>r.status===202));
  const receipts=await Promise.all(responses.map(r=>r.json()));assert.ok(receipts.every(r=>r.accepted&&!r.stored));assert.deepEqual(receipts[1].ack,[trace.id]);
  assert.equal((await call('/v1/capture','POST',entries[0])).status,202);
  assert.equal((await call('/v1/capture','POST',{...entries[0],payloads:[{media_type:'text/plain',data:'YQ=='}]})).status,409);
  assert.equal(rt.objects.size,2);await ledger.alarm();await ledger.alarm();
  for(const e of entries){
   const status=await (await call('/v1/capture/'+e.capture_id)).json();assert.equal(status.status,'stored');
   const raw=await (await call('/v1/raw/'+e.capture_id)).json();assert.deepEqual(raw.payloads,e.payloads.map(x=>x.data));
  }
  assert.equal(p.pages.length,1);assert.equal(p.children.get(p.pages[0].id).length,2);assert.equal(rt.objects.size,0);
  assert.equal((await call('/v1/trace/inputs?source='+source)).status,404);
  const internal=await ledger.fetch(new Request('https://example.com/v1/trace/inputs?source='+source,{headers:{Authorization:'Bearer '+owner}}));assert.equal(internal.status,200);const input=await internal.json();assert.deepEqual(input.rows,[trace]);assert.equal(input.batches,1);
  const recon=await call('/v1/trace/reconstruct?source='+source);assert.equal(recon.status,200);assert.equal(typeof (await recon.json()).revision,'string');
 }finally{globalThis.fetch=original;}
});
