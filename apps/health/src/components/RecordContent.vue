<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowDown, ArrowUp, ChevronDown, ChevronRight, Download, FileText, GripVertical, Image, Link2, Pencil, Plus, Trash2 } from 'lucide-vue-next'
import { createHealthContent, deleteHealthContent, downloadHealthContent, HealthApiError, listHealthContent, readHealthContentFile, updateHealthContent, uploadHealthContent, type HealthContentEntry, type HealthContentModel } from '../health-api'
import { contentOrderWrites, moveContentId } from '../content-order'

const props=defineProps<{spaceId:string;model:HealthContentModel;recordId:string;disabled?:boolean;refreshToken:number}>()
const emit=defineEmits<{pending:[boolean];denied:[unknown]}>()
type Draft={id:string|null;type:'text'|'link';title:string;value:string}
const expanded=ref(false),enabled=ref<boolean|null>(null),editing=ref(false),loading=ref(false),busy=ref(false)
const rows=ref<HealthContentEntry[]>([]),cursor=ref<string|null>(null),draft=ref<Draft|null>(null),error=ref('')
const desired=ref<string[]|null>(null),drag=ref<{source:string;target:string;after:boolean}|null>(null)
const preview=ref<Record<string,string>>({})
const readController=new AbortController()
let timer:ReturnType<typeof setTimeout>|undefined,alive=true
const ordered=computed(()=>[...rows.value].sort((a,b)=>a.sortOrder-b.sortOrder))
const visible=computed(()=>desired.value?desired.value.map(id=>rows.value.find(row=>row.id===id)!).filter(Boolean):ordered.value)
function valueText(row:HealthContentEntry){
  return typeof row.value==='string'?row.value:'url' in row.value?row.value.url:''
}
const dirty=computed(()=>{
  const d=draft.value
  if(!d)return false
  if(!d.id)return true
  const saved=rows.value.find(row=>row.id===d.id)
  return !saved||valueText(saved)!==d.value||(saved.title??'')!==d.title
})
const pending=computed(()=>dirty.value||busy.value||!!desired.value)
watch(pending,v=>emit('pending',v),{flush:'sync',immediate:true})
const canEdit=computed(()=>enabled.value===true&&!props.disabled&&!loading.value)
const canReorder=computed(()=>canEdit.value&&editing.value&&!draft.value&&!cursor.value&&(!busy.value||!!desired.value)&&!error.value)
function cancelTimer(){if(timer!==undefined)clearTimeout(timer);timer=undefined}
function clearPreviews(){for(const url of Object.values(preview.value))URL.revokeObjectURL(url);preview.value={}}
function fail(e:unknown){
  if(!alive)return
  if(e instanceof HealthApiError&&(e.status===401||e.status===403)){
    rows.value=[];draft.value=null;desired.value=null;editing.value=false;enabled.value=null;clearPreviews();emit('denied',e)
  }
  error.value=e instanceof Error?e.message:'补充内容操作失败'
}
function put(entry:HealthContentEntry){
  rows.value=[...rows.value.filter(x=>x.id!==entry.id),entry]
}
async function load(more=false){
  if(loading.value||pending.value||props.disabled)return
  loading.value=true;error.value=''
  try{
    const page=await listHealthContent(props.spaceId,props.model,props.recordId,more?cursor.value:null,readController.signal)
    if(!alive)return
    enabled.value=page.enabled
    rows.value=more&&page.enabled?[...rows.value,...page.items.filter(x=>!rows.value.some(y=>y.id===x.id))]:page.items
    cursor.value=page.nextCursor
    if(!page.enabled){editing.value=false;clearPreviews()}
  }catch(e){fail(e)}finally{if(alive)loading.value=false}
}
function toggle(){
  if(pending.value||props.disabled)return
  expanded.value=!expanded.value
  if(expanded.value)void load()
  else{editing.value=false;draft.value=null;clearPreviews();rows.value=[];cursor.value=null;enabled.value=null}
}
watch(()=>props.refreshToken,()=>{if(expanded.value&&!pending.value)void load()})
function nextOrder(){
  return Math.min(1_000_000_000,Math.max(-1024,...rows.value.map(r=>r.sortOrder))+1024)
}
function start(type:'text'|'link',row?:HealthContentEntry){
  if(!canEdit.value||pending.value||desired.value)return
  draft.value={id:row?.id??null,type,title:row?.title??'',value:row?valueText(row):''}
  error.value=''
}
function valid(d:Draft){
  if(!d.value.trim()||d.title.length>160)return false
  if(d.type==='text')return d.value.length<=20000
  try{const url=new URL(d.value);return ['http:','https:'].includes(url.protocol)&&!url.username&&!url.password&&url.href.length<=2048}catch{return false}
}
function schedule(){
  cancelTimer()
  if(!alive||busy.value||error.value||props.disabled)return
  timer=setTimeout(()=>{timer=undefined;void persistDraft()},650)
}
watch(draft,()=>{if(draft.value&&dirty.value&&valid(draft.value))schedule()},{deep:true})
async function persistDraft(){
  cancelTimer()
  const d=draft.value
  if(!d||!dirty.value||busy.value||!valid(d)||props.disabled||error.value)return
  const snapshot={...d};busy.value=true
  try{
    const fields={title:snapshot.title.trim()||null,value:snapshot.type==='text'?snapshot.value:{url:new URL(snapshot.value).href}}
    const saved=snapshot.id?await updateHealthContent(props.spaceId,props.model,props.recordId,rows.value.find(r=>r.id===snapshot.id)!,fields)
      :await createHealthContent(props.spaceId,props.model,props.recordId,{...fields,type:snapshot.type,sortOrder:nextOrder()})
    if(!alive)return
    put(saved)
    const now=draft.value
    if(now){const untouched=now.value===snapshot.value&&now.title===snapshot.title;draft.value={...now,id:saved.id,...(untouched?{value:valueText(saved),title:saved.title??''}:{})}}
  }catch(e){fail(e)}finally{
    if(alive){busy.value=false;if(!error.value&&dirty.value&&draft.value&&valid(draft.value))schedule()}
  }
}
function finishDraft(){
  if(busy.value)return
  if(dirty.value){if(draft.value&&valid(draft.value)&&!error.value)void persistDraft();return}
  draft.value=null;error.value=''
}
function discardDraft(){
  if(busy.value)return
  if(dirty.value&&!window.confirm('放弃尚未保存的补充内容修改？'))return
  cancelTimer();draft.value=null;error.value='';void load()
}
async function retryDraft(){
  if(!draft.value||busy.value)return
  // An uncertain create may already have succeeded; never blindly replay it.
  if(!draft.value.id){error.value='新内容保存结果未确认。请先放弃当前草稿并刷新，检查是否已保存，再决定是否重新添加。';return}
  if(error.value.includes('已被更新')){error.value='记录版本冲突，请放弃当前草稿并刷新后重新编辑。';return}
  error.value='';await persistDraft()
}
function reorder(source:string,target:string,after:boolean){
  if(!canReorder.value||source===target)return
  desired.value=moveContentId(visible.value.map(r=>r.id),source,target,after)
  cancelTimer();timer=setTimeout(()=>{timer=undefined;void persistOrder()},650)
}
async function persistOrder(){
  cancelTimer()
  if(!desired.value||busy.value||props.disabled||error.value)return
  busy.value=true
  try{
    // Rebase each request on the authoritative returned version. New pointer
    // moves may change desired order while writes are in progress.
    for(let n=0;n<300&&alive&&desired.value;n++){
      const next=contentOrderWrites(rows.value,desired.value)[0]
      if(!next){desired.value=null;break}
      const row=rows.value.find(r=>r.id===next.id)!
      const saved=await updateHealthContent(props.spaceId,props.model,props.recordId,row,{sortOrder:next.sortOrder})
      if(!alive)return
      put(saved)
      if(timer!==undefined)break
    }
  }catch(e){fail(e)}finally{
    if(alive){busy.value=false;if(desired.value&&!error.value&&timer===undefined){timer=setTimeout(()=>{timer=undefined;void persistOrder()},650)}}
  }
}
function step(row:HealthContentEntry,delta:number){
  const index=visible.value.findIndex(r=>r.id===row.id),target=visible.value[index+delta]
  if(target)reorder(row.id,target.id,delta>0)
}
function startDrag(e:PointerEvent,row:HealthContentEntry){
  if(!canReorder.value||e.button!==0)return
  e.preventDefault();(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
  drag.value={source:row.id,target:row.id,after:false}
}
function moveDrag(e:PointerEvent){
  if(!drag.value)return
  const node=document.elementFromPoint(e.clientX,e.clientY)?.closest<HTMLElement>('[data-content-entry]')
  if(!node?.dataset.contentEntry||!visible.value.some(r=>r.id===node.dataset.contentEntry))return
  const rect=node.getBoundingClientRect()
  drag.value={source:drag.value.source,target:node.dataset.contentEntry,after:e.clientY>rect.top+rect.height/2}
}
function endDrag(commit:boolean){
  const d=drag.value;drag.value=null
  if(commit&&d)reorder(d.source,d.target,d.after)
}
function discardOrder(){
  if(busy.value)return
  cancelTimer();desired.value=null;error.value='';void load()
}
async function remove(row:HealthContentEntry){
  if(!canEdit.value||pending.value||!window.confirm('删除这条补充内容？'))return
  busy.value=true;error.value=''
  try{
    await deleteHealthContent(props.spaceId,props.model,props.recordId,row)
    if(alive){rows.value=rows.value.filter(r=>r.id!==row.id);if(preview.value[row.id]){URL.revokeObjectURL(preview.value[row.id]!);delete preview.value[row.id]}}
  }catch(e){fail(e)}finally{if(alive)busy.value=false}
}
async function upload(event:Event){
  const input=event.target as HTMLInputElement,file=input.files?.[0]
  input.value=''
  if(!file||!canEdit.value||pending.value||cursor.value)return
  busy.value=true;error.value=''
  try{const saved=await uploadHealthContent(props.spaceId,props.model,props.recordId,file,nextOrder());if(alive)put(saved)}
  catch(e){fail(e);if(alive)error.value+='。请刷新确认附件是否已保存，避免重复上传。'}
  finally{if(alive)busy.value=false}
}
function fileInfo(row:HealthContentEntry){return typeof row.value==='object'&&'fileId' in row.value?row.value:null}
function imageMime(row:HealthContentEntry){const mime=fileInfo(row)?.contentType;return mime&&['image/png','image/jpeg','image/webp','image/gif'].includes(mime)?mime:null}
function safeLink(row:HealthContentEntry){
  try{const u=new URL(valueText(row));return ['https:','http:'].includes(u.protocol)&&!u.username&&!u.password?u.href:undefined}catch{return undefined}
}
async function readFile(row:HealthContentEntry,asPreview:boolean){
  if(busy.value||props.disabled)return
  busy.value=true;error.value=''
  try{
    if(asPreview){
      const mime=imageMime(row);if(!mime)return
      const file=await readHealthContentFile(props.spaceId,props.model,props.recordId,row,readController.signal)
      if(!alive)return
      if(preview.value[row.id])URL.revokeObjectURL(preview.value[row.id]!)
      preview.value[row.id]=URL.createObjectURL(new Blob([file.blob],{type:mime}))
    }else await downloadHealthContent(props.spaceId,props.model,props.recordId,row,readController.signal)
  }catch(e){fail(e)}finally{if(alive)busy.value=false}
}
function beforeUnload(event:BeforeUnloadEvent){if(pending.value){event.preventDefault();event.returnValue=''}}
onMounted(()=>window.addEventListener('beforeunload',beforeUnload))
onBeforeUnmount(()=>{alive=false;cancelTimer();readController.abort();clearPreviews();window.removeEventListener('beforeunload',beforeUnload);emit('pending',false)})
</script>

<template>
  <section class="ui-card record-content">
    <div class="card-heading">
      <button type="button" class="content-toggle" :disabled="pending||disabled" :aria-expanded="expanded" @click="toggle">
        <ChevronDown v-if="expanded" :size="17"/><ChevronRight v-else :size="17"/><h2>补充内容</h2>
      </button>
      <button v-if="expanded&&enabled" type="button" class="quiet-button" :disabled="pending||disabled||loading" @click="editing=!editing;draft=null;error=''"><Pencil :size="15"/>{{ editing?'完成编辑':'编辑' }}</button>
    </div>
    <template v-if="expanded">
      <p v-if="enabled===false" class="helper-copy">当前模型尚未启用补充内容。</p>
      <p v-else-if="loading&&!rows.length" class="helper-copy" role="status">正在读取补充内容…</p>
      <p v-if="error" class="form-error" role="alert">{{ error }}
        <button v-if="draft" class="inline-link" type="button" :disabled="busy" @click="retryDraft">重试</button>
        <button v-else-if="desired" class="inline-link" type="button" :disabled="busy" @click="discardOrder">重新读取顺序</button>
        <button v-else class="inline-link" type="button" :disabled="busy" @click="load()">刷新</button>
      </p>
      <template v-if="enabled">
        <p v-if="!rows.length&&!loading&&!draft&&!error" class="empty-inline">暂无补充内容。</p>
        <div v-for="row in visible" :key="row.id" :data-content-entry="row.id" class="content-entry" :class="{'content-before':drag?.target===row.id&&drag.source!==row.id&&!drag.after,'content-after':drag?.target===row.id&&drag.source!==row.id&&drag.after}">
          <div v-if="editing" class="content-controls">
            <button type="button" class="content-icon content-grip" :disabled="!canReorder" aria-label="拖动排序" @pointerdown="startDrag($event,row)" @pointermove="moveDrag" @pointerup="endDrag(true)" @pointercancel="endDrag(false)" @lostpointercapture="endDrag(false)"><GripVertical :size="17"/></button>
            <button type="button" class="content-icon" aria-label="向上移动" :disabled="!canReorder||visible[0]?.id===row.id" @click="step(row,-1)"><ArrowUp :size="15"/></button>
            <button type="button" class="content-icon" aria-label="向下移动" :disabled="!canReorder||visible[visible.length-1]?.id===row.id" @click="step(row,1)"><ArrowDown :size="15"/></button>
            <button v-if="row.type!=='file'" type="button" class="content-icon" aria-label="修改补充内容" :disabled="pending||disabled" @click="start(row.type==='link'?'link':'text',row)"><Pencil :size="15"/></button>
            <button type="button" class="content-icon" aria-label="删除补充内容" :disabled="pending||disabled" @click="remove(row)"><Trash2 :size="15"/></button>
          </div>
          <div class="content-body">
            <template v-if="draft?.id===row.id">
              <label>标题（选填）<input v-model="draft.title" maxlength="160" :disabled="disabled"/></label>
              <label v-if="draft.type==='text'">文本<textarea v-model="draft.value" rows="4" maxlength="20000" :disabled="disabled"/></label>
              <label v-else>链接<input v-model="draft.value" type="url" maxlength="2048" :disabled="disabled"/></label>
              <div class="content-actions"><button class="quiet-button" type="button" :disabled="busy||!valid(draft)" @click="finishDraft">{{ dirty?'保存':'完成' }}</button><button class="inline-link" type="button" :disabled="busy" @click="discardDraft">放弃</button></div>
            </template>
            <template v-else>
              <b v-if="row.title">{{ row.title }}</b>
              <p v-if="row.type==='text'" class="content-text">{{ valueText(row) }}</p>
              <a v-else-if="row.type==='link'&&safeLink(row)" :href="safeLink(row)" target="_blank" rel="noopener noreferrer"><Link2 :size="15"/>{{ safeLink(row) }}</a>
              <div v-else-if="row.type==='file'&&fileInfo(row)" class="content-file">
                <span><FileText :size="16"/> {{ fileInfo(row)?.name }}</span>
                <div class="content-actions">
                  <button v-if="imageMime(row)&&!preview[row.id]" class="quiet-button" type="button" :disabled="pending||disabled" @click="readFile(row,true)"><Image :size="15"/>查看图片</button>
                  <button class="quiet-button" type="button" :disabled="pending||disabled" @click="readFile(row,false)"><Download :size="15"/>下载</button>
                </div>
                <img v-if="preview[row.id]" :src="preview[row.id]" alt="补充内容图片" loading="lazy"/>
              </div>
            </template>
          </div>
        </div>
        <div v-if="draft&&!draft.id" class="content-draft content-body">
          <label>标题（选填）<input v-model="draft.title" maxlength="160" :disabled="disabled"/></label>
          <label v-if="draft.type==='text'">文本<textarea v-model="draft.value" rows="4" maxlength="20000" :disabled="disabled"/></label>
          <label v-else>链接<input v-model="draft.value" type="url" maxlength="2048" :disabled="disabled"/></label>
          <div class="content-actions"><button type="button" class="quiet-button" :disabled="busy||!valid(draft)" @click="finishDraft">保存</button><button type="button" class="inline-link" :disabled="busy" @click="discardDraft">放弃</button></div>
        </div>
        <div v-if="editing&&!cursor" class="content-actions content-add">
          <button type="button" class="soft-button" :disabled="pending||disabled" @click="start('text')"><Plus :size="16"/>文本</button>
          <button type="button" class="soft-button" :disabled="pending||disabled" @click="start('link')"><Plus :size="16"/>链接</button>
          <label class="content-upload"><Plus :size="16"/>附件<input type="file" aria-label="添加附件" :disabled="pending||disabled" @change="upload"/></label>
        </div>
        <p v-if="pending" role="status" class="helper-copy">{{ error?'存在未保存的修改':busy?'正在保存或处理…':dirty&&draft&&!valid(draft)?'请填写有效内容，或放弃草稿':'等待保存…' }}</p>
        <button v-if="cursor" type="button" class="quiet-button" :disabled="loading||pending||disabled" @click="load(true)">加载更多</button>
        <p v-if="editing&&cursor" class="helper-copy">加载全部内容后可添加或排序。</p>
        <p v-if="editing" class="helper-copy">补充内容目前不支持端侧加密，请勿在此存放需要加密的敏感资料。</p>
      </template>
    </template>
  </section>
</template>

<style scoped>
.record-content{grid-column:1/-1;min-width:0}
.content-toggle{display:flex;align-items:center;gap:.35rem;border:0;background:none;color:inherit;padding:0;text-align:left;cursor:pointer}
.content-toggle h2{margin:0}
.content-entry{display:flex;align-items:flex-start;gap:.5rem;padding:.75rem 0;border-bottom:1px solid var(--health-border-soft);min-width:0}
.content-entry.content-before{border-top:2px solid var(--health-brand)}
.content-entry.content-after{border-bottom:2px solid var(--health-brand)}
.content-controls,.content-actions{display:flex;align-items:center;gap:.35rem;flex-wrap:wrap}
.content-controls{flex:none;max-width:7rem}
.content-icon{display:inline-flex;align-items:center;justify-content:center;min-height:1.8rem;min-width:1.6rem;padding:.2rem;border:0;background:none;color:var(--health-muted);cursor:pointer}
.content-icon:disabled{opacity:.35;cursor:default}
.content-grip{touch-action:none;cursor:grab}
.content-body{display:grid;gap:.45rem;min-width:0;flex:1;overflow-wrap:anywhere}
.content-text{white-space:pre-wrap;margin:0;line-height:1.6}
.content-body a,.content-file span{display:flex;align-items:center;gap:.4rem;overflow-wrap:anywhere}
.content-body a{color:var(--health-brand-strong)}
.content-body label{display:grid;gap:.25rem;font-size:.8rem}
.content-body input,.content-body textarea{width:100%;padding:.5rem;border:1px solid var(--health-border-soft);border-radius:var(--health-radius-control);background:var(--health-surface);color:var(--health-ink);font:inherit;box-sizing:border-box}
.content-file img{display:block;max-width:100%;max-height:24rem;object-fit:contain;margin-top:.5rem}
.content-file .content-actions{margin-top:.45rem}
.content-add{margin-top:.75rem}
.content-draft{padding:.75rem 0}
.content-upload{position:relative;display:inline-flex;align-items:center;gap:.3rem;padding:.5rem .7rem;border:1px solid var(--health-border-soft);border-radius:var(--health-radius-control);cursor:pointer;color:var(--health-brand-strong)}
.content-upload input{position:absolute;inset:0;width:100%;opacity:0;cursor:pointer}
.content-upload:focus-within{outline:2px solid var(--health-brand)}
@media(max-width:600px){.content-entry{flex-direction:column}.content-controls{max-width:none}.content-body{width:100%}}
</style>
