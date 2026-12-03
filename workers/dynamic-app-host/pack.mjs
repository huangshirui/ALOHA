import {readFileSync,writeFileSync} from 'node:fs';
import {validatePackage,versionOf} from './contract.mjs';
import {compiledBackendSource} from '../../apps/assistant-lite/backend-source.mjs';
const read=p=>readFileSync(new URL(p,import.meta.url),'utf8');
const app='../../apps/assistant-lite/';
const source=read(app+'app-logic.mjs')+'\n'+read(app+'facet-app.mjs');
if(process.argv.length!==3)throw Error('Provide output path outside repository, or --sync-backend');
if(process.argv[2]==='--sync-backend'){
 writeFileSync(new URL(app+'backend-source.mjs',import.meta.url),'// Generated from app-logic.mjs + facet-app.mjs; sync via pack.mjs --sync-backend.\nexport const compiledBackendSource='+JSON.stringify(source)+';\n');process.exit(0)
}
if(source!==compiledBackendSource)throw Error('Backend source changed; sync compiled source and redeploy ordinary Host');
const p=validatePackage({appId:'assistant-lite',profile:'assistant-lite.v1',code:source,assets:{'/index.html':read(app+'public/index.html'),'/app.js':read(app+'public/app.js'),'/style.css':read(app+'public/style.css'),'/tokens.css':read('../../packages/design-tokens/tokens.css')}});
writeFileSync(process.argv[2],JSON.stringify(p),{flag:'wx'});
console.log('Package version '+await versionOf(p));
