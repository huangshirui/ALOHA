// Uploaded as source, not bundled into the Host. No secrets or network bindings.
import {DurableObject} from 'cloudflare:workers';
import assets from './assets.json';
export class App extends DurableObject{
 async dispatch(input,capability){
  if(input.kind==='api'){
   if(!capability)return Response.json({error:'capability_missing'},{status:403});
   return capability.invoke();
  }
  const path=input.path==='/'?'/index.html':input.path;
  if(input.kind!=='asset'||!Object.hasOwn(assets,path))return new Response(null,{status:404});
  return new Response(input.method==='HEAD'?null:assets[path]);
 }
}
