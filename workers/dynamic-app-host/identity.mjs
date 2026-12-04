import {workspaceState,parseWorkspaceSpaces,workspaceView} from '../../packages/contracts/src/workspace.ts';
const security={'Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer'};
const json=(data,status=200)=>Response.json(data,{status,headers:security});
const fail=(error,status)=>json({error},status);
const obj=x=>x&&typeof x==='object'&&!Array.isArray(x);
function origin(s){try{const u=new URL(s);return u.protocol==='https:'&&u.href===u.origin+'/'&&!u.username&&!u.password?u.origin:null}catch{return null}}
async function upstream(base,path,init,fetcher){
  try{const r=await fetcher(base+path,{...init,redirect:'manual'});if(r.status>=300&&r.status<400)return fail('backend_redirect_blocked',502);return r}
  catch{return fail('backend_unavailable',503)}
}
const errorStatus=r=>fail(r.status===401?'not_authenticated':r.status===403?'forbidden':r.status===409?'conflict':r.status===404?'not_found':r.status===400||r.status===422?'invalid_request':'backend_unavailable',[400,401,403,404,409,422,429].includes(r.status)?r.status:503);
async function payload(r){return r.json().catch(()=>null)}
async function readBody(req){if(!req.headers.get('Content-Type')?.startsWith('application/json'))throw Error('json');if(Number(req.headers.get('Content-Length')??0)>20000)throw Error('size');const reader=req.body?.getReader();if(!reader)throw Error('body');let bytes=0,parts=[];for(;;){const {value,done}=await reader.read();if(done)break;bytes+=value.byteLength;if(bytes>20000){await reader.cancel();throw Error('size')}parts.push(value)}const all=new Uint8Array(bytes);let off=0;for(const p of parts){all.set(p,off);off+=p.length}return JSON.parse(new TextDecoder().decode(all))}
export async function authorize(req,env,fetcher=fetch){
  const identity=origin(env.LIFESPACE_IDENTITY_BASE_URL),core=origin(env.LIFESPACE_CORE_BASE_URL),credential=env.LIFESPACE_APPLICATION_CREDENTIAL;
  if(!identity||!core||!credential||!env.ALOHA_WORKSPACE)return fail('backend_not_configured',503);
  const assertion=req.headers.get('Cf-Access-Jwt-Assertion')??'';
  if(assertion.length>32768||!/^[-\w]+\.[-\w]+\.[-\w]+$/.test(assertion))return fail('not_authenticated',401);
  const exchange=await upstream(identity,'/internal/v1/access/tokens',{method:'POST',headers:{Authorization:'Bearer '+credential,'Content-Type':'application/json'},body:JSON.stringify({accessAssertion:assertion,requestedScopes:['profile:read','spaces:read','resources:read','resources:write']})},fetcher);
  if(!exchange.ok)return errorStatus(exchange);
  const token=(await payload(exchange))?.data?.accessToken;
  if(typeof token!=='string'||!token)return fail('invalid_identity_response',502);
  const headers={Authorization:'Bearer '+token,Accept:'application/json','Content-Type':'application/json'};
  const call=(path,init={})=>upstream(core,path,{...init,headers},fetcher);
  const [me,spaces]=await Promise.all([call('/api/v1/me'),call('/api/v1/me/spaces')]);
  if(!me.ok)return errorStatus(me);if(!spaces.ok)return errorStatus(spaces);
  const principal=(await payload(me))?.data?.principal;
  if(principal?.type!=='user'||!/^usr_[A-Za-z0-9_-]+$/.test(principal.id))return fail('invalid_identity_response',502);
  const available=parseWorkspaceSpaces(await payload(spaces));
  if(!available)return fail('invalid_spaces_response',502);
  const binding=await workspaceState(env.ALOHA_WORKSPACE,principal.id,'read');
  if(binding instanceof Response)return binding;
  const view=workspaceView(binding,available);
  if(view.status!=='bound'||!view.space)return fail('workspace_required',409);
  const space=view.space.id,base='/api/v1/spaces/'+space;
  const members=await call(base+'/members');
  if(!members.ok)return errorStatus(members);
  const list=(await payload(members))?.data;
  const person=Array.isArray(list)?list.find(x=>x.userId===principal.id)?.personId:null;
  if(typeof person!=='string'||!/^per_[A-Za-z0-9_-]+$/.test(person))return fail('own_person_not_linked',409);
  return {userId:principal.id,spaceId:space,person,base,call};
}
