/** Stable desired order independent of each entry's authoritative version. */
export function moveContentId(ids:readonly string[],source:string,target:string,after:boolean):string[]{
  if(source===target||!ids.includes(source)||!ids.includes(target))return [...ids]
  const rest=ids.filter(id=>id!==source)
  rest.splice(rest.indexOf(target)+(after?1:0),0,source)
  return rest
}
export function contentOrderWrites(rows:readonly {id:string;sortOrder:number}[],desired:readonly string[]){
  if(rows.length!==desired.length||new Set(desired).size!==desired.length||desired.some(id=>!rows.some(r=>r.id===id)))throw Error('Content order must cover the complete loaded list')
  return desired.map((id,i)=>({id,sortOrder:i*1024})).filter(change=>rows.find(r=>r.id===change.id)!.sortOrder!==change.sortOrder)
}
