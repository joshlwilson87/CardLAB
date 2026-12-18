import {setTimeout as delay} from 'node:timers/promises';
import {digest,opaqueId} from '../security.mjs';

const worker='cardlab-canva';
const base='https://cardlab-canva.joshlwilson87.workers.dev';
const keyName='YOUTUBE_API_KEY';
const allowName='YOUTUBE_ALLOWED_OWNERS';
const metadataRoute='/metadata/youtube/';
const cachePrefix='metadata:youtube:cache:';
const knownBindings=new Set(['DB','IP_LIMIT','GATEWAY_LIMIT','OWNER_LIMIT','ENROLL_LIMIT']);

async function call(path,token,body){
  try{
    const response=await fetch(base+path,{
      method:body===undefined?'GET':'POST',
      headers:{...(token?{Authorization:'Bearer '+token}:{}),'Content-Type':'application/json'},
      body:body===undefined?undefined:JSON.stringify(body),redirect:'error',signal:AbortSignal.timeout(20000)
    });
    return {status:response.status,body:await response.json()};
  }catch{
    throw Error('Could not verify the production gateway response');
  }
}

export async function metadataOperation(action,{env,api,wrangler,renderConfig,checkStatus,clock,report,request=call}){
  if(!['deploy-metadata','enable-family-metadata'].includes(action))throw Error('Invalid metadata operation');
  const database=await api.database('cardlab-canva-db');
  const query=(sql,params=[])=>api.query(database,sql,params);
  const bindings=await api.bindings(worker);
  const secretNames=bindings.filter(binding=>binding.type==='secret_text').map(binding=>binding.name);
  const required=['CARDLAB_VAULT_KEY','CANVA_CLIENT_ID','CANVA_CLIENT_SECRET',keyName];
  if(!required.every(name=>secretNames.includes(name)))throw Error('A required existing Canva or YouTube Worker secret is missing');
  if(!bindings.some(binding=>binding.name==='DB'&&binding.type==='d1'&&
      (binding.id??binding.database_id)===database))throw Error('Existing Canva D1 binding does not match the expected database');
  if(bindings.some(binding=>!knownBindings.has(binding.name)&&
      !['secret_text','plain_text','json'].includes(binding.type)))throw Error('Review the existing Worker bindings before deploying');

  const owners=await query(
    `SELECT json_extract(value,'$.owner') AS owner, COUNT(*) AS sessions FROM records
    WHERE key >= 'session:' AND key < 'session;' AND expires_at > ?
    AND typeof(json_extract(value,'$.owner')) = 'text'
    GROUP BY json_extract(value,'$.owner')`,[String(clock())]
  );
  const owner=env.CARDLAB_OWNER_ID||'cardlab-studio';
  const matching=owners.find(row=>row.owner===owner);
  report(`Active owners: ${owners.length}. Active sessions for the operator-provisioned owner: ${matching?.sessions??0}.`);

  async function withProbe(probeOwner,check){
    const token=opaqueId(),key='session:'+digest(token),expires=clock()+300000;
    const rows=await query(
      'INSERT INTO records(key,value,expires_at) VALUES (?,?,?) ON CONFLICT(key) DO NOTHING RETURNING key',
      [key,JSON.stringify({owner:probeOwner,expires}),String(expires)]
    );
    if(rows.length!==1)throw Error('Could not create a disposable production probe');
    try{return await check(token);}
    finally{await query('DELETE FROM records WHERE key=?',[key]);}
  }

  if(action==='deploy-metadata'){
    if(secretNames.includes(allowName))throw Error('An allowlist already exists. Confirm its family owners before deploying metadata');
    await renderConfig(database,{inheritVars:true});
    await wrangler('deploy');
    const after=await api.bindings(worker);
    if(!secretNames.every(name=>after.some(binding=>binding.name===name&&binding.type==='secret_text'))||
       !after.some(binding=>binding.name==='DB'&&binding.type==='d1'&&(binding.id??binding.database_id)===database)){
      throw Error('Production Worker binding verification failed');
    }
    await withProbe('_cardlab_metadata_probe',async token=>{
      await checkStatus(token);
      const result=await request(metadataRoute+'status',token);
      if(result.status!==403||result.body?.error!=='metadata_not_enabled'){
        throw Error('The production Worker did not return the expected disabled metadata status');
      }
    });
    report('Integrated Worker deployed. Canva session access and the disabled metadata route were verified.');
    return;
  }

  if(!matching||!/^[A-Za-z0-9_-]{1,128}$/.test(owner))throw Error('No active session for the confirmed private family owner');
  if(secretNames.includes(allowName))throw Error('An allowlist already exists. Review it privately before replacing it');
  await withProbe('_cardlab_metadata_probe',async token=>{
    await checkStatus(token);
    const result=await request(metadataRoute+'status',token);
    if(result.status!==403||result.body?.error!=='metadata_not_enabled')throw Error('Deploy the metadata routes before enabling access');
  });
  await api.putSecret(worker,allowName,owner);
  if((await request(metadataRoute+'status')).status!==401)throw Error('Unauthenticated metadata access did not fail closed');
  await withProbe('_cardlab_metadata_probe',async token=>{
    const result=await request(metadataRoute+'status',token);
    if(result.status!==403||result.body?.error!=='metadata_not_enabled')throw Error('An unapproved owner was not rejected');
  });
  await withProbe(owner,async first=>{
    let ready=false;
    for(let attempt=0;attempt<5&&!ready;attempt++){
      const result=await request(metadataRoute+'status',first);
      ready=result.status===200&&result.body?.enabled===true;
      if(!ready&&attempt<4)await delay(2000);
    }
    if(!ready)throw Error('Metadata is unavailable for the approved owner');
    const search='Beethoven Moonlight Sonata';
    const fresh=await request(metadataRoute+'search',first,{query:search});
    const cacheKey=cachePrefix+digest(search.toLowerCase());
    const cache=()=>query('SELECT expires_at FROM records WHERE key=? AND expires_at>?',[cacheKey,String(clock())]);
    const before=await cache();
    if(fresh.status!==200||!Array.isArray(fresh.body?.items)||!fresh.body.items.length||before.length!==1){
      throw Error('Production YouTube search or cache check failed');
    }
    await withProbe(owner,async second=>{
      const repeated=await request(metadataRoute+'search',second,{query:search});
      const after=await cache();
      if(repeated.status!==200||JSON.stringify(repeated.body)!==JSON.stringify(fresh.body)||
          before[0].expires_at!==after[0]?.expires_at)throw Error('The second device did not reuse the metadata cache');
    });
  });
  const phones=[env.CARDLAB_FAMILY_PHONE_1,env.CARDLAB_FAMILY_PHONE_2];
  if(phones.some(Boolean)){
    if(new Set(phones).size!==2||phones.some(token=>!/^[A-Za-z0-9_-]{43}$/.test(token??''))){
      throw Error('Both private phone secrets are required for device verification');
    }
    for(const token of phones){
      await checkStatus(token);
      const status=await request(metadataRoute+'status',token);
      const search=await request(metadataRoute+'search',token,{query:'Beethoven Moonlight Sonata'});
      if(status.status!==200||status.body?.enabled!==true||search.status!==200||!search.body?.items?.length){
        throw Error('A family profile did not pass shared metadata verification');
      }
    }
    report('Both privately provisioned phone profiles passed shared YouTube metadata checks.');
  }
  report('Shared metadata verified for the confirmed owner using two disposable sessions. Authentication, search and cross-device cache passed.');
}
