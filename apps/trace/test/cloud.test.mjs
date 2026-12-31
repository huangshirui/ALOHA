import test from 'node:test';
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
const compiled=execFileSync(process.execPath,['apps/trace/src/build-cloud.mjs'],{encoding:'utf8'});
const worker=(await import('data:text/javascript;base64,'+Buffer.from(compiled).toString('base64'))).default;
test('Trace uses existing signed session through private reader; no browser token input or write access',async()=>{
 const assertion='synthetic.payload.signature',calls=[];
 const env={PERCEPTION:{fetch:async r=>{calls.push(r);return Response.json({revision:'example',timeline:[]});}}};
 const req=(path,options={})=>new Request('https://example.com'+path,options);
 const page=await worker.fetch(req('/trace/'),env);assert.equal(page.status,200);assert.doesNotMatch(await page.text(),/owner-token|Owner Token|cloud-source|Source ID/);
 const js=await worker.fetch(req('/trace/cloud.mjs'),env);assert.doesNotMatch(await js.text(),/Authorization|owner-token|Owner Token|cloud-source|Source ID/);
 assert.equal((await worker.fetch(req('/trace/api/raw'),env)).status,401);
 assert.equal((await worker.fetch(req('/trace/api/raw',{method:'POST'}),env)).status,405);
 assert.equal((await worker.fetch(req('/trace/api/raw/../capture',{headers:{'Cf-Access-Jwt-Assertion':assertion}}),env)).status,404);
 const res=await worker.fetch(req('/trace/api/trace/reconstruct?from=example',{headers:{'Cf-Access-Jwt-Assertion':assertion,Authorization:'Bearer untrusted'}}),env);
 assert.equal(res.status,200);assert.equal(res.headers.get('cache-control'),'no-store');assert.equal(calls.length,1);
 assert.equal(new URL(calls[0].url).pathname,'/v1/trace/reconstruct');assert.equal(new URL(calls[0].url).searchParams.has('source'),false);assert.equal(calls[0].headers.get('Cf-Access-Jwt-Assertion'),assertion);assert.equal(calls[0].headers.get('Authorization'),null);
 assert.equal((await worker.fetch(req('/trace/api/raw',{headers:{'Cf-Access-Jwt-Assertion':assertion}}),{})).status,503);
});
