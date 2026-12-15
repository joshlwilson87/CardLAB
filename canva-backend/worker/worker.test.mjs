import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {readFile} from 'node:fs/promises';
import {test} from 'node:test';
import {fileURLToPath} from 'node:url';
import {build} from 'esbuild';
import {Miniflare,convertV4MiniflareOptions} from 'miniflare';
import {digest,opaqueId,sessions,vault} from '../security.mjs';
import {d1Store} from './d1.mjs';

const root=fileURLToPath(new URL('../',import.meta.url));
const bundle=await build({entryPoints:[root+'worker/index.mjs'],bundle:true,write:false,
  platform:'neutral',format:'esm',external:['node:*']});
const config=JSON.parse(await readFile(new URL('../wrangler.jsonc',import.meta.url),'utf8'));
const migration=await readFile(new URL('../migrations/0001_gateway.sql',import.meta.url),'utf8');
const base='https://gateway.example.org';
const vaultKey='a5'.repeat(32);
const encryption=vault(Buffer.from(vaultKey,'hex'));
const editUrl='https://www.canva.com/design/from-template/edit';
const maxPng=25*1024*1024;

function pngBytes(size,declared){
  const header=Buffer.alloc(33);
  Buffer.from('89504e470d0a1a0a0000000d4948445200000440000006b8','hex').copy(header);
  let written=header.length;
  const chunk=new Uint8Array(256*1024);
  const body=new ReadableStream({
    start(controller){
      // Split the PNG signature and IHDR across upstream stream reads.
      controller.enqueue(header.subarray(0,3));
      controller.enqueue(header.subarray(3));
    },
    pull(controller){
      if(written>=size)return controller.close();
      const count=Math.min(size-written,chunk.length);
      controller.enqueue(chunk.subarray(0,count));
      written+=count;
    }
  });
  return new Response(body,{headers:{
    'Content-Type':'image/png',...(declared==null?{}:{'Content-Length':String(declared)})
  }});
}

async function gateway(t,outboundService,limits={}){
  const mf=new Miniflare(convertV4MiniflareOptions({
    modules:true,script:bundle.outputFiles[0].text,
    compatibilityDate:config.compatibility_date,compatibilityFlags:config.compatibility_flags,
    bindings:{
      CANVA_REDIRECT_URI:base+'/oauth/callback',CANVA_CLIENT_ID:'client',
      CANVA_CLIENT_SECRET:'test-only-secret',CARDLAB_VAULT_KEY:vaultKey,
      CANVA_EXPORT_HOSTS:'png.example.org',CANVA_BRAND_TEMPLATES:'true'
    },
    d1Databases:{DB:'cardlab-test'},
    ratelimits:Object.fromEntries(config.ratelimits.map(({name,...binding})=>[
      name,{...binding,simple:{...binding.simple,limit:limits[name]??binding.simple.limit}}
    ])),
    outboundService:outboundService??(()=>assert.fail('Unexpected outbound fetch'))
  }));
  t.after(()=>mf.dispose());
  const db=await mf.getD1Database('DB');
  await db.batch(migration.split(';').filter(sql=>sql.trim()).map(sql=>db.prepare(sql)));
  const store=d1Store(db);
  const auth=sessions(store);
  const alice=await auth.issue('alice',{renewable:true});
  const aliceOther=await auth.issue('alice');
  const bob=await auth.issue('bob');
  function call(path,{token=alice,body,headers={}}={}){
    return mf.dispatchFetch(base+path,{
      method:body===undefined?'GET':'POST',
      headers:{...(token?{Authorization:'Bearer '+token}:{}),...(body===undefined?{}:{'Content-Type':'application/json'}),...headers},
      body:body===undefined?undefined:JSON.stringify(body)
    });
  }
  return {call,store,db,auth,alice,aliceOther,bob};
}

test('Worker preserves OAuth, Autofill and PNG return across the D1 adapter',{timeout:20000},async t=>{
  let verifierChallenge,uploads=0,autofills=0,pngSize=maxPng,oauthExchanges=0;
  const gatewayFixture=await gateway(t,async request=>{
    const url=new URL(request.url);
    if(url.origin==='https://png.example.org'){
      if(pngSize===0)return Response.redirect('https://unapproved.example.org/artwork');
      return pngBytes(pngSize);
    }
    assert.equal(url.origin,'https://api.canva.com');
    const path=url.pathname.slice('/rest/v1'.length);
    if(path==='/oauth/token'){
      oauthExchanges++;
      const form=new URLSearchParams(await request.text());
      assert.equal(form.get('grant_type'),'authorization_code');
      assert.equal(form.get('redirect_uri'),base+'/oauth/callback');
      assert.equal(createHash('sha256').update(form.get('code_verifier')).digest('base64url'),verifierChallenge);
      return Response.json({access_token:'live-access-marker',refresh_token:'live-refresh-marker',expires_in:3600});
    }
    assert.equal(request.headers.get('Authorization'),'Bearer live-access-marker');
    if(path==='/brand-templates')return Response.json({items:[{id:'template',title:'Card'}]});
    if(path==='/brand-templates/template/dataset'){
      return Response.json({dataset:{playlist_title:{type:'text'},playlist_cover:{type:'image'}}});
    }
    if(path==='/asset-uploads'){
      uploads++;
      assert.equal((await request.arrayBuffer()).byteLength,525000);
      return Response.json({job:{id:'upload'}});
    }
    if(path==='/asset-uploads/upload')return Response.json({job:{status:'success',asset:{id:'cover'}}});
    if(path==='/autofills'){
      autofills++;
      assert.deepEqual((await request.json()).data,{
        playlist_title:{type:'text',text:'Playlist'},playlist_cover:{type:'image',asset_id:'cover'}
      });
      return Response.json({job:{id:'autofill'}});
    }
    if(path==='/autofills/autofill')return Response.json({job:{status:'success',result:{
      type:'create_design',design:{id:'upstream',page_count:1,urls:{edit_url:editUrl}}
    }}});
    if(path==='/designs/upstream')return Response.json({design:{urls:{edit_url:editUrl}}});
    if(path==='/exports')return Response.json({job:{id:'export'}});
    if(path==='/exports/export')return Response.json({job:{status:'success',urls:['https://png.example.org/opaque']}});
    assert.fail('Unexpected call '+path);
  });
  const {call,store,bob,aliceOther}=gatewayFixture;
  await store.put('credentials:bob',{envelope:encryption.seal('bob',{access_token:'bob-access',expiresAt:Date.now()+3600000})});
  assert.equal((await call('/session/status',{token:null})).status,401);
  assert.equal((await call('/session/register',{body:{owner:'alice'}})).status,404);
  const attempt=opaqueId();
  const {url,automatic}=await (await call('/oauth/begin',{body:{attempt}})).json();
  assert.equal(automatic,true);
  verifierChallenge=new URL(url).searchParams.get('code_challenge');
  const state=new URL(url).searchParams.get('state');
  const callbacks=await Promise.all([call('/oauth/callback?code=valid&state='+state),call('/oauth/callback?code=valid&state='+state)]);
  assert.deepEqual(callbacks.map(r=>r.status).sort(),[200,400]);
  assert.equal(oauthExchanges,1);
  assert.deepEqual(await (await call('/oauth/claim',{token:aliceOther,body:{attempt}})).json(),{connected:false});
  for(let i=0;i<2;i++)assert.deepEqual(await (await call('/oauth/claim',{body:{attempt}})).json(),{connected:true});
  const credentials=await store.get('credentials:alice');
  assert.ok(!JSON.stringify(credentials).includes('marker'));
  assert.equal(encryption.open('alice',credentials.envelope).refresh_token,'live-refresh-marker');
  assert.equal((await (await call('/session/status')).json()).connected,true);

  assert.deepEqual(await (await call('/templates')).json(),{items:[{id:'template',title:'Card'}],continuation:null});
  assert.deepEqual(await (await call('/templates/fields?id=template')).json(),{coverField:true});
  const jpeg=Buffer.alloc(525000);
  Buffer.from([0xff,0xd8]).copy(jpeg);
  Buffer.from([0xff,0xd9]).copy(jpeg,jpeg.length-2);
  const input={templateId:'template',title:'Card',playlistTitle:'Playlist',width:1088,height:1720,cover:jpeg.toString('base64')};
  assert.equal((await call('/autofills',{body:{...input,padding:'a'.repeat(20000)}})).status,400);
  const start=await call('/autofills',{body:input});
  assert.equal(start.status,202);
  const {jobId}=await start.json();
  assert.equal((await call('/autofills/'+jobId,{token:bob})).status,404);
  assert.deepEqual(await (await call('/autofills/'+jobId)).json(),{status:'in_progress'});
  assert.deepEqual(await (await call('/autofills/'+jobId)).json(),{status:'success',design:{id:jobId,editUrl}});
  assert.deepEqual(await (await call('/designs/'+jobId+'/editor')).json(),{editUrl});
  assert.equal(uploads,1);
  assert.equal(autofills,1);

  const exported=await (await call('/designs/'+jobId+'/exports',{body:{format:'png'}})).json();
  const ticket=await (await call('/exports/'+exported.jobId)).json();
  assert.deepEqual(Object.keys(ticket).sort(),['downloadId','status']);
  const path='/downloads/'+ticket.downloadId;
  assert.equal((await call(path,{token:bob})).status,404);
  const response=await call(path);
  assert.equal(response.headers.get('content-type'),'image/png');
  assert.equal((await response.arrayBuffer()).byteLength,maxPng);
  pngSize++;
  const oversized=await call(path);
  if(oversized.ok)await assert.rejects(oversized.arrayBuffer());
  else assert.equal(oversized.status,400);
  pngSize=0;
  assert.equal((await call(path)).status,400);
});

test('concurrent Worker requests rotate each refresh token once and fail closed on uncertain refresh',{timeout:20000},async t=>{
  let unblock,entered,failRefresh=false,refreshes=0;
  const waiting=new Promise(resolve=>{unblock=resolve;});
  const started=new Promise(resolve=>{entered=resolve;});
  const {call,store,alice}=await gateway(t,async request=>{
    const url=new URL(request.url);
    if(url.pathname.endsWith('/oauth/token')){
      refreshes++;
      const form=new URLSearchParams(await request.text());
      assert.equal(form.get('grant_type'),'refresh_token');
      if(failRefresh)return new Response(null,{status:503});
      assert.equal(form.get('refresh_token'),'first');
      entered();
      await waiting;
      return Response.json({access_token:'access-rotated',refresh_token:'rotated',expires_in:3600});
    }
    assert.equal(request.headers.get('Authorization'),'Bearer access-rotated');
    return Response.json({design:{id:'created',urls:{edit_url:editUrl}}});
  });
  const body={title:'Card',width:1088,height:1720};
  await store.put('credentials:alice',{envelope:encryption.seal('alice',{refresh_token:'first',expiresAt:0})});
  const attempt=opaqueId();
  const session=digest('Bearer '+alice);
  await store.put('claim:'+digest(session+':'+attempt),{
    owner:'alice',session,expires:Date.now()+600000,
    credentials:encryption.seal('alice',{access_token:'reconnected',refresh_token:'new-lineage'})
  });
  const first=call('/designs',{body});
  await Promise.race([started,first.then(r=>assert.fail('First refresh finished early: '+r.status))]);
  try{
    const parallel=await call('/designs',{body});
    assert.equal(parallel.status,429);
    assert.equal(parallel.headers.get('retry-after'),'1');
    assert.deepEqual(await (await call('/oauth/claim',{body:{attempt}})).json(),{connected:false});
  }finally{unblock();}
  assert.equal((await first).status,201);
  assert.equal((await call('/designs',{body})).status,201);
  assert.equal(refreshes,1);
  assert.equal(encryption.open('alice',(await store.get('credentials:alice')).envelope).refresh_token,'rotated');

  failRefresh=true;
  await store.put('credentials:alice',{envelope:encryption.seal('alice',{refresh_token:'rotated',expiresAt:0})});
  assert.equal((await call('/designs',{body})).status,400);
  const retry=await call('/designs',{body});
  assert.deepEqual(await retry.json(),{error:'canva_disconnected'});
  assert.equal(retry.status,409);
  assert.equal((await (await call('/session/status')).json()).connected,false);
  assert.equal(refreshes,2);
  assert.deepEqual(await (await call('/oauth/claim',{body:{attempt}})).json(),{connected:true});
  assert.equal(encryption.open('alice',(await store.get('credentials:alice')).envelope).refresh_token,'new-lineage');
});

test('a lease takeover fences a stale writer and expiry cleanup keeps durable designs',{timeout:20000},async t=>{
  const {db,store}=await gateway(t);
  const other=d1Store(db);
  let unblock,entered;
  const waiting=new Promise(resolve=>{unblock=resolve;});
  const started=new Promise(resolve=>{entered=resolve;});
  const original=store.serial('alice',async()=>{
    entered();
    await waiting;
    await assert.rejects(store.put('design:durable',{owner:'stale'}),/owner_busy/);
  });
  await started;
  try{
    await db.prepare('UPDATE owner_leases SET expires_at=0 WHERE owner=?').bind('alice').run();
    await other.serial('alice',()=>other.put('design:durable',{owner:'alice'}));
  }finally{unblock();}
  await original;
  await store.put('download:expired',{owner:'alice',expires:1000});
  await store.put('oauth:current',{owner:'alice',expires:3000});
  await store.purgeExpired(2000);
  assert.equal(await store.get('download:expired'),null);
  assert.ok(await store.get('oauth:current'));
  assert.deepEqual(await store.get('design:durable'),{owner:'alice'});
});

test('binding throttles IP requests and revoked profiles stay invalid',{timeout:20000},async t=>{
  const {call,auth,alice}=await gateway(t,undefined,{IP_LIMIT:2});
  assert.equal((await call('/session/status')).status,200);
  await auth.revoke(alice);
  assert.equal((await call('/session/status')).status,401);
  const limited=await call('/session/status');
  assert.equal(limited.status,429);
  assert.equal(limited.headers.get('Retry-After'),'60');
});
