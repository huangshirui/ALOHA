// Local operator CLI; secrets only from local environment, never output.
import {readFileSync} from 'node:fs';
import {validatePackage,versionOf} from './contract.mjs';
const [mode,arg]=process.argv.slice(2);
if(!['publish','activate','status','disable'].includes(mode)||(['publish','activate'].includes(mode)!==Boolean(arg)))throw Error('Use publish FILE | activate VERSION | status | disable');
const u=new URL(process.env.ALOHA_APP_HOST_URL??'');
if(u.protocol!=='https:'||!['/lite','/lite/'].includes(u.pathname)||u.search||u.hash||u.username||u.password)throw Error('Use the protected HTTPS /lite/ entry');
const access=process.env.CF_ACCESS_TOKEN,publishKey=process.env.APP_PUBLISH_KEY;
if(!access||!/^[-\w]+\.[-\w]+\.[-\w]+$/.test(access)||!publishKey||publishKey.length<32)throw Error('Supply local Access token and publish key via environment');
let path='/_host/'+(mode==='publish'?'package':mode),body,expectedVersion;
if(mode==='publish'){
 const p=validatePackage(JSON.parse(readFileSync(arg,'utf8')));expectedVersion=await versionOf(p);body=JSON.stringify(p);
}
if(mode==='activate'){if(!/^[a-f0-9]{64}$/.test(arg))throw Error('Invalid version');body=JSON.stringify({version:arg});}
const response=await fetch(u.origin+'/lite'+path,{method:mode==='status'?'GET':'POST',headers:{'Cookie':'CF_Authorization='+access,'X-App-Publish-Key':publishKey,Origin:u.origin,'Content-Type':'application/json','X-Requested-With':'XMLHttpRequest'},...(body?{body}:{}),redirect:'error',signal:AbortSignal.timeout(30000)});
const data=await response.json().catch(()=>null);
if(!response.ok||!data?.data)throw Error('Host operation failed: '+response.status);
if(expectedVersion&&data.data.version!==expectedVersion)throw Error('Package version mismatch');
console.log(JSON.stringify(data.data));
