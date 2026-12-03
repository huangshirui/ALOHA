export const LITE_BASE='/lite/';
export const APP_ID='assistant-lite';
export const PROFILE='assistant-lite.v1';
export const assets=['/','/index.html','/app.js','/style.css','/tokens.css'];
export const fail=(error,status)=>Response.json({error},{status,headers:{'Cache-Control':'private, no-store'}});
export async function boundedText(request,max=524288){
 const reader=request.body?.getReader();if(!reader)throw Error('body');
 let bytes=0,parts=[];for(;;){const {done,value}=await reader.read();if(done)break;bytes+=value.byteLength;if(bytes>max){await reader.cancel();throw Error('size')}parts.push(value)}
 const out=new Uint8Array(bytes);let offset=0;for(const p of parts){out.set(p,offset);offset+=p.length}return new TextDecoder().decode(out);
}
export function validatePackage(p){
 if(!p||Array.isArray(p)||Object.keys(p).sort().join(',')!=='appId,assets,code,profile'||p.appId!==APP_ID||p.profile!==PROFILE||typeof p.code!=='string'||!p.code.trim()||p.code.length>80000)throw Error('package');
 if(!p.assets||Object.keys(p.assets).sort().join(',')!==assets.filter(x=>x!=='/').sort().join(',')||Object.values(p.assets).some(x=>typeof x!=='string'||!x.trim()||x.length>160000))throw Error('assets');
 if(new TextEncoder().encode(JSON.stringify(p)).length>480000)throw Error('size');
 return {appId:APP_ID,profile:PROFILE,code:p.code,assets:Object.fromEntries(assets.filter(x=>x!=='/').map(x=>[x,p.assets[x]]))};
}
export async function versionOf(p){const bytes=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(JSON.stringify(validatePackage(p))));return Array.from(new Uint8Array(bytes),x=>x.toString(16).padStart(2,'0')).join('')}
export function runnerName(scope){if(!/^usr_[A-Za-z0-9_-]+$/.test(scope.userId)||!/^spc_[A-Za-z0-9_-]+$/.test(scope.spaceId)||!/^per_[A-Za-z0-9_-]+$/.test(scope.person))throw Error('scope');return APP_ID+':'+scope.userId+':'+scope.spaceId+':'+scope.person}
// External mount is exact; internal package and business API paths remain root-relative.
export function mountPath(path){
 if(path==='/lite')return {redirect:true};
 if(!path.startsWith(LITE_BASE))return null;
 return {path:path.slice(LITE_BASE.length-1)};
}
export function mountedRequest(req,path){
 const u=new URL(req.url);u.pathname=path;
 return new Request(u,req);
}
export function routeFor(path,method){
 if(assets.includes(path)&&['GET','HEAD'].includes(method))return 'asset';
 if(path.startsWith('/api/')&&['GET','POST','PATCH','DELETE'].includes(method))return 'api';
 if(path==='/_host/status'&&method==='GET')return 'status';
 if(path==='/_host/package'&&method==='POST')return 'publish';
 if(path==='/_host/activate'&&method==='POST')return 'activate';
 if(path==='/_host/disable'&&method==='POST')return 'disable';
 return null;
}
export function oneShot(run){let live=true;return {async invoke(){if(!live)return fail('capability_expired',403);live=false;return run()},close(){live=false}}}
export function sanitizeResponse(r,kind,path,method){
 const headers=new Headers({'Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer','Content-Security-Policy':"default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'"});
 if(!(r instanceof Response)||r.status>=300&&r.status<400)return fail('invalid_app_response',502);
 const type=kind==='api'?'application/json; charset=utf-8':path.endsWith('.js')?'text/javascript; charset=utf-8':path.endsWith('.css')?'text/css; charset=utf-8':'text/html; charset=utf-8';
 if(kind==='asset'&&!r.ok)return fail('asset_unavailable',r.status>=400&&r.status<=599?r.status:502);
 headers.set('Content-Type',type);
 return new Response(method==='HEAD'||r.status===204||r.status===205?null:r.body,{status:r.status,headers});
}
