import test from 'node:test';
import assert from 'node:assert/strict';
import {randomBytes} from 'node:crypto';
import {vault,sessions,digest} from './security.mjs';
test('credentials encrypted and bound to owner',()=>{const v=vault(randomBytes(32));const e=v.seal('alice',{refresh:'secret'});assert.ok(!e.includes('secret'));assert.deepEqual(v.open('alice',e),{refresh:'secret'});assert.throws(()=>v.open('bob',e));assert.notEqual(e,v.seal('alice',{refresh:'secret'}));});
test('session expiry and ownership',async()=>{const m=new Map();let now=0;const s=sessions({put:async(k,v)=>m.set(k,v),get:async k=>m.get(k),take:async k=>{const v=m.get(k);m.delete(k);return v;}},{clock:()=>now,ttl:100});const t=await s.issue('alice');assert.ok(m.has('session:'+digest(t)));assert.equal(await s.authenticate('Bearer '+t),'alice');m.set('design:d',{owner:'bob'});await assert.rejects(s.own('alice','design','d'));now=101;assert.equal(await s.authenticate('Bearer '+t),null);await s.revoke(t);assert.equal(m.size,1);});

test('profile sessions extend only while active and stay revocable',async t=>{
  const {persistentStore}=await import('./store.mjs');
  const store=persistentStore(':memory:');
  t.after(()=>store.close());
  let now=100;
  const auth=sessions(store,{clock:()=>now,ttl:1000});
  const token=await auth.issue('owner',{renewable:true});
  const header='Bearer '+token;
  const fixed='Bearer '+await auth.issue('owner');
  now=800;
  assert.deepEqual(await auth.maintain(header),{expires:1800});
  assert.deepEqual(await auth.maintain(fixed),{expires:1100});
  now=1100;
  assert.equal(await auth.maintain(fixed),null);
  await auth.revoke(token);
  assert.equal(await auth.maintain(header),null);
});

test('privately provisioned devices renew independently and expire when idle', async t=>{
  const {persistentStore}=await import('./store.mjs');
  const store=persistentStore(':memory:');
  t.after(()=>store.close());
  let now=0;
  const auth=sessions(store,{clock:()=>now});
  for(const token of ['phone-one','phone-two']){
    await store.put('session:'+digest(token.repeat(6).slice(0,43)),{owner:'family',expires:30,window:30,privateDevice:true});
  }
  const first='phone-one'.repeat(6).slice(0,43);
  const second='phone-two'.repeat(6).slice(0,43);
  now=20;
  assert.deepEqual(await auth.maintain('Bearer '+first),{expires:50});
  now=31;
  assert.equal(await auth.authenticate('Bearer '+second),null);
  assert.equal(await auth.authenticate('Bearer '+first),'family');
  await auth.revoke(first);
  assert.equal(await auth.maintain('Bearer '+first),null);
});
