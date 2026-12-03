// Code First: compiled into ordinary DO; concatenated into the dynamic Facet module.
export async function dispatchApp(input,capability,assets){
 if(input.kind==='api'){
  if(!capability)return Response.json({error:'capability_missing'},{status:403});
  return capability.invoke();
 }
 const path=input.path==='/'?'/index.html':input.path;
 if(input.kind!=='asset'||!Object.hasOwn(assets,path))return new Response(null,{status:404});
 return new Response(input.method==='HEAD'?null:assets[path]);
}
