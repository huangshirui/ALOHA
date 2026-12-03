import {test} from 'node:test';import assert from 'node:assert/strict';import {readFileSync} from 'node:fs';
import {compiledBackendSource} from '../../apps/assistant-lite/backend-source.mjs';
import {dispatchApp} from '../../apps/assistant-lite/app-logic.mjs';
const read=p=>readFileSync(new URL('../../apps/assistant-lite/'+p,import.meta.url),'utf8');
test('compiled ordinary logic matches the exact dynamic module source',()=>assert.equal(compiledBackendSource,read('app-logic.mjs')+'\n'+read('facet-app.mjs')));
test('generated shared logic serves assets and invokes only original capability',async()=>{let calls=0;const a={'/index.html':'test'};assert.equal(await (await dispatchApp({kind:'asset',path:'/',method:'GET'},null,a)).text(),'test');assert.equal((await dispatchApp({kind:'asset',path:'/missing',method:'GET'},null,a)).status,404);assert.equal((await dispatchApp({kind:'api'},null,a)).status,403);assert.equal(await (await dispatchApp({kind:'api'},{invoke(){calls++;return new Response('ok')}},a)).text(),'ok');assert.equal(calls,1)});
