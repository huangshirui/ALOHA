import test from 'node:test';
import assert from 'node:assert/strict';
import {readTrace} from '../src/trace-reader.mjs';
const enc=x=>Buffer.from(typeof x==='string'?x:JSON.stringify(x)).toString('base64url');
const pair=await crypto.subtle.generateKey({name:'RSASSA-PKCS1-v1_5',modulusLength:2048,publicExponent:new Uint8Array([1,0,1]),hash:'SHA-256'},true,['sign','verify']);
const jwk={...await crypto.subtle.exportKey('jwk',pair.publicKey),kid:'synthetic-key',alg:'RS256',use:'sig'};
const issuer='https://example.cloudflareaccess.com',aud='synthetic-aud',owner='owner@example.com',token='synthetic-owner-token-'.repeat(2);
const now=Math.floor(Date.now()/1000),claims={iss:issuer,aud:[aud],email:owner,sub:'synthetic-user',iat:now-5,exp:now+60};
async function sign(overrides={},header={}){const data=enc({alg:'RS256',kid:jwk.kid,...header})+'.'+enc({...claims,...overrides});return data+'.'+Buffer.from(await crypto.subtle.sign('RSASSA-PKCS1-v1_5',pair.privateKey,new TextEncoder().encode(data))).toString('base64url');}
const calls=[];const env={TRACE_ACCESS_ISSUER:issuer,TRACE_ACCESS_AUDIENCE:aud,TRACE_ACCESS_OWNER:owner,OWNER_TOKEN:token,DEVICE_SOURCE:'example-device',DEVICE_TOKEN:'synthetic-device-'.repeat(3),CAPTURE:{idFromName:x=>x,get:()=>({fetch:async req=>{calls.push(req);return Response.json({items:[]});}})}};
const fetcher=async(url,options)=>{assert.equal(url,issuer+'/cdn-cgi/access/certs');assert.equal(options.redirect,'manual');return Response.json({keys:[jwk]});};
const req=(jwt,path='/v1/raw',method='GET')=>new Request('https://example.com'+path,{method,headers:{...(jwt?{'Cf-Access-Jwt-Assertion':jwt}:{}),Authorization:'Bearer synthetic-untrusted-client'}});
test('only verified owner assertion reaches read-only ledger; no browser credential forwarded',async()=>{
 const jwt=await sign();assert.equal((await readTrace(req(jwt),env,fetcher)).status,200);assert.equal(calls.length,1);assert.equal(calls[0].headers.get('Authorization'),'Bearer '+token);assert.equal(calls[0].headers.get('Cf-Access-Jwt-Assertion'),null);assert.equal(new URL(calls[0].url).searchParams.get('source'),'example-device');
 for(const invalid of [null,'fake',jwt.slice(0,-12)+'AAAAAAAAAAAA',await sign({aud:['other']}),await sign({iss:'https://other.cloudflareaccess.com'}),await sign({email:'other@example.com'}),await sign({exp:now-1}),await sign({nbf:now+60}),await sign({},{alg:'none'}),await sign({},{kid:'unknown'})])assert.equal((await readTrace(req(invalid),env,fetcher)).status,401);
 assert.equal((await readTrace(req(jwt),{...env,TRACE_ACCESS_OWNER:undefined},fetcher)).status,401);
 assert.equal((await readTrace(req(jwt),{...env,OWNER_TOKEN:undefined},fetcher)).status,503);
 for(const path of ['/v1/capture','/v1/capture/id/resume','/v1/raw/../capture'])assert.equal((await readTrace(req(jwt,path),env,fetcher)).status,404);
 assert.equal((await readTrace(req(jwt,'/v1/raw','POST'),env,fetcher)).status,404);assert.equal(calls.length,1);
 assert.equal((await readTrace(req(jwt,'/v1/trace/reconstruct?source=other&from=example'),env,fetcher)).status,200);
 const resolved=new URL(calls[1].url);assert.equal(resolved.searchParams.get('source'),'example-device');assert.equal(resolved.searchParams.get('from'),'example');
 for(const source of [undefined,'','bad/source'])assert.equal((await readTrace(req(jwt),{...env,DEVICE_SOURCE:source},fetcher)).status,503);
 assert.equal(calls.length,2);
 assert.equal((await readTrace(req(jwt,'/v1/trace/inputs?source=other'),env,fetcher)).status,200);assert.equal(new URL(calls[2].url).searchParams.get('source'),'example-device');
 const fresh=await sign({},{kid:'unknown-redirect'});assert.equal((await readTrace(req(fresh),env,async()=>new Response(null,{status:302,headers:{Location:'https://example.com/'}}))).status,401);assert.equal(calls.length,3);
});
