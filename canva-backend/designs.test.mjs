import test from 'node:test';
import assert from 'node:assert/strict';
import {designs} from './designs.mjs';
import {vault} from './security.mjs';
import {persistentStore} from './store.mjs';
test('designs and jobs are owner scoped; concurrent requests refresh once',async t=>{
  const store=persistentStore(':memory:');t.after(()=>store.close());
  const encryption=vault(Buffer.alloc(32,5));
  await store.put('credentials:a',{envelope:encryption.seal('a',{refresh_token:'old'})});
  let refreshes=0,creates=0;
  const service=designs({store,vault:encryption,clock:()=>1000,adapter:{
    async refresh(token){assert.equal(token,'old');refreshes++;return {access_token:'new',refresh_token:'rotated',expires_in:3600};},
    async create(token){assert.equal(token,'new');return {id:'upstream'+(++creates),editUrl:'https://www.canva.com/design/test/edit'};},
    async export(token,id){assert.equal(id,'upstream1');return 'job';},
    async status(){return {status:'success',urls:['https://example.com/export.png']};}
  }});
  const [a,b]=await Promise.all([service.create('a',{}),service.create('a',{})]);
  assert.notEqual(a.id,b.id);assert.equal(refreshes,1);
  await assert.rejects(service.export('b',a.id),/Resource not found/);
  const job=await service.export('a',a.id);
  await assert.rejects(service.status('b',job.jobId),/Resource not found/);
  assert.equal((await service.status('a',job.jobId)).status,'success');
  assert.equal(encryption.open('a',(await store.get('credentials:a')).envelope).refresh_token,'rotated');
});
