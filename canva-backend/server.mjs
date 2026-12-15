import {canvaReturns} from './returns.mjs';
import {ownerLock} from './locks.mjs';
import {createServer} from 'node:http';
import {persistentStore} from './store.mjs';
import {vault,sessions} from './security.mjs';
import {adapter} from './canva.mjs';
import {oauth} from './oauth.mjs';
import {designs} from './designs.mjs';
import {pngDownloader} from './download.mjs';
import {handler} from './http.mjs';

import {canvaConfiguration} from './config.mjs';

export function configuration(env){
  const port=Number(env.PORT||8787);
  if(!Number.isInteger(port)||port<1||port>65535)throw Error('Invalid port');
  if(!env.CARDLAB_DATABASE)throw Error('Missing CARDLAB_DATABASE');
  return {...canvaConfiguration(env),port,database:env.CARDLAB_DATABASE};
}
export function service(config){
  const store=persistentStore(config.database),encryption=vault(config.key);
  const auth=sessions(store),api=adapter(config);
  const serial=ownerLock();
  const service=designs({store,vault:encryption,adapter:api,serial,brandTemplates:config.brandTemplates});
  const route=handler({
    sessions:auth,oauth:oauth({...config,store,vault:encryption,adapter:api,serial}),designs:service,store,
    returns:config.returnNavigation?canvaReturns({...config,store,designs:service}):null,
    download:pngDownloader(config)
  });
  // Global process limit; reverse proxy must enforce per-client limits separately.
  let windowStart=Date.now(),count=0,active=0;
  const server=createServer({requestTimeout:30000,headersTimeout:10000,maxHeaderSize:8192},async(req,res)=>{
    const now=Date.now();
    if(now-windowStart>=60000){windowStart=now;count=0;}
    if(++count>600||active>=8){res.writeHead(429,{'Retry-After':'60','Cache-Control':'no-store'});res.end();return;}
    active++;
    try{await route(req,res);}finally{active--;}
  });
  server.maxConnections=64;
  const cleanup=setInterval(()=>{store.purgeExpired().catch(()=>{});},60000);
  cleanup.unref();
  server.once('close',()=>clearInterval(cleanup));
  return {server,auth,store};
}
