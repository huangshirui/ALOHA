// Run trusted synthetic fixtures only in local workerd; no live secrets or bindings.
import {spawn} from 'node:child_process';
import {mkdtempSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {setTimeout as delay} from 'node:timers/promises';
const temp=mkdtempSync(join(tmpdir(),'aloha-facet-smoke-'));
const port=18765;
const child=spawn('npx',['--no-install','wrangler','dev','--local','--config','runtime-smoke.wrangler.jsonc','--port',String(port),'--persist-to',temp],{cwd:new URL('./',import.meta.url),stdio:['ignore','pipe','pipe'],env:{PATH:process.env.PATH,HOME:process.env.HOME,CI:'true',WRANGLER_SEND_METRICS:'false'}});
let output='';for(const s of [child.stdout,child.stderr])s.on('data',b=>{output=(output+b.toString()).slice(-8000)});
let exit=false;child.on('exit',()=>{exit=true});
try{
 const url='http://127.0.0.1:'+port;
 let ready=false;for(let i=0;i<80;i++){if(exit)break;try{const r=await fetch(url,{signal:AbortSignal.timeout(1000)});if(r.ok&&await r.text()==='ready'){ready=true;break}}catch{}await delay(500)}
 if(!ready)throw Error('Local runtime unavailable');
 const response=await fetch(url+'/run',{method:'POST',signal:AbortSignal.timeout(45000)});
 const result=await response.json();if(!response.ok||result.ok!==true)throw Error('Facet smoke failed: '+JSON.stringify(result));
 console.log('Facet load, RPC, blocked egress, version switch, preserved SQLite, scope isolation and disable passed in local workerd');
} catch(e){console.error(output);throw e}
finally{child.kill('SIGTERM');await delay(500);rmSync(temp,{recursive:true,force:true})}
