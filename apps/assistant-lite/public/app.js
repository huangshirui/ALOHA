const $=id=>document.getElementById(id),el=(tag,text)=>{const n=document.createElement(tag);if(text!==undefined)n.textContent=text;return n};
const localDate=d=>[d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-');
const addDays=(s,n)=>{const d=new Date(s+'T12:00:00');d.setDate(d.getDate()+n);return localDate(d)};
const today=()=>localDate(new Date()),timezone=Intl.DateTimeFormat().resolvedOptions().timeZone;
let detail=null,detailGeneration=0,relatedTo=null;
let view='today',day=today(),status='pending',activityStatus='open',epoch=0,editing=null,saving=false;
const labels={today:'今天',event:'日程',task:'待办',activity:'活动'};
const activityLabels={open:'进行中及计划中',planned:'计划中',active:'进行中',completed:'已完成',cancelled:'已取消'};
const activityActions={planned:[['start','开始'],['cancel','取消活动']],active:[['complete','完成'],['reset','设为计划中'],['cancel','取消活动']],completed:[['reopen','重开']],cancelled:[['reopen','重开']]};
const errors={not_authenticated:'登录已失效，请重新打开页面登录。',workspace_required:'请先在 ALOHA Settings 绑定个人空间。',own_person_not_linked:'当前空间未绑定自己的 Person。',forbidden:'没有操作权限。',conflict:'数据已变化，请刷新后重试。',backend_not_configured:'实验版服务尚未配置。',invalid_query:'查询契约不匹配，请联系维护者。'};
async function api(path,method='GET',data){const r=await fetch(new URL('./api/'+path,document.baseURI),{method,credentials:'same-origin',redirect:'manual',headers:{'X-Requested-With':'XMLHttpRequest',...(data?{'Content-Type':'application/json'}:{})},...(data?{body:JSON.stringify(data)}:{})});if(r.type==='opaqueredirect')throw Error(errors.not_authenticated);const p=await r.json().catch(()=>null);if(!r.ok||!p?.data)throw Error(errors[p?.error]??'操作未成功（'+r.status+'），请刷新确认。');return p.data}
function button(text,fn,primary=false){const b=el('button',text);b.type='button';if(primary)b.className='primary';b.addEventListener('click',fn);return b}
function params(model,cursor){const p=new URLSearchParams();if(model==='event'){p.set('from',view==='today'?today():day);p.set('to',addDays(view==='today'?today():day,view==='today'?1:7));p.set('timezone',timezone)}else if(model==='activity'){p.set('status',activityStatus)}else{p.set('status',view==='today'?'pending':status);if(view==='today')p.set('due',today())}if(cursor)p.set('cursor',cursor);return p}
function formatWhen(w){if(!w)return '时间未知';return w.kind==='date'?w.start+(addDays(w.endExclusive,-1)===w.start?' 全天':' 至 '+addDays(w.endExclusive,-1)):new Date(w.start).toLocaleString('zh-CN',{dateStyle:'short',timeStyle:'short'})+' – '+new Date(w.endExclusive).toLocaleString('zh-CN',{dateStyle:'short',timeStyle:'short'})}
function row(model,x){
 const r=el('div');r.className='record';const content=el('div');
 const detail=model==='event'?formatWhen(x.when):model==='activity'?[x.startDate&&'开始 '+x.startDate,x.endDate&&'结束 '+x.endDate,activityLabels[x.status]].filter(Boolean).join(' · '):[x.dueDate??'无截止日',x.status==='expired'?'已失效':x.status==='cancelled'?'已取消':'',x.expiresOn&&'最后有效日期 '+x.expiresOn].filter(Boolean).join(' · ');
 content.append(el('strong',model==='event'?x.summary:x.name),el('p',detail));if(model==='event'&&x.location?.name)content.append(el('p','📍 '+[x.location.name,x.location.address].filter(Boolean).join(' · ')));if(x.description)content.append(el('p',x.description));
 const controls=el('div');controls.className='record-actions';if(model==='activity')controls.append(button('详情',()=>openActivity(x),true));controls.append(button('编辑',()=>openEditor(model,x)));
 const actions=model==='activity'?(activityActions[x.status]??[]):model==='task'?(x.status==='pending'?[['complete','完成']]:x.status==='completed'?[['reopen','重开']]:[]):[];
 if(actions.length){
   const run=async(action,label)=>{if(action==='cancel'&&!confirm('确认取消此活动？'))return;for(const b of controls.querySelectorAll('button,select'))b.disabled=true;try{await api(model+'/'+x.id+'/'+action,'POST',{version:x.version});await load()}catch(e){$('notice').textContent=e.message;for(const b of controls.querySelectorAll('button,select'))b.disabled=false}};
   if(actions.length===1){const [action,label]=actions[0];controls.append(button(label,()=>run(action,label)))}
   else{const select=el('select');select.setAttribute('aria-label','活动状态操作');const first=el('option','状态操作');first.value='';select.append(first);for(const [action,label] of actions){const option=el('option',label);option.value=action;select.append(option)}const apply=button('执行',()=>{const action=select.value;if(action)run(action,select.selectedOptions[0].textContent)});controls.append(select,apply)}
 }r.append(content,controls);return r
}
async function panel(model,generation){const box=el('section');box.className='panel';const head=el('header');head.append(el('h2',model==='event'?'日程':model==='activity'?'活动 · '+activityLabels[activityStatus]:view==='today'?'今日及逾期待办':status==='pending'?'未完成待办':'已完成待办'),button('+ 新增',()=>openEditor(model,null),true));const list=el('div'),more=el('div');box.append(head,list,more);activePanel().querySelector('.view-panels').append(box);let count=0;
 async function page(cursor){more.replaceChildren(el('p','加载中…'));try{const p=await api(model+'?'+params(model,cursor));if(generation!==epoch)return;for(const x of p.items){list.append(row(model,x));count++}more.replaceChildren();if(!count)more.append(el('p','暂无记录'));if(p.nextCursor)more.append(button('加载更多',()=>page(p.nextCursor)))}catch(e){if(generation!==epoch)return;more.replaceChildren(el('p',e.message),button('重试',()=>page(cursor)))}}await page(null)}
function control(){const c=activePanel().querySelector('.view-controls');c.replaceChildren();c.classList.add('tools');if(view==='event'){c.append(button('上一周',()=>{day=addDays(day,-7);load()}),el('strong',day+' 至 '+addDays(day,6)),button('下一周',()=>{day=addDays(day,7);load()}),button('本周',()=>{day=today();load()}))}if(view==='activity'){for(const s of ['open','planned','active','completed','cancelled']){const b=button(activityLabels[s],()=>{activityStatus=s;load()});if(activityStatus===s)b.setAttribute('aria-current','true');c.append(b)}}if(view==='task'){for(const s of ['pending','completed']){const b=button(s==='pending'?'未完成':'已完成',()=>{status=s;load()});if(status===s)b.setAttribute('aria-current','true');c.append(b)}}}
async function load(){const g=++epoch;$('notice').textContent='';$('title').textContent=labels[view];$('subtitle').textContent=today()+' · 个人空间';control();activePanel().querySelector('.view-panels').replaceChildren();await Promise.all((view==='today'?['event','task']:[view]).map(m=>panel(m,g)))}
const tablist=$('main-tabs'),tabs=[...tablist.querySelectorAll('[role="tab"]')],compact=matchMedia('(max-width:700px)');
function activePanel(){return $('panel-'+view)}
function syncOrientation(){tablist.setAttribute('aria-orientation',compact.matches?'horizontal':'vertical')}
syncOrientation();compact.addEventListener('change',syncOrientation);
function selectTab(tab){
 const next=tab.dataset.view;if(next===view)return;
 // Invalidate previous async queries and show only the selected view.
 view=next;
 for(const t of tabs){const selected=t===tab;t.setAttribute('aria-selected',String(selected));t.tabIndex=selected?0:-1;$('panel-'+t.dataset.view).hidden=!selected}
 window.scrollTo(0,0);load();
}
for(const tab of tabs)tab.addEventListener('click',()=>selectTab(tab));
tablist.addEventListener('keydown',e=>{
 const i=tabs.indexOf(e.target);if(i<0)return;
 const prev=compact.matches?'ArrowLeft':'ArrowUp',next=compact.matches?'ArrowRight':'ArrowDown';
 const index=e.key==='Home'?0:e.key==='End'?tabs.length-1:e.key===prev?(i+tabs.length-1)%tabs.length:e.key===next?(i+1)%tabs.length:-1;
 if(index<0)return;e.preventDefault();tabs[index].focus();selectTab(tabs[index]);
});
function field(id,label,type,value,required=false){const l=el('label',label),i=el('input');i.id=id;i.type=type;i.value=value??'';i.required=required;l.append(i);return l}
const localTime=s=>{const d=new Date(s);return localDate(d)+'T'+String(d.getHours()).padStart(2,'0')+':'+String(d.getMinutes()).padStart(2,'0')};
function openEditor(model,x,parent=null){relatedTo=parent;editing={model,x};$('form-title').textContent=(x?'编辑':'新增')+labels[model];$('name').maxLength=model==='activity'?150:100;$('name').value=x?.summary??x?.name??'';$('description').value=x?.description??'';$('form-error').textContent='';const f=$('fields');f.replaceChildren();if(model==='task')f.append(field('due','截止日期（可选）','date',x?.dueDate??''));else if(model==='activity'){f.append(field('start','开始日期（可选）','date',x?.startDate??''),field('end','结束日期（可选）','date',x?.endDate??''))}else{const label=el('label','时间类型'),select=el('select');select.id='kind';for(const [v,t] of [['date','全天'],['instant','指定时间']]){const o=el('option',t);o.value=v;select.append(o)}select.value=x?.when?.kind??'date';label.append(select);const times=el('div');function render(initial){const instant=select.value==='instant',w=initial?x?.when:null,base=relatedTo?.startDate??(view==='event'?day:today());times.replaceChildren(field('start','开始',instant?'datetime-local':'date',w?(instant?localTime(w.start):w.start):(instant?base+'T09:00':base),true),field('end',instant?'结束时间':'最后一天',instant?'datetime-local':'date',w?(instant?localTime(w.endExclusive):addDays(w.endExclusive,-1)):(instant?base+'T10:00':base),true))}select.addEventListener('change',()=>render(false));f.append(label,times,field('location','位置名称（可选）','text',x?.location?.name??''),field('location-address','地址（可选）','text',x?.location?.address??''));$('location').maxLength=500;$('location-address').maxLength=1000;render(true)}$('editor').showModal()}
$('close').addEventListener('click',()=>{if(!saving)$('editor').close()});$('editor').addEventListener('cancel',e=>{if(saving)e.preventDefault()});
$('form').addEventListener('submit',async e=>{e.preventDefault();if(saving||!editing)return;const {model,x}=editing;let body={description:$('description').value||null};if(model==='task'){body.name=$('name').value;body.dueDate=$('due').value||null}else if(model==='activity'){body.name=$('name').value;body.startDate=$('start').value||null;body.endDate=$('end').value||null;if(body.startDate&&body.endDate&&body.startDate>body.endDate){$('form-error').textContent='结束日期不能早于开始日期。';return}}else{body.summary=$('name').value;const locationName=$('location').value.trim(),locationAddress=$('location-address').value.trim();if(!locationName&&locationAddress){$('form-error').textContent='填写地址时请同时填写位置名称。';return}if(!x||locationName!==(x.location?.name??'')||locationAddress!==(x.location?.address??'')){body.location=locationName?{name:locationName,...(locationAddress?{address:locationAddress}:{})}:null}const kind=$('kind').value;try{const start=kind==='date'?$('start').value:new Date($('start').value).toISOString(),endExclusive=kind==='date'?addDays($('end').value,1):new Date($('end').value).toISOString();if(start>=endExclusive)throw Error();body.when={kind,start,endExclusive}}catch{$('form-error').textContent='请填写有效的开始和结束时间。';return}}if(x)body.version=x.version;saving=true;$('save').disabled=true;try{if(relatedTo){await api('activity/'+relatedTo.id+'/new-related','POST',{model,data:body});$('editor').close();relatedTo=null;await refreshActivity()}else{await api(model+(x?'/'+x.id:''),x?'PATCH':'POST',body);$('editor').close();await load()}}catch(e){$('form-error').textContent=e.message+' 不要直接重复提交，请先确认。'}finally{saving=false;$('save').disabled=false}});
$('refresh').addEventListener('click',load);load();
const relatedLabels={event:'日程',task:'待办',activity:'活动',goal:'目标',habit:'习惯',day_record:'日子',anniversary:'纪念日',wish:'心愿'};
const activityDialog=$('activity-detail');
activityDialog.addEventListener('close',()=>{detail=null;detailGeneration++});
function openActivity(x){detail=x;activityDialog.showModal();refreshActivity()}
function relationText(x){return (relatedLabels[x.modelKey]??x.modelKey)+' · '+x.name+(x.detail?' · '+x.detail:'')+(x.status?' · '+(activityLabels[x.status]??({pending:'待完成',active:'进行中',completed:'已完成',cancelled:'已取消',expired:'已失效'}[x.status]??x.status)):'')}
async function refreshActivity(){
 if(!detail||!activityDialog.open)return;
 const activity=detail,g=++detailGeneration,root=$('detail-body');root.replaceChildren();
 const header=el('header');header.append(el('h1',activity.name),button('关闭',()=>activityDialog.close()));root.append(header,el('p',[activity.startDate,activity.endDate,activityLabels[activity.status]].filter(Boolean).join(' · ')));
 if(activity.description)root.append(el('p',activity.description));
 const notice=el('p');notice.setAttribute('role','status');notice.className='detail-error';root.append(notice);
 const tools=el('div');tools.className='tools';tools.append(button('+ 新建日程',()=>openEditor('event',null,activity)),button('+ 新建待办',()=>openEditor('task',null,activity)),button('关联已有',()=>showPicker(),true),button('刷新',()=>refreshActivity()));root.append(tools);
 const picker=el('section');root.append(picker);
 const outgoing=el('section'),incoming=el('section');root.append(outgoing,incoming);
 const current=()=>detailGeneration===g&&activityDialog.open;
 const path='activity/'+activity.id;
 const selected=new Map(),linked=new Set();
 let searchEpoch=0,mutating=false;
 async function links(direction,container,cursor=null){
  if(!cursor)container.replaceChildren(el('h2',direction==='out'?'关联内容':'被其他记录关联'));
  const more=el('div');container.append(more);more.append(el('p','加载中…'));
  try{const p=await api(path+'/relations?'+new URLSearchParams({direction,...(cursor?{cursor}:{})}));if(!current())return;more.remove();
   for(const x of p.items){if(direction==='out')linked.add(x.modelKey+':'+x.recordId);const row=el('div');row.className='related-row';row.append(el('span',relationText(x)));if(direction==='out')row.append(button('解除关联',async()=>{if(mutating||!confirm('仅解除关联，不删除原记录。继续？'))return;mutating=true;try{await api(path+'/relations/'+x.id,'DELETE');if(current())await refreshActivity()}catch(e){if(current())notice.textContent=e.message}finally{mutating=false}}));container.append(row)}
   if(!cursor&&!p.items.length)container.append(el('p','暂无关联'));
   if(p.nextCursor){const b=button('加载更多',()=>{b.remove();links(direction,container,p.nextCursor)});container.append(b)}
  }catch(e){if(current())more.replaceChildren(el('p',e.message),button('重试',()=>{more.remove();links(direction,container,cursor)}))}
 }
 function showPicker(){
  picker.replaceChildren();picker.className='panel';selected.clear();searchEpoch++;
  const title=el('h2','关联已有记录'),select=el('select'),search=el('input'),results=el('div'),chosen=el('p');
  select.setAttribute('aria-label','关联模型');search.setAttribute('aria-label','搜索记录');search.placeholder='输入名称搜索';
  for(const [v,t] of Object.entries(relatedLabels)){const o=el('option',t);o.value=v;select.append(o)}
  function count(){chosen.textContent='已选择 '+selected.size+' / 20 项';save.disabled=!selected.size||mutating}
  const save=button('关联选中记录',async()=>{if(mutating||!selected.size)return;mutating=true;count();try{await api(path+'/relations','POST',{targets:[...selected.values()]});if(current())await refreshActivity()}catch(e){if(current())notice.textContent=e.message}finally{mutating=false;count()}},true);
  function reset(){searchEpoch++;results.replaceChildren()}
  select.addEventListener('change',reset);search.addEventListener('input',reset);
  async function find(cursor=null){
   const q=search.value.trim(),model=select.value,sg=++searchEpoch;if(!q){results.replaceChildren(el('p','请输入搜索词'));return}
   if(!cursor)results.replaceChildren();const more=el('div');results.append(more);more.append(el('p','搜索中…'));
   try{const p=await api(path+'/candidates?'+new URLSearchParams({model,q,...(cursor?{cursor}:{})}));if(!current()||sg!==searchEpoch)return;more.remove();
    for(const x of p.items){const key=x.modelKey+':'+x.recordId,l=el('label'),check=el('input');check.type='checkbox';check.checked=selected.has(key)||linked.has(key);check.disabled=linked.has(key);l.className='related-choice';l.append(check,el('span',relationText(x)+(linked.has(key)?' · 已关联':'')));check.addEventListener('change',()=>{if(check.checked&&selected.size>=20){check.checked=false;return}if(check.checked)selected.set(key,{modelKey:x.modelKey,recordId:x.recordId});else selected.delete(key);count()});results.append(l)}
    if(!cursor&&!p.items.length)results.append(el('p','暂无匹配'));
    if(p.nextCursor){const b=button('加载更多',()=>{b.remove();find(p.nextCursor)});results.append(b)}
   }catch(e){if(current()&&sg===searchEpoch)more.replaceChildren(el('p',e.message))}
  }
  search.addEventListener('keydown',e=>{if(e.key==='Enter'){e.preventDefault();find()}});
  picker.append(title,select,search,button('搜索',()=>find()),results,chosen,save,button('取消',()=>{searchEpoch++;picker.replaceChildren();picker.className=''}));count();
 }
 await Promise.all([links('out',outgoing),links('in',incoming)]);
}
