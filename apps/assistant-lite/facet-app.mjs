// Uploaded as source by pack.mjs, with the shared app logic inlined.
import {DurableObject} from 'cloudflare:workers';
import assets from './assets.json';
export class App extends DurableObject{
 dispatch(input,capability){return dispatchApp(input,capability,assets)}
}
