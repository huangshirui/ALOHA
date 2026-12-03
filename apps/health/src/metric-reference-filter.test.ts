import {describe,expect,it} from 'vitest'
import {matchMetricReferenceFilter,metricReferenceState,sortMetricsByReading} from './metric-reference-filter'
const metric={valueType:'number',defaultUnit:'cm',referenceLow:100,referenceHigh:150,referenceSource:'虚构演示'}
const reading={valueNumber:120,unit:'cm'}
describe('Metric status filters represent range comparisons, not medical diagnoses',()=>{
 it('classifies the latest comparable reading as within or outside',()=>{
  expect(metricReferenceState(metric,reading)).toBe('within')
  expect(metricReferenceState(metric,{...reading,valueNumber:90})).toBe('outside')
  expect(metricReferenceState(metric,{...reading,valueNumber:170})).toBe('outside')
 })
 it('separates unknown from both normal-like and abnormal-like filters',()=>{
  expect(metricReferenceState(metric,null)).toBe('unknown')
  expect(metricReferenceState({...metric,referenceLow:null,referenceHigh:null},reading)).toBe('unknown')
  expect(metricReferenceState(metric,{...reading,unit:'inch'})).toBe('unknown')
  expect(metricReferenceState({...metric,valueType:'text'},reading)).toBe('unknown')
 })
 it('matches only its selected filter, all includes unknown',()=>{
  expect(matchMetricReferenceFilter('outside','outside')).toBe(true)
  expect(matchMetricReferenceFilter('outside','within')).toBe(false)
  expect(matchMetricReferenceFilter('unknown','outside')).toBe(false)
  expect(matchMetricReferenceFilter('unknown','unknown')).toBe(true)
  expect(matchMetricReferenceFilter('unknown','all')).toBe(true)
 })
})

describe('Metric measurement-date ordering',()=>{
 it('orders across the full catalog, puts unmeasured rows last and does not mutate the input',()=>{
  const rows=[{id:'a',name:'A'},{id:'b',name:'B'},{id:'c',name:'C'},{id:'d',name:'D'}]
  const latest=new Map([['a',{observedDate:'2020-01-01'}],['c',{observedDate:'2024-01-01'}],['d',{observedDate:'2024-01-01'}]])
  expect(sortMetricsByReading(rows,latest,'recent').map(r=>r.id)).toEqual(['c','d','a','b'])
  expect(sortMetricsByReading(rows,latest,'old').map(r=>r.id)).toEqual(['a','c','d','b'])
  expect(sortMetricsByReading(rows,latest,'name').map(r=>r.id)).toEqual(['a','b','c','d'])
  expect(rows.map(r=>r.id)).toEqual(['a','b','c','d'])
 })
})
