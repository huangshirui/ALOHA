import {readFileSync,writeFileSync} from 'node:fs';
import {validatePackage,versionOf} from './contract.mjs';
const read=p=>readFileSync(new URL(p,import.meta.url),'utf8');
const app='../../apps/assistant-lite/';
const p=validatePackage({appId:'assistant-lite',profile:'assistant-lite.v1',code:read(app+'facet-app.mjs'),assets:{'/index.html':read(app+'public/index.html'),'/app.js':read(app+'public/app.js'),'/style.css':read(app+'public/style.css'),'/tokens.css':read('../../packages/design-tokens/tokens.css')}});
if(process.argv.length!==3)throw Error('Provide output path outside repository');
writeFileSync(process.argv[2],JSON.stringify(p),{flag:'wx'});
console.log('Package version '+await versionOf(p));
