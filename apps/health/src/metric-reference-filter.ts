import {compareReference, type ReferenceMetric, type ReferenceObservation} from './health-reference'

export type MetricReferenceFilter='all'|'within'|'outside'|'unknown'
export type MetricReferenceState=Exclude<MetricReferenceFilter,'all'>
/** A missing applicable range is unclassified, not automatically normal. */
export function metricReferenceState(metric:ReferenceMetric,reading?:ReferenceObservation|null):MetricReferenceState {
 if(!reading)return 'unknown'
 const comparison=compareReference(metric,reading).comparison
 if(!comparison)return 'unknown'
 return comparison.position==='within'?'within':'outside'
}
export function matchMetricReferenceFilter(state:MetricReferenceState,filter:MetricReferenceFilter):boolean{
 return filter==='all'||state===filter
}

export type MetricSort='recent'|'old'|'name'
/** Sort the complete filtered catalog, with unmeasured metrics last in date modes. */
export function sortMetricsByReading<T extends {id:string;name:string}>(
 rows:readonly T[],latest:ReadonlyMap<string,{observedDate:string}>,sort:MetricSort,
):T[]{
 const byName=(a:T,b:T)=>a.name.localeCompare(b.name,'zh-CN')||a.id.localeCompare(b.id)
 return [...rows].sort((a,b)=>{
   if(sort==='name')return byName(a,b)
   const ad=latest.get(a.id)?.observedDate,bd=latest.get(b.id)?.observedDate
   if(!ad||!bd)return ad?-1:bd?1:byName(a,b)
   return (sort==='recent'?bd.localeCompare(ad):ad.localeCompare(bd))||byName(a,b)
 })
}
