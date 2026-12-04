// Synthetic test only, never included in the production registry.
export async function execute(input,ctx){
 if(input.path!=='/api/count'||input.method!=='POST')return new Response(null,{status:405});
 const n=(ctx.storage.get('count')??0)+1;
 ctx.storage.put('count',n);
 const denied=await ctx.lifespace.request('/models/task/records/query',{method:'POST',body:'{}'});
 return Response.json({data:{n,denied:denied.status}});
}
