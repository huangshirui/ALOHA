import test from 'node:test';
import assert from 'node:assert/strict';
import worker,{CaptureLedger} from '../src/worker.mjs';
import {parseCapture,encode64} from '../src/contract.mjs';
import {SaveQueue} from '../src/queue.mjs';
import {NotionRawStore,StoreError,sha256,inlineParts} from '../src/raw-store.mjs';
const identity={role:'owner'},source='synthetic-source',date='2026-01-01T00:00:00.000Z',enc=new TextEncoder();
const request=(body='hello',over={})=>new Request('https://example.com/v1/capture',{method:'POST',headers:{'X-Capture-Id':'synthetic-1','X-Source':source,'X-Kind':'text','X-Captured-From':date,'Content-Type':'text/plain',...over},body});
function fixture(){
 const ledger=new Map(),objects=new Map(),records=new Map();let alarm=null,now=Date.parse(date),writes=0;
 const storage={get:async k=>structuredClone(ledger.get(k)),put:async(k,v)=>{if(typeof k==='string')ledger.set(k,structuredClone(v));else for(const [id,val] of Object.entries(k))ledger.set(id,structuredClone(val));},delete:async k=>ledger.delete(k),getAlarm:async()=>alarm,setAlarm:async t=>{alarm=t;},deleteAlarm:async()=>{alarm=null;},list:async({prefix,limit,startAfter})=>new Map([...ledger].filter(([k])=>k.startsWith(prefix)&&(!startAfter||k>startAfter)).sort(([a],[b])=>a.localeCompare(b)).slice(0,limit).map(([k,v])=>[k,structuredClone(v)]))};
 const r2={put:async(k,v)=>{if(!objects.has(k))objects.set(k,v);},get:async k=>objects.has(k)?{text:async()=>objects.get(k)}:null,delete:async k=>objects.delete(k)};
 const store={save:async(m,d,marker,mark)=>{if(records.has(m.capture_id))return 'block';if(marker)throw new StoreError(503,'reconciliation_required',undefined,true);await mark('append');records.set(m.capture_id,d);writes++;return 'block';}};
 const make=()=>new SaveQueue(storage,r2,store,()=>now);
 return {make,store,storage,r2,objects,records,advance:()=>{now+=3600001;alarm=null;},writes:()=>writes};
}
test('accepted is durable staging, not provider write; duplicate and immutable conflict',async()=>{
 const f=fixture(),q=f.make(),d=await parseCapture(request(),identity);
 const [a,b]=await Promise.all([q.accept(d),q.accept(d)]);assert.deepEqual(a,b);assert.equal(a.status,'accepted');assert.equal(a.stored,false);assert.equal(f.writes(),0);assert.equal(f.objects.size,1);
 await assert.rejects(q.accept(await parseCapture(request('other'),identity)),{code:'immutable_conflict'});
 await f.make().run();assert.equal((await q.get(d.meta.capture_id)).status,'stored');assert.equal(f.writes(),1);assert.equal(f.objects.size,0);
});
test('lost append response reconciles without duplicate, retains bytes until Stored',async()=>{
 const f=fixture(),save=f.store.save;let once=true;f.store.save=async(...args)=>{const id=await save(...args);if(once){once=false;throw new StoreError(503,'timeout',undefined,true);}return id;};
 const q=f.make(),d=await parseCapture(request(),identity);await q.accept(d);await q.run();assert.equal((await q.get(d.meta.capture_id)).status,'reconciling');assert.equal(f.objects.size,1);f.advance();await f.make().run();assert.equal((await q.get(d.meta.capture_id)).status,'stored');assert.equal(f.writes(),1);
});
test('unresolved writes block without data loss, owner resume preserves marker',async()=>{
 const f=fixture();f.store.save=async(m,d,marker,mark)=>{await mark('append');throw new StoreError(503,'timeout',undefined,true);};
 const q=f.make(),d=await parseCapture(request(),identity);await q.accept(d);for(let i=0;i<12;i++){f.advance();await f.make().run();}
 assert.equal((await q.get(d.meta.capture_id)).status,'blocked');assert.equal(f.objects.size,1);
 await q.resume(d.meta.capture_id);assert.equal((await q.get(d.meta.capture_id)).marker,'append');
});
test('staging repair after interruption before acceptance',async()=>{
 const f=fixture(),q=f.make(),d=await parseCapture(request(),identity),put=f.r2.put;
 f.r2.put=async(...args)=>{await put(...args);throw Error('lost R2 response');};
 await assert.rejects(q.accept(d));assert.equal((await q.get(d.meta.capture_id)).status,'staging');
 await f.make().run();assert.equal((await q.get(d.meta.capture_id)).status,'stored');
});
test('multiple payload metadata and checksum; device scope enforcement',async()=>{
 const body={version:1,capture_id:'multi',source_id:source,captured_at:date,payloads:[{media_type:'text/plain',data:encode64(enc.encode('hello'))},{media_type:'image/png',data:encode64(Uint8Array.of(1,2,3))}]};
 const req=()=>new Request('https://example.com/v1/capture',{method:'POST',headers:{'Content-Type':'application/vnd.aloha.capture+json'},body:JSON.stringify(body)});
 const d=await parseCapture(req(),identity);assert.equal(d.meta.payloads.length,2);assert.equal(d.meta.payloads[0].sha256,await sha256(enc.encode('hello')));
 await assert.rejects(parseCapture(req(),{role:'device',source}),{code:'forbidden'});body.payloads[0].sha256='bad';await assert.rejects(parseCapture(req(),identity),{code:'integrity_failure'});
});
test('Trace validates IDs, source and capture interval',async()=>{
 const r={id:'fix-1',kind:'fix',observedAtEpochMs:Date.parse(date)},headers={'X-Kind':'trace','Content-Type':'application/json'},i={role:'device',source};
 assert.deepEqual((await parseCapture(request(JSON.stringify([r]),headers),i)).ack,['fix-1']);
 await assert.rejects(parseCapture(request(JSON.stringify([r,r]),headers),i),{code:'invalid_trace'});
 await assert.rejects(parseCapture(request('x'.repeat(6*1024*1024+1)),identity),{code:'too_large'});
});
test('small text round trips including unicode and BOM, binary becomes attachment',()=>{
 const s='\uFEFF'+'你好😀'.repeat(1000),b=enc.encode(s),parts=inlineParts({media_type:'text/plain'},b);assert.equal(parts.join(''),s);assert.ok(parts.every(p=>p.length<=1800));assert.equal(inlineParts({media_type:'image/png'},b),null);
});
test('provider root + payload read verifies hash; credentials not sent to signed URL',async()=>{
 const b=enc.encode('hello'),calls=[];const meta={payloads:[{size:5,sha256:await sha256(b)}]};
 const f=async(url,init)=>{calls.push({url,init});return String(url).includes('api.notion.com')?Response.json({results:[{type:'file',file:{type:'file',caption:[{plain_text:'payload:0'}],file:{url:'https://example.com/signed'}}}],has_more:false}):new Response(b);};
 const s=new NotionRawStore({NOTION_TOKEN:'test-only',NOTION_DATA_SOURCE_ID:'example'},f);assert.deepEqual(await s.read({id:'block',meta}),[b]);assert.equal(calls[0].init.headers.Authorization,'Bearer test-only');assert.equal(calls[1].init.headers,undefined);
});
test('unauthenticated request never reaches ledger; device cannot read owner records',async()=>{
 const f=fixture(),env={OWNER_TOKEN:'o'.repeat(40),DEVICE_TOKEN:'d'.repeat(40),DEVICE_SOURCE:source,RAW_PENDING:f.r2};
 const ledger=new CaptureLedger({storage:f.storage},env);env.CAPTURE={idFromName:x=>x,get:()=>ledger};
 assert.equal((await worker.fetch(request(),env)).status,401);
 const headers={Authorization:'Bearer '+env.DEVICE_TOKEN};
 assert.equal((await worker.fetch(request('hi',headers),env)).status,403);
 assert.equal((await worker.fetch(new Request('https://example.com/v1/raw?source='+source,{headers}),env)).status,403);
});
test('Source × UTC Day uses one page for distinct records; splitting and readback',async()=>{
 const f=fixture(),storage=f.storage,s=new NotionRawStore({},fetch,storage),pages=[],blocks=new Map();let n=0;
 s.api=async(path,body,method)=>{
  if(path.endsWith('/query'))return {results:pages,has_more:false};
  if(path==='pages'){const id='page-'+ ++n;pages.push({id});blocks.set(id,[]);return {id};}
  if(path.includes('/children')){
   const id=path.split('/')[1];if(method==='GET')return {results:blocks.get(id)??[],has_more:false};
   for(const b of body.children){const id2='block-'+ ++n;blocks.get(id).push({...b,id:id2});blocks.set(id2,b.toggle.children);}return {};
  }
  throw Error(path);
 };
 const first=await parseCapture(request('中国😀'.repeat(1000)),identity),second=await parseCapture(request('second',{'X-Capture-Id':'synthetic-2'}),identity);
 const mark=async()=>{};
 for(const d of [first,second,first])await s.save({...d.meta,received_at:date},d.data,null,mark);
 assert.equal(pages.length,1);assert.equal(blocks.get(pages[0].id).length,2);
});
test('unsupported MIME becomes reversible attachment parts below free file limit',async()=>{
 const bytes=new Uint8Array(2500000);bytes[0]=19;bytes[2499999]=255;
 const payload={media_type:'application/octet-stream',size:bytes.length,sha256:await sha256(bytes)},saved=new Map(),s=new NotionRawStore({},async url=>new Response(saved.get(String(url))));
 let seq=0;s.upload=async(b,name,mime,caption)=>{assert.equal(mime,'text/markdown');assert.ok(b.length<=3200000);const url='https://example.com/file/'+ ++seq;saved.set(url,b);return {type:'file',file:{type:'file',file:{url},caption:[{plain_text:caption}]}};};
 const blocks=await s.files(payload,bytes,0);s.children=async function*(){yield* blocks;};assert.equal(blocks.length,2);assert.deepEqual((await s.read({id:'example',meta:{payloads:[payload]}}))[0],bytes);
});

test('provider fetch is invoked unbound for Workers runtime compatibility',async()=>{
 let calls=0;
 const fetcher=async function(url,options){assert.equal(this,undefined);calls++;return Response.json({ok:true});};
 const s=new NotionRawStore({NOTION_TOKEN:'synthetic-token',NOTION_DATA_SOURCE_ID:'synthetic-source'},fetcher);
 assert.deepEqual(await s.api('users/me',null,'GET'),{ok:true});assert.equal(calls,1);
});

test('portable manual redirects reject all redirect responses without forwarding secrets',async()=>{
 const calls=[];
 const s=new NotionRawStore({NOTION_TOKEN:'synthetic-token',NOTION_DATA_SOURCE_ID:'synthetic-source'},async(url,options)=>{
  calls.push({url,options});
  assert.equal(options.redirect,'manual');
  return new Response(null,{status:302,headers:{Location:'https://example.com/redirect'}});
 });
 await assert.rejects(s.api('users/me',null,'GET'),{code:'provider_redirect_rejected',uncertain:true});
 await assert.rejects(s.download('https://example.com/file',100),{code:'provider_redirect_rejected',uncertain:true});
 assert.equal(calls.length,2);assert.equal(calls[1].options.headers,undefined);
});
test('request construction and transport failures have distinct safe errors',async()=>{
 let calls=0;
 const bad=new NotionRawStore({NOTION_TOKEN:'synthetic\ninvalid',NOTION_DATA_SOURCE_ID:'synthetic-source'},async()=>{calls++;});
 await assert.rejects(bad.api('users/me',null,'GET'),{code:'provider_request_invalid',uncertain:false});assert.equal(calls,0);
 const network=new NotionRawStore({NOTION_TOKEN:'synthetic-token',NOTION_DATA_SOURCE_ID:'synthetic-source'},async()=>{throw Error('sensitive details never propagated');});
 await assert.rejects(network.api('users/me',null,'GET'),{code:'provider_transport_failed',message:'provider_transport_failed',uncertain:true});
});
