<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowDown, ArrowUp, ChevronLeft, ChevronRight } from 'lucide-vue-next'
import type { EChartsType, EChartsCoreOption } from 'echarts/core'
import { formatTrendValue, referenceBounds, trendDomain, trendReadings, type NumericObservation } from '../metric-trend'

const props=defineProps<{
 observations:NumericObservation[]
 unit:string
 metricName:string
 referenceLow?:number|null
 referenceHigh?:number|null
 referenceSource?:string
 rangeStart?:string
 rangeEnd?:string
}>()
const emit=defineEmits<{openObservation:[id:string]}>()
const readings=computed(()=>trendReadings(props.observations))
const domain=computed(()=>trendDomain(readings.value,props.rangeStart,props.rangeEnd))
const bounds=computed(()=>referenceBounds(props.referenceLow,props.referenceHigh))
const plot=ref<HTMLElement|null>(null)
const root=ref<HTMLElement|null>(null)
const hit=ref<HTMLElement|null>(null)
const compact=ref(false)
// Pointer events choose the interaction, never the layout.
const touchSelection=ref(false)
const marker=ref<{x:number;y:number}|null>(null)
let touchPointer:number|null=null
let touchOrigin:{x:number;y:number}|null=null
const activeId=ref('')
const active=computed(()=>readings.value.find(p=>p.id===activeId.value))
const direction=computed(()=>active.value&&bounds.value.low!==undefined&&active.value.value<bounds.value.low?'low':active.value&&bounds.value.high!==undefined&&active.value.value>bounds.value.high?'high':'')
const failed=ref(false)
const loading=ref(false)
let chart:EChartsType|undefined
let observer:ResizeObserver|undefined
let generation=0
function css(el:HTMLElement,name:string,fallback:string){
 return getComputedStyle(el).getPropertyValue(name).trim()||fallback
}
function render(){
 if(!chart||!plot.value||!domain.value)return
 const el=plot.value
 const ink=css(el,'--health-muted','#64748b'),brand=css(el,'--health-brand','#09845e')
 const border=css(el,'--health-border-soft','#e2e8f0'),surface=css(el,'--health-surface','#ffffff')
 const warning=css(el,'--health-attention-watch','#b7791f')
 const {low,high}=bounds.value
 compact.value=el.clientWidth<440
 const narrow=compact.value
 const axisValues=[...readings.value.map(p=>p.value),...([low,high].filter((v):v is number=>v!==undefined))]
 const min=Math.min(...axisValues),max=Math.max(...axisValues)
 const span=max-min||Math.max(Math.abs(max)*.1,1)
 const stepBase=10**Math.floor(Math.log10(span/4))
 const step=[1,2,2.5,5,10].map(n=>n*stepBase).find(n=>n>=span/4)??stepBase*10
 const yMin=Number((Math.floor((min-span*.05)/step)*step).toPrecision(12))
 const yMax=Number((Math.ceil((max+span*.05)/step)*step).toPrecision(12))
 const guides=[
  ...(low===undefined?[]:[{name:low===high?'参考值':'下限',yAxis:low}]),
  ...(high===undefined||high===low?[]:[{name:'上限',yAxis:high}])
 ]
 const option:EChartsCoreOption={
  useUTC:true,animation:false,
  grid:{left:narrow?54:66,right:narrow?16:24,top:24,bottom:68},
  textStyle:{fontFamily:'inherit',color:ink},
  xAxis:{type:'time',min:domain.value.min,max:domain.value.max,boundaryGap:false,
   splitNumber:narrow?4:8,axisLabel:{hideOverlap:true,color:ink,fontSize:narrow?10:12,margin:12},
   axisLine:{lineStyle:{color:border}},axisTick:{show:true,lineStyle:{color:border}},splitLine:{show:false}},
  yAxis:{type:'value',scale:true,min:yMin,max:yMax,interval:step,
   axisLabel:{color:ink,fontSize:12,formatter:(v:number)=>formatTrendValue(v)},
   splitLine:{lineStyle:{color:border}},axisLine:{show:false},axisTick:{show:false}},
  tooltip:{show:false},
  dataZoom:[{type:'inside',xAxisIndex:0,zoomOnMouseWheel:'ctrl',moveOnMouseWheel:false,moveOnMouseMove:false,filterMode:'none'},
   {type:'slider',xAxisIndex:0,bottom:12,height:20,filterMode:'none',showDetail:false,brushSelect:false,
    borderColor:border,backgroundColor:surface,fillerColor:'rgba(9,132,94,.10)',handleStyle:{color:brand,borderColor:brand},showDataShadow:false}],
  series:[{type:'line',name:props.metricName,smooth:0.35,smoothMonotone:'x',showSymbol:readings.value.length===1,symbol:'circle',symbolSize:narrow?7:8,
   lineStyle:{width:2,color:brand},itemStyle:{color:surface,borderColor:brand,borderWidth:2},
   emphasis:{disabled:true},clip:true,
   data:readings.value.map(p=>({value:[p.timestamp,p.value],itemStyle:{
     borderColor:(low!==undefined&&p.value<low||high!==undefined&&p.value>high)?warning:brand
   }})),
   markLine:{silent:true,symbol:'none',lineStyle:{color:warning,type:'dashed',width:1},
    label:{show:!narrow,position:'insideEndTop',color:warning,formatter:'{b}: {c}'},data:guides},
   ...(low!==undefined&&high!==undefined&&low<high?{markArea:{silent:true,itemStyle:{color:'rgba(9,132,94,.065)'},
      data:[[{yAxis:low},{yAxis:high}]]}}:{})
  }]
 }
 chart.setOption(option,{notMerge:true})
 syncMarker()
}
function pointPixel(p:typeof readings.value[number]){
 if(!chart||!plot.value)return null
 const xy=chart.convertToPixel({seriesIndex:0},[p.timestamp,p.value]) as number[]
 return Array.isArray(xy)&&Number.isFinite(xy[0])&&Number.isFinite(xy[1])&&chart.containPixel({gridIndex:0},xy)?{x:xy[0]!,y:xy[1]!}:null
}
function syncMarker(){
 marker.value=active.value?pointPixel(active.value):null
 if(activeId.value&&!marker.value)activeId.value=''
}
function clear(){
 activeId.value=''
 marker.value=null
}
function selectAt(e:PointerEvent){
 if(!plot.value)return
 const rect=plot.value.getBoundingClientRect(),x=e.clientX-rect.left,y=e.clientY-rect.top
 let best:typeof readings.value[number]|undefined
 let dx=Infinity,dy=Infinity
 for(const p of readings.value){
  const pixel=pointPixel(p)
  if(!pixel)continue
  const nextX=Math.abs(pixel.x-x),nextY=Math.abs(pixel.y-y)
  if(nextX<dx-0.001||(Math.abs(nextX-dx)<=0.001&&nextY<dy)){
   best=p;dx=nextX;dy=nextY
  }
 }
 if(best){activeId.value=best.id;syncMarker()}else clear()
}
function stepPoint(delta:number){
 const visible=readings.value.filter(p=>pointPixel(p))
 if(!visible.length)return
 const i=visible.findIndex(p=>p.id===activeId.value)
 const next=i<0?(delta<0?visible.length-1:0):Math.min(visible.length-1,Math.max(0,i+delta))
 activeId.value=visible[next]!.id
 syncMarker()
}
function onMove(e:PointerEvent){
 if(e.pointerType==='mouse'){touchSelection.value=false;selectAt(e)}
 else if(e.pointerId===touchPointer&&touchOrigin){
  const dx=Math.abs(e.clientX-touchOrigin.x),dy=Math.abs(e.clientY-touchOrigin.y)
  if(dx>=8&&dx>dy)selectAt(e)
 }
}
function onDown(e:PointerEvent){
 if(e.pointerType==='mouse'){
  touchSelection.value=false
  selectAt(e)
 }else{
  if(touchPointer!==null)return
  touchSelection.value=true
  touchPointer=e.pointerId
  touchOrigin={x:e.clientX,y:e.clientY}
  hit.value?.setPointerCapture(e.pointerId)
 }
}
function onUp(e:PointerEvent){
 if(e.pointerType==='mouse'){
  selectAt(e)
  if(active.value)emit('openObservation',active.value.id)
 }else if(e.pointerId===touchPointer){
  if(touchOrigin){
   const dx=Math.abs(e.clientX-touchOrigin.x),dy=Math.abs(e.clientY-touchOrigin.y)
   if(dy<8||dx>dy)selectAt(e)
  }
  touchPointer=null;touchOrigin=null
 }
}
function cancelTouch(e:PointerEvent){
 if(e.pointerId===touchPointer){touchPointer=null;touchOrigin=null}
}
function onKey(e:KeyboardEvent){
 if(e.key==='ArrowLeft'||e.key==='ArrowRight'){
  e.preventDefault();stepPoint(e.key==='ArrowLeft'?-1:1)
 }else if(e.key==='Escape'){clear()}
 else if(e.key==='Enter'&&active.value){e.preventDefault();emit('openObservation',active.value.id)}
}
function outside(e:PointerEvent){
 if(root.value&&!root.value.contains(e.target as Node))clear()
}
function onWheel(e:WheelEvent){
 if(!e.ctrlKey||!chart||!hit.value)return
 e.preventDefault()
 const zoom=(chart.getOption() as {dataZoom?:{start?:number;end?:number}[]}).dataZoom?.[0]
 const start=zoom?.start??0,end=zoom?.end??100
 const rect=hit.value.getBoundingClientRect()
 const fraction=Math.max(0,Math.min(1,(e.clientX-rect.left)/rect.width))
 const span=Math.max(0.1,Math.min(100,(end-start)*Math.exp(Math.sign(e.deltaY)*0.18)))
 const from=Math.max(0,Math.min(100-span,start+(end-start-span)*fraction))
 chart.dispatchAction({type:'dataZoom',start:from,end:from+span})
}
onMounted(()=>{
 document.addEventListener('pointerdown',outside)
})
async function mount(el:HTMLElement|null){
 const current=++generation
 observer?.disconnect();observer=undefined
 chart?.dispose();chart=undefined
 failed.value=false
 if(!el){loading.value=false;return}
 loading.value=true
 try{
  const {init}=await import('../health-chart-engine')
  if(current!==generation||plot.value!==el)return
  chart=init(el,undefined,{renderer:'svg'})
  chart.on('datazoom',syncMarker)
  render()
  if(typeof ResizeObserver!=='undefined'){
   let width=el.clientWidth
   observer=new ResizeObserver(()=>{
    if(!chart)return
    chart.resize()
    if((width<440)!==(el.clientWidth<440))render()
    syncMarker()
    width=el.clientWidth
   })
   observer.observe(el)
  }
 }catch{
  if(current===generation){chart?.dispose();chart=undefined;failed.value=true}
 }finally{if(current===generation)loading.value=false}
}
watch(plot,mount,{flush:'post'})
watch([readings,domain,bounds,()=>props.unit,()=>props.metricName],()=>{
 clear()
 render()
},{flush:'post'})
onBeforeUnmount(()=>{document.removeEventListener('pointerdown',outside);generation++;observer?.disconnect();chart?.dispose();chart=undefined})
</script>

<template>
 <section ref="root" class="metric-trend" aria-label="观测趋势">
  <template v-if="readings.length">
   <div class="metric-trend-legend">
    <span><i class="trend-dot"/>实际观测 · {{ readings.length }} 次</span>
    <span v-if="bounds.low!==undefined||bounds.high!==undefined"><i class="trend-ref"/>当前指标参考边界</span>
   </div>
   <div class="metric-trend-readout" aria-live="polite">
    <div class="metric-trend-readout-main">
     <template v-if="active">
      <span>{{ active.date }}</span>
      <strong>{{ formatTrendValue(active.value) }}<small v-if="unit">{{ ' '+unit }}</small></strong>
      <ArrowUp v-if="direction==='high'" :size="15" class="trend-warning" aria-label="高于参考范围"/>
      <ArrowDown v-if="direction==='low'" :size="15" class="trend-warning" aria-label="低于参考范围"/>
     </template>
     <span v-else>轻点或左右滑动查看观测</span>
    </div>
    <button type="button" :disabled="!active" class="metric-trend-source" @click="active&&emit('openObservation',active.id)">详情</button>
    <button type="button" class="metric-trend-clear" aria-label="上一条观测" @click="stepPoint(-1)"><ChevronLeft :size="18"/></button>
    <button type="button" class="metric-trend-clear" aria-label="下一条观测" @click="stepPoint(1)"><ChevronRight :size="18"/></button>
   </div>
   <div class="metric-trend-chart-wrap" :class="{narrow:compact}">
    <div ref="plot" class="metric-trend-plot" role="img" :aria-label="metricName+'，'+readings.length+'次真实观测，按实际日期显示'"/>
    <div v-if="!loading&&!failed" ref="hit" class="metric-trend-hit" tabindex="0" role="group"
     aria-label="查看真实观测：左右方向键选择，Enter 查看详情，Escape 取消"
     @pointermove="onMove" @pointerdown="onDown" @pointerup="onUp" @pointercancel="cancelTouch" @lostpointercapture="cancelTouch"
     @pointerleave="e=>{if(e.pointerType==='mouse')clear()}" @keydown="onKey" @wheel="onWheel"/>
    <template v-if="marker&&active">
     <div class="metric-trend-guide" :style="{left:marker.x+'px'}"/>
     <div class="metric-trend-marker" :class="{warning:direction}" :style="{left:marker.x+'px',top:marker.y+'px'}"/>
     <div class="metric-trend-tooltip" role="status" :style="{'--marker-x':marker.x+'px'}">
      <span>{{ active.date }}</span>
      <strong>{{ formatTrendValue(active.value) }} {{ unit }}
       <ArrowUp v-if="direction==='high'" :size="14" class="trend-warning" aria-label="高于参考范围"/>
       <ArrowDown v-if="direction==='low'" :size="14" class="trend-warning" aria-label="低于参考范围"/>
      </strong>
      <button v-if="touchSelection" type="button" class="metric-trend-source metric-trend-tooltip-action" @click="emit('openObservation',active.id)">详情</button>
     </div>
    </template>
    <p v-if="loading" class="metric-trend-message" role="status">正在加载趋势图…</p>
    <p v-if="failed" class="metric-trend-message" role="alert">图表加载失败。<button type="button" class="metric-trend-source" @click="mount(plot)">重试</button></p>
   </div>
   <div class="metric-trend-controls">
    <span class="metric-trend-note">拖动底部滑块缩放时间范围</span>
    <span class="metric-trend-note desktop-hint">悬停查看 · 点击详情 · 方向键切换</span>
   </div>
   <p class="metric-trend-note">曲线仅用于连接真实观测，不代表测量间的实际变化；同日多次记录分别显示。</p>
   <p v-if="(bounds.low!==undefined||bounds.high!==undefined)&&referenceSource" class="metric-trend-note">当前参考边界来源：{{ referenceSource }}</p>
  </template>
  <div v-else class="metric-trend-empty" role="status">暂无可绘制的数值记录。添加测量后就能看到变化趋势。</div>
 </section>
</template>

<style scoped>
.metric-trend{min-width:0;margin:.5rem 0 var(--health-space-4)}
.metric-trend-legend,.metric-trend-controls{display:flex;align-items:center;gap:.65rem 1rem;flex-wrap:wrap;color:var(--health-muted);font-size:var(--health-type-caption)}
.metric-trend-legend span{display:inline-flex;align-items:center;gap:.35rem}
.trend-dot{width:1rem;border-top:2px solid var(--health-brand);display:inline-block}
.trend-ref{width:1rem;border-top:2px dashed var(--health-attention-watch);display:inline-block}
.metric-trend-chart-wrap{position:relative;min-width:0}
.metric-trend-plot{width:100%;height:320px;min-width:0}
.metric-trend-message{position:absolute;inset:0;display:flex;align-items:center;justify-content:center;gap:.5rem;color:var(--health-muted);background:var(--health-surface)}
.metric-trend-controls{justify-content:space-between;margin:.25rem 0 .65rem;gap:.45rem 1rem}
.metric-trend-controls .metric-trend-note{margin:0}

.metric-trend-hit{position:absolute;inset:24px 24px 68px 66px;touch-action:pan-y;cursor:crosshair;outline-offset:2px}
.narrow .metric-trend-hit{left:54px;right:16px}
.metric-trend-guide{position:absolute;top:24px;bottom:68px;border-left:1px dashed var(--health-muted);opacity:.5;pointer-events:none}
.metric-trend-marker{position:absolute;width:10px;height:10px;box-sizing:border-box;transform:translate(-50%,-50%);border:2px solid var(--health-brand);border-radius:50%;background:var(--health-surface);pointer-events:none}
.metric-trend-marker.warning{border-color:var(--health-attention-watch)}
.trend-warning{color:var(--health-attention-watch);flex:none}
.metric-trend-tooltip{position:absolute;top:0;transform:translateX(-50%);left:clamp(82px,var(--marker-x),calc(100% - 82px));min-width:100px;padding:.35rem .65rem;display:grid;gap:.15rem;background:var(--health-surface);border:1px solid var(--health-border-soft);border-radius:var(--health-radius-control);pointer-events:none;box-shadow:0 3px 12px #0001;z-index:1}
.metric-trend-tooltip span{font-size:var(--health-type-caption);color:var(--health-muted)}
.metric-trend-tooltip strong{display:flex;align-items:center;gap:.3rem;color:var(--health-ink);font-size:var(--health-type-body);white-space:nowrap}
.metric-trend-readout{display:none;align-items:center;gap:.25rem;padding:.25rem .1rem;height:4.5rem;min-height:4.5rem;box-sizing:border-box}
/* A touch-capable computer with a mouse is still a hover layout.
   Only device capabilities, not the last pointer event, affect document flow. */
.metric-trend-tooltip-action{pointer-events:auto}
@media (any-hover:none){
 .metric-trend-readout{display:flex}
 .metric-trend-tooltip,.desktop-hint{display:none}
}
.metric-trend-readout-main{display:flex;flex:1;align-items:baseline;flex-wrap:wrap;gap:.25rem .65rem;min-width:0}
.metric-trend-readout-main span{color:var(--health-muted);font-size:var(--health-type-caption)}
.metric-trend-readout-main strong{color:var(--health-ink);font-size:var(--health-type-body);font-weight:700;font-variant-numeric:tabular-nums}
.metric-trend-readout-main strong small{color:var(--health-muted);font-size:var(--health-type-caption);font-weight:500}
.metric-trend-source{flex:none;border:1px solid var(--health-border);border-radius:var(--health-radius-control);padding:.5rem .7rem;background:var(--health-surface);color:var(--health-brand-strong);font-size:var(--health-type-label)}
.metric-trend-clear{display:grid;place-items:center;flex:none;width:2rem;height:2rem;border:0;border-radius:var(--health-radius-control);background:transparent;color:var(--health-muted);font-size:1.15rem}
.metric-trend-note,.metric-trend-empty{color:var(--health-muted);font-size:var(--health-type-caption);line-height:1.7}
.metric-trend-note{margin:.3rem 0 0}
.metric-trend-empty{padding:2rem .5rem;text-align:center}
@media(max-width:47.999rem){.metric-trend-readout-main{gap:.15rem .35rem}.metric-trend-readout-main>span{flex-basis:100%}.metric-trend-readout-main strong{white-space:nowrap}}
</style>
