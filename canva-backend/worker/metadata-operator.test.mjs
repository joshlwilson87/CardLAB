import assert from 'node:assert/strict';
import test from 'node:test';
import {metadataOperation} from './metadata-operator.mjs';

function setup({active=true,allowlisted=false,wrongDatabase=false}={}){
  const owner='test-family',database='existing-db';
  const bindings=[
    {name:'DB',type:'d1',id:wrongDatabase?'wrong-db':database},
    ...['CARDLAB_VAULT_KEY','CANVA_CLIENT_ID','CANVA_CLIENT_SECRET','YOUTUBE_API_KEY',
      ...(allowlisted?['YOUTUBE_ALLOWED_OWNERS']:[])].map(name=>({name,type:'secret_text'}))
  ];
  const events=[],logs=[];
  const api={
    async database(){return database;},
    async bindings(){return bindings;},
    async query(_database,sql,params){
      if(sql.includes('GROUP BY'))return [{owner:active?owner:'unknown-owner',sessions:2}];
      if(sql.startsWith('INSERT')){events.push(['probe',JSON.parse(params[1]).owner]);return [{key:params[0]}];}
      if(sql.startsWith('DELETE')){events.push(['remove probe']);return [];}
      if(sql.startsWith('SELECT expires_at'))return [{expires_at:9000}];
      throw Error('Unexpected database access');
    },
    async putSecret(...args){events.push(['secret',...args]);}
  };
  const request=async(path,token)=>{
    if(!token)return {status:401};
    const enabled=events.some(event=>event[0]==='secret')&&events.findLast(event=>event[0]==='probe')?.[1]===owner;
    if(!enabled)return {status:403,body:{error:'metadata_not_enabled'}};
    return {status:200,body:path.endsWith('/status')?{enabled:true}:{items:[{id:'example'}]}};
  };
  return {events,logs,options:{
    env:{CARDLAB_OWNER_ID:owner},api,request,clock:()=>1000,
    wrangler:async(...args)=>events.push(['wrangler',...args]),
    renderConfig:async(...args)=>events.push(['config',...args]),
    checkStatus:async()=>events.push(['canva']),
    report:line=>logs.push(line)
  }};
}

test('metadata deployment preserves the existing database and secrets and does not enable access',async()=>{
  const {options,events,logs}=setup();
  await metadataOperation('deploy-metadata',options);
  assert.deepEqual(events.slice(0,2),[['config','existing-db',{inheritVars:true}],['wrangler','deploy']]);
  assert.equal(events.some(event=>event[0]==='secret'),false);
  assert.deepEqual(events.at(-1),['remove probe']);
  assert.match(logs[0],/Active owners: 1\. Active sessions for the operator-provisioned owner: 2\./);
  assert.doesNotMatch(logs.join('\n'),/test-family/);
});

test('metadata deployment stops on unexpected D1 or an existing unverified allowlist',async()=>{
  for(const flags of [{wrongDatabase:true},{allowlisted:true}]){
    const {options,events}=setup(flags);
    await assert.rejects(metadataOperation('deploy-metadata',options),/binding does not match|allowlist already exists/);
    assert.deepEqual(events,[]);
  }
});

test('family activation only sets the confirmed private owner and cleans all the probes',async()=>{
  const {options,events,logs}=setup();
  await metadataOperation('enable-family-metadata',options);
  assert.deepEqual(events.filter(event=>event[0]==='secret'),[
    ['secret','cardlab-canva','YOUTUBE_ALLOWED_OWNERS','test-family']
  ]);
  assert.equal(events.filter(event=>event[0]==='probe').length,4);
  assert.equal(events.filter(event=>event[0]==='remove probe').length,4);
  assert.doesNotMatch(logs.join('\n'),/test-family/);
});

test('family activation stops before changing secrets if the configured owner has no active session',async()=>{
  const {options,events}=setup({active:false});
  await assert.rejects(metadataOperation('enable-family-metadata',options),/No active session/);
  assert.deepEqual(events,[]);
});
