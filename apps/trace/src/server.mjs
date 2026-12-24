// Local-only development server: do not bind publicly. No production credentials or real data collection.
import http from 'node:http';
import fs from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { reconstruct } from './reconstruct.mjs';
const base=new URL('../public/',import.meta.url);
const demo=()=>[0,100,200,300,310,320,330,340,800,810].map((t,i)=>({kind:'fix',id:'synthetic-'+i,sessionId:'demo',observedAtEpochMs:1700000000000+t*1000,latitude:30+Math.max(0,i-3)*.001,longitude:0+(i>=6?.002:0),accuracyM:10,provider:'gps'}));
export function createServer(){return http.createServer(async(req,res)=>{
 const send=(code,type,data)=>{res.writeHead(code,{'Content-Type':type,'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'});res.end(data);};
 try{
  const path=new URL(req.url,'http://localhost').pathname.replace(/^\/trace(?=\/)/,'');
  if(req.method==='GET'&&path==='/api/demo')return send(200,'application/json',JSON.stringify(reconstruct(demo())));
  if(req.method==='POST'&&path==='/api/reconstruct'){let bytes=0,parts=[];for await(const part of req){bytes+=part.length;if(bytes>20*1024*1024)return send(413,'text/plain','too large');parts.push(part);}const rows=JSON.parse(Buffer.concat(parts).toString('utf8'));return send(200,'application/json',JSON.stringify(reconstruct(rows)));}
  const files={'/':'index.html','/index.html':'index.html','/app.mjs':'app.mjs','/manifest.webmanifest':'manifest.webmanifest'};
  if(req.method==='GET'&&files[path])return send(200,path.endsWith('.mjs')?'text/javascript':path.endsWith('.webmanifest')?'application/manifest+json':'text/html; charset=utf-8',await fs.readFile(new URL(files[path],base)));
  return send(404,'text/plain','not found');
 }catch{return send(400,'text/plain','invalid input');}
});}
if(process.argv[1]===fileURLToPath(import.meta.url))createServer().listen(8788,'127.0.0.1',()=>console.log('Trace local test: http://127.0.0.1:8788/trace/'));
