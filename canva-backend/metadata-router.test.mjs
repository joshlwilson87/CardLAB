import {test} from 'node:test';
import assert from 'node:assert/strict';
import {router} from './router.mjs';
import {MetadataError} from './youtube.mjs';
function fixture(options={}){
  let calls=0;
  const handle=router({
    sessions:{authenticate:async token=>token==='Bearer family'?'family':token==='Bearer stranger'?'stranger':null,maintain:async()=>({expires:Date.now()+3600000})},
    metadataAllowed:owner=>owner==='family',
    metadata:{search:async query=>{calls++;if(query==='quota')throw new MetadataError(429,'metadata_quota');return {items:[{id:query}]};}},
    ...options
  });
  return {calls:()=>calls,request:(path='status',token='family',body)=>handle(new Request('https://gateway.example/metadata/youtube/'+path,{
    method:body===undefined?'GET':'POST',
    headers:{authorization:'Bearer '+token,'content-type':'application/json'},
    ...(body===undefined?{}:{body:JSON.stringify(body)})
  }))};
}
test('metadata denies unauthenticated and unapproved owners before search',async()=>{
  const f=fixture();
  assert.equal((await f.request('search','invalid',{query:'song'})).status,401);
  assert.equal((await f.request('search','stranger',{query:'song',owner:'family'})).status,403);
  assert.equal(f.calls(),0);
});
test('disabled metadata and owner rate limit fail closed',async()=>{
  assert.equal((await fixture({metadata:null}).request()).status,403);
  assert.equal((await fixture({ownerLimit:async()=>false}).request()).status,429);
});
test('authorized metadata status and search are private and usable',async()=>{
  const f=fixture(),status=await f.request();
  assert.deepEqual(await status.json(),{enabled:true});
  assert.equal(status.headers.get('cache-control'),'no-store');
  const result=await f.request('search','family',{query:'song'});
  assert.equal(result.status,200);
  assert.deepEqual(await result.json(),{items:[{id:'song'}]});
  assert.equal(f.calls(),1);
});
test('quota errors include retry guidance and unknown paths fail',async()=>{
  const f=fixture(),result=await f.request('search','family',{query:'quota'});
  assert.equal(result.status,429);
  assert.equal(result.headers.get('retry-after'),'900');
  assert.deepEqual(await result.json(),{error:'metadata_quota'});
  assert.equal((await f.request('unknown')).status,404);
});

test('expired session during maintenance cannot search',async()=>{
  const f=fixture({sessions:{authenticate:async()=> 'family',maintain:async()=>null}});
  assert.equal((await f.request('search','family',{query:'song'})).status,401);
  assert.equal(f.calls(),0);
});
