import {execFileSync} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {mkdtemp,rm,writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {setTimeout as delay} from 'node:timers/promises';
import {fileURLToPath} from 'node:url';
import {digest,opaqueId} from '../security.mjs';
import {cloudflare} from './cloudflare.mjs';
import {configure,deploymentConfig} from './configure.mjs';
import {metadataOperation} from './metadata-operator.mjs';

const name='cardlab-canva';
const databaseName='cardlab-canva-db';
const base='https://cardlab-canva.joshlwilson87.workers.dev';
const vaultKey='CARDLAB_VAULT_KEY';
const day=86400000;
const sessionKey=token=>'session:'+digest(token);

function existingSecret(bindings,name){
  return bindings.some(binding=>binding.name===name&&binding.type==='secret_text');
}

export async function operations(action,{
  env,api,wrangler,renderConfig,checkStatus,clock=Date.now,generateVault=()=>randomBytes(32).toString('hex'),
  report=()=>{}
}){
  if(action==='deploy-metadata'||action==='enable-family-metadata'){
    return metadataOperation(action,{env,api,wrangler,renderConfig,checkStatus,clock,report});
  }
  const split=action==='split-family-canva';
  const family=action==='provision-family';
  const deployment=action==='deploy'||action==='deploy-and-provision';
  const provision=action==='provision'||action==='deploy-and-provision';
  const revoke=action==='revoke';
  if(!deployment&&!provision&&!revoke&&!family&&!split)throw Error('Invalid operator action');

  const owner=env.CARDLAB_OWNER_ID||'cardlab-studio';
  const bearer=env.CARDLAB_PROFILE_TOKEN;
  if((provision||revoke)&&!/^[A-Za-z0-9_-]{43}$/.test(bearer??'')){
    throw Error('Set CARDLAB_PROFILE_TOKEN to the private 43-character Android bearer');
  }
  if(provision&&!/^[A-Za-z0-9_-]{1,128}$/.test(owner))throw Error('Invalid CARDLAB_OWNER_ID');
  const database=await api.database(databaseName);
  const query=(sql,params)=>api.query(database,sql,params);
  const remove=token=>query('DELETE FROM records WHERE key=?',[sessionKey(token)]);
  async function put(token,record){
    const rows=await query(
      'INSERT INTO records(key,value,expires_at) VALUES (?,?,?) ON CONFLICT(key) DO NOTHING RETURNING key',
      [sessionKey(token),JSON.stringify(record),String(record.expires)]
    );
    if(rows.length!==1)throw Error('This profile token is already registered. Use a fresh random bearer.');
  }

  if(split){
    const primary=env.CARDLAB_FAMILY_PHONE_1, second=env.CARDLAB_FAMILY_PHONE_2;
    if(primary===second||[primary,second].some(token=>!/^[A-Za-z0-9_-]{43}$/.test(token??''))){
      throw Error('Both distinct private family phone secrets are required');
    }
    if(!/^[A-Za-z0-9_-]{1,128}$/.test(owner))throw Error('Invalid family owner');
    const separateOwner='family-'+digest(owner+'\\nsecond-canva').slice(0,32);
    const read=async token=>(await query('SELECT value FROM records WHERE key=? AND expires_at>?',[sessionKey(token),String(clock())]))[0]?.value;
    const firstRecord=JSON.parse((await read(primary))??'null'), prior=await read(second);
    const secondRecord=JSON.parse(prior??'null');
    if(firstRecord?.owner!==owner||secondRecord?.owner!==owner||secondRecord.privateDevice!==true){
      throw Error('The two active profiles do not match the original private family owner');
    }
    const bindings=await api.bindings(name);
    if(!bindings.some(binding=>binding.name==='DB'&&binding.type==='d1'&&(binding.id??binding.database_id)===database)||
       !['CARDLAB_VAULT_KEY','YOUTUBE_API_KEY','YOUTUBE_ALLOWED_OWNERS'].every(key=>existingSecret(bindings,key))){
      throw Error('Expected production gateway bindings are missing');
    }
    const other=await query("SELECT 1 AS present FROM records WHERE key >= 'session:' AND key < 'session;' AND expires_at > ? AND json_extract(value,'$.owner') NOT IN (?,?) LIMIT 1",[String(clock()),owner,separateOwner]);
    if(other.length)throw Error('Unexpected active gateway owners require a private allowlist review');
    async function checkMetadata(token){
      const response=await fetch(base+'/metadata/youtube/status',{headers:{Authorization:'Bearer '+token},
        redirect:'error',signal:AbortSignal.timeout(10000)}).catch(()=>null);
      return response?.ok===true&&(await response.json().catch(()=>null))?.enabled===true;
    }
    if(!await checkMetadata(primary))throw Error('The existing family profile could not be verified');
    await api.putSecret(name,'YOUTUBE_ALLOWED_OWNERS',[owner,separateOwner].join(','));
    // Re-read after the network checks, since a live phone can renew concurrently.
    const current=await read(second), record=JSON.parse(current??'null');
    if(record?.owner!==owner||record.privateDevice!==true)throw Error('The second profile changed; retry after checking its owner');
    const updated=JSON.stringify({...record,owner:separateOwner});
    const rows=await query('UPDATE records SET value=? WHERE key=? AND value=? RETURNING key',[updated,sessionKey(second),current]);
    if(rows.length!==1)throw Error('The second profile renewed concurrently; retry the owner change');
    await checkStatus(primary);
    await checkStatus(second);
    for(let attempt=0;attempt<5;attempt++){
      if(await checkMetadata(primary)&&await checkMetadata(second)){
        report('Separate wife Canva owner is ready. Both private profiles passed shared metadata authentication.');
        return;
      }
      if(attempt<4)await delay(2000);
    }
    throw Error('The second owner was assigned, but shared metadata verification did not finish');
  }

  if(family){
    const tokens=[env.CARDLAB_FAMILY_PHONE_1,env.CARDLAB_FAMILY_PHONE_2];
    if(new Set(tokens).size!==2||tokens.some(token=>!/^[A-Za-z0-9_-]{43}$/.test(token??''))){
      throw Error('Configure two distinct private phone secrets');
    }
    if(!/^[A-Za-z0-9_-]{1,128}$/.test(owner))throw Error('Invalid CARDLAB_OWNER_ID');
    const evidence=await query("SELECT 1 AS present FROM records WHERE key=? LIMIT 1",['credentials:'+owner]);
    if(!evidence.length)throw Error('The configured owner has no existing Canva authorization');
    const inserted=[];
    try{
      for(const token of tokens){
        const now=clock(),window=30*day;
        await put(token,{owner,expires:now+window,window,privateDevice:true});
        inserted.push(token);
      }
      for(const token of tokens)await checkStatus(token);
    }catch(error){
      for(const token of inserted)await remove(token);
      throw error;
    }
    report('Two independently revocable family profiles passed gateway authentication.');
    return;
  }

  if(revoke){
    await remove(bearer);
    report('Profile revoked.');
    return;
  }

  if(deployment){
    const bindings=await api.bindings(name);
    const secrets={};
    for(const key of ['CANVA_CLIENT_ID','CANVA_CLIENT_SECRET']){
      if(env[key])secrets[key]=env[key];
      else if(!existingSecret(bindings,key))throw Error('Configure '+key+' in the canva-gateway environment');
    }
    const existingHosts=bindings.find(binding=>binding.name==='CANVA_EXPORT_HOSTS');
    if(existingHosts&&(!['plain_text','secret_text'].includes(existingHosts.type)||
       (existingHosts.type==='plain_text'&&!existingHosts.text)))throw Error('Check the existing CANVA_EXPORT_HOSTS binding');
    const hasVault=existingSecret(bindings,vaultKey);
    if(!hasVault&&bindings.some(binding=>binding.name===vaultKey))throw Error('Store the existing vault key as a Worker secret before deploying');

    await renderConfig(database,{exportHosts:existingHosts?undefined:'export-download.canva.com'});
    await wrangler('migrate');
    if(!hasVault){
      const protectedRows=await query(`SELECT 1 AS present FROM records
        WHERE key GLOB 'credentials:*' OR key GLOB 'oauth:*' OR key GLOB 'claim:*'
           OR key GLOB 'exchange:*' LIMIT 1`);
      if(protectedRows.length)throw Error('Restore the original encrypted vault key on the Worker before deploying');
      secrets[vaultKey]=generateVault();
    }
    await wrangler('deploy',secrets);

    // Use a disposable bearer to verify the public Worker actually reads this D1 database.
    const token=opaqueId();
    await put(token,{owner:'_cardlab_deployment_probe',expires:clock()+300000});
    try{await checkStatus(token);}finally{await remove(token);}
    report('Worker deployed and verified against the bound D1 database.');
  }

  if(provision){
    const now=clock();
    await put(bearer,{owner,expires:now+day,renewUntil:now+30*day,window:day});
    // Keep the issued profile if a response was lost. The operator can retry the
    // connection on the phone or revoke it with the same bearer.
    await checkStatus(bearer);
    report('Android profile is active.');
  }
}

function runWrangler(account,token){
  return async (action,secrets={})=>{
    const args=action==='migrate'?['d1','migrations','apply',databaseName,'--remote']:['deploy'];
    const dir=await mkdtemp(join(tmpdir(),'cardlab-canva-'));
    try{
      if(Object.keys(secrets).length){
        const secretsFile=join(dir,'secrets.json');
        await writeFile(secretsFile,JSON.stringify(secrets),{mode:0o600,flag:'wx'});
        args.push('--secrets-file',secretsFile);
      }
      execFileSync(process.execPath,[
        fileURLToPath(new URL('../node_modules/wrangler/bin/wrangler.js',import.meta.url)),
        ...args,'--config',deploymentConfig
      ],{
        stdio:'ignore',timeout:300000,
        env:{
          PATH:process.env.PATH,HOME:dir,CI:'true',WRANGLER_SEND_METRICS:'false',
          CLOUDFLARE_ACCOUNT_ID:account,CLOUDFLARE_API_TOKEN:token
        }
      });
    }catch{
      throw Error(action==='migrate'?'Wrangler could not apply the D1 migrations':'Wrangler could not deploy the Worker. Check permissions and Worker bindings');
    }finally{await rm(dir,{recursive:true,force:true});}
  };
}

async function checkStatus(bearer){
  for(let attempt=0;attempt<5;attempt++){
    try{
      const response=await fetch(base+'/session/status',{
        headers:{Authorization:'Bearer '+bearer},redirect:'error',signal:AbortSignal.timeout(10000)
      });
      if(response.ok){
        const status=await response.json();
        if(typeof status.connected==='boolean'&&status.expires>Date.now())return;
      }else await response.body?.cancel();
    }catch{
      // Retry propagation or transport failures without reporting request details.
    }
    if(attempt<4)await delay(2000);
  }
  throw Error('Authenticated Worker smoke check failed. Check deployment and binding status before retrying.');
}

if(process.argv[1]===fileURLToPath(import.meta.url)){
  try{
    const {CLOUDFLARE_ACCOUNT_ID:account,CLOUDFLARE_API_TOKEN:token}=process.env;
    const api=cloudflare({account,token});
    await operations(process.argv[2],{
      env:process.env,api,wrangler:runWrangler(account,token),renderConfig:configure,checkStatus,report:console.log
    });
  }catch(error){
    console.error(error.message);
    process.exitCode=1;
  }
}
