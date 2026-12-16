import {test} from 'node:test';
import assert from 'node:assert/strict';
import {sharedMetadata} from './metadata-cache.mjs';
import {MetadataError} from './youtube.mjs';
function fixture({maxSearches=80,search}={}){
  const records=new Map();let now=100000000,calls=0,tail=Promise.resolve();
  const store={get:async k=>records.get(k),put:async(k,v)=>records.set(k,v),
    serial:(_key,action)=>{const result=tail.then(action);tail=result.catch(()=>{});return result;}};
  const upstream={search:async q=>{calls++;return search?search(q):{items:[{id:q}]};}};
  const make=()=>sharedMetadata({store,upstream,clock:()=>now,maxSearches});
  return {make,advance:ms=>now+=ms,calls:()=>calls};
}
test('two clients share cache and simultaneous identical requests',async()=>{
  const f=fixture(),a=f.make(),b=f.make();
  await Promise.all([a.search('Song Artist'),b.search('Song Artist')]);
  await b.search(' song   artist ');
  assert.equal(f.calls(),1);
  f.advance(3600001);await a.search('Song Artist');assert.equal(f.calls(),2);
});
test('empty results expire after five minutes',async()=>{
  const f=fixture({search:()=>({items:[]})}),a=f.make();
  await a.search('song');f.advance(299999);await a.search('song');
  assert.equal(f.calls(),1);f.advance(2);await a.search('song');assert.equal(f.calls(),2);
});
test('rolling budget blocks uncached searches but allows cache hits',async()=>{
  const f=fixture({maxSearches:1}),a=f.make();
  await a.search('one');await assert.rejects(a.search('two'),{code:'metadata_quota'});
  await a.search('one');assert.equal(f.calls(),1);
  f.advance(86400001);await a.search('two');assert.equal(f.calls(),2);
});
test('upstream quota cooldown and failed request reservation',async()=>{
  const f=fixture({maxSearches:2,search:()=>{throw new MetadataError(429,'metadata_quota');}}),a=f.make();
  await assert.rejects(a.search('one'),{code:'metadata_quota'});
  await assert.rejects(a.search('two'),{code:'metadata_quota'});assert.equal(f.calls(),1);
  f.advance(900001);await assert.rejects(a.search('two'),{code:'metadata_quota'});assert.equal(f.calls(),2);
  f.advance(900001);await assert.rejects(a.search('three'),{code:'metadata_quota'});assert.equal(f.calls(),2);
});
