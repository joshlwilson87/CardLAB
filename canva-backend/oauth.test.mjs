import test from 'node:test';
import assert from 'node:assert/strict';
import {oauth} from './oauth.mjs';
import {vault} from './security.mjs';
import {persistentStore} from './store.mjs';
function setup(t){
  const store=persistentStore(':memory:');t.after(()=>store.close());
  let now=1000,calls=0;
  const encryption=vault(Buffer.alloc(32,7));
  const flow=oauth({store,vault:encryption,adapter:{async exchange(code,verifier){
    calls++;assert.equal(code,'code');assert.ok(verifier.length>=43);
    return {access_token:'access',refresh_token:'refresh',expires_in:3600};
  }},clientId:'client',redirectUri:'https://example.com/callback',clock:()=>now,ttl:100});
  return {flow,store,encryption,advance:()=>now+=101,calls:()=>calls};
}
test('OAuth state and exchange are single use and session bound',async t=>{
  const {flow,store,encryption,calls}=setup(t);
  const state=new URL(await flow.begin('owner','session')).searchParams.get('state');
  const ticket=await flow.callback(state,'code');
  await assert.rejects(flow.callback(state,'code'));
  await assert.rejects(flow.complete('other','session',ticket));
  await assert.rejects(flow.complete('owner','other',ticket));
  assert.equal(await store.get('credentials:owner'),null);
  assert.deepEqual(await flow.complete('owner','session',ticket),{connected:true});
  await assert.rejects(flow.complete('owner','session',ticket));
  const saved=await store.get('credentials:owner');
  assert.equal(encryption.open('owner',saved.envelope).refresh_token,'refresh');
  assert.equal(encryption.open('owner',saved.envelope).expiresAt,3601000);
  assert.equal(calls(),1);
});
test('expired authorization and exchange are rejected',async t=>{
  const {flow,advance,calls}=setup(t);
  let state=new URL(await flow.begin('owner','session')).searchParams.get('state');
  advance();await assert.rejects(flow.callback(state,'code'));assert.equal(calls(),0);
  state=new URL(await flow.begin('owner','session')).searchParams.get('state');
  const ticket=await flow.callback(state,'code');
  advance();await assert.rejects(flow.complete('owner','session',ticket));
});
test('browser callback is claimed only by its originating session and retry is idempotent',async t=>{
  const {flow,store}=setup(t);
  const attempt='A'.repeat(43);
  const state=new URL(await flow.begin('owner','session',attempt)).searchParams.get('state');
  assert.deepEqual(await flow.claim('owner','session',attempt),{connected:false});
  assert.equal(await flow.callback(state,'code'),null);
  assert.deepEqual(await flow.claim('owner','different',attempt),{connected:false});
  assert.deepEqual(await flow.claim('other','session',attempt),{connected:false});
  assert.deepEqual(await flow.claim('owner','session',attempt),{connected:true});
  const saved=await store.get('credentials:owner');
  await store.put('credentials:owner',{envelope:'replacement'});
  assert.deepEqual(await flow.claim('owner','session',attempt),{connected:true});
  assert.deepEqual(await store.get('credentials:owner'),{envelope:'replacement'});
  assert.notEqual(saved.envelope,'replacement');
});
