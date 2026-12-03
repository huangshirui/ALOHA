import {DurableObject} from 'cloudflare:workers';
import {APP_ID,fail,validatePackage,versionOf} from './contract.mjs';
export class RunnerBase extends DurableObject{
 #busy=0;
 #changing=false;
 get runtime(){return 'abstract'}
 accepts(_p){return false}
 async switchRuntime(_reason){}
 async runPackage(_p,_version,_input,_capability){throw Error('runtime')}
 async status(){const active=this.ctx.storage.kv.get('active')??null;return {appId:APP_ID,runtime:this.runtime,active,versions:this.ctx.storage.kv.get('versions')??[]}}
 async publish(input){
  const p=validatePackage(input);if(!this.accepts(p))return {incompatible:true};
  const version=await versionOf(p);
  const versions=this.ctx.storage.kv.get('versions')??[];
  if(!versions.includes(version)){
   if(versions.length>=8)throw Error('version limit');
   this.ctx.storage.kv.put('pkg:'+version,JSON.stringify(p));
   this.ctx.storage.kv.put('versions',[...versions,version]);
  }
  return {version};
 }
 async activate(version){
  if(this.#busy||this.#changing)return {conflict:true};
  if(typeof version!=='string'||!this.ctx.storage.kv.get('pkg:'+version))return {missing:true};
  if(!this.accepts(validatePackage(JSON.parse(this.ctx.storage.kv.get('pkg:'+version)))))return {incompatible:true};
  this.#changing=true;
  try{
   await this.switchRuntime('version_changed');
   this.ctx.storage.kv.put('active',version);return {active:version};
  }finally{this.#changing=false}
 }
 async disable(){
  if(this.#busy||this.#changing)return {conflict:true};
  this.#changing=true;
  try{await this.switchRuntime('disabled');this.ctx.storage.kv.delete('active');return {active:null}}finally{this.#changing=false}
 }
 async dispatch(input,capability){
  if(this.#changing)return fail('app_updating',409);
  const version=this.ctx.storage.kv.get('active');if(!version)return fail('app_not_active',503);
  const raw=this.ctx.storage.kv.get('pkg:'+version);if(!raw)return fail('package_missing',503);
  this.#busy++;
  try{
   const p=validatePackage(JSON.parse(raw));
   if(!this.accepts(p))return fail('backend_version_incompatible',409);
   return await this.runPackage(p,version,input,capability);
  }catch{return fail('runtime_unavailable',503)}finally{this.#busy--}
 }
}
