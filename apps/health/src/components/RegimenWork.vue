<script setup lang="ts">
import {computed,onBeforeUnmount,onMounted,reactive,ref,watch} from 'vue'
import {ChevronRight,FileText,ListChecks,Plus,Repeat,Trash2,X} from 'lucide-vue-next'
import HealthSkeleton from './HealthSkeleton.vue'
import {actOnRegimenPlan,actOnRegimenTask,createRegimenWork,editRegimenWork,getHealthPage,HealthApiError,linkRegimenDocument,listRegimenWork,unlinkRegimenDocument,
  type HealthRecord,type RegimenDocument,type RegimenPlan,type RegimenTask} from '../health-api'
import {HEALTH_REFRESH_PAGES,rebuildCursorWindow,type HealthQueryState,type HealthReadCoordinator,type QueryKey} from '../health-query-state'
import type {RegimenWorkKind} from '../health-regimen-work'

const props=defineProps<{spaceId:string;personId:string;regimenId:string;sourceId:string;refreshEpoch:number|null;
  cache:HealthQueryState;coordinator:HealthReadCoordinator;cachePrefix:QueryKey}>()
const emit=defineEmits<{openDocument:[id:string];denied:[error:unknown];busy:[value:boolean];saved:[message:string]}>()
type WorkRow=RegimenTask|RegimenPlan|RegimenDocument
type Projection={items:WorkRow[];cursor:string|null;pages:number}
type Region={data:Projection|null;loading:boolean;error:string}
const initial=():Region=>({data:null,loading:false,error:''})
const regions=reactive({plans:initial(),tasks:initial(),documents:initial()})
const kinds:RegimenWorkKind[]=['plans','tasks','documents']
type Filter='pending'|'completed'|'cancelled'|'expired'|'all'
const taskFilter=ref<Filter>(props.cache.get<Filter>([...props.cachePrefix,'task-filter'])?.data??'pending')
const taskFilters:{value:Filter;label:string}[]=[{value:'pending',label:'待完成'},{value:'completed',label:'已完成'},{value:'cancelled',label:'已取消'},{value:'expired',label:'已失效'},{value:'all',label:'全部'}]
const plans=computed(()=>(regions.plans.data?.items??[]) as RegimenPlan[])
const tasks=computed(()=>(regions.tasks.data?.items??[]) as RegimenTask[])
const documents=computed(()=>((regions.documents.data?.items??[]) as RegimenDocument[]).filter(row=>row.documentId!==props.sourceId))
const controllers:Partial<Record<RegimenWorkKind,AbortController>>={}
let mounted=true
const busy=ref(false),mutationError=ref('')
const errorText=(e:unknown)=>e instanceof HealthApiError?e.message:e instanceof Error?e.message:'操作失败，请重试'
const key=(kind:RegimenWorkKind):QueryKey=>[...props.cachePrefix,kind,kind==='tasks'?taskFilter.value:'all']
function clearDenied(kind:RegimenWorkKind,e:unknown){
  if(e instanceof HealthApiError&&[401,403].includes(e.status)){
    props.cache.updatePrefix<Projection>([...props.cachePrefix,kind],()=>undefined);regions[kind].data=null
    if(e.status===401)emit('denied',e)
  }
}
async function load(kind:RegimenWorkKind,more=false,force=false){
  const state=regions[kind]
  const k=key(kind),hit=props.cache.get<Projection>(k)
  if(more&&(!state.data?.cursor||state.loading))return
  if(more&&props.cache.isInvalidated(k)){await load(kind,false,true);return}
  controllers[kind]?.abort()
  const controller=new AbortController();controllers[kind]=controller
  if(!more)state.data=hit?.data??null
  if(!more&&!force&&hit?.fresh){state.error='';state.loading=false;return}
  state.loading=true;state.error=''
  const valid=()=>mounted&&!controller.signal.aborted&&controllers[kind]===controller&&JSON.stringify(k)===JSON.stringify(key(kind))
  const read=async(cursor:string|null)=>{
    const params=new URLSearchParams()
    if(kind==='tasks')params.set('status',taskFilter.value)
    if(cursor)params.set('cursor',cursor)
    const page=await props.coordinator.read([...k,cursor],signal=>listRegimenWork<WorkRow>(props.spaceId,props.regimenId,kind,params,signal),controller.signal)
    if(page.personId!==props.personId)throw new HealthApiError(403,null)
    return page
  }
  try{
    const previous=state.data
    if(!more&&previous&&previous.pages>HEALTH_REFRESH_PAGES)throw Error('已加载较多记录，请重新加载列表。')
    const page=await rebuildCursorWindow(more?1:previous?.pages??1,read,more?previous?.cursor??null:null)
    if(!valid())return
    const data:Projection={items:more?[...previous!.items,...page.items]:page.items,cursor:page.cursor,pages:more?previous!.pages+page.pages:page.pages}
    state.data=data;props.cache.set(k,data,kind==='documents'?['regimen','document','relation']:['regimen','regimen-work'],data.items.length)
  }catch(e){
    if(!valid())return
    clearDenied(kind,e);state.error=(state.data?'更新失败，显示上次数据：':'')+errorText(e)
  }finally{if(valid())state.loading=false}
}
function reset(kind:RegimenWorkKind){props.cache.remove(key(kind));regions[kind].data=null;void load(kind,false,true)}
watch(taskFilter,()=>{props.cache.set([...props.cachePrefix,'task-filter'],taskFilter.value,['regimen-work']);void load('tasks')})
watch(()=>props.refreshEpoch,(value,previous)=>{if(value!==null&&value!==previous)for(const kind of kinds)void load(kind,false,true)})
onMounted(()=>{for(const kind of kinds)void load(kind)})
onBeforeUnmount(()=>{mounted=false;for(const controller of Object.values(controllers))controller?.abort();pickerController?.abort();emit('busy',false)})
const today=()=>{
  const d=new Date(),pad=(x:number)=>String(x).padStart(2,'0')
  return d.getFullYear()+'-'+pad(d.getMonth()+1)+'-'+pad(d.getDate())
}
const sheet=ref<''|'work'|'documents'>('')
type WorkMode='once'|'calendar'|'after_completion'
const editing=ref<RegimenTask|RegimenPlan|null>(null)
const draft=reactive({name:'',description:'',date:today(),endDate:'',mode:'once' as WorkMode,frequency:'daily',interval:1,expireMissed:false})
const frequencyOptions=computed(()=>draft.mode==='after_completion'?
  [['day','天'],['week','周'],['month','月'],['year','年']]:[['daily','天'],['weekly','周'],['monthly','月'],['yearly','年']])
function changeMode(){draft.frequency=draft.mode==='after_completion'?'day':'daily'}
function openWork(kind:'tasks'|'plans',row?:RegimenTask|RegimenPlan){
  editing.value=row??null;mutationError.value=''
  Object.assign(draft,{name:row?.name??'',description:row?.description??'',date:row&&'dueDate' in row?row.dueDate??today():row&&'firstDueDate' in row?row.firstDueDate:today(),endDate:row&&'firstDueDate' in row?row.endDate??'':'',mode:kind==='plans'?'calendar':'once',frequency:'daily',interval:1,expireMissed:false})
  if(row&&'recurrence' in row){
    const r=row.recurrence
    if(r.mode==='after_completion'&&r.interval&&typeof r.interval==='object'){
      const interval=r.interval as {value:number;unit:string}
      draft.mode='after_completion';draft.frequency=interval.unit;draft.interval=interval.value
    }else if(r.mode==='calendar'){
      draft.mode='calendar';draft.frequency=String(r.frequency);draft.interval=Number(r.interval)
    }
  }
  sheet.value='work'
}
function canEditPlan(row:RegimenPlan){
  const r=row.recurrence
  if(r.mode==='after_completion')return true
  if(r.mode!=='calendar')return false
  const d=new Date(row.firstDueDate+'T00:00:00Z')
  if(r.frequency==='daily')return true
  if(r.frequency==='weekly')return JSON.stringify(r.weekdays)===JSON.stringify([['SU','MO','TU','WE','TH','FR','SA'][d.getUTCDay()]])
  if(r.frequency==='monthly')return JSON.stringify(r.monthDays)===JSON.stringify([d.getUTCDate()])
  if(r.frequency==='yearly')return JSON.stringify(r.dates)===JSON.stringify([{month:d.getUTCMonth()+1,day:d.getUTCDate()}])
  return false
}
function close(){if(!busy.value){sheet.value='';mutationError.value='';pickerController?.abort()}}
function reconcile(kind:RegimenWorkKind,row:WorkRow|null,removedId?:string){
  const prefix=[...props.cachePrefix,kind]
  const apply=(data:Projection,k:QueryKey):Projection=>{
    const filter=k[prefix.length]
    const matches=kind!=='tasks'||filter==='all'||(row as RegimenTask|null)?.status===filter
    let items=data.items.filter(item=>item.id!==removedId)
    if(row){
      const exists=items.some(item=>item.id===row.id)
      if(exists)items=matches?items.map(item=>item.id===row.id?row:item):items.filter(item=>item.id!==row.id)
    }
    return {...data,items}
  }
  props.cache.updatePrefix<Projection>(prefix,apply)
  if(regions[kind].data)regions[kind].data=apply(regions[kind].data!,key(kind))
}
async function mutate(kind:RegimenWorkKind,op:()=>Promise<unknown>,finish?:()=>void){
  if(busy.value)return
  busy.value=true;emit('busy',true);mutationError.value=''
  try{
    const result=await op()
    if(!mounted)return
    if(kind!=='documents'&&result&&typeof result==='object'&&'id' in result)reconcile(kind,result as WorkRow)
    props.cache.invalidate('regimen-work',...(kind==='documents'?['relation' as const]:[]))
    finish?.()
    emit('saved','已保存至 LifeSpace。')
    // Reload whole bounded cursor window; never mix an old cursor and new first page.
    await Promise.all((kind==='documents'?['documents'] as const:['plans','tasks'] as const).map(k=>load(k,false,true)))
  }catch(e){if(mounted){clearDenied(kind,e);mutationError.value=errorText(e);if(kind==='documents'){
    // A preceding selected link may already have committed; refresh even on partial failure.
    props.cache.invalidate('relation');await load('documents',false,true)
  }}}
  finally{busy.value=false;emit('busy',false)}
}
async function saveWork(){
  const kind=draft.mode==='once'?'tasks':'plans'
  const row=editing.value
  if(kind==='plans'&&!row&&draft.date<today()&&!window.confirm('首次执行日期早于今天，平台可能按策略生成仍有效的任务。确定使用这个日期吗？'))return
  if(kind==='plans'&&row&&!window.confirm('修改重复规则或首次日期可能替换尚未完成的未来任务。确定保存吗？'))return
  const fields={name:draft.name,description:draft.description||null,...(kind==='tasks'?{dueDate:draft.date}:{firstDueDate:draft.date,endDate:draft.endDate||null,mode:draft.mode,frequency:draft.frequency,interval:draft.interval,...(!row&&draft.mode==='calendar'?{expireMissed:draft.expireMissed}:{})})}
  await mutate(kind,()=>row?editRegimenWork(props.spaceId,props.regimenId,kind,row.id,{...fields,version:row.version}):
    createRegimenWork(props.spaceId,props.regimenId,kind,fields),()=>{sheet.value=''})
}
function planState(row:RegimenPlan,status:RegimenPlan['status']){
  if(status==='retired'&&!window.confirm('停止此重复提醒？已生成的待办仍保留，可在关联待办中处理。'))return
  void mutate('plans',()=>actOnRegimenPlan(props.spaceId,props.regimenId,row.id,row.version,status==='active'?'resume':status==='paused'?'pause':'retire'))
}
function taskAction(row:RegimenTask,action:'complete'|'cancel'|'reopen'){
  if(action==='cancel'&&!window.confirm('取消这条待办？'))return
  void mutate('tasks',()=>actOnRegimenTask(props.spaceId,props.regimenId,row.id,row.version,action))
}
const schedule=(row:RegimenPlan)=>{
  const r=row.recurrence
  const units:Record<string,string>={daily:'天',weekly:'周',monthly:'月',yearly:'年',day:'天',week:'周',month:'月',year:'年'}
  if(r.mode==='after_completion'&&r.interval&&typeof r.interval==='object'){
    const v=r.interval as {value:number;unit:string}
    return '完成后 '+v.value+' '+(units[v.unit]??v.unit)
  }
  return r.mode==='calendar'?'每 '+String(r.interval??1)+' '+(units[String(r.frequency)]??String(r.frequency)):'重复计划'
}
const planLabel=(status:RegimenPlan['status'])=>({active:'启用',paused:'暂停',retired:'已停止'}[status])
const taskLabel=(status:RegimenTask['status'])=>({pending:'待完成',completed:'已完成',cancelled:'已取消',expired:'已失效'}[status])
const pickerRows=ref<HealthRecord[]>([]),pickerSelected=ref<string[]>([]),pickerSearch=ref(''),pickerCursor=ref<string|null>(null),pickerLoading=ref(false),pickerError=ref('')
let pickerController:AbortController|undefined
async function searchDocs(more=false){
  if(more&&(!pickerCursor.value||pickerLoading.value))return
  pickerController?.abort();const controller=new AbortController();pickerController=controller
  pickerLoading.value=true;pickerError.value=''
  const params=new URLSearchParams({limit:'40'})
  if(pickerSearch.value.trim())params.set('search',pickerSearch.value.trim())
  if(more&&pickerCursor.value)params.set('cursor',pickerCursor.value)
  try{
    const page=await props.coordinator.read([...props.cachePrefix,'document-picker',params.toString()],signal=>getHealthPage(props.spaceId,'health_document',params,signal),controller.signal)
    if(controller.signal.aborted||!mounted)return
    if(page.personId!==props.personId)throw new HealthApiError(403,null)
    pickerRows.value=more?[...pickerRows.value,...page.items]:page.items;pickerCursor.value=page.nextCursor
  }catch(e){if(!controller.signal.aborted&&mounted){pickerError.value=errorText(e);if(e instanceof HealthApiError&&[401,403].includes(e.status)){pickerRows.value=[];pickerSelected.value=[];clearDenied('documents',e)}}}
  finally{if(!controller.signal.aborted&&mounted)pickerLoading.value=false}
}
function openDocs(){
  pickerRows.value=[];pickerSelected.value=[];pickerSearch.value='';pickerCursor.value=null;pickerError.value='';mutationError.value='';sheet.value='documents';void searchDocs()
}
const availableDocs=computed(()=>pickerRows.value.filter(row=>row.id!==props.sourceId&&!documents.value.some(d=>d.documentId===row.id)))
async function saveDocs(){
  await mutate('documents',async()=>{
    for(const id of [...pickerSelected.value]){
      await linkRegimenDocument(props.spaceId,props.regimenId,id)
      if(!mounted)return
      pickerSelected.value=pickerSelected.value.filter(x=>x!==id)
    }
  },()=>{sheet.value=''})
}
function removeDoc(row:RegimenDocument){
  if(window.confirm('解除关联？原资料不会被删除。'))void mutate('documents',async()=>{await unlinkRegimenDocument(props.spaceId,props.regimenId,row.id);reconcile('documents',null,row.id)})
}
</script>

<template>
  <div class="regimen-work-stack">
    <section class="ui-card">
      <div class="card-heading"><h2>提醒计划</h2><button class="inline-link" type="button" :disabled="busy||!regions.plans.data" @click="openWork('plans')"><Plus :size="16"/> 添加提醒</button></div>
      <HealthSkeleton v-if="regions.plans.loading&&!regions.plans.data" :rows="3" label="正在加载提醒计划"/>
      <p v-if="regions.plans.error" class="form-error" role="alert">{{ regions.plans.error }} <button type="button" class="inline-link" @click="reset('plans')">重新加载</button></p>
      <p v-if="regions.plans.data&&!plans.length&&!regions.plans.error" class="empty-inline">暂无重复提醒。</p>
      <div v-for="row in plans" :key="row.id" class="regimen-work-row">
        <Repeat :size="18" class="subtle-icon"/>
        <div class="row-main"><b>{{ row.name }}</b><small>{{ schedule(row) }} · {{ planLabel(row.status) }}</small><small>首次日期 {{ row.firstDueDate }}</small></div>
        <div class="regimen-work-actions">
          <button v-if="canEditPlan(row)&&row.status!=='retired'" type="button" class="inline-link" :disabled="busy" @click="openWork('plans',row)">修改</button>
          <button v-if="row.status==='active'" type="button" class="inline-link" :disabled="busy" @click="planState(row,'paused')">暂停</button>
          <button v-if="row.status==='paused'" type="button" class="inline-link" :disabled="busy" @click="planState(row,'active')">恢复</button>
          <button v-if="row.status!=='retired'" type="button" class="inline-link" :disabled="busy" @click="planState(row,'retired')">停止</button>
        </div>
      </div>
      <button v-if="regions.plans.data?.cursor" class="quiet-button" type="button" :disabled="regions.plans.loading||busy" @click="load('plans',true)">加载更多</button>
    </section>
    <section class="ui-card">
      <div class="card-heading"><h2>关联待办</h2><button class="inline-link" type="button" :disabled="busy||!regions.tasks.data" @click="openWork('tasks')"><Plus :size="16"/> 添加待办</button></div>
      <div class="regimen-work-tabs" aria-label="待办状态"><button v-for="f in taskFilters" :key="f.value" type="button" class="quiet-button" :aria-pressed="taskFilter===f.value" :disabled="busy" @click="taskFilter=f.value">{{ f.label }}</button></div>
      <HealthSkeleton v-if="regions.tasks.loading&&!regions.tasks.data" :rows="3" label="正在加载待办"/>
      <p v-if="regions.tasks.error" class="form-error" role="alert">{{ regions.tasks.error }} <button type="button" class="inline-link" @click="reset('tasks')">重新加载</button></p>
      <p v-if="regions.tasks.data&&!tasks.length&&!regions.tasks.error" class="empty-inline">当前筛选下没有待办。</p>
      <div v-for="row in tasks" :key="row.id" class="regimen-work-row">
        <ListChecks :size="18" class="subtle-icon"/>
        <div class="row-main"><b>{{ row.name }}</b><small>{{ row.dueDate||'未设日期' }} · {{ taskLabel(row.status) }}</small><small v-if="row.expiresOn">最后有效日期 {{ row.expiresOn }}</small><small v-if="row.description">{{ row.description }}</small></div>
        <div class="regimen-work-actions">
          <button v-if="row.status==='pending'" type="button" class="inline-link" :disabled="busy" @click="taskAction(row,'complete')">完成</button>
          <button v-if="row.status==='pending'" type="button" class="inline-link" :disabled="busy" @click="openWork('tasks',row)">修改</button>
          <button v-if="row.status==='pending'" type="button" class="inline-link" :disabled="busy" @click="taskAction(row,'cancel')">取消</button>
          <button v-if="row.status==='completed'||row.status==='cancelled'" type="button" class="inline-link" :disabled="busy" @click="taskAction(row,'reopen')">重新打开</button>
        </div>
      </div>
      <button v-if="regions.tasks.data?.cursor" class="quiet-button" type="button" :disabled="regions.tasks.loading||busy" @click="load('tasks',true)">加载更多</button>
    </section>
    <section class="ui-card">
      <div class="card-heading"><h2>关联资料</h2><button class="inline-link" type="button" :disabled="busy||!regions.documents.data" @click="openDocs"><Plus :size="16"/> 关联资料</button></div>
      <HealthSkeleton v-if="regions.documents.loading&&!regions.documents.data" :rows="2" label="正在加载关联资料"/>
      <p v-if="regions.documents.error" class="form-error" role="alert">{{ regions.documents.error }} <button type="button" class="inline-link" @click="reset('documents')">重新加载</button></p>
      <div v-for="row in documents" :key="row.id" class="regimen-work-row">
        <button type="button" class="row-link" @click="emit('openDocument',row.documentId)"><FileText :size="18"/><span class="row-main"><b>{{ row.title }}</b><small>{{ row.issuedDate||'' }}</small></span><ChevronRight :size="16"/></button>
        <button class="icon-button" type="button" aria-label="解除关联" :disabled="busy" @click="removeDoc(row)"><Trash2 :size="16"/></button>
      </div>
      <p v-if="regions.documents.data&&!regions.documents.error&&!documents.length&&!regions.documents.data.cursor" class="empty-inline">暂无额外关联资料。</p>
      <button v-if="regions.documents.data?.cursor" class="quiet-button" type="button" :disabled="regions.documents.loading||busy" @click="load('documents',true)">加载更多</button>
    </section>
    <p v-if="mutationError&&!sheet" class="form-error" role="alert">{{ mutationError }}</p>
      <div v-if="sheet" class="modal-backdrop" @click.self="close">
        <section class="drawer" role="dialog" aria-modal="true" :aria-label="sheet==='work'?'编辑提醒':'关联健康资料'">
          <div class="drawer-handle"/>
          <header class="drawer-heading"><div><span class="eyebrow">健康方案</span><h2>{{ sheet==='documents'?'关联健康资料':editing?'修改安排':'添加安排' }}</h2></div><button class="icon-button" type="button" aria-label="关闭" :disabled="busy" @click="close"><X :size="20"/></button></header>
          <form v-if="sheet==='work'" class="editor-form" @submit.prevent="saveWork">
            <label>名称<input v-model="draft.name" required maxlength="100"/></label>
            <label>描述<textarea v-model="draft.description" rows="3" maxlength="5000"/></label>
            <label>重复方式<select v-model="draft.mode" :disabled="!!editing" @change="changeMode"><option value="once">一次性待办</option><option value="calendar">按日历重复</option><option value="after_completion">完成后重复</option></select></label>
            <label>{{ draft.mode==='once'?'截止日期':'首次执行日期' }}<input v-model="draft.date" required type="date"/></label>
            <div v-if="draft.mode!=='once'" class="form-two"><label>间隔<input v-model.number="draft.interval" required type="number" min="1" max="10000" step="1"/></label><label>单位<select v-model="draft.frequency"><option v-for="[value,label] in frequencyOptions" :key="value" :value="value">{{ label }}</option></select></label></div>
            <label v-if="draft.mode!=='once'">结束日期<input v-model="draft.endDate" type="date"/></label>
            <label v-if="!editing&&draft.mode==='calendar'" class="checkbox-line"><input v-model="draft.expireMissed" type="checkbox"/>错过截止日后，本次提醒自动失效（如按期服药、康复训练）</label>
            <p v-if="draft.mode!=='once'&&draft.date<today()" class="helper-copy">首次日期早于今天，平台按周期策略生成仍有效的任务。</p>
            <p v-if="mutationError" class="form-error" role="alert">{{ mutationError }}</p>
            <button class="primary-button" type="submit" :disabled="busy">{{ busy?'保存中…':'保存' }}</button>
          </form>
          <form v-else class="editor-form" @submit.prevent="saveDocs">
            <label>搜索健康资料<input v-model="pickerSearch" maxlength="100" type="search" @keydown.enter.prevent="searchDocs()"/></label>
            <button type="button" class="quiet-button" :disabled="pickerLoading||busy" @click="searchDocs()">搜索</button>
            <HealthSkeleton v-if="pickerLoading&&!pickerRows.length" :rows="3" label="正在加载资料"/>
            <p v-if="pickerError" class="form-error" role="alert">{{ pickerError }}</p>
            <label v-for="row in availableDocs" :key="row.id" class="checkbox-line"><input v-model="pickerSelected" type="checkbox" :value="row.id" :disabled="busy"/>{{ row.title }}</label>
            <p v-if="!pickerLoading&&!pickerError&&!availableDocs.length" class="helper-copy">没有可添加的资料。</p>
            <button v-if="pickerCursor" type="button" class="quiet-button" :disabled="pickerLoading||busy" @click="searchDocs(true)">加载更多</button>
            <p v-if="mutationError" class="form-error" role="alert">{{ mutationError }}</p>
            <button class="primary-button" type="submit" :disabled="busy||!pickerSelected.length">关联所选资料（{{ pickerSelected.length }}）</button>
          </form>
        </section>
      </div>
  </div>
</template>
<style scoped>
.regimen-work-stack{display:grid;gap:var(--health-space-4);align-content:start;min-width:0}
.regimen-work-stack .ui-card{min-height:0}
.regimen-work-row{display:flex;gap:.65rem;align-items:center;padding:.65rem 0;border-bottom:1px solid var(--health-border);min-width:0}
.regimen-work-row:last-child{border-bottom:0}
.regimen-work-row .row-main{flex:1;min-width:0;overflow-wrap:anywhere}
.regimen-work-row .row-link{flex:1;min-width:0}
.regimen-work-tabs,.regimen-work-actions{display:flex;gap:.4rem;flex-wrap:wrap}
.regimen-work-tabs{margin-bottom:.5rem}
.regimen-work-tabs [aria-pressed=true]{font-weight:600;text-decoration:underline;text-underline-offset:.2em}
.regimen-work-actions{justify-content:flex-end}
@media(max-width:540px){.regimen-work-row{flex-wrap:wrap}.regimen-work-actions{width:100%}}
</style>
