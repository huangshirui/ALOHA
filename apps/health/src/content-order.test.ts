import { describe, expect, it } from 'vitest'
import { moveContentId,contentOrderWrites } from './content-order'
describe('Content ordering',()=>{
  it('moves immediately and derives only changed positions from confirmed entries',()=>{
    const rows=[{id:'a',sortOrder:0},{id:'b',sortOrder:1024},{id:'c',sortOrder:2048}]
    const desired=moveContentId(rows.map(r=>r.id),'c','a',false)
    expect(desired).toEqual(['c','a','b'])
    expect(contentOrderWrites(rows,desired)).toEqual([{id:'c',sortOrder:0},{id:'a',sortOrder:1024},{id:'b',sortOrder:2048}])
    expect(contentOrderWrites([{id:'c',sortOrder:0},{id:'a',sortOrder:1024},{id:'b',sortOrder:2048}],desired)).toEqual([])
  })
  it('does not allow a partial or duplicate order to be persisted',()=>{
    expect(()=>contentOrderWrites([{id:'a',sortOrder:0},{id:'b',sortOrder:1}],['a'])).toThrow()
    expect(()=>contentOrderWrites([{id:'a',sortOrder:0},{id:'b',sortOrder:1}],['a','a'])).toThrow()
  })
})
