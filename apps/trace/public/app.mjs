const $=id=>document.getElementById(id), canvas=$('canvas'),ctx=canvas.getContext('2d');
let rawPoints=[];
let result=null, cx=.5,cy=.5,z=14, width=1,height=1, dragging=null;
const images=new Map(),world=p=>[(p.longitude+180)/360,(1-Math.log(Math.tan(Math.PI/4+Math.max(-85,Math.min(85,p.latitude))*Math.PI/360))/Math.PI)/2];
const scale=()=>256*2**z;
const xy=p=>{const [x,y]=world(p);return [(x-cx)*scale()+width/2,(y-cy)*scale()+height/2];};
const all=()=>result?[...rawPoints,...result.stops,...result.moves.flatMap(m=>m.points),...result.gaps.flatMap(g=>[g.from,g.to])]:[];
function fit(points=all()){if(!points.length)return;let xs=points.map(p=>world(p)[0]),ys=points.map(p=>world(p)[1]);const x1=Math.min(...xs),x2=Math.max(...xs),y1=Math.min(...ys),y2=Math.max(...ys);cx=(x1+x2)/2;cy=(y1+y2)/2;z=Math.max(1,Math.min(19,Math.floor(Math.log2(Math.min(width*.75/Math.max(x2-x1,1e-6),height*.75/Math.max(y2-y1,1e-6))/256))));draw();}
function draw(){
 ctx.clearRect(0,0,width,height);ctx.fillStyle='#e7ecee';ctx.fillRect(0,0,width,height);
 if($('tiles').checked){const n=2**z,originX=cx*n-width/512,originY=cy*n-height/512;for(let x=Math.floor(originX);x<=originX+width/256;x++)for(let y=Math.floor(originY);y<=originY+height/256;y++){if(y<0||y>=n)continue;const key=z+'/'+((x%n+n)%n)+'/'+y;if(!images.has(key)){const im=new Image();images.set(key,im);im.onload=draw;im.src='https://tile.openstreetmap.org/'+key+'.png';}const im=images.get(key);if(im.complete&&im.naturalWidth)ctx.drawImage(im,(x-originX)*256,(y-originY)*256,256,256);}}
 else {ctx.strokeStyle='#d1dadd';ctx.lineWidth=1;for(let x=0;x<width;x+=48){ctx.beginPath();ctx.moveTo(x,0);ctx.lineTo(x,height);ctx.stroke();}for(let y=0;y<height;y+=48){ctx.beginPath();ctx.moveTo(0,y);ctx.lineTo(width,y);ctx.stroke();}}
 if(!result)return;
 for(const p of rawPoints){const [x,y]=xy(p);ctx.fillStyle='#66778888';ctx.fillRect(x-1,y-1,3,3);}
 function line(points,color,dashed=false){ctx.beginPath();ctx.strokeStyle=color;ctx.lineWidth=dashed?2:4;ctx.setLineDash(dashed?[6,8]:[]);points.forEach((p,i)=>{const [x,y]=xy(p);i?ctx.lineTo(x,y):ctx.moveTo(x,y);});ctx.stroke();ctx.setLineDash([]);}
 for(const m of result.moves)line(m.points,'#6651ad');
 for(const g of result.gaps)line([g.from,g.to],'#ba5d33',true);
 for(const s of result.stops){const [x,y]=xy(s);ctx.beginPath();ctx.arc(x,y,Math.max(5,s.accuracyM*scale()/(40075016*Math.cos(s.latitude*Math.PI/180))),0,2*Math.PI);ctx.fillStyle='#12806828';ctx.fill();ctx.strokeStyle='#128068';ctx.lineWidth=2;ctx.stroke();ctx.beginPath();ctx.arc(x,y,5,0,2*Math.PI);ctx.fillStyle='#128068';ctx.fill();}
}
const clock=t=>new Date(t).toLocaleString('zh-CN',{month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit'});
export function show(data){rawPoints=[];result=data;$('summary').textContent='停留 '+data.stops.length+' · 移动 '+data.moves.length+' · 中断 '+data.gaps.length;const box=$('timeline');box.replaceChildren();for(const item of data.timeline){const button=document.createElement('button');button.className='item '+item.type;const strong=document.createElement('strong');strong.textContent=item.type==='stop'?'停留 · '+Math.round((item.end-item.start)/60000)+' 分钟':item.type==='move'?'移动 · '+(item.meters/1000).toFixed(2)+' km':'记录中断 · '+item.reason;button.append(strong,document.createTextNode(clock(item.start)+' – '+clock(item.end)));button.onclick=()=>fit(item.type==='stop'?[item]:item.type==='move'?item.points:[item.from,item.to]);box.append(button);}fit();}
async function load(url,options){$('status').textContent='正在重建…';try{const res=await fetch(url,options);if(!res.ok)throw Error('HTTP '+res.status);show(await res.json());$('status').textContent='L1 V2 · 原始观测与推断分离，虚线不代表真实路线。';}catch(e){$('status').textContent='重建失败：'+e.message;}}
$('demo').onclick=()=>load('./api/demo');$('file').onchange=async e=>{const f=e.target.files[0];if(!f)return;if(f.size>20*1024*1024){$('status').textContent='文件超过 20 MB';return;}try{const text=await f.text();let data;try{data=JSON.parse(text);}catch{data=text.trim().split('\n').filter(Boolean).map(JSON.parse);}if(data?.version===2&&Array.isArray(data.timeline)){show(data);return;}await load('./api/reconstruct',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)});}catch(e){$('status').textContent='文件格式错误：'+e.message;}};
$('fit').onclick=()=>fit();$('plus').onclick=()=>{z=Math.min(19,z+1);draw();};$('minus').onclick=()=>{z=Math.max(1,z-1);draw();};$('tiles').onchange=()=>{$('attribution').textContent=$('tiles').checked?'© OpenStreetMap contributors':'离线坐标视图';draw();};
canvas.addEventListener('pointerdown',e=>{dragging=[e.clientX,e.clientY,cx,cy];canvas.setPointerCapture(e.pointerId);});canvas.addEventListener('pointermove',e=>{if(dragging){cx=dragging[2]-(e.clientX-dragging[0])/scale();cy=dragging[3]-(e.clientY-dragging[1])/scale();draw();}});canvas.addEventListener('pointerup',()=>dragging=null);canvas.addEventListener('pointercancel',()=>dragging=null);canvas.addEventListener('wheel',e=>{e.preventDefault();z=Math.min(19,Math.max(1,z+(e.deltaY<0?1:-1)));draw();},{passive:false});
new ResizeObserver(()=>{width=canvas.clientWidth;height=canvas.clientHeight;const d=devicePixelRatio||1;canvas.width=width*d;canvas.height=height*d;ctx.setTransform(d,0,0,d,0,0);draw();}).observe(canvas);

export function setRaw(points){rawPoints=points;fit();}
export function clearTrace(){rawPoints=[];result=null;images.clear();$("tiles").checked=false;$("attribution").textContent="离线坐标视图";$("timeline").replaceChildren();$("summary").textContent="无已加载记录";draw();}
