const id=/^[a-z][a-z0-9-]{1,62}$/;
const model=/^[a-z][a-z0-9_]{1,62}$/;
const asset=/^[a-zA-Z0-9_-]+(?:\.[a-zA-Z0-9_-]+)+$/;
export const reserved=new Set(['assistant','health','settings','finance','things','v1','api','_host']);
export function validateManifest(m){
 if(!m||!id.test(m.appId)||typeof m.mount!=='string'||!/^\/[a-z][a-z0-9-]{1,62}\/$/.test(m.mount)||reserved.has(m.mount.slice(1,-1))||typeof m.entry!=='string'||!/^[-\w]+\.mjs$/.test(m.entry)||!m.assets||!Object.hasOwn(m.assets,'index.html')||Object.keys(m.assets).length>32||Object.keys(m.assets).some(k=>!asset.test(k))||!m.models||Object.entries(m.models).some(([k,v])=>!model.test(k)||!['read','write'].includes(v))||typeof m.relations!=='boolean')throw Error('invalid manifest');
 return m;
}
export function resolve(registry,path){
 for(const app of Object.values(registry)){
  if(path===app.manifest.mount.slice(0,-1))return {app,redirect:true};
  if(path.startsWith(app.manifest.mount))return {app,path:path.slice(app.manifest.mount.length-1)};
 }return null;
}
export function instanceName(app,scope){
 if(!id.test(app)||!/^usr_[A-Za-z0-9_-]+$/.test(scope.userId)||!/^spc_[A-Za-z0-9_-]+$/.test(scope.spaceId)||!/^per_[A-Za-z0-9_-]+$/.test(scope.person))throw Error('scope');
 return [app,scope.userId,scope.spaceId,scope.person].join(':');
}
export function requestAllowed(m,path,init={}){
 if(typeof path!=='string'||path.length>8192||!path.startsWith('/')||path.includes('\\')||path.includes('#')||/%2f|%2e/i.test(path))return false;
 const u=new URL(path,'https://capability.internal');
 if(u.origin!=='https://capability.internal'||u.pathname!==path.split('?')[0])return false;
 const method=init.method??'GET';
 if(Object.keys(init).some(k=>!['method','body'].includes(k))||typeof init.body!=='undefined'&&(typeof init.body!=='string'||init.body.length>64000))return false;
 const has=(k,write=false)=>Object.hasOwn(m.models,k)&&(!write||m.models[k]==='write');
 const match=/^\/models\/([a-z][a-z0-9_]+)\/records(?:\/([A-Za-z][A-Za-z0-9_-]{2,127})(?:\/actions\/([a-z][a-z0-9_-]+))?)?$/.exec(u.pathname);
 if(match&&!u.search){
  const [,k,rec,action]=match;
  if(rec==='query'&&!action)return method==='POST'&&has(k);
  return method==='GET'&&!!rec&&!action&&has(k)||method==='POST'&&(!rec||!!action)&&has(k,true)||method==='PATCH'&&!!rec&&!action&&has(k,true);
 }
 if(!m.relations)return false;
 if(u.pathname==='/semantic-relations'&&method==='GET'){
  const s=u.searchParams;const keys=['sourceModelKey','targetModelKey'].filter(k=>s.has(k));
  const allowed=['sourceModelKey','sourceRecordId','targetModelKey','targetRecordId','predicate','hydrate','limit','cursor'];
  return keys.length>0&&keys.every(k=>has(s.get(k))&&s.has(k.replace('ModelKey','RecordId')))&&[...s.keys()].every(k=>allowed.includes(k)&&s.getAll(k).length===1)&&s.get('predicate')==='relates_to';
 }
 if(/^\/semantic-relations\/rel_[A-Za-z0-9_-]+$/.test(u.pathname)&&!u.search)return ['GET','DELETE'].includes(method); // Core checks both endpoints and source write; reviewed app checks edge ownership.
 if(u.pathname==='/models/batch'&&method==='POST'&&!u.search){
  try{const p=JSON.parse(init.body);return p.atomicConsistency===true&&Array.isArray(p.operations)&&p.operations.length>0&&p.operations.length<=20&&p.operations.every(op=>op.operation==='create'?has(op.modelKey,true):op.operation==='relation_create'&&op.predicate==='relates_to'&&has(op.source?.modelKey,true)&&has(op.target?.modelKey))}catch{return false}
 }
 return false;
}
