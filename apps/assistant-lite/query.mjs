export const isDate = s => typeof s === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(s) && Number.isFinite(Date.parse(s+'T00:00:00Z')) && new Date(s+'T00:00:00Z').toISOString().slice(0,10)===s;
export const isId = s => typeof s==='string' && /^[A-Za-z][A-Za-z0-9_-]{2,127}$/.test(s);
export const ownField = model => model==='task'?'assigneePersonIds':'attendeePersonIds';
export function query(model,person,params){
  if(!['event','task','activity'].includes(model)||!/^per_[A-Za-z0-9_-]+$/.test(person))throw Error('scope');
  const allowed=model==='event'?['from','to','timezone','cursor']:model==='activity'?['status','cursor']:['status','due','cursor'];
  if([...params.keys()].some(k=>!allowed.includes(k)||params.getAll(k).length!==1))throw Error('params');
  const cursor=params.get('cursor'); if(cursor!==null&&(!cursor||cursor.length>4096))throw Error('cursor');
  const predicates=[{field:ownField(model),op:'contains',value:person}];
  let context,field;
  if(model==='event'){
    const from=params.get('from'),to=params.get('to'),timezone=params.get('timezone');
    if(!isDate(from)||!isDate(to)||from>=to||Date.parse(to)-Date.parse(from)>32*86400000||!timezone||timezone.length>80)throw Error('window');
    new Intl.DateTimeFormat('en',{timeZone:timezone});
    predicates.push({field:'status',op:'eq',value:'active'},{field:'when',op:'overlaps',value:{kind:'local_date_window',startDate:from,endDateExclusive:to,timezone}});
    context={viewingTimezone:timezone};field='when';
  }else if(model==='activity'){
    const status=params.get('status')??'open';
    if(!['open','planned','active','completed','cancelled'].includes(status))throw Error('activity filter');
    predicates.push(status==='open'?{or:['planned','active'].map(value=>({field:'status',op:'eq',value}))}:{field:'status',op:'eq',value:status});
    field='startDate';
  }else{
    const status=params.get('status')??'pending',due=params.get('due');
    if(!['pending','completed'].includes(status)||(due!==null&&!isDate(due)))throw Error('task filter');
    predicates.push({field:'status',op:'eq',value:status});
    if(due)predicates.push({field:'dueDate',op:'lte',value:due});
    field='dueDate';
  }
  return {filter:{and:predicates},...(context?{context}:{}),sort:[{field,direction:'asc'}],page:{limit:30,cursor}};
}
export function recordInput(model,body,person,editing=false){
  if(!['event','task','activity'].includes(model)||!body||typeof body!=='object'||Array.isArray(body))throw Error('body');
  const allowed=model==='event'?['summary','description','when','location']:model==='activity'?['name','description','startDate','endDate']:['name','description','dueDate'];
  if(editing)allowed.push('version');
  if(Object.keys(body).some(k=>!allowed.includes(k)))throw Error('field');
  const key=model==='event'?'summary':'name',name=body[key];
  if(typeof name!=='string'||!name.trim()||name.trim().length>(model==='activity'?150:100))throw Error('name');
  if(body.description!==null&&body.description!==undefined&&(typeof body.description!=='string'||body.description.length>5000))throw Error('description');
  const out={[key]:name.trim(),description:body.description??null};
  if(model==='event'){
    const w=body.when;
    if(!w||Object.keys(w).some(k=>!['kind','start','endExclusive'].includes(k)))throw Error('when');
    const instant=s=>typeof s==='string'&&/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/.test(s)&&Number.isFinite(Date.parse(s))&&new Date(s).toISOString()===s;
    const valid=w.kind==='date'?isDate:w.kind==='instant'?instant:()=>false;
    if(!valid(w.start)||!valid(w.endExclusive)||w.start>=w.endExclusive)throw Error('when');
    out.when=w;
    // Omitted on PATCH preserves an existing Location; explicit null clears it.
    if(Object.hasOwn(body,'location'))out.location=locationInput(body.location);
  }else if(model==='activity'){
    const start=body.startDate??null,end=body.endDate??null;
    if((start!==null&&!isDate(start))||(end!==null&&!isDate(end))||(start&&end&&start>end))throw Error('activity dates');
    out.startDate=start;out.endDate=end;
  }else{
    if(body.dueDate!==null&&body.dueDate!==undefined&&!isDate(body.dueDate))throw Error('due');
    out.dueDate=body.dueDate??null;
  }
  if(editing){if(!Number.isSafeInteger(body.version)||body.version<1)throw Error('version');out.version=body.version;}
  else out[ownField(model)]=[person];
  return out;
}

function locationInput(value){
  if(value===null)return null;
  if(!value||typeof value!=='object'||Array.isArray(value)||Object.keys(value).some(k=>!['name','address','coordinates'].includes(k)))throw Error('location');
  const string=(v,max)=>{if(typeof v!=='string'||!v.trim()||v.trim().length>max)throw Error('location');return v.trim()};
  const out={name:string(value.name,500)};
  if(Object.hasOwn(value,'address'))out.address=string(value.address,1000);
  if(Object.hasOwn(value,'coordinates')){
    const c=value.coordinates;
    if(!c||typeof c!=='object'||Array.isArray(c)||Object.keys(c).length!==2||!Number.isFinite(c.latitude)||!Number.isFinite(c.longitude)||Math.abs(c.latitude)>90||Math.abs(c.longitude)>180)throw Error('location coordinates');
    out.coordinates={latitude:c.latitude,longitude:c.longitude};
  }
  return out;
}
