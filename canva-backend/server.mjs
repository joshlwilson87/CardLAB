import {ownerLock} from './locks.mjs';
import {createServer} from 'node:http';
import {persistentStore} from './store.mjs';
import {vault,sessions} from './security.mjs';
import {adapter} from './canva.mjs';
import {oauth} from './oauth.mjs';
import {designs} from './designs.mjs';
import {pngDownloader} from './download.mjs';
import {handler} from './http.mjs';

export function configuration(env){
  const required=name=>{if(!env[name])throw Error('Missing '+name);return env[name];};
  const key=required('CARDLAB_VAULT_KEY');
  if(!/^[a-fA-F0-9]{64}$/.test(key))throw Error('Vault key must be 32 bytes in hex');
  const redirectUri=required('CANVA_REDIRECT_URI'),url=new URL(redirectUri);
  if(url.protocol!=='https:'||url.pathname!=='/oauth/callback'||url.username||url.password||url.search||url.hash)throw Error('Invalid callback URL');
  const hosts=required('CANVA_EXPORT_HOSTS').split(',').map(x=>x.trim().toLowerCase());
  if(hosts.some(x=>!/^([a-z0-9-]+\.)+[a-z]{2,}$/.test(x)))throw Error('Expected exact export hostnames');
  const port=Number(env.PORT||8787);
  if(!Number.isInteger(port)||port<1||port>65535)throw Error('Invalid port');
  return {brandTemplates:env.CANVA_BRAND_TEMPLATES==='true',key:Buffer.from(key,'hex'),redirectUri,hosts,port,clientId:required('CANVA_CLIENT_ID'),clientSecret:required('CANVA_CLIENT_SECRET'),database:required('CARDLAB_DATABASE')};
}
export function service(config){
  const store=persistentStore(config.database),encryption=vault(config.key);
  const auth=sessions(store),api=adapter(config);
  const serial=ownerLock();
  const route=handler({sessions:auth,oauth:oauth({...config,store,vault:encryption,adapter:api,serial}),designs:designs({store,vault:encryption,adapter:api,serial,brandTemplates:config.brandTemplates}),store,download:pngDownloader(config)});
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
