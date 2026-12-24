// Build an isolated, synthetic-only Worker preview. No real upload interface or data bindings.
import fs from 'node:fs';
const root=new URL('../',import.meta.url);
const get=p=>fs.readFileSync(new URL(p,root),'utf8');
const files={'/trace/':{type:'text/html; charset=utf-8',body:get('public/index.html').replace('<input type="file" id="file" accept=".json,.jsonl">','<input type="file" id="file" hidden>').replace('选择历史 JSONL，由测试服务重建。','测试部署只使用合成数据，点击示例查看。')},'/trace/app.mjs':{type:'text/javascript',body:get('public/app.mjs')},'/trace/manifest.webmanifest':{type:'application/manifest+json',body:get('public/manifest.webmanifest')}};
const engine=get('src/reconstruct.mjs').replace(/^export /gm,'');
const source=engine+'\nconst files='+JSON.stringify(files)+';\n'+`
const demo=()=>[0,100,200,300,310,320,330,340,800,810].map((t,i)=>({kind:'fix',id:'synthetic-'+i,sessionId:'demo',observedAtEpochMs:1700000000000+t*1000,latitude:30+Math.max(0,i-3)*.001,longitude:i>=6?.002:0,accuracyM:10,provider:'gps'}));
addEventListener('fetch',event=>event.respondWith((async()=>{
 const req=event.request, path=new URL(req.url).pathname;
 const response=(body,status,type)=>new Response(body,{status,headers:{'Content-Type':type,'Cache-Control':'no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer','X-Frame-Options':'DENY'}});
 if(req.method!=='GET')return response('Synthetic preview only',405,'text/plain');
 if(path==='/trace/api/demo')return response(JSON.stringify(reconstruct(demo())),200,'application/json');
 if(path==='/trace')return Response.redirect(new URL('/trace/',req.url),302);
 const file=files[path];return file?response(file.body,200,file.type):response('Not found',404,'text/plain');
})()));
`;
process.stdout.write(source);
