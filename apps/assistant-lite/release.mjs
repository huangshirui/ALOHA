// Explicit, local, single-environment release. No automatic deployments.
import {spawnSync} from 'node:child_process';
import {readFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {createInterface} from 'node:readline/promises';
const root=fileURLToPath(new URL('../../',import.meta.url));
const app=fileURLToPath(new URL('./',import.meta.url));
const mode=process.argv[2];
if(!['--check','--bootstrap','--deploy'].includes(mode)||process.argv.length!==3)throw Error('Use --check, --bootstrap or --deploy');
function run(bin,args,cwd=root,capture=false){
 const r=spawnSync(bin,args,{cwd,encoding:'utf8',stdio:capture?['ignore','pipe','pipe']:'inherit',shell:false,env:{...process.env,WRANGLER_LOG:'error',WRANGLER_LOG_SANITIZE:'true',WRANGLER_SEND_METRICS:'false'}});
 if(r.status!==0)throw Error(bin+' failed; release stopped');
 return capture?r.stdout.trim():'';
}
const npm=process.platform==='win32'?'npm.cmd':'npm';
const npx=process.platform==='win32'?'npx.cmd':'npx';
const wr=(args,capture=false)=>run(npx,['--no-install','wrangler',...args],app,capture);
if(run('git',['branch','--show-current'],root,true)!=='experiment/assistant-lite')throw Error('Only experiment/assistant-lite may release');
if(run('git',['status','--porcelain','--untracked-files=normal'],root,true))throw Error('Clean worktree required');
const c=JSON.parse(readFileSync(new URL('./wrangler.jsonc',import.meta.url),'utf8'));
if(c.name!=='aloha-assistant-lite'||c.main!=='worker.mjs'||c.workers_dev!==false||c.preview_urls!==false||c.keep_vars!==true||c.route||c.routes||c.vars||c.env||c.previews||c.services?.length!==1||c.services[0].binding!=='ALOHA_WORKSPACE'||c.services[0].service!=='aloha-app-settings'||c.services[0].entrypoint!=='WorkspaceReader')throw Error('Unsafe release configuration');
run(npm,['run','check']);
run(process.execPath,['--experimental-strip-types','--test','apps/assistant-lite/query.test.mjs','apps/assistant-lite/handler.test.mjs','apps/assistant-lite/relations.test.mjs']);
wr(['deploy','--dry-run']);
if(mode==='--check'){console.log('Assistant Lite checks passed; no deployment');process.exit(0)}
if(!process.stdin.isTTY)throw Error('Interactive local deployment required');
if(mode==='--bootstrap'){
 // No ambiguous failure may be interpreted as absence. Require an authenticated
 // account listing via the API (account id/token stay in the local environment).
 const account=process.env.CLOUDFLARE_ACCOUNT_ID,token=process.env.CLOUDFLARE_API_TOKEN;
 if(!account||!token)throw Error('Bootstrap requires locally supplied Cloudflare account ID and API token');
 const res=await fetch('https://api.cloudflare.com/client/v4/accounts/'+encodeURIComponent(account)+'/workers/scripts',{headers:{Authorization:'Bearer '+token}});
 const p=await res.json().catch(()=>null);
 if(!res.ok||!p?.success||!Array.isArray(p.result))throw Error('Cannot verify Worker absence');
 if(p.result.some(x=>x.id===c.name))throw Error('Worker already exists; use configured release');
 if(!p.result.some(x=>x.id==='aloha-app-settings'))throw Error('Expected Settings Worker is absent');
}else{
 const names=JSON.parse(wr(['secret','list','--format','json'],true));
 if(!Array.isArray(names))throw Error('Cannot verify secret names');
 for(const name of ['LIFESPACE_APPLICATION_CREDENTIAL','LIFESPACE_IDENTITY_BASE_URL','LIFESPACE_CORE_BASE_URL'])if(!names.some(x=>x.name===name))throw Error('Missing binding: '+name);
}
const rl=createInterface({input:process.stdin,output:process.stdout});
const phrase=mode==='--bootstrap'?'BOOTSTRAP_ALOHA_ASSISTANT_LITE':'DEPLOY_ALOHA_ASSISTANT_LITE';
const answer=await rl.question('Review exact CI commit, account and release boundary. Type '+phrase+': ');rl.close();
if(answer!==phrase)throw Error('Release not confirmed');
wr(['deploy']);
console.log('Only Assistant Lite Worker deployed; domain and Access activation are separate.');
