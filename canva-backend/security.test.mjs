import test from 'node:test';
import assert from 'node:assert/strict';
import {randomBytes} from 'node:crypto';
import {vault,sessions,digest} from './security.mjs';
test('credentials encrypted and bound to owner',()=>{const v=vault(randomBytes(32));const e=v.seal('alice',{refresh:'secret'});assert.ok(!e.includes('secret'));assert.deepEqual(v.open('alice',e),{refresh:'secret'});assert.throws(()=>v.open('bob',e));assert.notEqual(e,v.seal('alice',{refresh:'secret'}));});
test('session expiry and ownership',async()=>{const m=new Map();let now=0;const s=sessions({put:async(k,v)=>m.set(k,v),get:async k=>m.get(k),take:async k=>{const v=m.get(k);m.delete(k);return v;}},{clock:()=>now,ttl:100});const t=await s.issue('alice');assert.ok(m.has('session:'+digest(t)));assert.equal(await s.authenticate('Bearer '+t),'alice');m.set('design:d',{owner:'bob'});await assert.rejects(s.own('alice','design','d'));now=101;assert.equal(await s.authenticate('Bearer '+t),null);await s.revoke(t);assert.equal(m.size,1);});
