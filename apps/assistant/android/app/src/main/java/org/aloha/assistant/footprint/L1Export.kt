package org.aloha.assistant.footprint

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.Writer

/** Offline development-only regeneration. No network, no L0 writes. */
internal object L1Export {
    private data class Session(val fixes:MutableList<L1Trace.Point> = mutableListOf(),
        val assessments:MutableMap<String,String> = mutableMapOf(),val gaps:MutableList<LongRange> = mutableListOf(),
        val gnss:MutableList<Pair<Long,Int>> = mutableListOf(),var config:ExperimentConfig?=null)
    private fun JSONObject.number(key:String):Double?=optDouble(key,Double.NaN).takeIf { it.isFinite() }
    fun generate(context:Context):JSONObject {
        val sessions=linkedMapOf<String,Session>()
        fun session(row:JSONObject)=sessions.getOrPut(row.optString("sessionId","legacy")) { Session() }
        SessionReports.readAll(context).forEach { line ->
            val row=JSONObject(line);session(row).config=row.optJSONObject("config")?.let { runCatching { ExperimentConfig.parse(it) }.getOrNull() }
        }
        FootprintStore(context).use { store ->
            store.forEachFix { line ->
                val r=JSONObject(line)
                val a=r.number("accuracyM");val lat=r.number("latitude");val lon=r.number("longitude")
                val elapsed=r.optLong("elapsedRealtimeNanos",-1)
                if(a!=null && a in 1.0..1000.0 && lat!=null && lon!=null && FixQuality.validCoordinate(lat,lon) &&
                    !r.optBoolean("isMock",false) && elapsed>0 && r.optLong("observedAtEpochMs")>0 &&
                    r.optString("schedulingAdmission","eligible")=="eligible") {
                    val o=Observation(r.optString("source"),r.optString("provider"),r.optString("coordinateSystem","WGS84"),
                        lat,lon,a.toFloat(),r.optLong("observedAtEpochMs"),elapsed,false,r.number("altitudeM"),r.number("speedMps"),
                        r.number("bearingDeg"),r.number("speedAccuracyMps"),r.number("bearingAccuracyDeg"))
                    session(r).fixes.add(L1Trace.Point(r.optString("id"),elapsed/1_000_000,o.epochMs,o))
                }
            }
            store.forEachDiagnostic { line ->
                val r=JSONObject(line)
                when(r.optString("event")) {
                    "fix_assessment" -> session(r).assessments[r.optString("fixId")]=r.optString("quality")
                    "runtime_gap" -> session(r).gaps.add(r.optLong("fromElapsedMs")..r.optLong("toElapsedMs"))
                    "gnss_observation" -> if(r.has("usedSatellites")) session(r).gnss.add(r.optLong("elapsedMs") to r.optInt("usedSatellites"))
                }
            }
        }
        val results=JSONArray()
        var priorSessionEnd:L1Trace.Point?=null
        for((id,s) in sessions.entries.sortedBy { it.value.fixes.minOfOrNull { p -> p.epoch } ?: Long.MAX_VALUE }) {
            val c=s.config?:ExperimentConfig()
            val eligible=s.fixes.filter { s.assessments[it.id] !in setOf("CONFLICT","INELIGIBLE","LATE") &&
                it.obs.accuracyM<=c.v7MaxUncertaintyM*2 }
            val result=L1Trace.build(eligible,c,s.gaps)
            val stops=JSONArray()
            for(stop in result.stops) {
                val start=stop.points.first();val end=stop.points.last()
                val sats=s.gnss.filter { it.first in start.t..end.t }.map { it.second }
                val environment=when {
                    sats.size>=3 && sats.all { it==0 } -> "indoor_candidate"
                    sats.count { it>=4 }>=3 -> "outdoor_candidate"
                    else -> "unknown"
                }
                stops.put(JSONObject().put("startEpochMs",start.epoch).put("endEpochMs",end.epoch)
                    .put("startUncertaintyMs",stop.startUncertaintyMs?:JSONObject.NULL).put("endUncertaintyMs",stop.endUncertaintyMs?:JSONObject.NULL)
                    .put("latitude",stop.center.obs.latitude).put("longitude",stop.center.obs.longitude)
                    .put("coordinateSystem",stop.center.obs.coordinateSystem).put("accuracyRadiusM",stop.radiusM)
                    .put("environmentInference",environment).put("gnssEvidenceCount",sats.size)
                    .put("placeInference",JSONObject.NULL).put("sourceFixIds",JSONArray(stop.points.map { it.id })))
            }
            val moves=JSONArray()
            for(move in result.moves) {
                val samples=JSONArray()
                for(p in move.samples) samples.put(JSONObject().put("latitude",p.lat).put("longitude",p.lon)
                    .put("epochMs",p.epoch).put("accuracyM",p.accuracy).put("interpolated",p.interpolated).put("sourceFixIds",JSONArray(p.refs)))
                moves.put(JSONObject().put("startEpochMs",move.points.first().epoch).put("endEpochMs",move.points.last().epoch)
                    .put("coordinateSystem",move.points.first().obs.coordinateSystem).put("distanceM",move.distanceM)
                    .put("speedMps",move.speedMps).put("modeInference",move.mode).put("modeConfirmed",false)
                    .put("spacingM",c.routeSpacingM).put("samples",samples).put("sourceFixIds",JSONArray(move.points.map { it.id })))
            }
            val gaps=JSONArray()
            val first=eligible.minByOrNull { it.epoch }
            priorSessionEnd?.let { last ->
                if(first!=null && first.epoch>last.epoch) gaps.put(JSONObject().put("reason","session_boundary")
                    .put("from",point(last)).put("to",point(first)).put("connectionStyle",if(last.obs.coordinateSystem==first.obs.coordinateSystem)"dashed" else "none"))
            }
            eligible.maxByOrNull { it.epoch }?.let { priorSessionEnd=it }
            for(g in result.gaps) gaps.put(JSONObject().put("reason",g.reason).put("from",point(g.from)).put("to",point(g.to)).put("connectionStyle",if(g.reason=="coordinate_system_change")"none" else "dashed"))
            results.put(JSONObject().put("sessionId",id).put("l0AlgorithmVersion",c.algorithmVersion)
                .put("eligibleFixCount",eligible.size).put("stops",stops).put("moves",moves).put("gaps",gaps)
                .put("unclassified",JSONArray(result.isolated.distinctBy { it.id }.map(::point))))
        }
        return JSONObject().put("kind","aloha_trace_l1").put("algorithmVersion",1).put("generatedAtEpochMs",System.currentTimeMillis())
            .put("derived",true).put("sessions",results)
    }
    private fun point(p:L1Trace.Point)=JSONObject().put("fixId",p.id).put("epochMs",p.epoch).put("latitude",p.obs.latitude)
        .put("longitude",p.obs.longitude).put("accuracyM",p.obs.accuracyM.toDouble()).put("coordinateSystem",p.obs.coordinateSystem)
    fun writeJson(context:Context,writer:Writer) { writer.write(generate(context).toString()) }
    fun writeHtml(context:Context,writer:Writer) {
        // Escape HTML significant characters in embedded data; do not load remote assets.
        val data=generate(context).toString().replace("<","\\u003c").replace(">","\\u003e").replace("&","\\u0026")
        writer.write("""<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>ALOHA Trace L1 V1</title><style>body{font:15px system-ui;margin:16px;background:#f8fafc;color:#172033}canvas{width:100%;height:60vh;background:white;border:1px solid #ccd6e0;touch-action:none}select,button{padding:8px;margin:4px}li{padding:6px}small{color:#526071}</style>
<h2>ALOHA Trace · L1 V1</h2><select id="session"></select><button id="fit">适应全图</button>
<label><input type="checkbox" id="acc" checked>精度范围</label><canvas id="map"></canvas>
<p>蓝线：移动推测；绿色圈：停留；红色虚线：位置中断；灰点：未分类。离线坐标示意，不做道路吸附。</p>
<p id="summary"></p><ol id="timeline"></ol><script id="data" type="application/json">""")
        writer.write(data)
        writer.write("""</script><script>
const data=JSON.parse(document.getElementById('data').textContent),sel=document.getElementById('session'),cv=document.getElementById('map'),ctx=cv.getContext('2d'),acc=document.getElementById('acc');
let scale=1,ox=0,oy=0,drag=null;function time(t){return new Date(t).toLocaleString()}
data.sessions.forEach((s,i)=>{const o=document.createElement('option');o.value=i;const t=[...s.stops,...s.moves].map(x=>x.startEpochMs).sort((a,b)=>a-b)[0];o.textContent=(t?time(t):s.sessionId.slice(0,8))+' · V'+s.l0AlgorithmVersion;sel.append(o)});sel.selectedIndex=Math.max(0,sel.length-1);
function draw(reset=false){const s=data.sessions[Number(sel.value)];if(!s)return;const w=cv.clientWidth,h=cv.clientHeight,dpr=devicePixelRatio||1;cv.width=w*dpr;cv.height=h*dpr;ctx.scale(dpr,dpr);
const all=[...s.stops,...s.moves.flatMap(m=>m.samples),...s.gaps.flatMap(g=>[g.from,g.to]),...s.unclassified];if(!all.length)return;
const base=all[0],cos=Math.cos(base.latitude*Math.PI/180),xy=p=>[((p.longitude-base.longitude+540)%360-180)*111195*cos,(base.latitude-p.latitude)*111195];
if(reset){const ar=all.map(xy),xs=ar.map(a=>a[0]),ys=ar.map(a=>a[1]);let xmin=Math.min(...xs),xmax=Math.max(...xs),ymin=Math.min(...ys),ymax=Math.max(...ys);scale=Math.min((w-50)/Math.max(50,xmax-xmin),(h-50)/Math.max(50,ymax-ymin));ox=w/2-(xmin+xmax)*scale/2;oy=h/2-(ymin+ymax)*scale/2;}
function pos(p){const a=xy(p);return [a[0]*scale+ox,a[1]*scale+oy]}function line(points,color,dash=[]){ctx.beginPath();ctx.strokeStyle=color;ctx.lineWidth=2;ctx.setLineDash(dash);points.map(pos).forEach((a,i)=>i?ctx.lineTo(...a):ctx.moveTo(...a));ctx.stroke();ctx.setLineDash([])}
s.moves.forEach(m=>line(m.samples,'#2563eb'));s.gaps.filter(g=>g.connectionStyle==='dashed').forEach(g=>line([g.from,g.to],'#dc2626',[6,5]));
s.unclassified.forEach(p=>{ctx.fillStyle='#94a3b8';ctx.beginPath();ctx.arc(...pos(p),2,0,Math.PI*2);ctx.fill()});
s.stops.forEach(p=>{ctx.strokeStyle='#16a34a';ctx.fillStyle='#16a34a33';ctx.beginPath();ctx.arc(...pos(p),acc.checked?Math.max(5,p.accuracyRadiusM*scale):5,0,Math.PI*2);ctx.fill();ctx.stroke()});
document.getElementById('summary').textContent=s.eligibleFixCount+' 个有效 L0 点 · '+s.stops.length+' 停留 · '+s.moves.length+' 移动 · '+s.gaps.length+' 中断';
const tl=document.getElementById('timeline');tl.textContent='';[...s.stops.map(x=>[x.startEpochMs,'停留 '+time(x.startEpochMs)+' — '+time(x.endEpochMs)+' · 半径 '+Math.round(x.accuracyRadiusM)+'m · '+x.environmentInference]),...s.moves.map(x=>[x.startEpochMs,'移动 '+time(x.startEpochMs)+' — '+time(x.endEpochMs)+' · '+Math.round(x.distanceM)+'m · '+x.modeInference]),...s.gaps.map(x=>[x.from.epochMs,'中断 '+time(x.from.epochMs)+' — '+time(x.to.epochMs)+' · '+x.reason])].sort((a,b)=>a[0]-b[0]).forEach(x=>{const li=document.createElement('li');li.textContent=x[1];tl.append(li)})}
sel.onchange=()=>draw(true);document.getElementById('fit').onclick=()=>draw(true);acc.onchange=()=>draw();cv.onpointerdown=e=>{drag=[e.clientX,e.clientY];cv.setPointerCapture(e.pointerId)};cv.onpointermove=e=>{if(drag){ox+=e.clientX-drag[0];oy+=e.clientY-drag[1];drag=[e.clientX,e.clientY];draw()}};cv.onpointerup=cv.onpointercancel=()=>drag=null;cv.onwheel=e=>{e.preventDefault();const b=cv.getBoundingClientRect(),x=e.clientX-b.left,y=e.clientY-b.top,f=e.deltaY<0?1.2:.83;scale*=f;ox=x+(ox-x)*f;oy=y+(oy-y)*f;draw()};window.onresize=()=>draw(true);draw(true);
</script></html>""")
    }
}
