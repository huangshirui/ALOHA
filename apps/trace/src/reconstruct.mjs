/** Trace L1 V2: deterministic derived data, never modifies the input L0. */
export const version = 2;
const R=6371000, rad=Math.PI/180;
export const distance=(a,b)=>2*R*Math.asin(Math.min(1,Math.sqrt(Math.sin((b.latitude-a.latitude)*rad/2)**2+Math.cos(a.latitude*rad)*Math.cos(b.latitude*rad)*Math.sin((b.longitude-a.longitude)*rad/2)**2)));
const time=r=>r.observedAtEpochMs??r.epochMs??r.timestamp;
const finite=Number.isFinite;
const valid=r=>r.kind==='fix'&&!r.isMock&&r.schedulingAdmission!=='invalid_or_stale'&&(!finite(r.ageMs)||r.ageMs<=60000)&&finite(time(r))&&finite(r.latitude)&&Math.abs(r.latitude)<=90&&finite(r.longitude)&&Math.abs(r.longitude)<=180&&finite(r.accuracyM)&&r.accuracyM>0&&r.accuracyM<=500&&(!r.coordinateSystem||r.coordinateSystem==='WGS84');
const point=r=>({id:r.id, t:time(r),latitude:r.latitude,longitude:r.longitude,accuracyM:r.accuracyM,provider:r.provider,speedMps:r.speedMps,speedAccuracyMps:r.speedAccuracyMps,sessionId:r.sessionId??'legacy'});
const credibleSpeed=p=>finite(p.speedMps)&&p.speedMps>=0&&(p.speedAccuracyMps==null?p.provider==='gps':p.speedAccuracyMps<=Math.max(1,p.speedMps/2));
const dt=(a,b)=>(b.t-a.t)/1000;
const jump=(a,b,c)=>{
  if(!a||!c||dt(a,b)<=0||dt(b,c)<=0||dt(a,c)>180)return false;
  const excess=distance(a,b)+distance(b,c)-distance(a,c);
  return excess>Math.max(100,2*b.accuracyM+a.accuracyM+c.accuracyM)&&
    (b.accuracyM>Math.max(a.accuracyM,c.accuracyM)*1.4||
      (distance(a,b)>100&&distance(b,c)>100&&distance(a,c)<Math.min(distance(a,b),distance(b,c))*0.45));
};
const center=ps=>{
 const w=ps.map(p=>1/Math.max(10,p.accuracyM)**2),s=w.reduce((a,b)=>a+b,0);
 return {latitude:ps.reduce((a,p,i)=>a+p.latitude*w[i],0)/s,longitude:ps.reduce((a,p,i)=>a+p.longitude*w[i],0)/s};
};
const sample=p=>({...p,refs:[p.id].filter(Boolean),interpolated:false});
function move(ps,spacing){
 if(ps.length<2)return null;
 let path=[sample(ps[0])],meters=0;
 for(let i=1;i<ps.length;i++){
  const a=ps[i-1],b=ps[i],d=distance(a,b); meters+=d;
  // Interpolated points are display vertices, not recovered observations.
  const n=Math.min(100,Math.ceil(d/spacing));
  for(let j=1;j<n;j++){const f=j/n;path.push({t:a.t+(b.t-a.t)*f,latitude:a.latitude+(b.latitude-a.latitude)*f,longitude:a.longitude+(b.longitude-a.longitude)*f,accuracyM:Math.max(a.accuracyM,b.accuracyM),refs:[a.id,b.id].filter(Boolean),interpolated:true});}
  path.push(sample(b));
 }
 const duration=dt(ps[0],ps.at(-1)),speed=duration>0?meters/duration:null;
 return {type:'move',start:ps[0].t,end:ps.at(-1).t,meters,speedMps:speed,mode:'unknown',modeInferred:true,points:path,refs:ps.map(p=>p.id).filter(Boolean)};
}
export function reconstruct(rows,{spacingM=50,stopRadiusM=80,stopSeconds=300,gapSeconds=180}={}){
 if(!Array.isArray(rows)||!finite(spacingM)||spacingM<10||spacingM>300)throw new Error('invalid input');
 const ids=new Map();for(const r of rows){if(r&&typeof r==='object'){const key=r.id??JSON.stringify(r);if(!ids.has(key))ids.set(key,r);}}
 const raw=[...ids.values()],rejected=[],ps=raw.filter(valid).map(point).sort((a,b)=>a.t-b.t||a.accuracyM-b.accuracyM);
 const filtered=[];
 for(let i=0;i<ps.length;i++){const p=ps[i],last=filtered.at(-1);if(last&&p.t===last.t&&p.sessionId===last.sessionId){rejected.push(p.id);continue;}if(last&&p.sessionId===last.sessionId&&ps[i+1]?.sessionId===p.sessionId&&jump(last,p,ps[i+1])){rejected.push(p.id);continue;}filtered.push(p);}
 const gaps=[],stops=[],moves=[],segments=[];let chunk=[];
 const runtime=raw.filter(r=>r.kind==='event'&&r.event==='runtime_gap').map(r=>({sessionId:r.sessionId,t:r.epochMs,d:(r.toElapsedMs??0)-(r.fromElapsedMs??0)})).filter(r=>finite(r.t)&&r.d>0);
 for(const p of filtered){
  const a=chunk.at(-1);
  if(a){const runtimeGap=runtime.some(g=>g.sessionId===p.sessionId&&g.t>a.t&&g.t-g.d<p.t);
   const session=a.sessionId!==p.sessionId,elapsed=dt(a,p);
   if(session||runtimeGap||elapsed>gapSeconds){
    const same=distance(a,p)<=Math.max(stopRadiusM,a.accuracyM+p.accuracyM)&&(!credibleSpeed(p)||p.speedMps<1.5);
    if(session||runtimeGap||!same){segments.push(chunk);chunk=[];gaps.push({type:'gap',start:a.t,end:p.t,from:sample(a),to:sample(p),reason:session?'session_boundary':runtimeGap?'runtime_gap':'location_gap'});}
   }
  }
  chunk.push(p);
 }
 if(chunk.length)segments.push(chunk);
 for(const list of segments){
  let moving=[],i=0;
  const flush=()=>{const m=move(moving,spacingM);if(m)moves.push(m);moving=[];};
  while(i<list.length){
   const a=list[i];let j=i+1;
   if(!(credibleSpeed(a)&&a.speedMps>1.5)){
    while(j<list.length){
     const b=list[j];if((credibleSpeed(b)&&b.speedMps>1.5)||distance(a,b)>Math.max(stopRadiusM,a.accuracyM+b.accuracyM))break;j++;
    }
   }
   if(j-i>=3&&dt(a,list[j-1])>=stopSeconds){
    const group=list.slice(i,j),c=center(group);moving.push(a);flush();
    stops.push({type:'stop',start:a.t,end:group.at(-1).t,...c,accuracyM:Math.max(...group.map(p=>distance(c,p)+p.accuracyM)),environment:'unknown',place:null,refs:group.map(p=>p.id).filter(Boolean),continuity:group.some((p,k)=>k>0&&dt(group[k-1],p)>gapSeconds)?'inferred':'observed'});
    moving=[group.at(-1)]; i=j;
   }else{moving.push(a);i++;}
  }
  flush();
 }
 const timeline=[...stops,...moves,...gaps].sort((a,b)=>a.start-b.start||a.end-b.end);
 return {version,counts:{input:raw.length,fixes:ps.length,accepted:filtered.length,rejected:rejected.length},rejected,stops,moves,gaps,timeline};
}
