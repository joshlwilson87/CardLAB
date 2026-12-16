import test from 'node:test';
import assert from 'node:assert/strict';
import {createServer} from 'node:http';
import {handler} from './http.mjs';
import {sessions,opaqueId} from './security.mjs';
import {persistentStore} from './store.mjs';
test('gateway isolates download tickets and hides upstream URLs',async t=>{
  const store=persistentStore(':memory:');
  const auth=sessions(store),a=await auth.issue('a'),b=await auth.issue('b');
  let now=1000,downloads=0;
  const job=opaqueId();
  const server=createServer(handler({sessions:auth,store,clock:()=>now,oauth:{},designs:{
    async status(owner,id){
      assert.equal(owner,'a');assert.equal(id,job);
      const downloadId=opaqueId();
      await store.put('download:'+downloadId,{owner,url:'https://example.com/private',expires:now+300000});
      return {status:'success',downloadId};
    }
  },download:async url=>{assert.equal(url,'https://example.com/private');downloads++;return Buffer.from('png');}}));
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  t.after(async()=>{await new Promise(resolve=>server.close(resolve));store.close();});
  const call=(path,token)=>fetch('http://127.0.0.1:'+server.address().port+path,{headers:token?{Authorization:'Bearer '+token}:{}});
  assert.equal((await call('/exports/'+job)).status,401);
  const response=await call('/exports/'+job,a);
  assert.equal(response.status,200);
  const result=await response.json();
  assert.deepEqual(Object.keys(result).sort(),['downloadId','status']);
  const path='/downloads/'+result.downloadId;
  assert.equal((await call(path,b)).status,404);
  assert.equal(downloads,0);
  const file=await call(path,a);assert.equal(file.headers.get('content-type'),'image/png');assert.equal(await file.text(),'png');
  now+=300001;assert.equal((await call(path,a)).status,404);assert.equal(downloads,1);
});
