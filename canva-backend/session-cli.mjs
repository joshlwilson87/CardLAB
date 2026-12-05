// Run only on the trusted gateway host. Never expose this CLI over HTTP.
import {persistentStore} from './store.mjs';
import {sessions} from './security.mjs';
import {createInterface} from 'node:readline/promises';
const [action,owner,hours='1']=process.argv.slice(2);
const database=process.env.CARDLAB_DATABASE;
if(!database||!['issue','profile','revoke'].includes(action))throw Error('Set CARDLAB_DATABASE; use issue OWNER, profile OWNER HOURS ENDPOINT, or revoke');
const store=persistentStore(database);
try{
  const duration=Number(hours);
  if(!Number.isInteger(duration)||duration<1||duration>168)throw Error('Session duration must be 1–168 hours');
  const auth=sessions(store,{ttl:duration*3600000});
  if(action==='issue'||action==='profile'){
    if(!owner||! /^[A-Za-z0-9_-]{1,128}$/.test(owner))throw Error('Invalid owner identifier');
    if(action==='profile'){
      const endpoint=new URL(process.argv[5]);
      if(endpoint.protocol!=='https:'||endpoint.username||endpoint.password||endpoint.search||endpoint.hash)throw Error('Invalid HTTPS gateway endpoint');
      process.stdout.write(JSON.stringify({endpoint:endpoint.toString(),session:await auth.issue(owner,{renewable:true})})+'\n');
    }else process.stdout.write(await auth.issue(owner)+'\n');
  }else{
    // Read from stdin rather than command-line arguments or shell history.
    const input=createInterface({input:process.stdin,terminal:false});
    try{
      for await(const line of input){
        const token=line.trim();
        if(!/^[A-Za-z0-9_-]{43}$/.test(token))throw Error('Invalid session');
        await auth.revoke(token);
        process.stdout.write('Session revoked\n');
        break;
      }
    }finally{input.close();}
  }
}finally{store.close();}
