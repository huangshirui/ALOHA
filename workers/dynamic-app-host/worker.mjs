// Ordinary SQLite DO runtime. No Worker Loader, eval or uploaded server code execution.
import {DurableObject} from 'cloudflare:workers';
import {RunnerBase} from './runner-base.mjs';
import {compiledBackendSource} from '../../apps/assistant-lite/backend-source.mjs';
import {dispatchApp} from '../../apps/assistant-lite/app-logic.mjs';
export {default} from './host.mjs';
export class AppInstance extends DurableObject{
 async dispatch(input,asset,capability){
  const path=input.path==='/'?'/index.html':input.path;
  return dispatchApp(input,capability,typeof asset==='string'?{[path]:asset}:{});
 }
}
export class AppRunner extends RunnerBase{
 get runtime(){return 'ordinary-do'}
 accepts(p){return p.code===compiledBackendSource}
 async runPackage(p,_version,input,capability){
  const path=input.path==='/'?'/index.html':input.path;
  const asset=input.kind==='asset'&&Object.hasOwn(p.assets,path)?p.assets[path]:null;
  return this.env.INSTANCES.getByName(this.ctx.id.toString()).dispatch(input,asset,capability);
 }
}
