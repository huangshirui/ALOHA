/** Browser-only, same-origin client. Never accepts or stores LifeSpace tokens. */
import { accessRequestHeaders, authenticatedFetch, isAuthenticationRedirect } from '../../browser-session'
export type HealthModelKey =
  | 'health_concern' | 'health_metric' | 'health_observation' | 'health_event'
  | 'health_document' | 'health_assessment' | 'health_regimen'
export interface HealthRecord {
  id: string
  spaceId: string
  modelKey: HealthModelKey
  version: number
  [field: string]: unknown
}
export interface HealthPage<T extends HealthRecord> {
  items: T[]
  nextCursor: string | null
}
const base = '/health/api/v1'
/** Only known, bounded Core/BFF error codes affect user-facing messaging.
 * Never display upstream messages, response bodies, tokens or record IDs.
 */
export class HealthApiError extends Error {
  constructor(public readonly status:number,public readonly code:string|null) {
    super(code==='MODEL_NOT_FOUND'
      ? 'LifeSpace 当前环境尚未发布健康模型；请管理员完成模型发布及 ALOHA 模型访问配置。'
      :code==='own_person_not_linked'
        ? '当前空间尚未关联你的人员档案，请到 LifeSpace 检查成员关联。'
        :status===401?'登录状态已失效，请重新登录'
        :status===403?'当前用户没有该空间或模型的访问权限'
        :status===404?'所请求的空间、记录或服务不存在'
        :status===409?'记录已被更新，请刷新后重试'
        :status===503?'后台暂不可用，请稍后重试'
        :'健康档案请求失败')
    this.name='HealthApiError'
  }
}
function safeErrorCode(payload:unknown):string|null {
  if(!payload||typeof payload!=='object'||!('error' in payload))return null
  const error=payload.error
  const code=error&&typeof error==='object'&&'code' in error?error.code:error
  return typeof code==='string'&&['MODEL_NOT_FOUND','own_person_not_linked'].includes(code)
    ?code:null
}
async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await authenticatedFetch(base + path, {
    ...init,
    credentials: 'same-origin',
    headers: {
      Accept: 'application/json',
      ...(init?.body === undefined ? {} : {'Content-Type':'application/json'}),
    },
  })
  if (isAuthenticationRedirect(response)) throw new HealthApiError(401,null)
  if (!response.ok) {
    const payload:unknown=await response.json().catch(()=>null)
    throw new HealthApiError(response.status,safeErrorCode(payload))
  }
  if (response.status === 204) return undefined as T
  const payload: unknown = await response.json()
  if (!payload || typeof payload !== 'object' || !('data' in payload))
    throw new Error('Health API 响应格式无效')
  return (payload as {data:T}).data
}
/** LifeSpace Identity User Profile is the common account identity used by
 * ALOHA and HomeMew; a family's Person nickname/avatar is not a User Profile.
 * The BFF returns an authenticated same-origin avatar URL (never tokens).
 */
export interface AlohaUserProfile {displayName:string;avatarUrl:string|null}
export const getAlohaUserProfile=()=>api<AlohaUserProfile>('/profile')

// Personal Space selection is an explicit one-time product decision, NOT a trust claim.
// Core still verifies every requested Space against the authenticated LifeSpace user.
export const getAlohaWorkspace = () => api<import('@aloha/contracts').WorkspaceView>('/workspace')
export const listAuthorizedSpaces = () =>
  api<Array<{id:string,name:string,role:string,timezone?:string}>>('/spaces')
// Person is resolved by the trusted BFF from current verified Principal + membership.
export const getOwnSpacePerson = (spaceId:string) =>
  api<{personId:string}>(`/spaces/${encodeURIComponent(spaceId)}/own-person`)
/** One bounded response; Core authorization is checked independently for all 7 models. */
export interface HealthSnapshot {
  personId:string
  models:Partial<Record<HealthModelKey,HealthRecord[]>>
  presentation:{items:import('./health-presentation').ConcernPresentation[]}
}
export const getHealthSnapshot = (spaceId:string,models:HealthModelKey[],signal?:AbortSignal) =>{
  const params=new URLSearchParams({models:models.join(',')})
  return api<HealthSnapshot>(`/spaces/${encodeURIComponent(spaceId)}/snapshot?${params}`,{signal,cache:'no-store'})
}
/** A single bounded view page, with verified Person echoed by the BFF. */
export interface ScopedHealthPage extends HealthPage<HealthRecord>{personId:string}
export const getHealthPage=(spaceId:string,model:import('./health-page-query').PageModel,params:URLSearchParams,signal?:AbortSignal)=>
  api<ScopedHealthPage>(`/spaces/${encodeURIComponent(spaceId)}/models/${model}/page?${params}`,{signal,cache:'no-store'})
export const getSelectedHealthRecords=(spaceId:string,model:HealthModelKey,ids:string[],signal?:AbortSignal)=>
  api<{personId:string;items:HealthRecord[]}>(`/spaces/${encodeURIComponent(spaceId)}/models/${model}/selected-records?${new URLSearchParams({ids:ids.join(',')})}`,{signal,cache:'no-store'})
export const getMetricSummaries=(spaceId:string,ids:string[],signal?:AbortSignal)=>
  api<{personId:string;items:HealthRecord[]}>(`/spaces/${encodeURIComponent(spaceId)}/metric-summaries?${new URLSearchParams({metricIds:ids.join(',')})}`,{signal,cache:'no-store'})
const recordsPath = (spaceId:string, model:HealthModelKey) =>
  `/spaces/${encodeURIComponent(spaceId)}/models/${model}/records`
export const listHealthRecords = <T extends HealthRecord>(
  spaceId:string, model:HealthModelKey, params:URLSearchParams=new URLSearchParams(),
) => api<HealthPage<T>>(recordsPath(spaceId,model)+(params.size ? `?${params}` : ''))
export const getHealthRecord = <T extends HealthRecord>(spaceId:string,model:HealthModelKey,id:string) =>
  api<T>(recordsPath(spaceId,model)+'/'+encodeURIComponent(id))
export const createHealthRecord = <T extends HealthRecord>(spaceId:string,model:HealthModelKey,fields:Record<string,unknown>) =>
  api<T>(recordsPath(spaceId,model),{method:'POST',body:JSON.stringify(fields)})
export const updateHealthRecord = <T extends HealthRecord>(
  spaceId:string,model:HealthModelKey,id:string,version:number,fields:Record<string,unknown>,
) => api<T>(recordsPath(spaceId,model)+'/'+encodeURIComponent(id),{method:'PATCH',body:JSON.stringify({...fields,version})})
export const deleteHealthRecord = (spaceId:string,model:HealthModelKey,id:string,version:number) =>
  api<void>(recordsPath(spaceId,model)+'/'+encodeURIComponent(id),{method:'DELETE',body:JSON.stringify({version})})

/** Only the trusted BFF chooses the relation predicate/direction, and Core
 * enforces its current source/target authority. Unlink never deletes facts. */
import type {ConcernRelation,ConcernTargetKind} from './health-concern-relations'
const concernRelationsPath=(spaceId:string,concernId:string)=>
  `/spaces/${encodeURIComponent(spaceId)}/concerns/${encodeURIComponent(concernId)}/relations`
export const listConcernRelations=(spaceId:string,concernId:string,signal?:AbortSignal)=>
  api<{items:ConcernRelation[]}>(concernRelationsPath(spaceId,concernId),{signal,cache:'no-store'})
export const linkConcernRecord=(spaceId:string,concernId:string,kind:ConcernTargetKind,targetId:string)=>
  api<ConcernRelation>(concernRelationsPath(spaceId,concernId),{
    method:'POST',body:JSON.stringify({kind,targetId}),
  })
export const unlinkConcernRecord=(spaceId:string,concernId:string,relationId:string)=>
  api<void>(concernRelationsPath(spaceId,concernId)+'/'+encodeURIComponent(relationId),{
    method:'DELETE',body:'{}',
  })

/** ALOHA-owned UI projection, not canonical LifeSpace model fields. */
import type { ConcernPresentation } from './health-presentation'
const presentationPath = (spaceId:string) =>
  `/spaces/${encodeURIComponent(spaceId)}/presentation/concerns`
export const listConcernPresentation = (spaceId:string) =>
  api<{items:ConcernPresentation[]}>(presentationPath(spaceId))
export const patchConcernPresentation = (
  spaceId:string,concernId:string,patch:{
    attention?:ConcernPresentation['attention']
    placement?:ConcernPresentation['placement']
  },
) => api<ConcernPresentation>(presentationPath(spaceId)+'/'+encodeURIComponent(concernId),
  {method:'PATCH',body:JSON.stringify(patch)})
export const deleteConcernPresentation = (spaceId:string,concernId:string) =>
  api<void>(presentationPath(spaceId)+'/'+encodeURIComponent(concernId),{method:'DELETE',body:'{}'})

/** Bytes travel only to the same-origin BFF. Browser progress measures this
 * hop exactly; the BFF->R2/finalization phase is shown as 'processing', never
 * as a fabricated 100%-complete saved document.
 */
export type FileUploadProgress =
  | {phase:'uploading';percent:number|null}
  | {phase:'processing';percent:100}
export function uploadHealthDocument(
  spaceId:string,file:File,fields:Record<string,unknown>,
  onProgress:(progress:FileUploadProgress)=>void=()=>{},
):Promise<HealthRecord> {
  const form=new FormData()
  form.append('file',file,file.name)
  for(const key of ['title','documentType','issuedDate','issuerName','eventId','notes'])
    form.append(key,typeof fields[key]==='string'?String(fields[key]):'')
  return new Promise<HealthRecord>((resolve,reject)=>{
    const xhr=new XMLHttpRequest()
    xhr.open('POST',base+'/spaces/'+encodeURIComponent(spaceId)+'/documents/upload')
    xhr.withCredentials=true
    xhr.setRequestHeader('X-Requested-With',accessRequestHeaders['X-Requested-With'])
    xhr.timeout=180000
    let transferred=false
    onProgress({phase:'uploading',percent:0})
    xhr.upload.onprogress=(event:ProgressEvent)=>{
      if(transferred)return
      const percent=event.lengthComputable && event.total>0
        ?Math.min(99,Math.max(0,Math.round(event.loaded/event.total*100)))
        :null
      onProgress({phase:'uploading',percent})
    }
    xhr.upload.onload=()=>{
      transferred=true
      onProgress({phase:'processing',percent:100})
    }
    xhr.onerror=()=>reject(new Error('文件上传连接失败，请重试'))
    xhr.ontimeout=()=>reject(new Error('上传超时，请检查网络后重试'))
    xhr.onabort=()=>reject(new Error('上传已取消'))
    xhr.onload=()=>{
      if(xhr.status<200||xhr.status>=300){
        if(xhr.status===401){reject(new HealthApiError(401,null));return}
        const detail=xhr.status===413?'文件大小超过 15 MB 限制':
          xhr.status===415?'请上传有效的 PDF、PNG、JPEG 或 WebP 文件':
          xhr.status===403?'没有上传该资料的权限':
          xhr.status===503?'文件服务暂不可用，请稍后重试':
          xhr.status===422?'请检查资料类型和日期':
          '上传失败（HTTP '+xhr.status+'），请重试'
        reject(new Error(detail));return
      }
      try {
        const payload:unknown=JSON.parse(xhr.responseText)
        if(!payload||typeof payload!=='object'||!('data' in payload))
          throw new Error('文件上传响应无效')
        resolve((payload as {data:HealthRecord}).data)
      }catch{reject(new Error('文件上传响应无效'))}
    }
    xhr.send(form)
  })
}
export const HEALTH_PREVIEW_MAX_BYTES = 15 * 1024 * 1024
export interface HealthDocumentFile { blob:Blob; name:string }
export async function readHealthDocument(spaceId:string,recordId:string,signal?:AbortSignal):Promise<HealthDocumentFile>{
  const url=base+'/spaces/'+encodeURIComponent(spaceId)+'/documents/'+encodeURIComponent(recordId)+'/download'
  const response=await authenticatedFetch(url,{credentials:'same-origin',cache:'no-store',signal})
  if(response.status===401||isAuthenticationRedirect(response))throw new HealthApiError(401,null)
  if(!response.ok||!response.body)throw new Error('无法读取文件（HTTP '+response.status+'）')
  const type=((response.headers.get('Content-Type')??'').split(';')[0]??'').trim().toLowerCase()
  if(!['application/pdf','image/png','image/jpeg','image/webp'].includes(type)){
    await response.body.cancel()
    throw new Error('不支持预览此文件类型')
  }
  const reader=response.body.getReader()
  const chunks:BlobPart[]=[]
  let size=0
  try{
    while(true){
      const {done,value}=await reader.read()
      if(done)break
      size+=value.byteLength
      if(size>HEALTH_PREVIEW_MAX_BYTES){await reader.cancel();throw new Error('文件超过 15 MB')}
      chunks.push(new Uint8Array(value))
    }
  }finally{reader.releaseLock()}
  if(!size)throw new Error('文件为空')
  const header=response.headers.get('Content-Disposition')??''
  const encoded=/filename\*=UTF-8''([^;]+)/i.exec(header)?.[1]
  const extension=({'application/pdf':'.pdf','image/png':'.png','image/jpeg':'.jpg','image/webp':'.webp'} as Record<string,string>)[type]
  let name='健康资料'+extension
  if(encoded)try{name=decodeURIComponent(encoded)}catch{/* safe fallback */}
  return {blob:new Blob(chunks,{type}),name}
}
export function saveHealthDocument(file:HealthDocumentFile):void{
  const objectUrl=URL.createObjectURL(file.blob)
  const link=document.createElement('a')
  try{link.href=objectUrl;link.download=file.name;document.body.append(link);link.click()}
  finally{link.remove();window.setTimeout(()=>URL.revokeObjectURL(objectUrl),1000)}
}
export async function downloadHealthDocument(spaceId:string,recordId:string):Promise<void>{
  saveHealthDocument(await readHealthDocument(spaceId,recordId))
}

/** Regimen-scoped work: the BFF derives subject and own Person, never the client. */
export type RegimenTask={id:string;version:number;name:string;description?:string|null;dueDate:string|null;
  status:'pending'|'completed'|'cancelled'|'expired';expiresOn?:string|null;completedAt?:string|null;recurrenceOccurrenceId?:string|null}
export type RegimenPlan={id:string;version:number;name:string;description?:string|null;firstDueDate:string;endDate?:string|null;
  status:'active'|'paused'|'retired';recurrence:Record<string,unknown>;generateAheadDays?:number|null;expireAfterDays?:number|null;allowAccumulation?:boolean|null}
export type RegimenDocument={id:string;documentId:string;title:string;issuedDate?:string|null}
export type RegimenWorkPage<T>={personId:string;items:T[];nextCursor:string|null}
const regimenPath=(spaceId:string,regimenId:string,kind:'tasks'|'plans'|'documents')=>
  '/spaces/'+encodeURIComponent(spaceId)+'/regimens/'+encodeURIComponent(regimenId)+'/'+kind
export const listRegimenWork=<T>(spaceId:string,regimenId:string,kind:'tasks'|'plans'|'documents',params:URLSearchParams,signal?:AbortSignal)=>
  api<RegimenWorkPage<T>>(regimenPath(spaceId,regimenId,kind)+'?'+params,{signal,cache:'no-store'})
export const createRegimenWork=(spaceId:string,regimenId:string,kind:'tasks'|'plans',fields:Record<string,unknown>)=>
  api<RegimenTask|RegimenPlan>(regimenPath(spaceId,regimenId,kind),{method:'POST',body:JSON.stringify(fields)})
export const editRegimenWork=(spaceId:string,regimenId:string,kind:'tasks'|'plans',id:string,fields:Record<string,unknown>)=>
  api<RegimenTask|RegimenPlan>(regimenPath(spaceId,regimenId,kind)+'/'+encodeURIComponent(id),{method:'PATCH',body:JSON.stringify(fields)})
export const actOnRegimenTask=(spaceId:string,regimenId:string,id:string,version:number,action:'complete'|'cancel'|'reopen')=>
  api<RegimenTask>(regimenPath(spaceId,regimenId,'tasks')+'/'+encodeURIComponent(id)+'/actions/'+action,{method:'POST',body:JSON.stringify({version})})
export const linkRegimenDocument=(spaceId:string,regimenId:string,targetId:string)=>
  api<RegimenDocument>(regimenPath(spaceId,regimenId,'documents'),{method:'POST',body:JSON.stringify({targetId})})
export const unlinkRegimenDocument=(spaceId:string,regimenId:string,id:string)=>
  api<void>(regimenPath(spaceId,regimenId,'documents')+'/'+encodeURIComponent(id),{method:'DELETE',body:'{}'})


/** Content is a parent-owned, independently versioned child resource. */
export type HealthContentModel='health_event'|'health_regimen'|'health_assessment'
export type ContentType='text'|'link'|'file'
export type HealthContentEntry={
  id:string;type:ContentType;title:string|null;sortOrder:number;version:number;
  value:string|{url:string}|{fileId:string;name:string;contentType:string;size:number}
}
export type HealthContentPage={enabled:boolean;items:HealthContentEntry[];nextCursor:string|null}
const contentPath=(spaceId:string,model:HealthContentModel,recordId:string)=>
  recordsPath(spaceId,model)+'/'+encodeURIComponent(recordId)+'/content'
export const listHealthContent=(spaceId:string,model:HealthContentModel,recordId:string,cursor:string|null,signal?:AbortSignal)=>{
  const query=new URLSearchParams({limit:'30'})
  if(cursor)query.set('cursor',cursor)
  return api<HealthContentPage>(contentPath(spaceId,model,recordId)+'?'+query,{signal,cache:'no-store'})
}
export const createHealthContent=(spaceId:string,model:HealthContentModel,recordId:string,fields:Record<string,unknown>)=>
  api<HealthContentEntry>(contentPath(spaceId,model,recordId),{method:'POST',body:JSON.stringify(fields)})
export const updateHealthContent=(spaceId:string,model:HealthContentModel,recordId:string,entry:HealthContentEntry,fields:Record<string,unknown>)=>
  api<HealthContentEntry>(contentPath(spaceId,model,recordId)+'/'+encodeURIComponent(entry.id),{method:'PATCH',body:JSON.stringify({...fields,version:entry.version})})
export const deleteHealthContent=(spaceId:string,model:HealthContentModel,recordId:string,entry:HealthContentEntry)=>
  api<void>(contentPath(spaceId,model,recordId)+'/'+encodeURIComponent(entry.id),{method:'DELETE',body:JSON.stringify({version:entry.version})})
export async function uploadHealthContent(spaceId:string,model:HealthContentModel,recordId:string,file:File,sortOrder:number):Promise<HealthContentEntry>{
  const body=new FormData();body.set('file',file,file.name);body.set('sortOrder',String(sortOrder))
  const response=await authenticatedFetch(base+contentPath(spaceId,model,recordId)+'/upload',{method:'POST',body,credentials:'same-origin',cache:'no-store'})
  if(isAuthenticationRedirect(response))throw new HealthApiError(401,null)
  if(!response.ok)throw new HealthApiError(response.status,null)
  const result=await response.json() as {data:HealthContentEntry}
  if(!result?.data?.id)throw Error('附件保存响应无效')
  return result.data
}
export async function readHealthContentFile(spaceId:string,model:HealthContentModel,recordId:string,entry:HealthContentEntry,signal?:AbortSignal):Promise<HealthDocumentFile>{
  const response=await authenticatedFetch(base+contentPath(spaceId,model,recordId)+'/'+encodeURIComponent(entry.id)+'/download',{credentials:'same-origin',cache:'no-store',signal})
  if(isAuthenticationRedirect(response))throw new HealthApiError(401,null)
  if(!response.ok)throw new HealthApiError(response.status,null)
  if(!response.body)throw Error('附件为空')
  const reader=response.body.getReader(),chunks:BlobPart[]=[]
  let size=0
  try{
    while(true){
      const {done,value}=await reader.read()
      if(done)break
      size+=value.byteLength
      if(size>HEALTH_PREVIEW_MAX_BYTES){await reader.cancel();throw Error('附件超过 15 MB')}
      chunks.push(new Uint8Array(value))
    }
  }finally{reader.releaseLock()}
  if(!size)throw Error('附件为空')
  const name=typeof entry.value==='object'&&'name' in entry.value?entry.value.name:'attachment'
  return {blob:new Blob(chunks,{type:'application/octet-stream'}),name}
}
export async function downloadHealthContent(spaceId:string,model:HealthContentModel,recordId:string,entry:HealthContentEntry,signal?:AbortSignal):Promise<void>{
  saveHealthDocument(await readHealthContentFile(spaceId,model,recordId,entry,signal))
}

export const actOnRegimenPlan=(spaceId:string,regimenId:string,id:string,version:number,action:'pause'|'resume'|'retire')=>
  api<RegimenPlan>(regimenPath(spaceId,regimenId,'plans')+'/'+encodeURIComponent(id)+'/actions/'+action,{method:'POST',body:JSON.stringify({version})})
