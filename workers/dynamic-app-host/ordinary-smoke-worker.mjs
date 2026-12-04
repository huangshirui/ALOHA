// Synthetic multi-app test exercising real DO RPC and the same Host.
import {AppRunner as Runner,AppInstance as Instance} from './worker.mjs';
import {registry as apps} from './registry.smoke.generated.mjs';
import {createHost} from './ordinary-host.mjs';
export class AppRunner extends Runner{get apps(){return apps}}
export class AppInstance extends Instance{get apps(){return apps}}
const auth=async req=>({userId:req.headers.get('X-Synthetic-User')??'usr_example',spaceId:'spc_example',person:'per_example',base:'/api/v1/spaces/spc_example',call:async(path,init)=>{if(path.endsWith('/models/task/records/query'))return Response.json({data:{items:[{id:'tsk_example',name:'Synthetic task',version:1,status:'pending',assigneePersonIds:['per_example']}],nextCursor:null}});return new Response(null,{status:403})}});
const host=createHost(apps,auth);
const check=(x,m)=>{if(!x)throw Error(m)};
export default {async fetch(req,env){
 if(new URL(req.url).pathname!=='/run'||req.method!=='POST')return new Response('ready');
 try{
 const user='usr_'+crypto.randomUUID(),other='usr_'+crypto.randomUUID();
 const request=(path,u=user,method='GET')=>host.fetch(new Request('https://example.com'+path,{method,headers:{'X-Synthetic-User':u,Origin:'https://example.com','Content-Type':'application/json'},...(method==='POST'?{body:'{}'}:{})}),env);
 check((await request('/lite')).status===308,'mount redirect');
 check((await request('/settings/')).status===404,'peer route denied');
 check((await request('/lite/_host/status')).status===404,'no public publish control');
 check((await request('/lite/')).status===200,'automatic activation and assets');
 const task=await (await request('/lite/api/task')).json();check(task.data.items[0].name==='Synthetic task','real Lite business in DO');
 const read=async u=>(await (await request('/counter/api/count',u,'POST')).json()).data;
 const a=await read(user),b=await read(user),c=await read(other);
 check(a.n===1&&b.n===2&&c.n===1&&a.denied===403,'private data isolation and manifest denial');
 check(await (await request('/counter/')).text()==='Counter','second app');
 return Response.json({ok:true});
 }catch(e){return Response.json({ok:false,error:String(e)},{status:500})}
}};
