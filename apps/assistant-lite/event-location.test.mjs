import {test} from 'node:test';
import assert from 'node:assert/strict';
import {executeAuthorized} from './business.mjs';
import {newRelatedBatch} from './relations.mjs';
const person='per_example',id='evt_example';
const when={kind:'date',start:'2026-01-01',endExclusive:'2026-01-02'};
const location={name:'Synthetic venue',address:'Synthetic address',coordinates:{latitude:1,longitude:2}};
const row={id,version:2,summary:'Example',when,location,status:'active',attendeePersonIds:[person]};
const body={summary:'Example',when};
const req=(path,method='GET',data)=>new Request('https://example.com'+path,{method,headers:{Origin:'https://example.com','Content-Type':'application/json'},...(data?{body:JSON.stringify(data)}:{})});
function scope(owner=true){
 const calls=[];
 const current={...row,attendeePersonIds:[owner?person:'per_other']};
 return {person,base:'',calls,call:async(path,init={})=>{
  calls.push({path,init});
  const input=init.body?JSON.parse(init.body):{};
  const result=path.endsWith('/query')?{items:[current],nextCursor:null}:path.endsWith('/'+id)&&!init.method?current:{...current,...input};
  return Response.json({data:result});
 }};
}
test('Event location round-trips through list and create; ownership is not exposed',async()=>{
 const s=scope();
 const list=await executeAuthorized(req('/api/event?from=2026-01-01&to=2026-01-08&timezone=UTC'),s);
 assert.equal(list.status,200);
 const item=(await list.json()).data.items[0];
 assert.deepEqual(item.location,location);
 assert.equal(item.attendeePersonIds,undefined);
 const created=await executeAuthorized(req('/api/event','POST',{...body,location:{name:'Venue'}}),s);
 assert.equal(created.status,200);
 assert.deepEqual((await created.json()).data.location,{name:'Venue'});
 assert.deepEqual(JSON.parse(s.calls.at(-1).init.body).attendeePersonIds,[person]);
});
test('Event patch preserves location when omitted; explicit null clears; unauthorized changes are denied',async()=>{
 const s=scope();
 const preserved=await executeAuthorized(req('/api/event/'+id,'PATCH',{...body,version:2}),s);
 assert.equal(preserved.status,200);
 assert.deepEqual((await preserved.json()).data.location,location);
 assert.equal(Object.hasOwn(JSON.parse(s.calls.at(-1).init.body),'location'),false);
 const cleared=await executeAuthorized(req('/api/event/'+id,'PATCH',{...body,version:2,location:null}),s);
 assert.equal(cleared.status,200);
 assert.equal((await cleared.json()).data.location,null);
 for(const [owner,version,status] of [[false,2,403],[true,1,409]]){
  const other=scope(owner);
  assert.equal((await executeAuthorized(req('/api/event/'+id,'PATCH',{...body,version,location:null}),other)).status,status);
  assert.ok(!other.calls.some(c=>c.init.method==='PATCH'));
 }
 const invalid=scope();
 assert.equal((await executeAuthorized(req('/api/event','POST',{...body,location:'Venue'}),invalid)).status,422);
 assert.equal(invalid.calls.length,0);
});
test('Activity related Event creation uses the same canonical Location',()=>{
 const batch=newRelatedBatch('act_example',{model:'event',data:{...body,location}},person);
 assert.deepEqual(batch.operations[0].data.location,location);
 assert.deepEqual(batch.operations[0].data.attendeePersonIds,[person]);
 assert.equal(batch.atomicConsistency,true);
});
