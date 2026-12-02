// Run only on the trusted gateway host. Never expose this CLI over HTTP.
import {persistentStore} from './store.mjs';
import {sessions} from './security.mjs';
import {createInterface} from 'node:readline/promises';
const [action,owner]=process.argv.slice(2);
const database=process.env.CARDLAB_DATABASE;
if(!database||!['issue','revoke'].includes(action))throw Error('Set CARDLAB_DATABASE; use issue OWNER or revoke');
const store=persistentStore(database);
try{
  const auth=sessions(store);
  if(action==='issue'){
    if(!owner||! /^[A-Za-z0-9_-]{1,128}$/.test(owner))throw Error('Invalid owner identifier');
    process.stdout.write(await auth.issue(owner)+'\n');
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
