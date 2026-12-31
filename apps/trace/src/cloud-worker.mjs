// files supplied by build-cloud; no credentials or provider identifiers in generated assets.
const headers={'Cache-Control':'no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer','X-Frame-Options':'DENY','Content-Security-Policy':"default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' https://tile.openstreetmap.org; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'"};
const reply=(body,status=200,type='text/plain')=>new Response(body,{status,headers:{...headers,'Content-Type':type}});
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
   const result=await env.PERCEPTION.fetch(new Request('https://example.com/v1/'+tail+url.search,{headers:{'Cf-Access-Jwt-Assertion':assertion,Accept:'application/json'}}));
   if(result.status>=300&&result.status<400)return reply('Unavailable',503);
   return reply(result.body,result.status,'application/json');
  }catch{return reply('Unavailable',503);}
 }
 const file=files[path];return file?reply(file.body,200,file.type):reply('Not found',404);
}};
