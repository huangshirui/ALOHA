// Private data stays in memory; the server verifies the Access session.
import { show, setRaw, clearTrace } from './app.mjs';
const $=id=>document.getElementById(id);
let generation=0;
const iso=t=>new Date(t).toISOString();
async function api(path,params){
 const url=new URL('./api/'+path,location.href);if(params)url.search=new URLSearchParams(params);
 const response=await fetch(url,{headers:{'X-Requested-With':'XMLHttpRequest'},cache:'no-store',redirect:'error'});
 if(!response.ok)throw Error(response.status===401?'登录失效，请点击重新登录':response.status===413?'时间范围数据量过大，请缩小范围':'HTTP '+response.status);
 return response.json();
}
function clear(){generation++;clearTrace();$('cloud-status').textContent='已清除轨迹';}
$('cloud-clear').onclick=clear;
$('cloud-login').onclick=()=>location.reload();
window.addEventListener('pagehide',clear);
$('cloud-form').onsubmit=async e=>{
 e.preventDefault();const run=++generation;clearTrace();
 const from=Date.parse($('from').value),to=Date.parse($('to').value);
 if(!Number.isFinite(from)||!Number.isFinite(to)||to<from){$('cloud-status').textContent='请选择有效时间范围';return;}
 const params={from:iso(from),to:iso(to)};
 $('cloud-status').textContent='正在分批读取已归档记录，数据较多时可能需要一分钟以上…';
 try{
  const data=await api('trace/reconstruct',{...params,...($('raw-overlay').checked?{include_raw:'1'}:{})});
  if(run!==generation)return;
  show(data);if(data.raw?.length)setRaw(data.raw);
  const c=data.counts; $('cloud-status').textContent=data.batches===0?'该时间段没有已归档的数据。请扩大时间范围或检查手机同步。':`已归档 ${data.batches} 批 · 原始观测 ${c.input} 条 · 有效位置 ${c.accepted} 个`+(c.accepted===0?' · 暂无可用于轨迹的位置':!data.timeline.length?' · 位置点不足以组成停留或移动，已显示原始点。':' · L1 V2 已重建');
 }catch(e){if(run===generation)$('cloud-status').textContent='读取失败：'+e.message;}
};
const now=new Date(),local=d=>new Date(d.getTime()-d.getTimezoneOffset()*60000).toISOString().slice(0,16);
$('to').value=local(now);$('from').value=local(new Date(now.getFullYear(),now.getMonth(),now.getDate()));
