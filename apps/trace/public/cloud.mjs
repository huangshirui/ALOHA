// Private data stays in memory; the parent Access session is not a Perception credential.
import { show, setRaw, clearTrace } from './app.mjs';
const $=id=>document.getElementById(id);
let token='',generation=0;
const iso=t=>new Date(t).toISOString();
const time=r=>r.observedAtEpochMs??r.epochMs??r.timestamp;
async function api(path,params,credential){
 const url=new URL('./api/'+path,location.href);if(params)url.search=new URLSearchParams(params);
 const response=await fetch(url,{headers:{Authorization:'Bearer '+credential,'X-Requested-With':'XMLHttpRequest'},cache:'no-store',redirect:'error'});
 if(!response.ok)throw Error(response.status===401?'认证失效，请检查 Owner Token 或重新登录':response.status===413?'时间范围数据量过大，请缩小范围':'HTTP '+response.status);
 return response.json();
}
function clear(){generation++; token='';$('owner-token').value='';clearTrace();$('cloud-status').textContent='已清除令牌和轨迹';}
$('cloud-clear').onclick=clear;
window.addEventListener('pagehide',clear);
$('cloud-form').onsubmit=async e=>{
 e.preventDefault();const run=++generation;clearTrace();
 const input=$('owner-token');if(input.value){token=input.value;input.value='';}
 const credential=token;
 const source=$('cloud-source').value.trim(),from=Date.parse($('from').value),to=Date.parse($('to').value);
 if(!/^[A-Za-z0-9_-]{1,128}$/.test(source)||!/^[!-~]{32,256}$/.test(credential)||!Number.isFinite(from)||!Number.isFinite(to)||to<from){$('cloud-status').textContent='请填写 Source ID、有效时间和 Owner Token';return;}
 const params={source,from:iso(from),to:iso(to)};
 $('cloud-status').textContent='正在读取已归档记录…';
 try{
  const data=await api('trace/reconstruct',params,credential);
  if(run!==generation)return;
  show(data);$('cloud-status').textContent='L1 V2 已重建；仅含已归档观测。';
  if(!$('raw-overlay').checked)return;
  const rows=new Map();let cursor=null,batches=0,bytes=0;
  do{
   const page=await api('raw',{...params,...(cursor?{cursor}:{})},credential);
   if(run!==generation)return;
   for(const m of page.items){
    if(m.metadata?.kind!=='trace')continue;
    bytes+=m.payloads[0].size;if(++batches>40||bytes>16*1024*1024)throw Error('原始数据对照超过限制，请缩小时间范围');
    const raw=await api('raw/'+encodeURIComponent(m.capture_id),null,credential);
    if(run!==generation)return;
    const b=Uint8Array.from(atob(raw.payloads[0]),c=>c.charCodeAt(0));
    for(const r of JSON.parse(new TextDecoder().decode(b)))if(r.kind==='fix'&&Number.isFinite(r.latitude)&&Number.isFinite(r.longitude)&&Math.abs(r.latitude)<=90&&Math.abs(r.longitude)<=180&&time(r)>=from&&time(r)<=to)rows.set(r.id,r);
   }
   cursor=page.cursor;
  }while(cursor);
  if(run!==generation)return;
  setRaw([...rows.values()]);$('cloud-status').textContent='L1 V2 已重建 · 原始位置 '+rows.size+' 个 · '+batches+' 个已归档批次';
 }catch(e){if(run===generation)$('cloud-status').textContent='读取失败：'+e.message;}
};
const now=new Date(),local=d=>new Date(d.getTime()-d.getTimezoneOffset()*60000).toISOString().slice(0,16);
$('to').value=local(now);$('from').value=local(new Date(now.getTime()-3600000));
