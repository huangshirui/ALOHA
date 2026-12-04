// Synthetic browser test; never reaches live ALOHA or LifeSpace.
import {chromium} from '@playwright/test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
const read=p=>readFileSync(new URL(p,import.meta.url),'utf8');
const files={'/lite/':['text/html',read('./public/index.html')],'/lite/app.js':['text/javascript',read('./public/app.js')],'/lite/style.css':['text/css',read('./public/style.css')],'/lite/tokens.css':['text/css',read('../../packages/design-tokens/tokens.css')]};
const browser=await chromium.launch({headless:true});
try{
 for(const width of [390,820,1280]){
  const page=await browser.newPage({viewport:{width,height:844}});
  const errors=[],requests=[];page.on('pageerror',e=>errors.push(e.stack??e.message));
  await page.route('**/*',async route=>{
   const u=new URL(route.request().url());
   if(u.origin!=='https://example.com')return route.abort();
   if(files[u.pathname]){const [contentType,body]=files[u.pathname];return route.fulfill({contentType,body})}
   const model=u.pathname.split('/').at(-1);
   if(!u.pathname.startsWith('/lite/api/')||!['event','task','activity'].includes(model))return route.abort();
   requests.push(model);
   const items=model==='event'?[{id:'evt_example',summary:'Example event',when:{kind:'date',start:'2026-01-01',endExclusive:'2026-01-02'},version:1,status:'active'}]:model==='task'?Array.from({length:25},(_,i)=>({id:'tsk_example_'+i,name:'Example task '+i,version:1,status:'pending'})):[{id:'act_example',name:'Example activity',status:'active',version:1}];
   return route.fulfill({json:{data:{items,nextCursor:null}}});
  });
  await page.goto('https://example.com/lite/');
  const tabs=page.getByRole('tab'),bar=page.getByRole('tablist');
  assert.equal(await tabs.count(),4);
  assert.equal(await bar.getAttribute('aria-orientation'),width<=700?'horizontal':'vertical');
  const select=async(name,id,record)=>{
   await page.getByRole('tab',{name,exact:true}).click();
   await page.locator('#panel-'+id).getByText(record,{exact:true}).waitFor();
   assert.equal(await page.getByRole('tab',{name,exact:true}).getAttribute('aria-selected'),'true');
   assert.equal(await page.locator('[role="tabpanel"]:not([hidden])').count(),1);
   assert.equal(await page.getByRole('tabpanel').getAttribute('aria-labelledby'),'tab-'+id);
  };
  await page.locator('#panel-today').getByText('Example event',{exact:true}).waitFor();
  await page.locator('#panel-today').getByText('Example task 0',{exact:true}).waitFor();
  await select('日程','event','Example event');
  await select('待办','task','Example task 0');
  const n=requests.length;
  await page.getByRole('tab',{name:'待办',exact:true}).click();
  assert.equal(requests.length,n,'active tab must not reload');
  if(width<=700){
   await page.evaluate(()=>window.scrollTo(0,document.body.scrollHeight));
   const bounds=await bar.boundingBox(),last=await page.locator('#panel-task .record').last().boundingBox();
   assert.ok(bounds.y+bounds.height<=845&&bounds.height>=60);
   assert.ok(last.y+last.height<=bounds.y+1,'content must not be covered by bottom bar');
   const boxes=await tabs.evaluateAll(nodes=>nodes.map(n=>n.getBoundingClientRect().width));
   assert.ok(Math.max(...boxes)-Math.min(...boxes)<1,'equal width tabs');
  }
  await page.getByRole('tab',{name:'待办',exact:true}).press(width<=700?'ArrowRight':'ArrowDown');
  await page.locator('#panel-activity').getByText('Example activity',{exact:true}).waitFor();
  assert.equal(await page.getByRole('tab',{name:'活动',exact:true}).getAttribute('aria-selected'),'true');
  await page.getByRole('tab',{name:'活动',exact:true}).press('Home');
  await page.locator('#panel-today').getByText('Example event',{exact:true}).waitFor();
  assert.equal(await page.getByRole('tab',{name:'今日',exact:true}).getAttribute('aria-selected'),'true');
  await page.getByRole('tab',{name:'今日',exact:true}).press('End');
  await page.locator('#panel-activity').getByText('Example activity',{exact:true}).waitFor();
  assert.equal(await page.getByRole('tab',{name:'活动',exact:true}).getAttribute('aria-selected'),'true');
  await page.getByRole('tab',{name:'待办',exact:true}).click();
  await page.locator('#panel-task').getByText('Example task 24',{exact:true}).waitFor();
  await page.getByRole('button',{name:'已完成',exact:true}).click();
  await page.locator('#panel-task').getByRole('heading',{name:'已完成待办'}).waitFor();
  await page.getByRole('button',{name:'刷新',exact:true}).click();
  await page.locator('#panel-task').getByText('Example task 24',{exact:true}).waitFor();
  assert.deepEqual(errors,[]);
  await page.close();
  console.log('Lite Tab Bar passed at '+width+'px');
 }
}finally{await browser.close()}
