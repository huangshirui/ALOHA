// Internal read-only entrypoint. Only a verified owner Access assertion grants reads.
const unauthorized=()=>Response.json({error:'unauthorized'},{status:401,headers:{'Cache-Control':'no-store'}});
const unavailable=()=>Response.json({error:'unavailable'},{status:503,headers:{'Cache-Control':'no-store'}});
const decode=s=>Uint8Array.from(atob(s.replace(/-/g,'+').replace(/_/g,'/')),c=>c.charCodeAt(0));
const parse=s=>JSON.parse(new TextDecoder().decode(decode(s)));
let cachedKeys;
async function keys(issuer,kid,fetcher){
 if(cachedKeys?.issuer===issuer&&cachedKeys.until>Date.now()&&cachedKeys.keys.some(k=>k.kid===kid))return cachedKeys.keys;
 const res=await fetcher(issuer+'/cdn-cgi/access/certs',{redirect:'manual',signal:AbortSignal.timeout(5000)});
 if(!res.ok||res.status>=300)throw Error('keys');
 const body=await res.json();if(!Array.isArray(body.keys))throw Error('keys');
 cachedKeys={issuer,keys:body.keys,until:Date.now()+300000};return body.keys;
}
export async function verifyTraceOwner(request,env,fetcher=fetch){
 const issuer=env.TRACE_ACCESS_ISSUER,audience=env.TRACE_ACCESS_AUDIENCE,owner=env.TRACE_ACCESS_OWNER;
 if(typeof issuer!=='string'||!/^https:\/\/[a-z0-9-]+\.cloudflareaccess\.com$/.test(issuer)||typeof audience!=='string'||!audience||typeof owner!=='string'||!owner)return false;
 const jwt=request.headers.get('Cf-Access-Jwt-Assertion')??'';
 if(jwt.length>16384||!/^[-_A-Za-z0-9]+\.[-_A-Za-z0-9]+\.[-_A-Za-z0-9]+$/.test(jwt))return false;
 try{
  const [h,p,s]=jwt.split('.'),head=parse(h),claims=parse(p),now=Date.now()/1000;
  if(head.alg!=='RS256'||typeof head.kid!=='string'||!head.kid||claims.iss!==issuer||!Array.isArray(claims.aud)||!claims.aud.includes(audience)||typeof claims.exp!=='number'||!Number.isFinite(claims.exp)||claims.exp<=now||claims.nbf!==undefined&&(typeof claims.nbf!=='number'||claims.nbf>now)||claims.iat!==undefined&&(typeof claims.iat!=='number'||claims.iat>now+30)||typeof claims.sub!=='string'||!claims.sub||typeof claims.email!=='string'||claims.email.toLowerCase()!==owner.toLowerCase())return false;
  const key=(await keys(issuer,head.kid,fetcher)).find(k=>k.kid===head.kid&&k.kty==='RSA'&&(!k.alg||k.alg==='RS256')&&(!k.use||k.use==='sig'));
  if(!key)return false;
  const publicKey=await crypto.subtle.importKey('jwk',key,{name:'RSASSA-PKCS1-v1_5',hash:'SHA-256'},false,['verify']);
  return await crypto.subtle.verify('RSASSA-PKCS1-v1_5',publicKey,decode(s),new TextEncoder().encode(h+'.'+p));
 }catch{return false;}
}
export async function readTrace(request,env,fetcher=fetch){
 const u=new URL(request.url);
 if(request.method!=='GET'||!/^\/v1\/(trace\/(?:reconstruct|inputs)|raw|raw\/[A-Za-z0-9_-]{1,128})$/.test(u.pathname))return new Response(null,{status:404});
 if(!await verifyTraceOwner(request,env,fetcher))return unauthorized();
 if(typeof env.OWNER_TOKEN!=='string'||env.OWNER_TOKEN.length<32||env.OWNER_TOKEN===env.DEVICE_TOKEN||!env.CAPTURE)return unavailable();
 // The single-device Trace experience resolves its source from trusted deployment config.
 if(u.pathname==='/v1/raw'||u.pathname==='/v1/trace/reconstruct'||u.pathname==='/v1/trace/inputs'){
  if(typeof env.DEVICE_SOURCE!=='string'||!/^[A-Za-z0-9_-]{1,128}$/.test(env.DEVICE_SOURCE))return unavailable();
  u.searchParams.set('source',env.DEVICE_SOURCE);
 }
 // Construct a fresh request: never forward client Authorization or identity headers.
 try{return await env.CAPTURE.get(env.CAPTURE.idFromName('owner-v1')).fetch(new Request('https://example.com'+u.pathname+u.search,{headers:{Authorization:'Bearer '+env.OWNER_TOKEN,Accept:'application/json'}}));}catch{return unavailable();}
}
