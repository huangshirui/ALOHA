import {test} from 'node:test';import assert from 'node:assert/strict';import {createServer} from '../src/server.mjs';
test('HTTP preview end to end',async()=>{
 const server=createServer();await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));const base='http://127.0.0.1:'+server.address().port+'/trace/';
 try{const page=await fetch(base);assert.equal(page.status,200);assert.match(await page.text(),/ALOHA Trace/);const demo=await fetch(base+'api/demo').then(r=>r.json());assert.equal(demo.version,2);const upload=await fetch(base+'api/reconstruct',{method:'POST',body:'[]'});assert.equal(upload.status,200);assert.equal((await upload.json()).counts.input,0);const invalid=await fetch(base+'api/reconstruct',{method:'POST',body:'{}'});assert.equal(invalid.status,400);}finally{server.close();}
});
