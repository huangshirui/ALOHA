// files supplied by build-cloud; no credentials or provider identifiers in generated assets.
const headers={'Cache-Control':'no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer','X-Frame-Options':'DENY','Content-Security-Policy':"default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' https://tile.openstreetmap.org; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'"};
const reply=(body,status=200,type='text/plain')=>new Response(body,{status,headers:{...headers,'Content-Type':type}});
// The BFF performs the unchanged L1 reconstruction only after all private pages arrive.
// No raw input is persisted or sent to the browser (unless the raw overlay is requested).
const canonical=v=>v===null||typeof v!=='object'?JSON.stringify(v):Array.isArray(v)?'['+v.map(canonical).join(',')+']':'{'+Object.keys(v).sort().map(k=>JSON.stringify(k)+':'+canonical(v[k])).join(',')+'}';
const err=(code,status)=>reply(JSON.stringify({error:code}),status,'application/json');
async function fullTrace(url,assertion,env){
 if(url.searchParams.has('cursor'))return err('invalid_query',400);
 const params=new URLSearchParams(url.search);const overlay=params.get('include_raw')==='1';params.delete('include_raw');
 const rows=new Map();let batches=0,bytes=0,cursor=null;
 for(let page=0;page<13;page++){
  if(cursor)params.set('cursor',cursor);
  const r=await env.PERCEPTION.fetch(new Request('https://example.com/v1/trace/inputs?'+params,{headers:{'Cf-Access-Jwt-Assertion':assertion,Accept:'application/json'}}));
  if(r.status>=300&&r.status<400)return err('unavailable',503);
  if(!r.ok)return reply(r.body,r.status,'application/json');
  const d=await r.json();if(!Array.isArray(d.rows)||!Number.isSafeInteger(d.bytes)||d.bytes<0||!Number.isSafeInteger(d.batches)||d.batches<0)return err('unavailable',503);
  bytes+=d.bytes;batches+=d.batches;if(bytes>16*1024*1024||batches>192)return err('reconstruction_limit',413);
  for(const row of d.rows){const prior=rows.get(row.id);if(prior&&canonical(prior)!==canonical(row))return err('immutable_observation_conflict',409);rows.set(row.id,row);}
  if(!d.cursor){
   const list=[...rows.values()].sort((a,b)=>a.id.localeCompare(b.id));
   const hash=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(canonical(list)));
   const revision=Array.from(new Uint8Array(hash),x=>x.toString(16).padStart(2,'0')).join('');
   const data=reconstruct(list);const showRaw=overlay||!data.timeline.length;
   const raw=showRaw?list.filter(r=>r.kind==='fix'&&Number.isFinite(r.latitude)&&Number.isFinite(r.longitude)&&Math.abs(r.latitude)<=90&&Math.abs(r.longitude)<=180).map(r=>({latitude:r.latitude,longitude:r.longitude})):undefined;
   return reply(JSON.stringify({revision,...data,batches,...(raw?{raw}: {})}),200,'application/json');
  }
  if(typeof d.cursor!=='string'||d.cursor===cursor)return err('unavailable',503);cursor=d.cursor;
 }
 return err('reconstruction_limit',413);
}
export default {async fetch(req,env){
 const url=new URL(req.url),path=url.pathname;
 if(req.method!=='GET')return reply('Method not allowed',405);
 if(path==='/trace')return new Response(null,{status:302,headers:{...headers,Location:'/trace/'}});
 if(path.startsWith('/trace/api/')){
  const tail=path.slice('/trace/api/'.length);
  if(!/^(trace\/reconstruct|raw|raw\/[A-Za-z0-9_-]{1,128})$/.test(tail))return reply('Not found',404);
  const assertion=req.headers.get('Cf-Access-Jwt-Assertion');
  if(!assertion)return reply('Unauthorized',401);
  if(!env.PERCEPTION)return reply('Unavailable',503);
  try{
   if(tail==='trace/reconstruct')return await fullTrace(url,assertion,env);
   const result=await env.PERCEPTION.fetch(new Request('https://example.com/v1/'+tail+url.search,{headers:{'Cf-Access-Jwt-Assertion':assertion,Accept:'application/json'}}));
   if(result.status>=300&&result.status<400)return reply('Unavailable',503);
   return reply(result.body,result.status,'application/json');
  }catch{return reply('Unavailable',503);}
 }
 const file=files[path];return file?reply(file.body,200,file.type):reply('Not found',404);
}};
