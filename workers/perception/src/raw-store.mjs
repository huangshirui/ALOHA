export class StoreError extends Error {
  constructor(status, code, retryAfter) { super(code); this.status=status; this.code=code; this.retryAfter=retryAfter; }
}
export const sha256=async bytes=>Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes)), x=>x.toString(16).padStart(2,'0')).join('');
const rich=value=>[{text:{content:value}}];
const text=(page,name,type='rich_text')=>page.properties[name][type].map(x=>x.plain_text??x.text.content).join('');
export class NotionRawStore {
  constructor(env,fetcher=fetch){this.token=env.NOTION_TOKEN;this.source=env.NOTION_DATA_SOURCE_ID;this.fetcher=fetcher;}
  async api(path,body,method='POST'){
    if(!this.token||!this.source)throw new StoreError(503,'not_configured');
    const headers={'Authorization':'Bearer '+this.token,'Notion-Version':'2026-12-01'};
    const multipart=body instanceof FormData;
    if(!multipart)headers['Content-Type']='application/json';
    let r;
    try{r=await this.fetcher('https://api.notion.com/v1/'+path,{method,headers,body:body==null?undefined:multipart?body:JSON.stringify(body),redirect:'error',signal:AbortSignal.timeout(15000)});}
    catch{throw new StoreError(503,'provider_unavailable');}
    if(!r.ok)throw new StoreError(r.status===429?429:503,'provider_error',r.headers.get('Retry-After'));
    try{return await r.json();}catch{throw new StoreError(503,'provider_response_invalid');}
  }
  meta(p){
    return {pageId:p.id,id:text(p,'Capture ID','title'),source:text(p,'Source'),kind:text(p,'Kind'),mediaType:text(p,'Media Type'),sha256:text(p,'SHA-256'),bytes:p.properties.Bytes.number,from:new Date(p.properties.Captured.date.start).toISOString(),to:new Date(p.properties.Captured.date.end??p.properties.Captured.date.start).toISOString()};
  }
  async query(filter,cursor){
    const r=await this.api('data_sources/'+this.source+'/query',{filter,page_size:100,...(cursor?{start_cursor:cursor}:{})});
    return {items:r.results.map(p=>this.meta(p)),cursor:r.has_more?r.next_cursor:null};
  }
  async lookup(id){
    const r=await this.query({property:'Capture ID',title:{equals:id}});
    if(r.items.length>1||r.cursor)throw new StoreError(409,'duplicate_capture');
    return r.items[0]??null;
  }
  async upload(meta,bytes){
    const upload=await this.api('file_uploads',{mode:'single_part',filename:meta.id+'.'+(meta.kind==='trace'?'json':'bin'),content_type:'application/octet-stream'});
    const form=new FormData();form.append('file',new Blob([bytes],{type:'application/octet-stream'}),upload.filename??meta.id+'.bin');
    const result=await this.api('file_uploads/'+upload.id+'/send',form);
    if(result.status!=='uploaded')throw new StoreError(503,'upload_incomplete');
    return upload.id;
  }
  async create(meta,uploadId){
    const p=await this.api('pages',{parent:{type:'data_source_id',data_source_id:this.source},properties:{
      'Capture ID':{title:rich(meta.id)},Source:{rich_text:rich(meta.source)},Kind:{rich_text:rich(meta.kind)},'Media Type':{rich_text:rich(meta.mediaType)},'SHA-256':{rich_text:rich(meta.sha256)},Bytes:{number:meta.bytes},Captured:{date:{start:meta.from,...(meta.from!==meta.to?{end:meta.to}:{})}},Payload:{files:[{name:meta.id+'.bin',type:'file_upload',file_upload:{id:uploadId}}]}
    }});
    return this.meta(p);
  }
  async read(meta){
    const p=await this.api('pages/'+meta.pageId,null,'GET');
    const f=p.properties.Payload.files;
    if(f?.length!==1||f[0].type!=='file')throw new StoreError(503,'attachment_unavailable');
    const url=new URL(f[0].file.url);
    if(url.protocol!=='https:')throw new StoreError(503,'attachment_unavailable');
    // Signed provider URL only; never send integration credential to storage origin.
    const r=await this.fetcher(url,{redirect:'error',signal:AbortSignal.timeout(15000)});
    if(!r.ok)throw new StoreError(503,'attachment_unavailable');
    const bytes=await r.arrayBuffer();
    if(bytes.byteLength!==meta.bytes||await sha256(bytes)!==meta.sha256)throw new StoreError(503,'integrity_failure');
    return bytes;
  }
}
