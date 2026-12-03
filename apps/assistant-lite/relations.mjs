import {isId,recordInput} from './query.mjs';
export const targets=['event','task','activity','goal','habit','day_record','anniversary','wish'];
const obj=x=>x&&typeof x==='object'&&!Array.isArray(x);
const ref=(modelKey,recordId)=>({kind:'record',modelKey,recordId});
const validRef=x=>obj(x)&&x.kind==='record'&&typeof x.modelKey==='string'&&/^[a-z][a-z0-9_]{1,62}$/.test(x.modelKey)&&isId(x.recordId);
const match=(x,id)=>validRef(x)&&x.modelKey==='activity'&&x.recordId===id;
export function relationRoute(path,method){
 const m=/^\/api\/activity\/([A-Za-z][A-Za-z0-9_-]{2,127})\/(relations|candidates|new-related)(?:\/(rel_[A-Za-z0-9_-]{1,120}))?$/.exec(path);
 if(!m)return null;
 const [,id,kind,edge]=m;
 return {id,kind,edge,allowed:kind==='relations'?(edge?method==='DELETE':['GET','POST'].includes(method)):!edge&&(kind==='candidates'?method==='GET':method==='POST')};
}
const text=x=>typeof x==='string'?x:null;
export function summary(model,x,label){
 const name=[x?.name,x?.summary,x?.title,x?.displayName,label].find(v=>typeof v==='string'&&v.trim()&&!/^rec_[A-Za-z0-9_-]+$/.test(v))??'名称暂不可用';
 return {name,detail:model==='event'?text(x?.when?.start):model==='task'?text(x?.dueDate):text(x?.startDate??x?.anchorDate??x?.targetDate),status:text(x?.status)};
}
export function listParams(params,kind){
 const allowed=kind==='relations'?['direction','cursor']:['model','q','cursor'];
 if([...params.keys()].some(k=>!allowed.includes(k)||params.getAll(k).length!==1))throw Error('params');
 const cursor=params.get('cursor');if(cursor!==null&&(!cursor||cursor.length>4096))throw Error('cursor');
 if(kind==='relations'){const direction=params.get('direction')??'out';if(!['out','in'].includes(direction))throw Error('direction');return {direction,cursor}}
 const model=params.get('model'),q=params.get('q')?.trim();
 if(!targets.includes(model)||!q||q.length>100)throw Error('search');
 return {model,q,cursor};
}
export function linkBatch(id,body){
 if(!obj(body)||Object.keys(body).length!==1||!Array.isArray(body.targets)||body.targets.length<1||body.targets.length>20)throw Error('targets');
 const seen=new Set();
 const operations=body.targets.map(x=>{
  if(!obj(x)||Object.keys(x).some(k=>!['modelKey','recordId'].includes(k))||!targets.includes(x.modelKey)||!isId(x.recordId)||x.modelKey==='activity'&&x.recordId===id)throw Error('target');
  const key=x.modelKey+':'+x.recordId;if(seen.has(key))throw Error('duplicate');seen.add(key);
  return {operation:'relation_create',source:ref('activity',id),predicate:'relates_to',target:ref(x.modelKey,x.recordId)};
 });
 return {atomicConsistency:true,operations};
}
export function newRelatedBatch(id,body,person){
 if(!obj(body)||Object.keys(body).some(k=>!['model','data'].includes(k))||!['event','task'].includes(body.model))throw Error('model');
 return {atomicConsistency:true,operations:[{operation:'create',modelKey:body.model,clientRef:'related',data:recordInput(body.model,body.data,person)},{operation:'relation_create',source:ref('activity',id),predicate:'relates_to',target:{kind:'record',modelKey:body.model,clientRef:'related'}}]};
}
export async function handleRelation({route,req,url,base,person,call,fail,json,payload,errorStatus,readBody}){
 const {id,kind,edge}=route,method=req.method;
 // Container ownership and Core authorization must be checked before any relation disclosure or mutation.
 const own=await call(base+'/models/activity/records/'+id);if(!own.ok)return errorStatus(own);
 const activity=(await payload(own))?.data;
 if(!obj(activity)||activity.id!==id||!Array.isArray(activity.attendeePersonIds)||!activity.attendeePersonIds.includes(person))return fail('forbidden',403);
 const path=base+'/semantic-relations';
 if(method==='GET'){
  let input;try{input=listParams(url.searchParams,kind)}catch{return fail('invalid_query',422)}
  if(kind==='candidates'){
   const {model,q,cursor}=input;
   const response=await call(base+'/models/'+model+'/records/query',{method:'POST',body:JSON.stringify({search:{text:q},page:{limit:20,cursor}})});
   if(!response.ok)return errorStatus(response);
   const page=(await payload(response))?.data;
   if(!Array.isArray(page?.items)||page.items.length>20||!(page.nextCursor===null||typeof page.nextCursor==='string')||page.items.some(x=>!isId(x?.id)))return fail('invalid_core_response',502);
   return json({data:{items:page.items.filter(x=>!(model==='activity'&&x.id===id)).map(x=>({modelKey:model,recordId:x.id,...summary(model,x)})),nextCursor:page.nextCursor}});
  }
  const {direction,cursor}=input,prefix=direction==='out'?'source':'target',other=direction==='out'?'target':'source';
  const p=new URLSearchParams({[prefix+'ModelKey']:'activity',[prefix+'RecordId']:id,predicate:'relates_to',hydrate:other,limit:'20'});if(cursor)p.set('cursor',cursor);
  const response=await call(path+'?'+p);if(!response.ok)return errorStatus(response);
  const page=(await payload(response))?.data;
  if(!Array.isArray(page?.items)||page.items.length>20||!(page.nextCursor===null||typeof page.nextCursor==='string')||page.items.some(x=>!/^rel_[A-Za-z0-9_-]+$/.test(x?.id)||x.predicate!=='relates_to'||!match(x[prefix],id)||!validRef(x[other])))return fail('invalid_core_response',502);
  return json({data:{items:page.items.map(x=>({id:x.id,modelKey:x[other].modelKey,recordId:x[other].recordId,...summary(x[other].modelKey,x[other+'Record'],x[other+'Label'])})),nextCursor:page.nextCursor}});
 }
 if(url.search)return fail('invalid_query',422);
 if(method==='DELETE'){
  const found=await call(path+'/'+edge);if(!found.ok)return errorStatus(found);
  const relation=(await payload(found))?.data;
  if(!obj(relation)||relation.id!==edge||relation.predicate!=='relates_to'||!match(relation.source,id))return fail('forbidden',403);
  const response=await call(path+'/'+edge,{method:'DELETE'});if(!response.ok)return errorStatus(response);
  return json({data:{removed:true}});
 }
 let batch;try{const body=await readBody(req);batch=kind==='new-related'?newRelatedBatch(id,body,person):linkBatch(id,body)}catch{return fail('invalid_body',422)}
 const result=await call(base+'/models/batch',{method:'POST',body:JSON.stringify(batch)});
 if(!result.ok)return errorStatus(result);
 const p=await payload(result);
 if(!Array.isArray(p?.data?.items)||p.data.items.length!==batch.operations.length||p.data.items.some(x=>!obj(x)||x.error||x.success===false||x.status==='failed'||x.status==='error'))return fail('invalid_core_response',502);
 return json({data:{saved:true}});
}
