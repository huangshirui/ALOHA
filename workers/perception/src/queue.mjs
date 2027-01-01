import {StoreError,sha256} from './raw-store.mjs';
import {decode64} from './contract.mjs';
const key=id=>'job:'+id;
export class SaveQueue {
 constructor(storage,r2,store,clock=Date.now){this.storage=storage;this.r2=r2;this.store=store;this.clock=clock;this.admission=Promise.resolve();this.alarmTail=Promise.resolve();}
 schedule(time){const p=this.alarmTail.then(async()=>{const current=await this.storage.getAlarm();if(current===null||current>time)await this.storage.setAlarm(time);});this.alarmTail=p.catch(()=>{});return p;}
 async get(id){return this.storage.get(key(id));}
 async put(job){const id=job.meta.capture_id,k=key(id),a='active:'+id;
  if(job.status==='blocked'||job.status==='stored'&&job.cleaned){await this.storage.put(k,job);await this.storage.delete(a);}
  else await this.storage.put({[k]:job,[a]:true});
 }
 receipt(job){return {capture_id:job.meta.capture_id,status:job.status,ack:job.status==='staging'?[]:job.ack,accepted:job.status!=='staging',stored:job.status==='stored',...(job.status==='blocked'?{error:job.error}:{})};}
 accept(input){const p=this.admission.then(()=>this.stage(input));this.admission=p.catch(()=>{});return p;}
 async stage(input){
  const id=input.meta.capture_id;let job=await this.get(id);
  if(job&&job.fingerprint!==input.fingerprint)throw new StoreError(409,'immutable_conflict');
  if(job&&job.status!=='staging')return this.receipt(job);
  if(!this.r2)throw new StoreError(503,'queue_not_configured');
  if(!job){job={meta:input.meta,fingerprint:input.fingerprint,ack:input.ack,status:'staging',attempt:0,next:this.clock(),marker:null,object:'capture/'+id+'/'+input.fingerprint};await this.put(job);}
  // Durable reservation precedes the R2 write; retries can repair interrupted staging.
  await this.schedule(this.clock()+1000);
  await this.r2.put(job.object,JSON.stringify(input.data),{onlyIf:{etagDoesNotMatch:'*'}});
  await this.validate(job);
  job={...job,meta:{...job.meta,received_at:new Date(this.clock()).toISOString()},status:'accepted',next:this.clock()};await this.put(job);
  await this.schedule(this.clock()+1000);
  return this.receipt(job);
 }
 async validate(job){
  const o=await this.r2.get(job.object);if(!o)throw new StoreError(503,'staging_incomplete');let data;
  try{data=JSON.parse(await o.text());}catch{throw new StoreError(503,'staging_integrity');}
  if(!Array.isArray(data)||data.length!==job.meta.payloads.length)throw new StoreError(503,'staging_integrity');
  for(let i=0;i<data.length;i++){const b=decode64(data[i]),p=job.meta.payloads[i];if(b.length!==p.size||await sha256(b)!==p.sha256)throw new StoreError(503,'staging_integrity');}
  return data;
 }
 async run(){
  // Schedule a watchdog before external calls. If the isolate dies, the persisted
  // job and mutation marker are inspected by the next alarm.
  await this.schedule(this.clock()+60000);
  let startAfter,nextDue=Infinity;
  do{
   const items=await this.storage.list({prefix:'active:',limit:50,...(startAfter?{startAfter}:{})});
   for(const [active] of items){
    startAfter=active;const k=key(active.slice(7));let job=await this.storage.get(k);
    if(!job||job.status==='blocked'||job.status==='stored'&&job.cleaned){await this.storage.delete(active);continue;}
    if(job.next>this.clock()){nextDue=Math.min(nextDue,job.next);continue;}
    if(job.status==='stored'){if(job.cleaned)continue;try{await this.r2.delete(job.object);await this.put({...job,cleaned:true});}catch{await this.schedule(this.clock()+60000);}continue;}
    if(job.status==='staging'){
     // Do not race an in-flight acceptance. Incomplete reservations remain
     // unacknowledged; a subsequent client retry may supply the original bytes.
     const repair=this.admission.then(async()=>{const j=await this.storage.get(k);if(j.status!=='staging')return null;try{await this.validate(j);}catch{await this.put({...j,next:this.clock()+60000});return null;}const next={...j,meta:{...j.meta,received_at:new Date(this.clock()).toISOString()},status:'accepted'};await this.put(next);return next;});
     this.admission=repair.catch(()=>{});job=await repair;if(!job){nextDue=Math.min(nextDue,this.clock()+60000);continue;}
    }
    try{
     const data=await this.validate(job);
     job={...job,status:job.marker?'reconciling':'saving'};await this.put(job);
     const mark=async marker=>{job={...job,marker};await this.put(job);};
     const blockId=await this.store.save(job.meta,data,job.marker,mark);
     // Commit Stored before temporary bytes are eligible for deletion.
     job={...job,status:'stored',blockId,marker:null,next:0,cleaned:false};await this.put(job);
     try{await this.r2.delete(job.object);await this.put({...job,cleaned:true});}catch{await this.schedule(this.clock()+60000);}
    }catch(e){
     const attempt=job.attempt+1,delay=Math.max(Math.min(3600000,1000*2**Math.min(12,attempt)),(Number(e.retryAfter)||0)*1000);
     const status=attempt>=12?'blocked':job.marker?'reconciling':'retry_wait';job={...job,status,attempt,next:this.clock()+delay,error:e instanceof StoreError?e.code:'unavailable'};await this.put(job);if(status!=='blocked')await this.schedule(job.next);
    }
    // One provider job per alarm; avoid starving admission and bound runtime.
    await this.schedule(this.clock()+1000);return;
   }
   if(items.size<50)break;
  }while(startAfter);
  // Watchdog remains a recovery sweep for incomplete staging or pending jobs.
  if(nextDue!==Infinity)await this.schedule(nextDue);
  else {
   const idle=this.admission.then(async()=>{if(!(await this.storage.list({prefix:'active:',limit:1})).size)await this.storage.deleteAlarm();});
   this.admission=idle.catch(()=>{});await idle;
  }
 }
 resume(id){const p=this.admission.then(()=>this.resumeJob(id));this.admission=p.catch(()=>{});return p;}
 async resumeJob(id){const j=await this.get(id);if(!j)throw new StoreError(404,'not_found');if(j.status==='blocked'){await this.put({...j,status:j.marker?'reconciling':'retry_wait',attempt:0,next:this.clock()});await this.schedule(this.clock()+1000);}return this.receipt(await this.get(id));}
 async list(source,cursor,from,to,limit=50){const result=[];let last=cursor;for(;;){const rows=await this.storage.list({prefix:'job:',limit:100,...(last?{startAfter:last}:{})});for(const [k,j] of rows){last=k;if(j.status==='stored'&&j.meta.source_id===source&&(!from||(j.meta.captured_until??j.meta.captured_at)>=from)&&(!to||j.meta.captured_at<=to)){result.push(j);if(result.length===limit)return {items:result,cursor:last};}}if(rows.size<100)return {items:result,cursor:null};}}
}
