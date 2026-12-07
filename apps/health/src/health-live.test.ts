import { describe, expect, it } from 'vitest'
import { decodeHealthRecord, emptyHealthData, encodeHealthFields, healthModelKey } from './health-live'
import type { HealthRecord } from './health-api'

const rec = (modelKey: keyof typeof healthModelKey, fields:Record<string,unknown>): HealthRecord => ({
  id:'rec_synthetic',spaceId:'spc_synthetic',modelKey:healthModelKey[modelKey],version:3,...fields,
})
describe('LifeSpace Health projection (synthetic only)', () => {
  it('starts with empty data and never seeds pretend records in live mode', () => {
    const data=emptyHealthData()
    expect(Object.values(data).every(rows=>rows.length===0)).toBe(true)
  })
  it('maps real Metric data with version for update concurrency', () => {
    const m=decodeHealthRecord('metric',rec('metric',{
      name:'示例指标',valueType:'number',defaultUnit:'kg',referenceLow:5,referenceHigh:10,
    }))
    expect(m).toMatchObject({id:'rec_synthetic',version:3,name:'示例指标',referenceLow:5})
    expect(encodeHealthFields('metric',{name:'示例指标',valueType:'number',defaultUnit:'kg',
      referenceLow:0,referenceHigh:10,referenceSource:''},'per_synthetic')).toMatchObject({
        referenceLow:0,referenceHigh:10,referenceSource:null,
      })
  })
  it('preserves false as an actual Observation value', () => {
    const raw=encodeHealthFields('observation',{
      metricId:'rec_metric',observedDate:'2026-10-20',valueNumber:null,valueText:'',
      valueBoolean:false,unit:'',referenceLow:'',referenceHigh:'',sourceDocumentId:'',
    },'per_synthetic')
    expect(raw).toMatchObject({subjectPersonId:'per_synthetic',valueNumber:null,
      valueText:null,valueBoolean:false,sourceDocumentId:null})
    const dto=decodeHealthRecord('observation',rec('observation',{
      metricId:'rec_metric',observedDate:'2026-10-20',valueBoolean:false,
    }))
    expect(dto).toMatchObject({valueBoolean:false,valueNumber:null,concernIds:[]})
  })
  it('maps the canonical date-only half-open TemporalRange', () => {
    const fields=encodeHealthFields('event',{
      eventType:'visit',summary:'示例事件',date:'2026-12-31',timeStart:'',timeEnd:'',
      status:'active',location:'示例地点',description:'',
    },'per_synthetic')
    expect(fields.when).toEqual({kind:'date',start:'2026-12-31',endExclusive:'2027-01-01'})
    expect(fields.location).toEqual({name:'示例地点'})
  })
  it('round-trips inclusive date ranges without losing the last day', () => {
    for (const original of [
      {kind:'date',start:'2026-06-10',endExclusive:'2026-06-13'},
      {kind:'date',start:'2026-12-31',endExclusive:'2027-01-02'},
      {kind:'date',start:'2028-02-28',endExclusive:'2028-03-01'},
      {kind:'date',start:'2026-06-10',endExclusive:'2026-06-11'},
    ]) {
      const dto=decodeHealthRecord('event',rec('event',{when:original,status:'active'}))
      expect(encodeHealthFields('event',{...dto},'per_synthetic').when).toEqual(original)
    }
    const dto=decodeHealthRecord('event',rec('event',{when:{kind:'date',start:'2026-06-10',endExclusive:'2026-06-13'}}))
    expect(dto).toMatchObject({date:'2026-06-10',endDate:'2026-06-12',timeStart:'',timeEnd:''})
    expect(encodeHealthFields('event',{date:'2026-06-10',endDate:'2026-06-12'},'per_synthetic').when)
      .toEqual({kind:'date',start:'2026-06-10',endExclusive:'2026-06-13'})
  })
  it('rejects inverted dates and incomplete times', () => {
    expect(()=>encodeHealthFields('event',{date:'2026-06-10',endDate:'2026-06-09'},'per_synthetic')).toThrow()
    expect(()=>encodeHealthFields('event',{date:'2026-06-10',timeStart:'09:00'},'per_synthetic')).toThrow()
    expect(()=>encodeHealthFields('event',{date:'2026-02-30'},'per_synthetic')).toThrow()
  })
  it('encodes only shared v1/v2 regimen fields and never overwrites legacy recurrence', () => {
    const fields=encodeHealthFields('regimen',{
      name:'Synthetic regimen',regimenType:'wellness',instructions:'Example',
      recurrence:'weekly',firstDueDate:'2026-10-26',legacyRecurrence:true,status:'active',
    },'per_synthetic')
    expect(fields).not.toHaveProperty('recurrence')
    expect(fields).not.toHaveProperty('firstDueDate')
    expect(fields).not.toHaveProperty('legacyRecurrence')
    expect(fields).toMatchObject({name:'Synthetic regimen',status:'active'})
    const legacy=decodeHealthRecord('regimen',rec('regimen',{recurrence:{mode:'calendar',frequency:'weekly'},name:'Synthetic regimen',status:'active'}))
    const current=decodeHealthRecord('regimen',rec('regimen',{name:'Synthetic regimen',status:'active'}))
    expect(legacy).toMatchObject({legacyRecurrence:true,version:3})
    expect(current).toMatchObject({legacyRecurrence:false,version:3})
  })
  it('allows document metadata edits but never fabricates or replaces the immutable File reference', () => {
    expect(encodeHealthFields('document',{
      title:'Synthetic report',documentType:'lab_report',issuedDate:'',issuerName:'',
      fileName:'fake.pdf',artifactRef:'fil_client_supplied_should_be_ignored',
      eventId:'',notes:'sample',
    },'per_synthetic')).toEqual({
      title:'Synthetic report',documentType:'lab_report',issuedDate:null,
      issuerName:null,eventId:null,notes:'sample',
    })
  })

  it('round-trips Instant event dates/times across different local timezones',()=>{
    const originalTimezone=process.env.TZ
    try {
      for(const timezone of ['UTC','America/Los_Angeles','Europe/Amsterdam','Asia/Shanghai']) {
        process.env.TZ=timezone
        for (const original of [
          {kind:'instant',start:'2026-10-28T08:15:00.000Z',endExclusive:'2026-10-28T09:45:00.000Z'},
          {kind:'instant',start:'2026-10-28T23:15:00.000Z',endExclusive:'2026-10-30T01:45:00.000Z'},
        ]) {
          const dto=decodeHealthRecord('event',rec('event',{
            eventType:'visit',summary:'Synthetic timezone test',when:original,status:'active',
          }))
          const fields=encodeHealthFields('event',{
            ...dto,eventType:'visit',summary:'Synthetic timezone test',status:'active',
          },'per_synthetic')
          expect(fields.when).toEqual(original)
        }
      }
    } finally {
      if(originalTimezone===undefined)delete process.env.TZ
      else process.env.TZ=originalTimezone
    }
  })
  it('never displays raw UTC hours as local time in offset timezones',()=>{
    const originalTimezone=process.env.TZ
    try {
      process.env.TZ='Asia/Shanghai'
      const dto=decodeHealthRecord('event',rec('event',{
        eventType:'visit',summary:'Synthetic',status:'active',
        when:{kind:'instant',start:'2026-10-28T08:15:00.000Z',
          endExclusive:'2026-10-28T09:45:00.000Z'},
      }))
      expect(dto).toMatchObject({date:'2026-10-28',timeStart:'16:15',timeEnd:'17:45'})
    } finally {
      if(originalTimezone===undefined)delete process.env.TZ
      else process.env.TZ=originalTimezone
    }
  })

})
