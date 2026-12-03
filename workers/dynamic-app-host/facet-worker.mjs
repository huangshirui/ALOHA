// Paid-only adapter; retained for local A/B validation. Not the default release.
import {APP_ID} from './contract.mjs';
import {RunnerBase} from './runner-base.mjs';
export {default} from './host.mjs';
export class AppRunner extends RunnerBase{
 get runtime(){return 'facet'}
 accepts(_p){return true}
 async switchRuntime(reason){this.ctx.facets.abort('app',reason)}
 async runPackage(p,version,input,capability){
   const facet=this.ctx.facets.get('app',async()=>{
    const worker=this.env.LOADER.get(APP_ID+':'+version,async()=>({
     compatibilityDate:'2026-12-03',mainModule:'app.js',
     modules:{'app.js':p.code,'assets.json':{json:p.assets}},
     globalOutbound:null,env:{}
    }));
    return {class:worker.getDurableObjectClass('App')};
   });
   return await facet.dispatch(input,capability);
 }
}
