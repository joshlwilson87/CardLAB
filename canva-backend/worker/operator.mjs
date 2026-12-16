// Trusted operator terminal only. Production writes use Wrangler's authenticated
// D1 control plane. The Worker has no session creation or migration endpoint.
import {execFileSync} from 'node:child_process';
import {mkdtemp,rm,writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createInterface} from 'node:readline/promises';
import {DatabaseSync} from 'node:sqlite';
import {fileURLToPath} from 'node:url';
import {digest,sessions} from '../security.mjs';
import {configure,deploymentConfig} from './configure.mjs';

const quote=value=>"'"+String(value).replaceAll("'","''")+"'";
function insert(key,record){
  const expires=record.expires??null;
  if(expires!==null&&!Number.isSafeInteger(expires))throw Error('Invalid record expiry');
  return `INSERT INTO records(key,value,expires_at) VALUES (${quote(key)},${quote(JSON.stringify(record))},${expires??'NULL'}) ON CONFLICT(key) DO NOTHING;\n`;
}
async function execute(sql){
  const config=await configure();
  const dir=await mkdtemp(join(tmpdir(),'cardlab-canva-'));
  try{
    const file=join(dir,'write.sql');
    await writeFile(file,sql,{mode:0o600});
    try{
      execFileSync(process.execPath,[
        fileURLToPath(new URL('../node_modules/wrangler/bin/wrangler.js',import.meta.url)),
        'd1','execute',config.d1_databases[0].database_name,'--remote','--yes',
        '--config',deploymentConfig,'--file',file
      ],{stdio:['ignore','pipe','pipe']});
    }catch{
      throw Error('Wrangler could not write to D1. Check login, database UUID, permissions and migrations.');
    }
  }finally{await rm(dir,{recursive:true,force:true});}
}

const [action,owner,hours='24']=process.argv.slice(2);
if(action==='profile'){
  if(!/^[A-Za-z0-9_-]{1,128}$/.test(owner??'')||!/^\d{1,3}$/.test(hours)||+hours<1||+hours>168){
    throw Error('Use profile OWNER [HOURS from 1 to 168]');
  }
  const config=await configure();
  const store={put:(key,record)=>execute(insert(key,record))};
  const session=await sessions(store,{ttl:Number(hours)*3600000}).issue(owner,{renewable:true});
  console.log(JSON.stringify({endpoint:new URL(config.vars.CANVA_REDIRECT_URI).origin,session}));
}else if(action==='revoke'){
  const input=createInterface({input:process.stdin,terminal:false});
  try{
    let token;
    for await(const line of input){token=line.trim();break;}
    if(!/^[A-Za-z0-9_-]{43}$/.test(token??''))throw Error('Supply the session token on stdin');
    await execute(`DELETE FROM records WHERE key=${quote('session:'+digest(token))};\n`);
    console.log('Session revoked');
  }finally{input.close();}
}else if(action==='migrate-sqlite'){
  if(!owner)throw Error('Use migrate-sqlite /absolute/path/to/gateway.sqlite');
  const db=new DatabaseSync(owner,{readOnly:true});
  try{
    const now=Date.now(),statements=[];
    for(const {key,value} of db.prepare('SELECT key,value FROM records').iterate()){
      if(!/^(credentials|design|session):/.test(key))continue;
      const record=JSON.parse(value);
      if(key.startsWith('session:')&&!(record.expires>now))continue;
      statements.push(insert(key,record));
    }
    if(statements.length)await execute(statements.join(''));
    console.log(`Processed ${statements.length} durable records. Existing D1 keys were kept.`);
  }finally{db.close();}
}else{
  throw Error('Use profile OWNER [HOURS], revoke (token on stdin), or migrate-sqlite FILE');
}
