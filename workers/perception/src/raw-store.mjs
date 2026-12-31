export class StoreError extends Error {
 constructor(status,code,retryAfter,uncertain=false){super(code);this.status=status;this.code=code;this.retryAfter=retryAfter;this.uncertain=uncertain;}
}
export const sha256=async bytes=>Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes)),x=>x.toString(16).padStart(2,'0')).join('');
const encoder=new TextEncoder(),decoder=new TextDecoder('utf-8',{fatal:true,ignoreBOM:true});
const chunks=s=>{const c=Array.from(s),a=[];for(let i=0;i<c.length;i+=900)a.push(c.slice(i,i+900).join(''));return a;};
const rich=s=>chunks(s).map(content=>({type:'text',text:{content}}));
const plain=r=>(r??[]).map(x=>x.plain_text??x.text?.content??'').join('');
const prefix='ALOHA_RAW_V1 ';
const bytes64=s=>Uint8Array.from(atob(s),c=>c.charCodeAt(0));
const base64=bytes=>{let s='';for(let i=0;i<bytes.length;i+=8192)s+=String.fromCharCode(...bytes.subarray(i,i+8192));return btoa(s);};
const fileTypes={'image/jpeg':'jpg','image/png':'png','image/gif':'gif','image/webp':'webp','image/heic':'heic','image/tiff':'tiff','application/pdf':'pdf','audio/mpeg':'mp3','audio/wav':'wav','audio/ogg':'ogg','video/mp4':'mp4','text/markdown':'md'};
const integrity=()=>new StoreError(503,'integrity_failure');
// Older Workers compatibility dates reject redirect:'error' before I/O.
// Manual mode is portable and never forwards credentials to a redirect target.
const isRedirect=status=>[301,302,303,307,308].includes(status);
async function fetchNoRedirect(fetcher,url,options={}){
 let signal;
 try{signal=AbortSignal.timeout(15000);new Request(url,{...options,redirect:'manual',signal});}
 catch{throw new StoreError(503,'provider_request_invalid');}
 let response;
 try{response=await fetcher(url,{...options,redirect:'manual',signal});}
 catch{throw new StoreError(503,signal.aborted?'provider_timeout':'provider_transport_failed',undefined,true);}
 if(isRedirect(response.status)){
  await response.body?.cancel().catch(()=>{});
  throw new StoreError(503,'provider_redirect_rejected',undefined,true);
 }
 return response;
}
export function inlineParts(meta,bytes){
 if(!/^(text\/|application\/(json|xml)(;|$))/.test(meta.media_type)||bytes.length>24000)return null;
 let s;try{s=decoder.decode(bytes);}catch{return null;}
 return chunks(s);
}
export class NotionRawStore {
 constructor(env,fetcher=fetch,storage=null){this.storage=storage;this.token=env.NOTION_TOKEN;this.source=env.NOTION_DATA_SOURCE_ID;this.fetcher=(input,init)=>fetcher(input,init);this.tail=Promise.resolve();this.next=0;}
 async api(path,body,method='POST'){
  if(!this.token||!this.source)throw new StoreError(503,'not_configured');
  const run=async()=>{
   await new Promise(r=>setTimeout(r,Math.max(0,this.next-Date.now())));this.next=Date.now()+400;
   const headers={Authorization:'Bearer '+this.token,'Notion-Version':'2026-12-01'};
   const multipart=body instanceof FormData;if(!multipart)headers['Content-Type']='application/json';
   const response=await fetchNoRedirect(this.fetcher,'https://api.notion.com/v1/'+path,{method,headers,body:body==null?undefined:multipart?body:JSON.stringify(body)});
   if(!response.ok){const retry=response.headers.get('Retry-After');if(retry)this.next=Math.max(this.next,Date.now()+Math.min(600000,Number(retry)*1000||0));throw new StoreError(response.status===429?429:503,'provider_'+response.status,retry,response.status>=500||response.status===409);}
   try{return await response.json();}catch{throw new StoreError(503,'provider_response_invalid',undefined,true);}
  };
  const p=this.tail.then(run);this.tail=p.catch(()=>{});return p;
 }
 async *pages(path,body,method='POST'){let cursor;do{const p=await this.api(path+(method==='GET'?'?page_size=100'+(cursor?'&start_cursor='+encodeURIComponent(cursor):''):''),method==='GET'?null:{...body,page_size:100,...(cursor?{start_cursor:cursor}:{})},method);yield* p.results;cursor=p.has_more?p.next_cursor:null;}while(cursor);}
 async bucket(meta,uncertain,mark){
  const day=meta.captured_at.slice(0,10),key=meta.source_id+' × '+day,ledgerKey='bucket:'+key;
  const reservation=await this.storage?.get(ledgerKey);if(reservation?.page)return reservation.page;
  const rows=[];for await(const p of this.pages('data_sources/'+this.source+'/query',{filter:{and:[{property:'Capture ID',title:{equals:key}},{property:'Source',rich_text:{equals:meta.source_id}}]}}))rows.push(p);
  if(rows.length>1)throw new StoreError(503,'duplicate_bucket');
  if(rows.length===1){await this.storage?.put(ledgerKey,{page:rows[0].id});return rows[0].id;}
  if(uncertain||reservation?.pending)throw new StoreError(503,'bucket_reconciliation_required',undefined,true);
  await this.storage?.put(ledgerKey,{pending:true});await mark('bucket');
  try{const p=await this.api('pages',{parent:{type:'data_source_id',data_source_id:this.source},properties:{'Capture ID':{title:rich(key)},Source:{rich_text:rich(meta.source_id)},Captured:{date:{start:day}}}});await this.storage?.put(ledgerKey,{page:p.id});return p.id;}
  catch(e){if(e instanceof StoreError&&!e.uncertain){await this.storage?.delete(ledgerKey);await mark(null);}throw e;}
 }
 async *children(id){yield* this.pages('blocks/'+id+'/children',null,'GET');}
 async find(page,id){let found=null;for await(const b of this.children(page)){
  if(b.type!=='toggle')continue;
  const s=plain(b.toggle.rich_text);if(!s.startsWith(prefix))continue;
  let m;try{m=JSON.parse(s.slice(prefix.length));}catch{throw integrity();}
  if(m.capture_id!==id)continue;if(found)throw new StoreError(503,'duplicate_capture');found={id:b.id,meta:m};
 }return found;}
 async upload(bytes,name,mime,caption){
  const u=await this.api('file_uploads',{mode:'single_part',filename:name,content_type:mime});
  const form=new FormData();form.append('file',new Blob([bytes],{type:mime}),name);
  const result=await this.api('file_uploads/'+u.id+'/send',form);if(result.status!=='uploaded')throw new StoreError(503,'upload_incomplete');
  return {object:'block',type:'file',file:{type:'file_upload',file_upload:{id:u.id},caption:rich(caption)}};
 }
 async files(p,bytes,i){
  const mime=p.media_type.split(';')[0].toLowerCase(),ext=fileTypes[mime];
  if(ext)return [await this.upload(bytes,'payload-'+i+'.'+ext,mime,'payload:'+i)];
  // Notion rejects unknown MIME/extension pairs. A reversible ASCII armor
  // uses documented Markdown file support, with parts below the Free 5 MB cap.
  const files=[];for(let off=0,j=0;off<bytes.length;off+=2400000,j++){
   const text=base64(bytes.subarray(off,off+2400000));
   files.push(await this.upload(encoder.encode(text),'payload-'+i+'-'+j+'.md','text/markdown','armor:'+i+':'+j));
  }return files;
 }
 async append(page,meta,data,mark){
  const children=[];
  for(let i=0;i<data.length;i++){
   const bytes=bytes64(data[i]),parts=inlineParts(meta.payloads[i],bytes);
   if(parts&&children.length+parts.length<=80){for(let j=0;j<parts.length;j++)children.push({object:'block',type:'code',code:{language:'plain text',rich_text:rich(parts[j]),caption:rich('payload:'+i+':'+j)}});}
   else children.push(...await this.files(meta.payloads[i],bytes,i));
  }
  const root={object:'block',type:'toggle',toggle:{rich_text:rich(prefix+JSON.stringify(meta)),children}};
  if(children.length>100||encoder.encode(JSON.stringify(root)).length>450000)throw new StoreError(503,'block_limit');
  await mark('append');
  try{await this.api('blocks/'+page+'/children',{children:[root]},'PATCH');}
  catch(e){if(e instanceof StoreError&&!e.uncertain)await mark(null);throw e;}
 }
 async download(value,max){const url=new URL(value);if(url.protocol!=='https:'||url.username||url.password)throw integrity();const r=await fetchNoRedirect(this.fetcher,url);if(!r.ok||!r.body)throw integrity();const reader=r.body.getReader(),parts=[];let n=0;try{while(true){const {done,value}=await reader.read();if(done)break;n+=value.length;if(n>max){await reader.cancel();throw integrity();}parts.push(value);}}finally{reader.releaseLock();}const out=new Uint8Array(n);let off=0;for(const x of parts){out.set(x,off);off+=x.length;}return out;}
 async read(record){
  const lists=record.meta.payloads.map(()=>[]);
  for await(const block of this.children(record.id)){
   const b=block[block.type],tag=plain(b?.caption),m=tag.match(/^(payload|armor):(\d+)(?::(\d+))?$/);
   if(!m||!lists[Number(m[2])])throw integrity();const list=lists[Number(m[2])];
   if(m[1]==='payload'&&block.type==='code'&&m[3]!==undefined)list.push({part:Number(m[3]),text:plain(b.rich_text)});
   else if(block.type==='file'&&b.type==='file'&&(m[1]==='armor'?m[3]!==undefined:m[3]===undefined))list.push({url:b.file.url,...(m[1]==='armor'?{part:Number(m[3]),armor:true}:{})});
   else throw integrity();
  }
  const result=[];
  for(let i=0;i<lists.length;i++){
   const list=lists[i],p=record.meta.payloads[i];let bytes;
   if(list.length===1&&list[0].url&&!list[0].armor){bytes=await this.download(list[0].url,p.size);}
   else if(list.length&&list.every(x=>x.armor)){list.sort((a,b)=>a.part-b.part);if(list.some((x,j)=>x.part!==j))throw integrity();const pieces=[];let length=0;for(const x of list){const b=bytes64(decoder.decode(await this.download(x.url,3200000)));length+=b.length;if(length>p.size)throw integrity();pieces.push(b);}bytes=new Uint8Array(length);let offset=0;for(const b of pieces){bytes.set(b,offset);offset+=b.length;}}
   else {list.sort((a,b)=>a.part-b.part);if(!list.length||list.some((x,j)=>x.part!==j||typeof x.text!=='string'))throw integrity();bytes=encoder.encode(list.map(x=>x.text).join(''));}
   if(bytes.length!==p.size||await sha256(bytes)!==p.sha256)throw integrity();result.push(bytes);
  }return result;
 }
 async save(meta,data,state,mark){
  const page=await this.bucket(meta,state==='bucket',mark);
  const found=await this.find(page,meta.capture_id);
  if(found){if(JSON.stringify(found.meta)!==JSON.stringify(meta))throw new StoreError(503,'immutable_conflict');await this.read(found);return found.id;}
  if(state==='append')throw new StoreError(503,'append_reconciliation_required',undefined,true);
  await this.append(page,meta,data,mark);
  const saved=await this.find(page,meta.capture_id);if(!saved)throw new StoreError(503,'append_reconciliation_required',undefined,true);await this.read(saved);return saved.id;
 }
}
