// Server-side reference repository for isolated validation. Real LifeSpace adapter must enforce Space grants.
import { createHash } from 'node:crypto';
import { reconstruct } from './reconstruct.mjs';
export class TraceRepository {
 constructor(){this.records=new Map();this.cached=new Map();}
 ingest(scope,rows){
  if(typeof scope!=='string'||!scope||!Array.isArray(rows)||rows.length>1000)throw new Error('invalid batch');
  const prev=this.records.get(scope)??new Map(),next=new Map(prev),ack=[];
  for(const row of rows){
   if(!row||typeof row.id!=='string'||!row.id||!['fix','event','confirmation'].includes(row.kind))throw new Error('invalid record');
   const value=JSON.stringify(row);if(next.has(row.id)&&next.get(row.id)!==value)throw new Error('immutable ID conflict');
   next.set(row.id,value);ack.push(row.id);
  }
  this.records.set(scope,next);return {ack};
 }
 get(scope,{force=false}={}){
  const rows=[...(this.records.get(scope)??new Map()).entries()].sort(([a],[b])=>a.localeCompare(b));
  const revision=createHash('sha256').update(JSON.stringify(rows)).digest('hex');
  const previous=this.cached.get(scope);
  if(!force&&previous?.revision===revision&&previous?.version===2)return previous;
  const result={revision,...reconstruct(rows.map(([,v])=>JSON.parse(v)))};
  this.cached.set(scope,result);return result;
 }
}
