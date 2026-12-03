import {test,expect,type Page} from '@playwright/test'

/** No production endpoints, credentials or personal health records. */
async function fixture(page:Page,withTrend=false,holdWorkspace=false,withRegimen=false){
  const space={id:'spc_fake',name:'Synthetic workspace',role:'owner'}
  const personId='per_fake'
  const regimen={id:'regimen_fake',spaceId:space.id,modelKey:'health_regimen',version:1,name:'合成健康方案',regimenType:'wellness',instructions:'Synthetic fixture',status:'active',startDate:'2026-01-01'}
  const workPlans:Record<string,any>[]=[]
  const workTasks:Record<string,any>[]=[]
  const workDocs:Record<string,any>[]=[]
  const contentRows=[{id:'cnt_fake_a',type:'text',title:null,value:'合成补充 A',version:1,sortOrder:0},{id:'cnt_fake_b',type:'text',title:null,value:'合成补充 B',version:1,sortOrder:1024}]
  let contentWrites=0
  let contentGate:Promise<void>|null=null
  const doc={id:'document_fake',spaceId:space.id,modelKey:'health_document',version:1,title:'合成参考资料',issuedDate:'2026-01-01'}
  let metrics=Array.from({length:22},(_,i)=>({
    id:'metric_fake_'+i,spaceId:space.id,modelKey:'health_metric',version:1,
    name:'合成指标 '+String(i+1).padStart(2,'0'),valueType:'number',defaultUnit:'unit',
    ...(withTrend&&i===0?{referenceLow:2,referenceHigh:8,referenceSource:'Synthetic fixture'}:{}),
  }))
  let assessments=[1,2,3].map(i=>({id:'assessment_fake_'+i,spaceId:space.id,modelKey:'health_assessment',version:1,title:'合成评估 '+i,content:'Synthetic fixture',status:'final',assessedDate:'2026-01-0'+i})).reverse()
  const concern={id:'concern_fake',spaceId:space.id,modelKey:'health_concern',version:1,name:'合成关注',status:'active',summary:'Synthetic fixture'}
  const observation=(id:string)=>({id:'obs_'+id,spaceId:space.id,modelKey:'health_observation',version:1,metricId:id,observedDate:id==='metric_fake_20'?'2026-02-01':'2026-01-01',valueNumber:5,unit:'unit',...(id==='metric_fake_20'?{referenceHigh:4,referenceSource:'Synthetic report'}:{})})
  const trendRows=[
    ['2026-01-01',7],['2025-06-01',9],['2025-06-01',6],['2023-01-01',5],['2019-01-01',3],
  ].map(([date,value],i)=>({...observation('metric_fake_0'),id:'trend_fake_'+i,observedDate:date,valueNumber:value,status:'final'}))
  const requests:{path:string;cursor:string|null;search:string|null}[]=[]
  let releaseWorkspace=()=>{}
  let scopeGate:Promise<void>|null=null
  let scopeFailure=0
  let scopePersonId=personId
  const workspaceGate=holdWorkspace?new Promise<void>(resolve=>{releaseWorkspace=resolve}):Promise.resolve()
  let releaseFocus=()=>{}
  const focusGate=new Promise<void>(resolve=>{releaseFocus=resolve})
  let releaseRelations=()=>{}
  const relationsGate=new Promise<void>(resolve=>{releaseRelations=resolve})
  let relationFailure=0
  let metricFailure=0
  let assessmentFailure=0
  let deleteFailure=0
  let deleteGate:Promise<void>|null=null
  let deletes=0
  let metricGate:Promise<void>|null=null
  await page.route('**/health/api/v1/**',async route=>{
    const url=new URL(route.request().url()),path=url.pathname
    const cursor=url.searchParams.get('cursor'),search=url.searchParams.get('search')
    requests.push({path,cursor,search})
    const reply=(data:unknown)=>route.fulfill({json:{data}})
    if(path.endsWith('/workspace')){await workspaceGate;if(scopeGate)await scopeGate;if(scopeFailure)return route.fulfill({status:scopeFailure,json:{error:'fixture'}});return reply({status:'bound',space,spaces:[space]})}
    if(path.endsWith('/profile'))return reply({displayName:'Synthetic',avatarUrl:null})
    if(path.endsWith('/own-person'))return reply({personId:scopePersonId})
    if(path.endsWith('/snapshot')){
      await focusGate
      return reply({personId,models:{health_concern:[concern]},presentation:{items:[]}})
    }
    if(path.endsWith('/health_concern/selected-records'))return reply({personId,items:[concern]})
    if(path.endsWith('/relations')){
      await relationsGate
      if(relationFailure)return route.fulfill({status:relationFailure,json:{error:'fixture'}})
      return reply({items:[{id:'rel_fake',spaceId:space.id,source:{kind:'record',modelKey:'health_concern',recordId:concern.id},predicate:'monitors',target:{kind:'record',modelKey:'health_metric',recordId:metrics[0].id},createdAt:'2026-01-01T00:00:00Z'}]})
    }
    const method=route.request().method()
    if(withRegimen){
      if(path.endsWith('/health_regimen/page'))return reply({personId,items:[regimen],nextCursor:null})
      if(path.endsWith('/health_regimen/selected-records'))return reply({personId,items:[regimen]})
      if(path.endsWith('/health_document/page'))return reply({personId,items:[doc],nextCursor:null})
      const contentRoot='/health_regimen/records/'+regimen.id+'/content'
      if(path.endsWith(contentRoot)&&method==='GET')return reply({enabled:true,items:[...contentRows].sort((a,b)=>a.sortOrder-b.sortOrder),nextCursor:null})
      if(path.includes(contentRoot+'/')&&method==='PATCH'){
        contentWrites++
        if(contentGate)await contentGate
        const row=contentRows.find(r=>path.endsWith('/'+r.id))
        const fields=route.request().postDataJSON()
        if(!row||fields.version!==row.version)return route.fulfill({status:409,json:{error:'fixture'}})
        Object.assign(row,fields,{version:row.version+1})
        return reply(row)
      }
      const prefix='/regimens/'+regimen.id
      if(path.endsWith(prefix+'/plans')){
        if(method==='GET')return reply({personId,items:workPlans,nextCursor:null})
        const fields=route.request().postDataJSON()
        const plan={id:'plan_fake',version:1,status:'active',name:fields.name,firstDueDate:fields.firstDueDate,recurrence:{mode:'after_completion',interval:{value:fields.interval,unit:fields.frequency}}}
        workPlans.push(plan)
        // Synthetic BFF fixture: represents a Core-generated Task, not an actual recurrence test.
        workTasks.push({id:'task_fake',version:1,status:'pending',name:fields.name,dueDate:fields.firstDueDate})
        return reply(plan)
      }
      if(path.endsWith(prefix+'/tasks')){
        if(method==='GET'){
          const status=url.searchParams.get('status')
          return reply({personId,items:workTasks.filter(t=>status==='all'||t.status===status),nextCursor:null})
        }
        const fields=route.request().postDataJSON()
        const task={...fields,id:'task_once',version:1,status:'pending'};workTasks.push(task);return reply(task)
      }
      if(path.endsWith(prefix+'/tasks/task_fake/actions/complete')){
        const task=workTasks.find(t=>t.id==='task_fake')!
        Object.assign(task,{version:task.version+1,status:'completed'});return reply(task)
      }
      if(path.endsWith(prefix+'/documents')){
        if(method==='GET')return reply({personId,items:workDocs,nextCursor:null})
        const linked={id:'rel_document_fake',documentId:doc.id,title:doc.title,issuedDate:doc.issuedDate}
        workDocs.push(linked);return reply(linked)
      }
    }
    const metricRecord=path.match(/\/health_metric\/records\/([^/]+)$/)
    const assessmentRecord=path.match(/\/health_assessment\/records\/([^/]+)$/)
    if(method==='DELETE'&&(metricRecord||assessmentRecord)){
      deletes++
      if(deleteGate)await deleteGate
      if(deleteFailure)return route.fulfill({status:deleteFailure,json:{error:'fixture'}})
      if(metricRecord)metrics=metrics.filter(m=>m.id!==metricRecord[1])
      if(assessmentRecord)assessments=assessments.filter(a=>a.id!==assessmentRecord[1])
      return route.fulfill({status:204})
    }
    if(method==='PATCH'&&metricRecord){
      const index=metrics.findIndex(m=>m.id===metricRecord[1])
      if(index<0)return route.fulfill({status:404,json:{error:'fixture'}})
      metrics[index]={...metrics[index],...route.request().postDataJSON(),version:metrics[index].version+1}
      return reply(metrics[index])
    }
    if(path.endsWith('/health_assessment/selected-records'))return reply({personId,items:(url.searchParams.get('ids')||'').split(',').map(id=>assessments.find(a=>a.id===id)).filter(Boolean)})
    if(path.endsWith('/health_assessment/page')){
      if(assessmentFailure)return route.fulfill({status:assessmentFailure,json:{error:'fixture'}})
      return reply({personId,items:assessments,nextCursor:null})
    }
    if(path.endsWith('/health_metric/page')){
      if(metricGate)await metricGate
      if(metricFailure)return route.fulfill({status:metricFailure,json:{error:'fixture'}})
      const rows=metrics.filter(m=>!search||m.name.includes(search))
      return reply({personId,items:cursor?rows.slice(20):rows.slice(0,20),nextCursor:!cursor&&rows.length>20?'next_fake':null})
    }
    if(path.endsWith('/metric-summaries'))return reply({personId,items:(url.searchParams.get('metricIds')||'').split(',').filter(id=>id&&id!=='metric_fake_21').map(observation)})
    if(path.endsWith('/health_metric/selected-records'))return reply({personId,items:(url.searchParams.get('ids')||'').split(',').map(id=>metrics.find(m=>m.id===id)).filter(Boolean)})
    if(path.endsWith('/health_observation/selected-records'))return reply({personId,items:trendRows.filter(r=>(url.searchParams.get('ids')||'').split(',').includes(r.id))})
    if(path.endsWith('/health_observation/page')){
      const id=url.searchParams.get('metricId')
      return reply({personId,items:withTrend&&id==='metric_fake_0'?trendRows:id&&id!=='metric_fake_21'?[observation(id)]:[],nextCursor:null})
    }
    if(path.endsWith('/health_document/page')||path.endsWith('/health_regimen/page')||path.endsWith('/health_event/page')||path.endsWith('/health_assessment/page'))return reply({personId,items:[],nextCursor:null})
    return route.fulfill({status:500,json:{error:'Unexpected synthetic request'}})
  })
  return {
    releaseWorkspace,releaseFocus,releaseRelations,
    workspaceReads:()=>requests.filter(r=>r.path.endsWith('/workspace')).length,
    personReads:()=>requests.filter(r=>r.path.endsWith('/own-person')).length,
    holdScope:()=>{let release=()=>{};scopeGate=new Promise<void>(resolve=>{release=resolve});return ()=>{scopeGate=null;release()}},
    failScope:(status:number)=>{scopeFailure=status},
    changeScopePerson:()=>{scopePersonId='per_other_fake'},
    failRelations:(status:number)=>{relationFailure=status},
    relationReads:()=>requests.filter(r=>r.path.endsWith('/relations')).length,
    metricReads:()=>requests.filter(r=>r.path.endsWith('/health_metric/page')).length,
    metricCursors:()=>requests.filter(r=>r.path.endsWith('/health_metric/page')).map(r=>r.cursor),
    metricSummaryReads:()=>requests.filter(r=>r.path.endsWith('/metric-summaries')).length,
    contentReads:()=>requests.filter(r=>r.path.endsWith('/content')).length,
    contentWrites:()=>contentWrites,
    holdContent:()=>{let release=()=>{};contentGate=new Promise<void>(resolve=>{release=resolve});return ()=>{contentGate=null;release()}},
    failMetric:(status:number)=>{metricFailure=status},
    failAssessment:(status:number)=>{assessmentFailure=status},
    failDelete:(status:number)=>{deleteFailure=status},
    deleteCount:()=>deletes,
    lastMetricSearch:()=>requests.filter(r=>r.path.endsWith('/health_metric/page')).at(-1)?.search,
    holdDelete:()=>{let release=()=>{};deleteGate=new Promise<void>(resolve=>{release=resolve});return ()=>{deleteGate=null;release()}},
    holdMetric:()=>{let release=()=>{};metricGate=new Promise<void>(resolve=>{release=resolve});return ()=>{metricGate=null;release()}},
  }
}

test('cold body entry uses the real responsive focus layout before workspace verification',async({page})=>{
  const fake=await fixture(page,false,true)
  await page.goto('/health/')
  const figure=page.getByRole('region',{name:'健康关注位置图'})
  const card=page.getByRole('region',{name:'全部健康关注'})
  const search=page.getByRole('searchbox',{name:'搜索关注事项'})
  const tabs=page.getByRole('navigation',{name:'身体页面导航'})
  const skeleton=page.getByRole('status',{name:'加载关注事项'})
  await expect(page.getByRole('heading',{name:'身体健康'})).toBeVisible()
  await expect(page.getByText('正在验证访问权限…')).toBeVisible()
  await expect(figure).toBeVisible()
  await expect(card).toBeVisible()
  await expect(skeleton).toBeVisible()
  await expect(search).toBeDisabled()
  await expect(tabs.getByRole('button',{name:'指标'})).toBeDisabled()
  await expect(page.getByText('合成关注',{exact:true})).toHaveCount(0)
  await expect(page.locator('.health-entry-state')).toHaveCount(0)
  const geometry=()=>page.locator('.body-explorer').evaluate(el=>{
    const root=el.getBoundingClientRect()
    const rect=(selector:string)=>{
      const a=el.querySelector(selector)!.getBoundingClientRect()
      return {left:a.left-root.left,top:a.top-root.top,width:a.width}
    }
    return {width:root.width,figure:rect('.body-figure-card'),list:rect('.body-region-card')}
  })
  const initial=await geometry()
  expect(initial.width).toBeGreaterThan(250)
  expect(initial.figure.width).toBeGreaterThan(200)
  expect(initial.list.width).toBeGreaterThan(200)
  const rowWidth=await skeleton.locator('.body-concern-placeholder').first().evaluate(el=>el.getBoundingClientRect().width)
  expect(rowWidth).toBeGreaterThan(180)
  fake.releaseWorkspace()
  await expect(page.getByText('正在验证访问权限…')).toHaveCount(0)
  await expect(skeleton).toBeVisible()
  await expect(search).toBeEnabled()
  const during=await geometry()
  expect(during).toEqual(initial)
  fake.releaseFocus()
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  await expect(skeleton).toHaveCount(0)
  const loaded=await geometry()
  expect(loaded.width).toBeCloseTo(initial.width,0)
  expect(loaded.figure.width).toBeCloseTo(initial.figure.width,0)
  expect(loaded.list.width).toBeCloseTo(initial.list.width,0)
  expect(loaded.figure.left).toBeCloseTo(initial.figure.left,0)
  expect(loaded.list.left).toBeCloseTo(initial.list.left,0)
})

test('first load, warm navigation, pagination, detail return and scoped refresh',async({page})=>{
  const fake=await fixture(page)
  await page.goto('/health/')
  await expect(page.locator('.body-silhouette').first()).toBeVisible()
  await expect(page.getByText('合成关注',{exact:true})).toHaveCount(0)
  fake.releaseFocus()
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  const ask=page.getByRole('button',{name:'问问 Health（尚未开放）'})
  await expect(ask).toBeVisible();await expect(ask).toBeDisabled()
  const tab=(name:string)=>page.getByRole('navigation',{name:'身体页面导航'}).getByRole('button',{name,exact:true})
  const refresh=()=>page.getByRole('button',{name:'刷新当前页面',exact:true})
  const rows=page.locator('button.metric-row-open').filter({hasText:'合成指标'})
  await tab('指标').click()
  await expect(rows).toHaveCount(20)
  await page.getByRole('button',{name:'加载更多',exact:true}).waitFor({state:'visible'})
  await expect(page.getByRole('button',{name:'加载更多',exact:true})).toBeEnabled()
  await page.getByRole('button',{name:'加载更多',exact:true}).click()
  await expect(rows).toHaveCount(22)
  await expect(refresh()).toBeEnabled()
  const before=fake.metricReads()
  await tab('资料').click()
  await expect(refresh()).toBeEnabled()
  await tab('指标').click()
  await expect(rows).toHaveCount(22)
  await tab('指标').click()
  await expect(rows).toHaveCount(22)
  expect(fake.metricReads()).toBe(before)
  await rows.first().click()
  await expect(page.getByRole('heading',{name:'合成指标 01',exact:true})).toBeVisible()
  await expect(refresh()).toBeEnabled()
  await page.getByRole('button',{name:'返回列表'}).click()
  await expect(rows).toHaveCount(22)
  expect(fake.metricReads()).toBe(before)
  const release=fake.holdMetric()
  await refresh().click()
  await expect(page.getByRole('button',{name:'正在刷新当前页面'})).toBeDisabled()
  await expect(rows).toHaveCount(22)
  await expect(page.locator('.health-skeleton')).toHaveCount(0)
  release()
  await expect(refresh()).toBeEnabled()
  expect(fake.metricCursors().slice(-2)).toEqual([null,'next_fake'])
  await expect(rows).toHaveCount(22)
  fake.failMetric(503)
  await refresh().click()
  await expect(page.getByText(/更新失败，显示上次成功加载的数据/)).toBeVisible()
  await expect(rows).toHaveCount(22)
  fake.failMetric(0)
  const search=page.getByRole('textbox',{name:'搜索当前内容'})
  await search.fill('22')
  await expect(rows).toHaveCount(1)
  await expect(refresh()).toBeEnabled()
  const searched=fake.metricReads()
  await tab('资料').click();await expect(refresh()).toBeEnabled()
  await tab('指标').click()
  await expect(search).toHaveValue('22')
  await expect(rows).toHaveCount(1)
  expect(fake.metricReads()).toBe(searched)
  fake.failMetric(403)
  await refresh().click()
  await expect(page.getByText(/当前用户没有该空间或模型的访问权限/)).toBeVisible()
  await expect(rows).toHaveCount(0)
})

test('concern groups never claim empty before completion and keep last success on refresh failure',async({page})=>{
  const fake=await fixture(page)
  fake.releaseFocus()
  await page.goto('/health/')
  await page.getByRole('button',{name:/合成关注.*未定位/}).click()
  await expect(page.getByRole('heading',{name:'合成关注',exact:true})).toBeVisible()
  await expect(page.getByRole('status',{name:'正在加载追踪指标'})).toBeVisible()
  await expect(page.getByText('尚未追踪指标，可从下方关联。')).toHaveCount(0)
  await expect(page.getByText('尚无关联测量记录。')).toHaveCount(0)
  fake.releaseRelations()
  const metric=page.locator('.concern-metric-link').filter({hasText:'合成指标 01'})
  await expect(metric).toBeVisible()
  await expect(page.getByText('尚无关联测量记录。')).toHaveCount(0)
  await expect(metric).toContainText('合成指标 01')
  const addMeasurement=page.getByRole('button',{name:'添加测量：合成指标 01'})
  await expect(addMeasurement).toBeVisible()
  await addMeasurement.click()
  await expect(page.locator('.metric-selector-field > span.metric-picker-toggle')).toHaveText('合成指标 01')
  await expect(page.locator('.metric-selector-field > button.metric-picker-toggle')).toHaveCount(0)
  await expect(page.getByLabel('单位',{exact:true})).toHaveValue('unit')
  await page.getByRole('button',{name:'取消',exact:true}).click()
  const refresh=page.getByRole('button',{name:'刷新当前页面',exact:true})
  await expect(refresh).toBeEnabled()
  const before=fake.relationReads()
  await metric.click()
  await expect(page.getByRole('heading',{name:'合成指标 01',exact:true})).toBeVisible()
  await expect(refresh).toBeEnabled()
  await page.getByRole('button',{name:'返回列表'}).click()
  await expect(metric).toBeVisible()
  await expect(refresh).toBeEnabled()
  expect(fake.relationReads()).toBe(before)
  fake.failRelations(503)
  await refresh.click()
  await expect(page.getByText(/关联更新失败，显示上次数据/).first()).toBeVisible()
  await expect(metric).toBeVisible()
  await expect(page.getByText('尚未追踪指标，可从下方关联。')).toHaveCount(0)
})

test('edit and delete restore original filtered paginated metric list, including failed refresh',async({page})=>{
  const fake=await fixture(page)
  fake.releaseFocus()
  await page.goto('/health/')
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  await page.getByRole('navigation',{name:'身体页面导航'}).getByRole('button',{name:'指标',exact:true}).click()
  const refresh=()=>page.getByRole('button',{name:'刷新当前页面',exact:true})
  const search=page.getByRole('textbox',{name:'搜索当前内容'})
  const rows=page.locator('button.metric-row-open').filter({hasText:'合成指标'})
  await expect(refresh()).toBeEnabled()
  await search.fill('合成指标')
  await expect(refresh()).toBeEnabled()
  await expect(rows).toHaveCount(20)
  await page.getByRole('button',{name:'加载更多',exact:true}).click()
  await expect(rows).toHaveCount(22)
  await expect(refresh()).toBeEnabled()
  // Edit the existing metric and return via the same origin, without losing query state.
  await rows.filter({hasText:'合成指标 21'}).click()
  await expect(refresh()).toBeEnabled()
  await page.getByRole('button',{name:'修改记录'}).click()
  await page.getByPlaceholder('例如：静息心率').fill('合成指标 21 修改')
  await page.getByRole('button',{name:'保存修改'}).click()
  await expect(page.getByRole('heading',{name:'合成指标 21 修改',exact:true})).toBeVisible()
  await expect(refresh()).toBeEnabled()
  await page.getByRole('button',{name:'返回列表'}).click()
  await expect(search).toHaveValue('合成指标')
  await expect(rows).toHaveCount(22)
  await expect(refresh()).toBeEnabled()
  await expect(rows.filter({hasText:'合成指标 21 修改'})).toBeVisible()
  const target=rows.filter({hasText:'合成指标 22'})
  await target.scrollIntoViewIfNeeded()
  await target.click()
  await expect(page.getByRole('heading',{name:'合成指标 22',exact:true})).toBeVisible()
  await expect(refresh()).toBeEnabled()
  const remove=page.getByRole('button',{name:'删除健康记录'})
  page.once('dialog',d=>d.dismiss())
  await remove.click()
  expect(fake.deleteCount()).toBe(0)
  fake.failDelete(503)
  page.once('dialog',d=>d.accept())
  await remove.click()
  await expect(page.getByText('后台暂不可用，请稍后重试',{exact:true})).toBeVisible()
  await expect(page.getByRole('heading',{name:'合成指标 22',exact:true})).toBeVisible()
  await expect(remove).toBeEnabled()
  fake.failDelete(0)
  fake.failMetric(503)
  const release=fake.holdDelete()
  page.once('dialog',d=>d.accept())
  await remove.click()
  await expect(remove).toBeDisabled()
  await expect.poll(() => fake.deleteCount()).toBe(2)
  release()
  // Delete succeeded even though the following list refresh failed.
  await expect(search).toHaveValue('合成指标')
  await expect(page.getByText(/更新失败，显示上次成功加载的数据/)).toBeVisible()
  await expect(rows).toHaveCount(21)
  await expect(target).toHaveCount(0)
  expect(fake.lastMetricSearch()).toBe('合成指标')
  fake.failMetric(0)
  await refresh().click()
  await expect(refresh()).toBeEnabled()
  await expect(rows).toHaveCount(21)
  await expect(target).toHaveCount(0)
  expect(fake.metricCursors().slice(-2)).toEqual([null,'next_fake'])
  await expect(search).toHaveValue('合成指标')
})

test('timeline deletion retains text and type filter and removes deleted projection on failed refresh',async({page})=>{
  const fake=await fixture(page)
  fake.releaseFocus()
  await page.goto('/health/')
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  await page.getByRole('navigation',{name:'身体页面导航'}).getByRole('button',{name:'时间线',exact:true}).click()
  const refresh=()=>page.getByRole('button',{name:'刷新当前页面',exact:true})
  const filter=page.getByRole('group',{name:'按记录类型筛选'}).getByRole('button',{name:'评估',exact:true})
  await filter.click()
  const search=page.getByRole('textbox',{name:'搜索当前内容'})
  await search.fill('合成评估')
  const rows=page.locator('.timeline-entry').filter({hasText:'合成评估'})
  await expect(rows).toHaveCount(3)
  await expect(refresh()).toBeEnabled()
  await rows.filter({hasText:'合成评估 2'}).click()
  await expect(page.getByRole('heading',{name:'合成评估 2',exact:true})).toBeVisible()
  await expect(refresh()).toBeEnabled()
  fake.failAssessment(503)
  page.once('dialog',d=>d.accept())
  await page.getByRole('button',{name:'删除健康记录'}).click()
  await expect(search).toHaveValue('合成评估')
  await expect(filter).toHaveAttribute('aria-pressed','true')
  await expect(page.getByText(/更新失败，显示上次成功加载的数据/)).toBeVisible()
  await expect(rows).toHaveCount(2)
  await expect(rows.filter({hasText:'合成评估 2'})).toHaveCount(0)
  fake.failAssessment(0)
  await refresh().click()
  await expect(refresh()).toBeEnabled()
  await expect(rows).toHaveCount(2)
})


test('metric chart renders real dates, preserves duplicate-day readings and switches range',async({page},testInfo)=>{
  // Reproduce a hybrid desktop whose primary pointer is reported as coarse,
  // but the browser has a hover-capable mouse. Never choose layout from JS input events.
  if(testInfo.project.name==='desktop')await page.addInitScript(()=>{
    const match=window.matchMedia.bind(window)
    window.matchMedia=(query:string)=>match(query==='(hover: none), (pointer: coarse)'?'all':query)
  })
  const fake=await fixture(page,true)
  fake.releaseFocus()
  await page.goto('/health/')
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  await page.getByRole('navigation',{name:'身体页面导航'}).getByRole('button',{name:'指标',exact:true}).click()
  await page.locator('button.metric-row-open').filter({hasText:'合成指标 01'}).click()
  const trend=page.getByRole('region',{name:'观测趋势'})
  const range=page.getByRole('combobox',{name:'趋势时间范围'})
  await range.selectOption('all')
  await expect(trend.getByText('实际观测 · 5 次')).toBeVisible()
  const svg=trend.locator('.metric-trend-plot svg')
  await expect(svg).toBeVisible()
  await expect(trend.getByText('当前指标参考边界',{exact:true})).toBeVisible()
  await expect(trend.getByRole('group',{name:'选择趋势时间维度'})).toHaveCount(0)
  await expect(trend.getByRole('combobox',{name:'选择一条实际观测'})).toHaveCount(0)
  const hit=trend.getByRole('group',{name:/查看真实观测/})
  await expect(hit).toBeVisible()
  await expect(trend.locator('.metric-trend-marker')).toHaveCount(0)
  await expect.poll(()=>svg.locator('path[fill="none"]').evaluateAll(paths=>paths.some(p=>/[Cc]/.test(p.getAttribute('d')||'')&&p.getAttribute('stroke-width')==='2'))).toBe(true)
  const touch=testInfo.project.name!=='desktop'
  const touchReadout=trend.locator('.metric-trend-readout')
  if(touch)await expect(touchReadout).toBeVisible()
  else await expect(touchReadout).toBeHidden()
  const geometry=()=>svg.evaluate(el=>{
    const chart=el.getBoundingClientRect(),section=el.closest('.metric-trend')!.getBoundingClientRect()
    return {height:chart.height,offset:chart.top-section.top}
  })
  const initialGeometry=await geometry()
  const readout=trend.locator(touch?'.metric-trend-readout':'.metric-trend-tooltip')
  await hit.focus()
  await hit.press('ArrowRight')
  await expect(trend.locator('.metric-trend-marker')).toHaveCount(1)
  await expect(readout).toContainText('2019-01-01')
  await hit.press('ArrowRight')
  await expect(readout).toContainText('2023-01-01')
  await hit.press('ArrowRight')
  await expect(readout).toContainText('2025-06-01')
  await expect(readout.locator('strong')).toContainText('9 unit')
  await hit.press('ArrowRight')
  await expect(readout).toContainText('2025-06-01')
  await expect(readout.locator('strong')).toContainText('6 unit')
  await hit.press('Escape')
  await expect(trend.locator('.metric-trend-marker')).toHaveCount(0)
  if(touch){
    const before=await geometry()
    await hit.tap()
    await expect(trend.locator('.metric-trend-marker')).toHaveCount(1)
    await expect(trend.getByRole('button',{name:'详情',exact:true})).toBeEnabled()
    await expect(trend.locator('.metric-trend-guide')).toHaveCount(1)
    const after=await geometry()
    expect(after.height).toBe(before.height)
    expect(after.offset).toBeCloseTo(before.offset,0)
    // A synthetic mouse event on a touch-only browser must not collapse the readout.
    await hit.dispatchEvent('pointermove',{pointerType:'mouse',clientX:0,clientY:0})
    await expect(touchReadout).toBeVisible()
    expect((await geometry()).offset).toBeCloseTo(initialGeometry.offset,0)
    await hit.press('Escape')
  }else{
    await hit.hover()
    await expect(touchReadout).toBeHidden()
    expect((await geometry()).offset).toBeCloseTo(initialGeometry.offset,0)
    await expect(trend.locator('.metric-trend-marker')).toHaveCount(1)
    await expect(trend.locator('.metric-trend-guide')).toHaveCount(1)
    await page.mouse.move(0,0)
    await expect(touchReadout).toBeHidden()
    expect((await geometry()).offset).toBeCloseTo(initialGeometry.offset,0)
  }
  await expect(trend.locator('.metric-trend-marker')).toHaveCount(0)
  const fit=await svg.evaluate(el=>{const a=el.getBoundingClientRect(),b=el.closest('.metric-trend')!.getBoundingClientRect();return a.width>0&&a.left>=b.left-1&&a.right<=b.right+1})
  expect(fit).toBe(true)
  await trend.screenshot({path:testInfo.outputPath('metric-trend.png'),animations:'disabled'})
  await range.selectOption('1')
  await expect(trend.getByText('实际观测 · 3 次')).toBeVisible()
  await expect(trend.locator('.metric-trend-marker')).toHaveCount(0)
  await expect(svg).toBeVisible()
})

test('expired Access session offers top-level login recovery instead of repeated API retries',async({page})=>{
  const fake=await fixture(page)
  fake.releaseFocus()
  let expired=true,requests=0
  await page.route('**/health/api/v1/workspace',async route=>{
    requests++
    expect(route.request().headers()['x-requested-with']).toBe('XMLHttpRequest')
    if(expired)return route.fulfill({status:401,body:''})
    return route.fallback()
  })
  await page.goto('/health/')
  await expect(page.getByText('登录状态已失效，请重新登录',{exact:true})).toBeVisible()
  await expect(page.getByText('合成关注',{exact:true})).toHaveCount(0)
  expect(requests).toBe(1)
  const login=page.getByRole('button',{name:'重新登录',exact:true})
  await expect(login).toBeVisible()
  expired=false
  await login.click()
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  expect(requests).toBe(2)
})

test('failed workspace connection is retried on network recovery without replaying writes',async({page})=>{
  const fake=await fixture(page)
  fake.releaseFocus()
  let unavailable=true,requests=0
  await page.route('**/health/api/v1/workspace',async route=>{
    requests++
    if(unavailable)return route.abort('failed')
    return route.fallback()
  })
  await page.goto('/health/')
  await expect(page.getByText(/暂时无法连接服务|当前设备已离线/)).toBeVisible()
  await expect(page.getByText('Failed to fetch')).toHaveCount(0)
  await expect(page.getByRole('button',{name:'重新登录',exact:true})).toHaveCount(0)
  expect(requests).toBe(1)
  unavailable=false
  await page.evaluate(()=>window.dispatchEvent(new Event('online')))
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  expect(requests).toBe(2)
})


test('metric catalog reads only visible pages and retains actual reference evidence',async({page},testInfo)=>{
  const fake=await fixture(page)
  fake.releaseFocus()
  await page.goto('/health/')
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  const tabs=page.getByRole('navigation',{name:'身体页面导航'})
  await tabs.getByRole('button',{name:'指标',exact:true}).click()
  const rows=page.locator('.metric-list-row')
  const more=page.getByRole('button',{name:'加载更多',exact:true})
  await expect(rows).toHaveCount(20)
  await expect(more).toBeEnabled()
  expect(fake.metricCursors()).toEqual([null])
  expect(fake.metricSummaryReads()).toBe(1)
  await expect(rows.first()).toContainText('合成指标 01')
  await expect(rows.first()).toContainText('2026.01.01')
  await expect(page.getByRole('combobox',{name:'健康指标排序'})).toHaveCount(0)
  await expect(page.getByRole('group',{name:'按参考范围筛选健康指标'})).toHaveCount(0)
  await expect(page.getByText('状态依据各指标最近一次测量，并非当前诊断')).toHaveCount(0)
  await more.click()
  await expect(rows).toHaveCount(22)
  const target=rows.nth(20)
  await expect(target).toContainText('合成指标 21')
  await expect(target).toContainText('2026.02.01')
  await expect(target).toContainText('本次参考范围 ≤ 4 unit')
  await expect(rows.last()).toContainText('暂无测量')
  expect(fake.metricCursors()).toEqual([null,'next_fake'])
  expect(fake.metricSummaryReads()).toBe(2)
  const indicator=target.getByRole('button',{name:/高于参考范围/})
  if(testInfo.project.name==='desktop')await indicator.hover()
  else await indicator.click()
  await expect(target.getByRole('tooltip')).toBeVisible()
  await expect(target.getByRole('tooltip')).toContainText('Synthetic report')
  const reads=fake.metricReads(),summaries=fake.metricSummaryReads()
  await target.locator('.metric-row-open').click()
  await expect(page.getByRole('heading',{name:'合成指标 21',exact:true})).toBeVisible()
  await expect(page.locator('.metric-hero')).toContainText('本次参考范围 ≤ 4 unit')
  await expect(page.locator('.metric-hero')).toContainText('Synthetic report')
  await expect(page.locator('.health-page-heading .header-read-status')).toContainText('最近读取')
  await expect(page.locator('.health-query-status')).toHaveCount(0)
  await page.getByRole('button',{name:'返回列表'}).click()
  await expect(rows).toHaveCount(22)
  expect(fake.metricReads()).toBe(reads)
  expect(fake.metricSummaryReads()).toBe(summaries)
  await tabs.getByRole('button',{name:'时间线',exact:true}).click()
  await expect(page.locator('.body-list-toolbar').getByRole('group',{name:'按记录类型筛选'})).toBeVisible()
  await expect(page.getByRole('group',{name:'按记录类型筛选'})).toHaveCount(1)
  await expect(page.locator('.body-nav-status .body-read-status')).toContainText('最近读取')
  const toolbar=page.locator('.body-list-toolbar')
  const bounds=await toolbar.evaluate(el=>{const root=el.getBoundingClientRect();return Array.from(el.querySelectorAll('input,button')).map(control=>{const r=control.getBoundingClientRect();return {inside:r.left>=root.left-1&&r.right<=root.right+1,visible:r.width>0&&r.height>0}})})
  expect(bounds.length).toBe(5)
  expect(bounds.every(b=>b.inside&&b.visible)).toBe(true)
})

/** Advance only the application clock, without waiting for real background time. */
async function foregroundAfter(page:Page,ms:number){
  await page.evaluate(elapsed=>{
    const now=Date.now.bind(Date)
    Object.defineProperty(document,'visibilityState',{configurable:true,value:'hidden'})
    document.dispatchEvent(new Event('visibilitychange'))
    Date.now=()=>now()+elapsed
    Object.defineProperty(document,'visibilityState',{configurable:true,value:'visible'})
    document.dispatchEvent(new Event('visibilitychange'))
  },ms)
}

test('foreground fresh view is a no-op and stale metric data refreshes without hiding content',async({page})=>{
  const fake=await fixture(page)
  fake.releaseFocus()
  await page.goto('/health/')
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  await page.getByRole('navigation',{name:'身体页面导航'}).getByRole('button',{name:'指标',exact:true}).click()
  const search=page.getByRole('textbox',{name:'搜索当前内容'})
  const rows=page.locator('.metric-list-row')
  await expect(rows).toHaveCount(20)
  await search.fill('合成指标')
  await expect(rows).toHaveCount(20)
  await expect(page.getByRole('button',{name:'刷新当前页面',exact:true})).toBeEnabled()
  const reads=fake.metricReads(),scopes=fake.workspaceReads(),persons=fake.personReads()
  await foregroundAfter(page,30_000)
  await expect(rows).toHaveCount(20)
  await expect(page.locator('.health-scope-layout')).toHaveCount(0)
  expect(fake.metricReads()).toBe(reads)
  expect(fake.workspaceReads()).toBe(scopes)
  const release=fake.holdMetric()
  await foregroundAfter(page,150_000)
  await expect.poll(()=>fake.metricReads()).toBeGreaterThan(reads)
  await expect(page.getByText('正在更新当前页面…')).toBeVisible()
  await expect(rows).toHaveCount(20)
  await expect(page.locator('.health-scope-layout,.health-skeleton')).toHaveCount(0)
  await expect(search).toHaveValue('合成指标')
  expect(fake.workspaceReads()).toBe(scopes)
  expect(fake.personReads()).toBe(persons)
  release()
  await expect(page.getByRole('button',{name:'刷新当前页面',exact:true})).toBeEnabled()
  await expect(rows).toHaveCount(20)
})

test('long background uses layout-matched private-free verification for every body tab and metric detail',async({page})=>{
  const fake=await fixture(page)
  fake.releaseFocus()
  await page.goto('/health/')
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  const tabs=page.getByRole('navigation',{name:'身体页面导航'})
  const ready=()=>expect(page.getByRole('button',{name:'刷新当前页面',exact:true})).toBeEnabled()
  for(const [name,selector] of [['关注','.body-overview'],['指标','.health-skeleton'],['时间线','.timeline-placeholder'],['资料','.health-skeleton'],['干预','.health-skeleton']]){
    await tabs.getByRole('button',{name,exact:true}).click()
    await ready()
    const release=fake.holdScope(),before=fake.workspaceReads()
    await foregroundAfter(page,660_000)
    const gate=page.locator('.health-scope-layout')
    await expect(gate).toBeVisible()
    await expect(gate.getByRole('heading',{name:'身体健康',exact:true})).toBeVisible()
    await expect(gate.getByRole('button',{name,exact:true})).toBeDisabled()
    await expect(gate.locator(selector)).toBeVisible()
    const geometry=await gate.locator(selector).evaluate(el=>({width:el.getBoundingClientRect().width,parent:el.closest('.health-scope-layout')!.getBoundingClientRect().width}))
    expect(geometry.width).toBeGreaterThan(geometry.parent*.8)
    await expect(page.locator('.health-entry-state')).toHaveCount(0)
    await expect(page.getByText('合成关注',{exact:true})).toHaveCount(0)
    await expect(page.getByText('合成指标 01',{exact:true})).toHaveCount(0)
    await expect.poll(()=>fake.workspaceReads()).toBe(before+1)
    release()
    await expect(gate).toHaveCount(0)
    await ready()
  }
  await tabs.getByRole('button',{name:'指标',exact:true}).click()
  await page.locator('.metric-row-open').filter({hasText:'合成指标 01'}).click()
  await ready()
  const release=fake.holdScope()
  await foregroundAfter(page,660_000)
  const gate=page.locator('.health-scope-layout')
  await expect(gate.locator('.metric-detail-layout')).toBeVisible()
  await expect(gate.getByRole('heading',{name:'健康指标',exact:true})).toBeVisible()
  await expect(gate.locator('.health-page-heading .header-read-status')).toContainText('正在验证访问权限…')
  await expect(page.getByRole('heading',{name:'合成指标 01',exact:true})).toHaveCount(0)
  release()
  await expect(page.getByRole('heading',{name:'合成指标 01',exact:true})).toBeVisible()
  await ready()
})

test('foreground preserves draft without ordinary refresh, but hides it for uncertain scope and clears on denial',async({page})=>{
  const fake=await fixture(page)
  fake.releaseFocus()
  await page.goto('/health/')
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  await page.getByRole('navigation',{name:'身体页面导航'}).getByRole('button',{name:'指标',exact:true}).click()
  await page.locator('.metric-row-open').filter({hasText:'合成指标 01'}).click()
  await expect(page.getByRole('button',{name:'刷新当前页面',exact:true})).toBeEnabled()
  await page.getByRole('button',{name:'修改记录'}).click()
  const input=page.getByPlaceholder('例如：静息心率')
  await input.fill('Synthetic private draft')
  const reads=fake.metricReads(),scopes=fake.workspaceReads()
  await foregroundAfter(page,180_000)
  await expect(input).toHaveValue('Synthetic private draft')
  expect(fake.workspaceReads()).toBe(scopes)
  expect(fake.metricReads()).toBe(reads)
  let release=fake.holdScope()
  await foregroundAfter(page,660_000)
  await expect(page.locator('.health-scope-layout')).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(input).toHaveCount(0)
  release()
  await expect(input).toHaveValue('Synthetic private draft')
  release=fake.holdScope()
  fake.changeScopePerson()
  await foregroundAfter(page,660_000)
  await expect(page.locator('.health-scope-layout')).toBeVisible()
  await expect(input).toHaveCount(0)
  release()
  await expect(page.getByText(/当前用户没有该空间或模型的访问权限/)).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByText('合成指标 01',{exact:true})).toHaveCount(0)
})


test('regimen detail creates a repeating reminder, operates the generated task and links a document',async({page})=>{
  const fake=await fixture(page,false,false,true)
  await page.goto('/health/')
  fake.releaseFocus()
  await expect(page.getByText('合成关注',{exact:true}).first()).toBeVisible()
  await page.getByRole('navigation',{name:'身体页面导航'}).getByRole('button',{name:'干预',exact:true}).click()
  await page.getByRole('button').filter({hasText:'合成健康方案'}).click()
  await expect(page.getByRole('heading',{name:'提醒计划',exact:true})).toBeVisible()
  await expect(page.getByText('首次执行',{exact:true})).toHaveCount(0)
  await expect(page.getByText('来源资料',{exact:true})).toBeVisible()
  await page.getByRole('button',{name:'添加提醒',exact:true}).click()
  const dialog=page.getByRole('dialog',{name:'编辑提醒'})
  await dialog.getByLabel('名称',{exact:true}).fill('合成重复提醒')
  await dialog.getByLabel('重复方式').selectOption('after_completion')
  await dialog.getByLabel('间隔').fill('25')
  await dialog.getByRole('button',{name:'保存',exact:true}).click()
  await expect(dialog).toHaveCount(0)
  const tasks=page.locator('.ui-card').filter({has:page.getByRole('heading',{name:'关联待办',exact:true})})
  await expect(tasks.getByText('合成重复提醒',{exact:true})).toBeVisible()
  await tasks.getByRole('button',{name:'完成',exact:true}).click()
  await expect(tasks.getByText('合成重复提醒',{exact:true})).toHaveCount(0)
  await tasks.getByRole('button',{name:'已完成',exact:true}).click()
  await expect(tasks.getByText('合成重复提醒',{exact:true})).toBeVisible()
  await page.getByRole('button',{name:'关联资料',exact:true}).click()
  const picker=page.getByRole('dialog',{name:'关联健康资料'})
  await picker.getByRole('checkbox',{name:'合成参考资料'}).check()
  await picker.getByRole('button',{name:'关联所选资料（1）'}).click()
  await expect(picker).toHaveCount(0)
  await expect(page.getByRole('button').filter({hasText:'合成参考资料'})).toBeVisible()
})

test('shared Content is lazy and applies order before background writes return',async({page})=>{
  const fake=await fixture(page,false,false,true)
  fake.releaseFocus()
  await page.goto('/health/')
  await page.getByText('合成关注',{exact:true}).first().waitFor()
  await page.getByRole('navigation',{name:'身体页面导航'}).getByRole('button',{name:'干预',exact:true}).click()
  await page.getByRole('button').filter({hasText:'合成健康方案'}).click()
  const content=page.locator('.record-content')
  await expect(content.getByRole('button',{name:'补充内容',exact:true})).toBeVisible()
  expect(fake.contentReads()).toBe(0)
  await content.getByRole('button',{name:'补充内容',exact:true}).click()
  await expect(content.getByText('合成补充 A',{exact:true})).toBeVisible()
  await content.getByRole('button',{name:'编辑',exact:true}).click()
  const release=fake.holdContent()
  try{
    await content.locator('.content-entry').last().getByRole('button',{name:'向上移动',exact:true}).click()
    await expect(content.locator('.content-entry').first()).toContainText('合成补充 B')
    await expect.poll(()=>fake.contentWrites()).toBeGreaterThan(0)
    await expect(content.getByRole('button',{name:'完成编辑',exact:true})).toBeDisabled()
  }finally{release()}
  await expect(content.getByRole('button',{name:'完成编辑',exact:true})).toBeEnabled()
  await content.getByRole('button',{name:'完成编辑',exact:true}).click()
  await content.getByRole('button',{name:'补充内容',exact:true}).click()
  await content.getByRole('button',{name:'补充内容',exact:true}).click()
  await expect(content.locator('.content-entry').first()).toContainText('合成补充 B')
})
