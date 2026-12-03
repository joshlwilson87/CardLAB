import {test} from 'node:test';
import assert from 'node:assert/strict';
import {ownerLock} from './locks.mjs';
import {oauth} from './oauth.mjs';
import {designs} from './designs.mjs';
import {vault} from './security.mjs';
import {persistentStore} from './store.mjs';
test('reauthorization persists after in-flight refresh',async()=>{
 const store=persistentStore(':memory:'), encryption=vault(Buffer.alloc(32,1)), serial=ownerLock();
 let release,entered;
 const gate=new Promise(r=>release=r),started=new Promise(r=>entered=r);
 const adapter={
  async exchange(){return {access_token:'new',refresh_token:'new-refresh',expires_in:3600};},
  async refresh(){entered();await gate;return {access_token:'old-rotated',refresh_token:'old-refresh',expires_in:3600};},
  async create(){return {id:'remote',editUrl:'https://www.canva.com/design/remote/edit'};}
 };
 try{
  await store.put('credentials:owner',{envelope:encryption.seal('owner',{refresh_token:'old',expiresAt:0})});
  const flow=oauth({store,vault:encryption,adapter,serial,clientId:'test',redirectUri:'https://example.org/callback'});
  const state=new URL(await flow.begin('owner','session')).searchParams.get('state');
  const ticket=await flow.callback(state,'code');
  const service=designs({store,vault:encryption,adapter,serial});
  const creating=service.create('owner',{title:'test',width:100,height:100});
  await started;
  const completing=flow.complete('owner','session',ticket);
  release();
  await Promise.all([creating,completing]);
  assert.equal(encryption.open('owner',(await store.get('credentials:owner')).envelope).refresh_token,'new-refresh');
 }finally{store.close();}
});
test('failure does not block subsequent operations',async()=>{
 const serial=ownerLock();
 await assert.rejects(serial('owner',()=>{throw Error('failed');}));
 assert.equal(await serial('owner',()=>42),42);
});
