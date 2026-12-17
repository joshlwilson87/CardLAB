import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {generateKeyPair,exportJWK,SignJWT} from 'jose';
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
const migration=(await Promise.all(['0001_gateway','0002_public_owners'].map(name=>
  readFile(new URL('../migrations/'+name+'.sql',import.meta.url),'utf8')))).join('\n');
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

async function gateway(t,outboundService,limits={},bindings={}){
  const mf=new Miniflare(convertV4MiniflareOptions({
    modules:true,script:bundle.outputFiles[0].text,
    compatibilityDate:config.compatibility_date,compatibilityFlags:config.compatibility_flags,
    bindings:{
      CANVA_REDIRECT_URI:base+'/oauth/callback',CANVA_CLIENT_ID:'client',
      CANVA_CLIENT_SECRET:'test-only-secret',CARDLAB_VAULT_KEY:vaultKey,
      CANVA_EXPORT_HOSTS:'png.example.org',CANVA_BRAND_TEMPLATES:'true',...bindings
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

test('production configuration disables enrollment and keeps the private OAuth path',async t=>{
  assert.equal(config.vars.CANVA_PUBLIC_ENROLLMENT,'false');
  const {call}=await gateway(t);
  assert.deepEqual(await (await call('/enrollment/status',{token:null})).json(),{enabled:false});
  assert.equal((await call('/enrollment/begin',{token:null,body:{challenge:digest(opaqueId())}})).status,401);
  assert.equal((await call('/enrollment/claim',{token:null,body:{id:opaqueId(),proof:opaqueId()}})).status,401);
  assert.equal((await call('/oauth/begin',{body:{attempt:opaqueId()}})).status,200);
  assert.equal((await call('/account/delete',{body:{confirmed:true}})).status,404);
});

test('public enrollment authenticates Canva user and team and isolates devices and designs',async t=>{
  let revoked,probe=0;
  const {call,store}=await gateway(t,async request=>{
    const url=new URL(request.url);
    if(url.origin==='https://png.example.org')return pngBytes(1024);
    if(url.pathname.endsWith('/oauth/token')){
      const body=new URLSearchParams(await request.text());
      const code=body.get('code');
      assert.equal(body.get('grant_type'),'authorization_code');
      assert.match(body.get('code_verifier'),/^[A-Za-z0-9_-]{64}$/);
      return Response.json({access_token:code,refresh_token:'refresh-'+code,expires_in:3600});
    }
    if(url.pathname.endsWith('/oauth/revoke')){
      revoked=new URLSearchParams(await request.text()).get('token');
      return new Response(null,{status:204});
    }
    const token=request.headers.get('authorization').slice(7);
    if(url.pathname.endsWith('/users/me')){
      const [user_id,team_id]=token.split('-');
      return Response.json({team_user:{user_id,team_id}});
    }
    if(url.pathname.endsWith('/brand-templates')){
      probe++;
      return Response.json({code:'insufficient_permissions'},{status:403});
    }
    if(url.pathname.endsWith('/designs')){
      return Response.json({design:{id:'upstream-'+token,urls:{edit_url:editUrl}}});
    }
    if(url.pathname.includes('/designs/upstream-') && request.method==='GET'){
      return Response.json({design:{urls:{edit_url:editUrl}}});
    }
    if(url.pathname.endsWith('/exports'))return Response.json({job:{id:'export-'+token}});
    if(url.pathname.includes('/exports/export-')){
      return Response.json({job:{status:'success',urls:['https://png.example.org/private']}});
    }
    assert.fail('Unexpected Canva request '+url.pathname);
  },{ENROLL_LIMIT:10},{CANVA_PUBLIC_ENROLLMENT:'true'});

  async function begin(templates=false){
    const proof=opaqueId();
    const response=await call('/enrollment/begin',{token:null,body:{challenge:digest(proof),templates}});
    assert.equal(response.status,201);
    const {id,url}=await response.json();
    const href=new URL(url);
    assert.equal(href.searchParams.get('code_challenge_method'),'S256');
    const scopes=href.searchParams.get('scope');
    assert.equal(scopes.includes('brandtemplate:meta:read'),templates);
    assert.equal(scopes.includes('asset:write'),templates);
    return {id,proof,state:href.searchParams.get('state')};
  }

  const browser=(pending,code)=>call('/oauth/callback?state='+pending.state+'&code='+code,{token:null});
  const claim=(pending,proof=pending.proof)=>call('/enrollment/claim',{token:null,body:{id:pending.id,proof}});
  async function enroll(code,templates=false){
    const pending=await begin(templates);
    const before=await claim(pending);
    assert.deepEqual(await before.json(),{connected:false});
    assert.equal((await call('/session/status',{token:pending.proof})).status,401);
    const response=await browser(pending,code);
    assert.equal(response.status,200);
    assert.match(await response.text(),/Open CardLAB/);
    assert.equal((await browser(pending,code)).status,400);
    assert.equal((await claim(pending,opaqueId())).status,404);
    assert.deepEqual(await (await claim(pending)).json(),{connected:true});
    assert.deepEqual(await (await claim(pending)).json(),{connected:true});
    return pending;
  }

  assert.deepEqual(await (await call('/enrollment/status',{token:null})).json(),{enabled:true});
  const phone=await enroll('user1-team1',true);
  assert.equal(probe,1);
  const basic=await (await call('/session/status',{token:phone.proof})).json();
  assert.equal(basic.public,true);
  assert.equal(basic.templates,false);
  assert.equal((await call('/templates',{token:phone.proof})).status,403);
  assert.equal(probe,1);
  assert.equal((await call('/oauth/begin',{token:phone.proof,body:{}})).status,403);
  const create=await call('/designs',{token:phone.proof,body:{title:'A',width:1088,height:1720}});
  assert.equal(create.status,201);
  const {id:design}=await create.json();
  const savedSession=await store.get('session:'+digest(phone.proof));
  const {owner}=savedSession;
  assert.equal(savedSession.renewUntil-savedSession.createdAt,30*86400000);
  assert.equal(savedSession.expires-savedSession.createdAt,86400000);
  assert.match(owner,/^public:[a-f0-9]{64}$/);
  assert.ok(!(await store.get('credentials:'+owner)).envelope.includes('user1-team1'));
  const foreign=await enroll('user1-team2');
  const unrelated=await enroll('user2-team1');
  for(const pending of [foreign,unrelated]){
    assert.equal((await call('/designs/'+design+'/editor',{token:pending.proof})).status,404);
    assert.equal((await call('/designs/'+design+'/exports',{token:pending.proof,body:{format:'png'}})).status,404);
  }
  const {jobId}=await (await call('/designs/'+design+'/exports',{token:phone.proof,body:{format:'png'}})).json();
  assert.equal((await call('/exports/'+jobId,{token:foreign.proof})).status,404);
  const {downloadId}=await (await call('/exports/'+jobId,{token:phone.proof})).json();
  assert.equal((await call('/downloads/'+downloadId,{token:foreign.proof})).status,404);
  assert.equal((await (await call('/downloads/'+downloadId,{token:phone.proof})).arrayBuffer()).byteLength,1024);
  const second=await enroll('user1-team1');
  assert.equal((await call('/designs/'+design+'/editor',{token:second.proof})).status,200);
  const {devices}=await (await call('/account/devices',{token:phone.proof})).json();
  assert.equal(devices.length,2);
  assert.equal(devices.filter(device=>device.current).length,1);
  const secondId=devices.find(device=>!device.current).id;
  assert.equal((await call('/account/devices/revoke',{token:foreign.proof,body:{id:secondId}})).status,404);
  assert.equal((await call('/account/devices/revoke',{token:phone.proof,body:{id:secondId}})).status,200);
  assert.equal((await call('/session/status',{token:second.proof})).status,401);
  assert.deepEqual(await (await claim(second)).json(),{connected:false});

  const stale=await begin();
  assert.equal((await call('/account/delete',{token:phone.proof,body:{}})).status,400);
  assert.deepEqual(await (await call('/account/delete',{token:phone.proof,body:{confirmed:true}})).json(),
    {deleted:true,canvaRevoked:true});
  assert.equal(revoked,'refresh-user1-team1');
  assert.equal(await store.get('design:'+design),null);
  assert.equal(await store.get('credentials:'+owner),null);
  assert.equal(await store.get('download:'+downloadId),null);
  assert.equal((await call('/session/status',{token:phone.proof})).status,401);
  assert.equal((await call('/session/status',{token:foreign.proof})).status,200);
  assert.equal((await browser(stale,'user1-team1')).status,404);
});

test('Worker verifies a signed Canva return and checks the initiating session and face',async t=>{
  const {publicKey,privateKey}=await generateKeyPair('EdDSA');
  const jwk={...await exportJWK(publicKey),kid:'canva'};
  const {call,store,aliceOther}=await gateway(t,async request=>{
    if(request.url.endsWith('/connect/keys'))return Response.json({keys:[jwk]});
    if(request.url.endsWith('/users/me'))return Response.json({team_user:{user_id:'user',team_id:'team'}});
    if(request.url.endsWith('/designs/upstream'))return Response.json({design:{urls:{edit_url:editUrl}}});
    assert.fail('Unexpected Canva request');
  },{},{CANVA_RETURN_NAVIGATION:'true'});
  const design=opaqueId(),attempt=opaqueId();
  await store.put('design:'+design,{owner:'alice',upstreamId:'upstream'});
  await store.put('credentials:alice',{envelope:encryption.seal('alice',{access_token:'access',expiresAt:Date.now()+3600000})});
  const started=await call('/designs/'+design+'/return',{body:{projectId:'project',back:true,attempt}});
  assert.equal(started.status,201);
  const {id}=await started.json();
  const token=await new SignJWT({type:'rti',correlation_state:id,design_id:'upstream',team_id:'team'})
    .setProtectedHeader({alg:'EdDSA',kid:'canva'}).setAudience('client').setSubject('user')
    .setJti(opaqueId()).setExpirationTime('1m').sign(privateKey);
  assert.equal((await call('/canva/return?correlation_jwt='+token,{token:null})).status,200);
  assert.equal((await call('/canva/return?correlation_jwt='+token,{token:null})).status,404);
  assert.equal((await call('/returns/status',{token:aliceOther,body:{id,attempt}})).status,404);
  assert.deepEqual(await (await call('/returns/status',{body:{id,attempt}})).json(),
    {ready:true,projectId:'project',back:true,designId:design});
});

test('shared metadata uses authenticated family sessions and a single D1 cache across devices',{timeout:20000},async t=>{
  let searches=0,details=0,entered,release;
  const started=new Promise(resolve=>{entered=resolve;});
  const waiting=new Promise(resolve=>{release=resolve;});
  const id='abcdefghijk';
  const video={id,snippet:{title:'Song',channelTitle:'Artist'},contentDetails:{duration:'PT3M'},status:{privacyStatus:'public',uploadStatus:'processed'}};
  const {call,aliceOther,bob,auth,alice}=await gateway(t,async request=>{
    const url=new URL(request.url);
    assert.equal(url.origin,'https://www.googleapis.com');
    assert.equal(request.headers.get('X-Goog-Api-Key'),'test-metadata-key');
    assert.equal(url.searchParams.has('key'),false);
    if(url.pathname.endsWith('/search')){
      searches++;entered();await waiting;
      return Response.json({items:[{id:{videoId:id}}]});
    }
    assert.ok(url.pathname.endsWith('/videos'));
    details++;
    return Response.json({items:[video]});
  },{},{YOUTUBE_API_KEY:'test-metadata-key',YOUTUBE_ALLOWED_OWNERS:'alice'});
  const status='/metadata/youtube/status',search='/metadata/youtube/search',body={query:'Song Artist'};
  assert.equal((await call(status,{token:null})).status,401);
  assert.equal((await call(status,{token:bob})).status,403);
  assert.deepEqual(await (await call(status)).json(),{enabled:true});
  assert.deepEqual(await (await call(status,{token:aliceOther})).json(),{enabled:true});
  const first=call(search,{body});
  await Promise.race([started,first.then(r=>assert.fail('Search completed early: '+r.status))]);
  try{
    const parallel=await call(search,{token:aliceOther,body});
    assert.equal(parallel.status,429);
    assert.equal(parallel.headers.get('retry-after'),'1');
  }finally{release();}
  assert.deepEqual(await (await first).json(),{items:[video]});
  assert.deepEqual(await (await call(search,{token:aliceOther,body})).json(),{items:[video]});
  assert.equal(searches,1);
  assert.equal(details,1);
  await auth.revoke(alice);
  assert.equal((await call(status)).status,401);
});
