/** Regimen-local work contract. Never accept a browser-supplied subject or assignee. */
export type RegimenWorkKind='tasks'|'plans'|'documents'
export type RegimenWorkRoute={spaceId:string;recordId:string;path:'@regimen-work';collection:RegimenWorkKind;itemId?:string;action?:string}
export const regimenSubject=(recordId:string)=>({kind:'record' as const,modelKey:'health_regimen' as const,recordId})
export const workModel=(kind:'tasks'|'plans')=>kind==='tasks'?'task':'task_plan'
export function regimenWorkRoute(path:string,method:string):RegimenWorkRoute|null{
  const match=/^\/health\/api\/v1\/spaces\/(spc_[A-Za-z0-9_-]+)\/regimens\/([A-Za-z][A-Za-z0-9_-]{2,127})\/(tasks|plans|documents)(?:\/([A-Za-z][A-Za-z0-9_-]{2,127})(?:\/actions\/(complete|cancel|reopen|pause|resume|retire))?)?$/.exec(path)
  if(!match)return null
  const [,spaceId,recordId,collection,itemId,action]=match
  if(action ? method!=='POST'||!(collection==='tasks'?['complete','cancel','reopen']:collection==='plans'?['pause','resume','retire']:[]).includes(action) : itemId
    ? collection==='documents' ? method!=='DELETE'||!itemId.startsWith('rel_') : method!=='PATCH'
    : !['GET','POST'].includes(method))return null
  return {path:'@regimen-work',spaceId:spaceId!,recordId:recordId!,collection:collection as RegimenWorkKind,itemId,action}
}
const object=(x:unknown):x is Record<string,unknown>=>!!x&&typeof x==='object'&&!Array.isArray(x)
const date=(x:unknown):x is string=>typeof x==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(x)&&
  Number.isFinite(Date.parse(x+'T00:00:00Z'))&&new Date(x+'T00:00:00Z').toISOString().slice(0,10)===x
const statusValues=['pending','completed','cancelled','expired']
const planStatuses=['active','paused','retired']
export const ownedWork=(v:unknown,recordId:string):v is Record<string,unknown>=>object(v)&&typeof v.id==='string'&&
  Number.isInteger(v.version)&&object(v.subject)&&v.subject.kind==='record'&&
  v.subject.modelKey==='health_regimen'&&v.subject.recordId===recordId
export function workQuery(kind:'tasks'|'plans',recordId:string,params:URLSearchParams){
  if([...params.keys()].some(key=>!['cursor','status'].includes(key)||params.getAll(key).length!==1))throw Error('invalid parameters')
  const cursor=params.get('cursor')
  if(cursor!==null&&(!cursor||cursor.length>4096))throw Error('invalid cursor')
  const status=params.get('status')??(kind==='tasks'?'pending':'all')
  if(status!=='all'&&!(kind==='tasks'?statusValues:planStatuses).includes(status))throw Error('invalid status')
  const subject={field:'subject',op:'contains',value:regimenSubject(recordId)}
  return {filter:status==='all'?subject:{and:[subject,{field:'status',op:'eq',value:status}]},
    sort:[{field:kind==='tasks'?'dueDate':'firstDueDate',direction:status==='completed'?'desc':'asc'}],
    page:{limit:40,cursor}}
}
const int=(x:unknown):x is number=>Number.isInteger(x)&&Number(x)>=1&&Number(x)<=10000
/** The closed form supports calendar daily/weekly/monthly/yearly and completion intervals.
 * Core remains authoritative for the canonical recurrence rule and cross-field validation. */
export function buildReminderRule(mode:unknown,frequency:unknown,interval:unknown,first:unknown){
  if(!date(first)||!int(interval))throw Error('invalid schedule')
  if(mode==='after_completion'){
    if(!['day','week','month','year'].includes(String(frequency)))throw Error('invalid completion frequency')
    return {mode,interval:{value:interval,unit:frequency}}
  }
  if(mode!=='calendar'||!['daily','weekly','monthly','yearly'].includes(String(frequency)))throw Error('invalid calendar frequency')
  const d=new Date(first+'T00:00:00Z')
  return {mode,frequency,interval,...(frequency==='weekly'?{weekdays:[['SU','MO','TU','WE','TH','FR','SA'][d.getUTCDay()]]}:{}),
    ...(frequency==='monthly'?{monthDays:[d.getUTCDate()]}:{}),
    ...(frequency==='yearly'?{dates:[{month:d.getUTCMonth()+1,day:d.getUTCDate()}]}:{})}
}
export function workWrite(kind:'tasks'|'plans',recordId:string,personId:string,raw:unknown,patch:boolean,action?:string){
  if(!object(raw))throw Error('invalid body')
  if(patch&&(!Number.isInteger(raw.version)||Number(raw.version)<1))throw Error('invalid version')
  if(action){
    if(Object.keys(raw).some(k=>k!=='version'))throw Error('invalid action fields')
    return {version:raw.version}
  }
  const allowed=['name','description',...(kind==='tasks'?['dueDate']:['firstDueDate','endDate','mode','frequency','interval',...(!patch?['expireMissed']:[])]),...(patch?['version']:[])]
  if(Object.keys(raw).some(k=>!allowed.includes(k)))throw Error('unexpected fields')
  if(typeof raw.name!=='string'||!raw.name.trim()||raw.name.length>100)throw Error('invalid name')
  if(raw.description!=null&&(typeof raw.description!=='string'||raw.description.length>5000))throw Error('invalid description')
  if(raw.expireMissed!==undefined&&(typeof raw.expireMissed!=='boolean'||kind!=='plans'||patch||raw.mode!=='calendar'))throw Error('invalid missed reminder policy')
  const fields={name:raw.name.trim(),description:raw.description||null}
  const schedule=kind==='tasks'?(()=>{if(!date(raw.dueDate))throw Error('invalid date');return {dueDate:raw.dueDate}})():
    (()=>{if(!date(raw.firstDueDate)||raw.endDate!=null&&(!date(raw.endDate)||raw.endDate<raw.firstDueDate))throw Error('invalid dates')
      return {firstDueDate:raw.firstDueDate,endDate:raw.endDate??null,recurrence:buildReminderRule(raw.mode,raw.frequency,raw.interval,raw.firstDueDate)}})()
  // Preset only for explicitly selected time-bound calendar reminders. Omit
  // policies on edits so independently configured plans retain their settings.
  const policy=raw.expireMissed===true?{generateAheadDays:0,expireAfterDays:0,allowAccumulation:false}:{}
  return {...fields,...schedule,...policy,...(patch?{version:raw.version}:{subject:regimenSubject(recordId),assigneePersonIds:[personId]})}
}

/** Optional app-side lifecycle coordination; no automatic cross-model cascade. */
export function linkedPlanTransition(previous:unknown,next:unknown):{from:('active'|'paused')[];to:'active'|'paused'|'retired'}|null{
  if(previous===next)return null
  if(next==='paused')return {from:['active'],to:'paused'}
  if(next==='completed'||next==='stopped')return {from:['active','paused'],to:'retired'}
  if(previous==='paused'&&next==='active')return {from:['paused'],to:'active'}
  return null
}
