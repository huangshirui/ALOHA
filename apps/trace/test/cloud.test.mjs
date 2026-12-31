import test from 'node:test';
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
const compiled=execFileSync(process.execPath,['apps/trace/src/build-cloud.mjs'],{encoding:'utf8'});
const worker=(await import('data:text/javascript;base64,'+Buffer.from(compiled).toString('base64'))).default;
test('Trace cloud reads only through private binding; denies no credential and writes',async()=>{
 const token='synthetic-token-'.repeat(3),calls=[];
 const env={PERCEPTION:{fetch:async r=>{calls.push(r);return Response.json({revision:'example',timeline:[]});}}};
 const req=(path,options={})=>new Request('https://example.com'+path,options);
 assert.equal((await worker.fetch(req('/trace/'),env)).status,200);
 assert.equal((await worker.fetch(req('/trace/api/raw'),env)).status,401);
 assert.equal((await worker.fetch(req('/trace/api/raw',{method:'POST'}),env)).status,405);
 assert.equal((await worker.fetch(req('/trace/api/raw/../capture',{headers:{Authorization:'Bearer '+token}}),env)).status,404);
 const res=await worker.fetch(req('/trace/api/trace/reconstruct?source=example',{headers:{Authorization:'Bearer '+token}}),env);
 assert.equal(res.status,200);assert.equal(res.headers.get('cache-control'),'no-store');assert.equal(calls.length,1);
 assert.equal(new URL(calls[0].url).pathname,'/v1/trace/reconstruct');
 assert.equal(calls[0].headers.get('Authorization'),'Bearer '+token);
 assert.equal((await worker.fetch(req('/trace/api/raw',{headers:{Authorization:'Bearer '+token}}),{})).status,503);
});
