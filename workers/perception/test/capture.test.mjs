import test from 'node:test';
import assert from 'node:assert/strict';
import worker,{RawCapture,parseCapture} from '../src/worker.mjs';
import {sha256,StoreError,NotionRawStore} from '../src/raw-store.mjs';
const request=(body='hello',over={})=>new Request('https://example.com/v1/capture',{method:'POST',headers:{'X-Capture-Id':'synthetic-1','X-Source':'synthetic-device','X-Kind':'text','X-Captured-From':'2026-01-01T00:00:00Z','Content-Type':'text/plain',...over},body});
function fixture(){
 const pages=new Map(),ledger=new Map(),uploads=new Map();
 let reads=0,creates=0;
 const store={lookup:async id=>pages.get(id),upload:async(m,b)=>{uploads.set(m.id,b);return m.id;},create:async(m)=>{creates++;pages.set(m.id,m);return m;},read:async(m)=>{reads++;const b=uploads.get(m.id);if(await sha256(b)!==m.sha256)throw new StoreError(503,'integrity_failure');return b;}};
 const storage={get:async k=>ledger.get(k),put:async(k,v)=>ledger.set(k,v)};
 return {store,storage,pages,ledger,uploads,counts:()=>({reads,creates})};
}
test('immutable capture ack, concurrent duplicate only creates once',async()=>{
 const f=fixture(),c=new RawCapture(f.storage,f.store),d=await parseCapture(request());
 const [a,b]=await Promise.all([c.capture(d),c.capture(d)]);
 assert.deepEqual(a,b);assert.equal(a.durable,true);assert.equal(f.counts().creates,1);
 await assert.rejects(c.capture(await parseCapture(request('other'))),{code:'immutable_conflict'});
});
test('create succeeds but response lost: retry verifies existing page',async()=>{
 const f=fixture(),create=f.store.create; f.store.create=async m=>{await create(m);throw Error('lost response');};
 const d=await parseCapture(request());await assert.rejects(new RawCapture(f.storage,f.store).capture(d));
 assert.equal((await new RawCapture(f.storage,f.store).capture(d)).durable,true);assert.equal(f.counts().creates,1);
});
test('uncertain create absent: no automatic duplicate or ACK',async()=>{
 const f=fixture();f.store.create=async()=>{throw Error('timeout');};
 const d=await parseCapture(request());await assert.rejects(new RawCapture(f.storage,f.store).capture(d));
 await assert.rejects(new RawCapture(f.storage,f.store).capture(d),{code:'reconciliation_required'});
});
test('attachment mismatch fails closed, retry recovers',async()=>{
 const f=fixture(),d=await parseCapture(request()),c=new RawCapture(f.storage,f.store);
 const read=f.store.read;
 f.store.read=async()=>{throw new StoreError(503,'integrity_failure');};
 await assert.rejects(c.capture(d),{code:'integrity_failure'});f.store.read=read;
 assert.equal((await c.capture(d)).durable,true);assert.equal(f.counts().creates,1);
});
test('device authorization is write only and source-bound',async()=>{
 const env={OWNER_TOKEN:'o'.repeat(40),DEVICE_TOKEN:'d'.repeat(40),DEVICE_SOURCE:'synthetic-device',CAPTURE:{idFromName:x=>x,get:()=>({fetch:()=>Response.json({ok:true})})}};
 assert.equal((await worker.fetch(request(),env)).status,401);
 const headers={Authorization:'Bearer '+env.DEVICE_TOKEN};
 assert.equal((await worker.fetch(request('hello',headers),env)).status,403);
 assert.equal((await worker.fetch(request('[]',{...headers,'X-Kind':'trace','X-Source':'other'}),env)).status,403);
 assert.equal((await worker.fetch(new Request('https://example.com/v1/raw?source=synthetic-device',{headers}),env)).status,403);
 assert.equal((await worker.fetch(request('[]',{...headers,'X-Kind':'trace'}),env)).status,200);
});
test('trace validates unique observation IDs and bounds',async()=>{
 const row={id:'fix-1',kind:'fix',observedAtEpochMs:Date.parse('2026-01-01T00:00:00Z')};
 const headers={'X-Kind':'trace','Content-Type':'application/json'};
 assert.deepEqual((await parseCapture(request(JSON.stringify([row]),headers))).ack,['fix-1']);
 await assert.rejects(parseCapture(request(JSON.stringify([row,row]),headers)),{code:'invalid_trace'});
 await assert.rejects(parseCapture(request('a'.repeat(4*1024*1024+1))),{code:'too_large'});
});
test('Notion adapter uses authenticated API but never forwards token to attachment URL',async()=>{
 const bytes=new TextEncoder().encode('hello');let calls=[];
 const f=async(url,init)=>{calls.push({url,init});if(String(url).startsWith('https://api.notion.com/'))return Response.json({properties:{Payload:{files:[{type:'file',file:{url:'https://example.com/signed'}}]}}});return new Response(bytes);};
 const s=new NotionRawStore({NOTION_TOKEN:'test-secret',NOTION_DATA_SOURCE_ID:'example'},f);
 assert.equal((await s.read({pageId:'example',bytes:5,sha256:await sha256(bytes)})).byteLength,5);
 assert.equal(calls[0].init.headers.Authorization,'Bearer test-secret');assert.equal(calls[1].init.headers,undefined);
});
