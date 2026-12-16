import assert from 'node:assert/strict';
import test from 'node:test';
import {DatabaseSync} from 'node:sqlite';
import {readFile} from 'node:fs/promises';
import {authorize} from './authorize.mjs';
import {cloudflare} from './cloudflare.mjs';
import {operations} from './deploy.mjs';
import {digest,sessions} from '../security.mjs';

const bearer='X'.repeat(43);
const env={
  CANVA_CLIENT_ID:'canva-client',CANVA_CLIENT_SECRET:'canva-secret-test',
  CARDLAB_PROFILE_TOKEN:bearer,CARDLAB_OWNER_ID:'existing-owner'
};
const keyName='CARDLAB_VAULT_KEY';
const schema=await readFile(new URL('../migrations/0001_gateway.sql',import.meta.url),'utf8');

function fixture(t,{bindings=[],credentials=false}={}){
  const calls=[],messages=[];
  const database=new DatabaseSync(':memory:');
  t.after(()=>database.close());
  database.exec(schema);
  if(credentials)database.prepare('INSERT INTO records(key,value) VALUES (?,?)')
    .run('credentials:existing-owner','{"envelope":"existing encrypted data"}');
  const auth=sessions({get:async key=>{
    const row=database.prepare('SELECT value FROM records WHERE key=?').get(key);
    return row?JSON.parse(row.value):null;
  }},{clock:()=>1000});
  return {
    calls,messages,database,
    options:{
      env,clock:()=>1000,
      generateVault:()=>{calls.push('generate');return '7b'.repeat(32);},
      api:{
        database:async name=>{assert.equal(name,'cardlab-canva-db');return 'database-uuid';},
        bindings:async name=>{assert.equal(name,'cardlab-canva');return bindings;},
        query:async (id,sql,params=[])=>{
          assert.equal(id,'database-uuid');
          assert.ok(!JSON.stringify(params).includes(bearer));
          return database.prepare(sql).all(...params);
        }
      },
      renderConfig:async (id,vars)=>{calls.push(['config',id,vars]);},
      wrangler:async (...args)=>{calls.push(args);},
      checkStatus:async token=>{assert.ok(await auth.authenticate('Bearer '+token));calls.push('check');},
      report:message=>messages.push(message)
    }
  };
}

test('an explicit branch operation can change only the request file and must advance once',()=>{
  const path='canva-backend/operator-request.txt';
  const request={paths:[path],before:'none 0\n',after:'deploy-and-provision 1\n'};
  assert.equal(authorize(request),'deploy-and-provision');
  assert.throws(()=>authorize({...request,paths:[path,'.github/workflows/canva-worker.yml']}));
  assert.throws(()=>authorize({...request,after:'deploy 0\n'}));
  assert.throws(()=>authorize({...request,after:'deploy 1\nprovision 2\n'}));
});

test('first deployment generates a vault key once, and only prints status',async t=>{
  const {calls,messages,database,options}=fixture(t);
  await operations('deploy-and-provision',options);
  assert.deepEqual(calls,[
    ['config','database-uuid',{exportHosts:'export-download.canva.com'}],
    ['migrate'],'generate',['deploy',{
      CANVA_CLIENT_ID:env.CANVA_CLIENT_ID,CANVA_CLIENT_SECRET:env.CANVA_CLIENT_SECRET,[keyName]:'7b'.repeat(32)
    }],'check','check'
  ]);
  assert.deepEqual(messages,['Worker deployed and verified against the bound D1 database.','Android profile is active.']);
  const rows=database.prepare('SELECT * FROM records').all();
  assert.equal(rows.length,1);
  assert.equal(rows[0].key,'session:'+digest(bearer));
  assert.deepEqual(JSON.parse(rows[0].value),{
    owner:'existing-owner',expires:86401000,renewUntil:2592001000,window:86400000
  });
});

test('deployment inherits existing secrets and export hosts; missing key with existing data blocks deploy',async t=>{
  const configured=fixture(t,{credentials:true,bindings:[
    ...[keyName,'CANVA_CLIENT_SECRET','CANVA_CLIENT_ID'].map(name=>({name,type:'secret_text'})),
    {name:'CANVA_EXPORT_HOSTS',type:'plain_text',text:'custom-canva.example'}
  ]});
  await operations('deploy',{...configured.options,env:{}});
  assert.deepEqual(configured.calls,[
    ['config','database-uuid',{exportHosts:undefined}],['migrate'],['deploy',{}],'check'
  ]);
  const missing=fixture(t,{credentials:true});
  await assert.rejects(operations('deploy',missing.options),/Restore the original/);
  assert.equal(missing.calls.some(call=>call==='generate'||call[0]==='deploy'),false);
});

test('profile-only operations leave the Worker in place and use the D1 bearer hash',async t=>{
  const {calls,options,database}=fixture(t);
  await assert.rejects(operations('deploy-and-provision',{...options,env:{...env,CARDLAB_PROFILE_TOKEN:''}}),/43-character/);
  assert.deepEqual(calls,[]);
  await operations('provision',options);
  await assert.rejects(operations('provision',options),/already registered/);
  assert.deepEqual(calls,['check']);
  await operations('revoke',options);
  assert.equal(database.prepare('SELECT key FROM records').all().length,0);
});

test('failed smoke probe still removes the disposable session',async t=>{
  const {options,database}=fixture(t);
  await assert.rejects(operations('deploy-and-provision',{
    ...options,checkStatus:async()=>{throw Error('smoke failed');}
  }),/smoke failed/);
  assert.equal(database.prepare('SELECT key FROM records').all().length,0);
});

test('Cloudflare discovers the exact named database and sends only bound values to D1',async()=>{
  const account='ab'.repeat(16);
  const uuid='12345678-1234-1234-1234-123456789abc';
  let queries=0;
  const api=cloudflare({account,token:'control-token',fetcher:async (url,options)=>{
    assert.equal(new URL(url).origin,'https://api.cloudflare.com');
    assert.equal(options.headers.Authorization,'Bearer control-token');
    assert.equal(options.redirect,'error');
    if(url.endsWith('/d1/database?name=cardlab-canva-db')){
      return Response.json({success:true,result:[{uuid,name:'cardlab-canva-db'},{uuid,name:'other'}]});
    }
    if(url.endsWith('/workers/scripts/cardlab-canva/settings')){
      return Response.json({success:true,result:{bindings:[]}});
    }
    if(url.endsWith('/workers/scripts/cardlab-canva/secrets')){
      return Response.json({success:true,result:[{type:'secret_text',name:keyName}]});
    }
    if(url.endsWith('/d1/database/'+uuid+'/query')){
      queries++;
      assert.deepEqual(JSON.parse(options.body),{
        sql:'DELETE FROM records WHERE key=?',params:['session:'+digest(bearer)]
      });
      return Response.json({success:true,result:[{success:true,results:[]}]});
    }
    assert.fail('Unexpected control-plane operation');
  }});
  assert.equal(await api.database('cardlab-canva-db'),uuid);
  assert.deepEqual(await api.bindings('cardlab-canva'),[{type:'secret_text',name:keyName}]);
  assert.deepEqual(await api.query(uuid,'DELETE FROM records WHERE key=?',['session:'+digest(bearer)]),[]);
  assert.equal(queries,1);
});
