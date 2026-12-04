// Manual, single-environment release, never deploys the independent baseline.
import {spawnSync} from 'node:child_process';
import {readFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {createInterface} from 'node:readline/promises';
import {assertConfig,requiredSecrets} from './release-contract.mjs';
const root=fileURLToPath(new URL('../../',import.meta.url)),dir=fileURLToPath(new URL('./',import.meta.url));
const mode=process.argv[2];
if(!['--check','--init','--deploy'].includes(mode)||process.argv.length!==3)throw Error('Use --check, --init, or --deploy');
const isWindows=process.platform==='win32';
const opts={...process.env,WRANGLER_LOG:'error',WRANGLER_LOG_SANITIZE:'true',WRANGLER_SEND_METRICS:'false'};
function run(bin,args,cwd=root,capture=false){
 const r=spawnSync(bin,args,{cwd,encoding:'utf8',stdio:capture?['ignore','pipe','pipe']:'inherit',shell:isWindows&&['npm.cmd','npx.cmd'].includes(bin),env:opts});
 if(r.status!==0)throw Error(bin+' failed; release stopped');return capture?r.stdout.trim():'';
}
const npm=isWindows?'npm.cmd':'npm',npx=isWindows?'npx.cmd':'npx';
const wr=(args,capture=false)=>run(npx,['--no-install','wrangler',...args],dir,capture);
if(run('git',['branch','--show-current'],root,true)!=='experiment/assistant-lite')throw Error('Only experiment/assistant-lite may release');
if(run('git',['status','--porcelain','--untracked-files=normal'],root,true))throw Error('Clean worktree required');
const config=JSON.parse(readFileSync(new URL('./wrangler.jsonc',import.meta.url),'utf8'));assertConfig(config);
run(npm,['run','check']);
run(process.execPath,['workers/dynamic-app-host/build-apps.mjs']);
run(process.execPath,['workers/dynamic-app-host/build-apps.mjs','--check']);
run(process.execPath,['workers/dynamic-app-host/build-apps.mjs','--smoke']);
run(process.execPath,['--experimental-strip-types','--test','apps/assistant-lite/query.test.mjs','apps/assistant-lite/handler.test.mjs','apps/assistant-lite/relations.test.mjs','workers/dynamic-app-host/contract.test.mjs','workers/dynamic-app-host/release-contract.test.mjs','workers/dynamic-app-host/backend.test.mjs','workers/dynamic-app-host/app-contract.test.mjs']);
run(process.execPath,['workers/dynamic-app-host/runtime-smoke.mjs','ordinary']);
wr(['deploy','--dry-run']);
if(mode==='--check'){console.log('All local checks passed; no deployment');process.exit(0)}
if(!process.stdin.isTTY)throw Error('Interactive confirmation required');
const account=process.env.CLOUDFLARE_ACCOUNT_ID,token=process.env.CLOUDFLARE_API_TOKEN;
if(!/^[a-f0-9]{32}$/.test(account??'')||!token)throw Error('Supply Cloudflare account and token in local environment');
const base='https://api.cloudflare.com/client/v4/accounts/'+account;
const headers={Authorization:'Bearer '+token};
async function get(path){
 const r=await fetch(base+path,{headers,redirect:'error'});
 const p=await r.json().catch(()=>null);
 if(!r.ok||!p?.success)throw Error('Cloudflare metadata check failed');return p.result;
}
const scripts=await get('/workers/scripts');if(!Array.isArray(scripts))throw Error('Unexpected script list');
if(!scripts.some(x=>x.id==='aloha-app-settings'))throw Error('Settings Worker missing');
const existing=scripts.some(x=>x.id===config.name);
if(mode==='--init'&&existing)throw Error('Worker already exists; use --deploy');
if(mode==='--deploy'&&!existing)throw Error('Worker absent; use --init first');
if(mode==='--deploy'){
 const secrets=await get('/workers/scripts/'+config.name+'/secrets');
 if(!Array.isArray(secrets))throw Error('Unexpected secrets metadata');
 for(const name of requiredSecrets)if(!secrets.some(x=>x.name===name))throw Error('Missing secret: '+name);
}
const rl=createInterface({input:process.stdin,output:process.stdout});
const phrase=mode==='--init'?'INIT_ALOHA_DYNAMIC_APP_HOST':'DEPLOY_ALOHA_DYNAMIC_APP_HOST';
const answer=await rl.question('Verify the reviewed CI commit and intended account. Type '+phrase+': ');rl.close();
if(answer!==phrase)throw Error('Release not confirmed');
wr(['deploy']);
console.log('Only dynamic app host deployed; route activation is separate. Reviewed compiled application release activates on first authenticated access.');
