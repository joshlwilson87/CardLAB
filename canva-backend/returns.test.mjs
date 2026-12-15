import assert from 'node:assert/strict';
import test from 'node:test';
import {generateKeyPair,exportJWK,createLocalJWKSet,SignJWT} from 'jose';
import {canvaReturns} from './returns.mjs';
import {persistentStore} from './store.mjs';
import {opaqueId} from './security.mjs';

test('signed return is bound to the initiating identity, design, app session and face',async t=>{
  const {publicKey,privateKey}=await generateKeyPair('EdDSA');
  const keys=createLocalJWKSet({keys:[{...await exportJWK(publicKey),kid:'canva'}]});
  const store=persistentStore(':memory:');t.after(()=>store.close());
  let now=Date.now();
  const returns=canvaReturns({
    store,clientId:'app',keys,clock:()=>now,designs:{
      returnContext:async(owner,designId,prepare)=>{
        assert.equal(owner,'alice');
        assert.equal(designId,'card-design');
        return prepare({editUrl:'https://www.canva.com/api/design/signed/edit',
          upstreamId:'canva-design',user:{user_id:'canva-user',team_id:'canva-team'}});
      }
    }
  });
  const attempt=opaqueId();
  const start=await returns.begin('alice','phone','card-design',{projectId:'project',back:true,attempt});
  const target=JSON.parse(Buffer.from(new URL(start.editUrl).searchParams.get('target_state'),'base64url'));
  assert.deepEqual(target,{schema:'v1',return_navigation:{correlation_state:start.id}});
  const status={id:start.id,attempt};
  assert.equal((await returns.status('alice','phone',status)).ready,false);
  const sign=(overrides={},audience='app',expires=Math.floor(now/1000)+60)=>
    new SignJWT({type:'rti',team_id:'canva-team',design_id:'canva-design',
      correlation_state:start.id,...overrides})
      .setProtectedHeader({alg:'EdDSA',kid:'canva'}).setAudience(audience).setSubject(overrides.sub??'canva-user')
      .setJti('return-jwt-id').setExpirationTime(expires).sign(privateKey);
  for(const invalid of [
    await sign({design_id:'other'}),await sign({team_id:'other'}),await sign({sub:'other'}),
    await sign({type:'other'}),await sign({},'other'),await sign({},'app',0)
  ])await assert.rejects(returns.callback(invalid),/return_unavailable/);
  const correct=await sign();
  await assert.rejects(returns.callback(correct.slice(0,correct.lastIndexOf('.')+1)+'x'),/return_unavailable/);
  const claims=await Promise.allSettled([returns.callback(correct),returns.callback(correct)]);
  assert.deepEqual(claims.map(r=>r.status).sort(),['fulfilled','rejected']);
  for(const [owner,session,input] of [
    ['bob','phone',status],['alice','different-phone',status],['alice','phone',{...status,attempt:opaqueId()}]
  ])await assert.rejects(returns.status(owner,session,input),/return_unavailable/);
  assert.deepEqual(await returns.status('alice','phone',status),
    {ready:true,projectId:'project',back:true,designId:'card-design'});
  now=start.expires;
  await assert.rejects(returns.status('alice','phone',status),/return_unavailable/);
});
