import {WorkerEntrypoint} from 'cloudflare:workers';
import {readTrace} from './trace-reader.mjs';
export {default,CaptureLedger} from './worker.mjs';
// No public route targets this named entrypoint. It is invoked by a Service Binding only.
export class TraceReader extends WorkerEntrypoint {
 fetch(request){return readTrace(request,this.env);}
}
