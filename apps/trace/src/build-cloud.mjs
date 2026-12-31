// Build the independent protected Trace surface. Real data via private service binding only.
import fs from 'node:fs';
const root=new URL('../',import.meta.url);
const get=p=>fs.readFileSync(new URL(p,root),'utf8');
const panel=`<form id="cloud-form" class="tools" autocomplete="off"><label>来源 <input id="cloud-source" required placeholder="Source ID"></label><label>Owner Token <input id="owner-token" type="password" autocomplete="off" placeholder="仅本次会话"></label><label>从 <input id="from" type="datetime-local" required></label><label>至 <input id="to" type="datetime-local" required></label><label><input type="checkbox" id="raw-overlay">对照原始位置</label><button type="submit">重建轨迹</button><button type="button" id="cloud-clear">清除</button></form><div id="cloud-status" class="tools" role="status">登录后输入 Owner Token，按时间范围读取真实归档。</div>`;
const html=get('public/index.html').replace('实验版 · L1 V2','L1 V2').replace('<main><section>','<main><section>'+panel).replace('<input type="file" id="file" accept=".json,.jsonl"><button id="demo">示例</button>','<input id="file" type="file" hidden><button id="demo" hidden>示例</button>').replace('选择历史 JSONL，由测试服务重建。','选择时间范围进行重建。').replace('</html>','<script type="module" src="./cloud.mjs"></script></html>');
const files={'/trace/':{type:'text/html; charset=utf-8',body:html},'/trace/app.mjs':{type:'text/javascript',body:get('public/app.mjs')},'/trace/cloud.mjs':{type:'text/javascript',body:get('public/cloud.mjs')},'/trace/manifest.webmanifest':{type:'application/manifest+json',body:get('public/manifest.webmanifest')}};
const handler=get('src/cloud-worker.mjs');
process.stdout.write('const files='+JSON.stringify(files)+';\n'+handler);
