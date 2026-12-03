import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtempSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {persistentStore} from './store.mjs';
import {sessions} from './security.mjs';

test('records and sessions survive reopening; take is single use',async()=>{
  const dir=mkdtempSync(join(tmpdir(),'cardlab-'));
  const file=join(dir,'gateway.sqlite');
  let store=persistentStore(file);
  try {
    const token=await sessions(store).issue('owner');
    await store.put('state',{owner:'owner'});
    store.close();
    store=persistentStore(file);
    assert.equal(await sessions(store).authenticate('Bearer '+token),'owner');
    const second=persistentStore(file);
    try {
      const values=await Promise.all([store.take('state'),second.take('state')]);
      assert.equal(values.filter(Boolean).length,1);
      assert.equal(await second.get('state'),null);
    } finally {second.close();}
    await sessions(store).revoke(token);
    assert.equal(await sessions(store).authenticate('Bearer '+token),null);
  } finally {store.close();rmSync(dir,{recursive:true,force:true});}
});
test('put replaces existing record',async()=>{
  const store=persistentStore(':memory:');
  try {
    await store.put('key',{value:1});
    await store.put('key',{value:2});
    assert.deepEqual(await store.get('key'),{value:2});
    assert.equal(await store.take('missing'),null);
  } finally {store.close();}
});

import {test as cleanupTest} from 'node:test';
import cleanupAssert from 'node:assert/strict';
import {persistentStore as cleanupStore} from './store.mjs';
cleanupTest('purge removes expired temporary records only',async()=>{
 const store=cleanupStore(':memory:');
 try{
 for(const kind of ['session','oauth','exchange','download','design','credentials'])await store.put(kind+':old',{expires:100});
 await store.put('session:new',{expires:300});
 cleanupAssert.equal(await store.purgeExpired(200),4);
 cleanupAssert.equal(await store.get('oauth:old'),null);
 cleanupAssert.ok(await store.get('session:new'));
 cleanupAssert.ok(await store.get('design:old'));
 cleanupAssert.ok(await store.get('credentials:old'));
 }finally{store.close();}
});
