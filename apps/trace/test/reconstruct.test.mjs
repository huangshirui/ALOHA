import test from 'node:test';
import assert from 'node:assert/strict';
import { reconstruct } from '../src/reconstruct.mjs';
import { TraceRepository } from '../src/repository.mjs';
const p=(i,t,x=0,y=0,extra={})=>({kind:'fix',id:'synthetic-'+i,sessionId:'test',observedAtEpochMs:1700000000000+t*1000,latitude:y/111195,longitude:x/111195,accuracyM:8,provider:'gps',...extra});
test('stationary, route bend and true gap',()=>{
 const rows=[p(1,0),p(2,150,1),p(3,300,2),p(4,310,100),p(5,320,200),p(6,330,200,100),p(7,700,1000,100),p(8,710,1100,100)];
 const r=reconstruct(rows);assert.equal(r.stops.length,1);assert.equal(r.gaps.length,1);
 assert.ok(r.moves.flatMap(m=>m.points).some(x=>x.id==='synthetic-5'&&!x.interpolated));
 assert.ok(r.moves.flatMap(m=>m.points).some(x=>x.interpolated));
});
test('isolated jump excluded, original unchanged',()=>{
 const rows=[p(1,0),p(2,10,500,500,{accuracyM:90}),p(3,20,5)];const before=JSON.stringify(rows);
 assert.deepEqual(reconstruct(rows).rejected,['synthetic-2']);assert.equal(JSON.stringify(rows),before);
});
test('idempotent upload, scope isolation, recomputation and immutable conflicts',()=>{
 const db=new TraceRepository(),one=p(1,0),two=p(2,10,100);
 assert.deepEqual(db.ingest('a',[one]).ack,[one.id]);const first=db.get('a');
 db.ingest('a',[one]);assert.equal(db.get('a'),first);
 db.ingest('a',[two]);assert.notEqual(db.get('a').revision,first.revision);
 assert.equal(db.get('b').counts.input,0);
 assert.throws(()=>db.ingest('a',[{...one,longitude:9}]));
 assert.deepEqual(db.get('a',{force:true}),db.get('a'));
});
test('session and recorded runtime gaps cannot be silently joined',()=>{
 const rows=[p(1,0),p(2,10,10),p(3,600,12),p(4,610,12,0,{sessionId:'other'}),{kind:'event',id:'gap',sessionId:'test',event:'runtime_gap',epochMs:1700000600000,fromElapsedMs:10000,toElapsedMs:600000}];
 assert.deepEqual(reconstruct(rows).gaps.map(x=>x.reason),['runtime_gap','session_boundary']);
});
