import test from 'node:test';
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
const compiled=execFileSync(process.execPath,['apps/trace/src/build-cloud.mjs'],{encoding:'utf8'});
const worker=(await import('data:text/javascript;base64,'+Buffer.from(compiled).toString('base64'))).default;
test('Trace uses existing signed session through private reader; no browser token input or write access',async()=>{
 const assertion='synthetic.payload.signature',calls=[];
 const env={PERCEPTION:{fetch:async r=>{calls.push(r);return Response.json({rows:[],bytes:0,batches:0,cursor:null});}}};
 const req=(path,options={})=>new Request('https://example.com'+path,options);
 const page=await worker.fetch(req('/trace/'),env);assert.equal(page.status,200);assert.doesNotMatch(await page.text(),/owner-token|Owner Token|cloud-source|Source ID/);
 const js=await worker.fetch(req('/trace/cloud.mjs'),env);assert.doesNotMatch(await js.text(),/Authorization|owner-token|Owner Token|cloud-source|Source ID/);
 assert.equal((await worker.fetch(req('/trace/api/raw'),env)).status,401);
 assert.equal((await worker.fetch(req('/trace/api/raw',{method:'POST'}),env)).status,405);
 assert.equal((await worker.fetch(req('/trace/api/raw/../capture',{headers:{'Cf-Access-Jwt-Assertion':assertion}}),env)).status,404);
 const res=await worker.fetch(req('/trace/api/trace/reconstruct?from=example',{headers:{'Cf-Access-Jwt-Assertion':assertion,Authorization:'Bearer untrusted'}}),env);
 assert.equal(res.status,200);assert.equal(res.headers.get('cache-control'),'no-store');assert.equal(calls.length,1);
 assert.equal(new URL(calls[0].url).pathname,'/v1/trace/inputs');assert.equal(new URL(calls[0].url).searchParams.has('source'),false);assert.equal(calls[0].headers.get('Cf-Access-Jwt-Assertion'),assertion);assert.equal(calls[0].headers.get('Authorization'),null);
 assert.equal((await worker.fetch(req('/trace/api/raw',{headers:{'Cf-Access-Jwt-Assertion':assertion}}),{})).status,503);
});

// More than the old 40-batch bound, with continuous observations across private pages.
test('full-day reads all pages, reconstructs once, and never exposes internal input API',async()=>{
 const assertion='synthetic.payload.signature',calls=[];
 const raw=Array.from({length:81},(_,i)=>({id:'example-'+i,kind:'fix',sessionId:'synthetic',epochMs:1700000000000+i*60000,latitude:0,longitude:i*0.001,accuracyM:10}));
 const env={PERCEPTION:{fetch:async r=>{calls.push(r);const u=new URL(r.url),i=Number(u.searchParams.get('cursor')??'0');const rows=raw.slice(i,i+16);return Response.json({rows,bytes:1000,batches:rows.length,cursor:i+16<raw.length?String(i+16):null});}}};
 const req=path=>new Request('https://example.com'+path,{headers:{'Cf-Access-Jwt-Assertion':assertion}});
 const r=await worker.fetch(req('/trace/api/trace/reconstruct?include_raw=1'),env);assert.equal(r.status,200);const data=await r.json();assert.equal(data.batches,81);assert.equal(data.counts.input,81);assert.equal(data.raw.length,81);assert.equal(calls.length,6);assert.ok(data.timeline.length);
 assert.equal((await worker.fetch(req('/trace/api/trace/inputs'),env)).status,404);
 const partial=await worker.fetch(req('/trace/api/trace/reconstruct'),{PERCEPTION:{fetch:async()=>Response.json({rows:[],bytes:0,batches:16,cursor:'same'})}});assert.equal(partial.status,503);
});
