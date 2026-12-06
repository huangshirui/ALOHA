import {describe,expect,it} from 'vitest'
import {buildReminderRule,linkedPlanTransition,ownedWork,regimenWorkRoute,workQuery,workWrite} from './health-regimen-work'
const root='/health/api/v1/spaces/spc_test/regimens/rec_regimen'
describe('Regimen work contract (synthetic)',()=>{
  it('only exposes bounded work collections and known actions',()=>{
    expect(regimenWorkRoute(root+'/tasks','GET')).toMatchObject({collection:'tasks',recordId:'rec_regimen'})
    expect(regimenWorkRoute(root+'/plans/rec_plan','PATCH')).toMatchObject({collection:'plans',itemId:'rec_plan'})
    expect(regimenWorkRoute(root+'/tasks/rec_task/actions/complete','POST')).toMatchObject({action:'complete'})
    for(const path of ['/tasks/rec_task/actions/skip-occurrence','/plans/rec_plan/actions/complete','/documents/rec_target','/models/task','/tasks/rec_task']){
      expect(regimenWorkRoute(root+path,'POST')).toBeNull()
    }
  })
  it('always filters exact regimen subject, never a supplied subject',()=>{
    const query=workQuery('tasks','rec_regimen',new URLSearchParams({status:'pending'}))
    expect(query.filter).toEqual({and:[{field:'subject',op:'contains',value:{kind:'record',modelKey:'health_regimen',recordId:'rec_regimen'}},{field:'status',op:'eq',value:'pending'}]})
    expect(()=>workQuery('tasks','rec_regimen',new URLSearchParams({subject:'rec_other'}))).toThrow()
    expect(()=>workQuery('plans','rec_regimen',new URLSearchParams({status:'completed'}))).toThrow()
  })
  it('derives exact subject and current assignee when creating, rejects overrides',()=>{
    const fields={name:'Synthetic reminder',dueDate:'2026-12-10'}
    expect(workWrite('tasks','rec_regimen','per_self',fields,false)).toMatchObject({
      subject:{kind:'record',modelKey:'health_regimen',recordId:'rec_regimen'},assigneePersonIds:['per_self'],...fields,
    })
    for(const key of ['subject','assigneePersonIds','status','version','recurrenceOccurrenceId']){
      expect(()=>workWrite('tasks','rec_regimen','per_self',{...fields,[key]:'fake'},false)).toThrow()
    }
    expect(()=>workWrite('tasks','rec_regimen','per_self',{...fields,dueDate:'2026-02-30'},false)).toThrow()
  })
  it('builds canonical calendar and after-completion rules without a separate scheduler',()=>{
    expect(buildReminderRule('calendar','weekly',2,'2026-12-07')).toEqual({mode:'calendar',frequency:'weekly',interval:2,weekdays:['MO']})
    expect(buildReminderRule('calendar','monthly',1,'2026-12-31')).toEqual({mode:'calendar',frequency:'monthly',interval:1,monthDays:[31]})
    expect(buildReminderRule('calendar','yearly',1,'2028-02-29')).toEqual({mode:'calendar',frequency:'yearly',interval:1,dates:[{month:2,day:29}]})
    expect(buildReminderRule('after_completion','day',25,'2026-12-07')).toEqual({mode:'after_completion',interval:{value:25,unit:'day'}})
    expect(()=>buildReminderRule('calendar','hourly',1,'2026-12-07')).toThrow()
    expect(()=>buildReminderRule('calendar','daily',0,'2026-12-07')).toThrow()
  })
  it('filters expired Tasks and uses scenario-specific calendar reminder policies only on create',()=>{
    expect(workQuery('tasks','rec_regimen',new URLSearchParams({status:'expired'})).filter).toMatchObject({and:[{field:'subject'},{field:'status',op:'eq',value:'expired'}]})
    const plan={name:'Synthetic exercise',firstDueDate:'2026-12-10',mode:'calendar',frequency:'daily',interval:1}
    expect(workWrite('plans','rec_regimen','per_self',{...plan,expireMissed:true},false)).toMatchObject({generateAheadDays:0,expireAfterDays:0,allowAccumulation:false})
    for(const input of [plan,{...plan,expireMissed:false},{...plan,mode:'after_completion',frequency:'day'}]){
      const result=workWrite('plans','rec_regimen','per_self',input,false)
      expect(result).not.toHaveProperty('expireAfterDays')
      expect(result).not.toHaveProperty('generateAheadDays')
      expect(result).not.toHaveProperty('allowAccumulation')
    }
    const edited=workWrite('plans','rec_regimen','per_self',{...plan,version:2},true)
    for(const key of ['generateAheadDays','expireAfterDays','allowAccumulation'])expect(edited).not.toHaveProperty(key)
    expect(()=>workWrite('plans','rec_regimen','per_self',{...plan,version:2,expireMissed:true},true)).toThrow()
    expect(()=>workWrite('plans','rec_regimen','per_self',{...plan,mode:'after_completion',frequency:'day',expireMissed:true},false)).toThrow()
    expect(()=>workWrite('plans','rec_regimen','per_self',{...plan,expireMissed:'yes'},false)).toThrow()
    expect(()=>workWrite('plans','rec_regimen','per_self',{...plan,allowAccumulation:true},false)).toThrow()
  })
  it('requires a version for mutation and never allows changing the linked object',()=>{
    expect(()=>workWrite('plans','rec_regimen','per_self',{version:2,status:'retired'},true)).toThrow()
    expect(workWrite('plans','rec_regimen','per_self',{version:2},true,'retire')).toEqual({version:2})
    expect(regimenWorkRoute(root+'/plans/rec_plan/actions/pause','POST')).toMatchObject({collection:'plans',action:'pause'})
    expect(workWrite('tasks','rec_regimen','per_self',{version:2},true,'complete')).toEqual({version:2})
    expect(()=>workWrite('tasks','rec_regimen','per_self',{version:2,status:'completed'},true,'complete')).toThrow()
    expect(()=>workWrite('plans','rec_regimen','per_self',{status:'paused'},true)).toThrow()
    expect(ownedWork({id:'rec_task',version:2,subject:{kind:'record',modelKey:'health_regimen',recordId:'rec_other'}},'rec_regimen')).toBe(false)
  })
})

describe('Optional regimen lifecycle synchronization',()=>{
  it('targets only appropriate plan states and never implicitly reactivates retired plans',()=>{
    expect(linkedPlanTransition('active','paused')).toEqual({from:['active'],to:'paused'})
    expect(linkedPlanTransition('paused','active')).toEqual({from:['paused'],to:'active'})
    expect(linkedPlanTransition('active','completed')).toEqual({from:['active','paused'],to:'retired'})
    expect(linkedPlanTransition('paused','stopped')).toEqual({from:['active','paused'],to:'retired'})
    expect(linkedPlanTransition('stopped','active')).toBeNull()
    expect(linkedPlanTransition('active','active')).toBeNull()
  })
})
