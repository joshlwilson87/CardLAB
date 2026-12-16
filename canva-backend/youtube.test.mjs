import {test} from 'node:test';
import assert from 'node:assert/strict';
import {youtubeMetadata,normalizeQuery} from './youtube.mjs';
const id='abcdefghijk';
const response=(items)=>Response.json({items});
test('normalizes and bounds queries',()=>{
  assert.equal(normalizeQuery('  Song   Artist '),'Song Artist');
  for(const q of ['',null,'x'.repeat(201),'a\x00b'])assert.throws(()=>normalizeQuery(q),{code:'invalid_query'});
});
test('uses fixed official endpoints and filters nonpublic videos',async()=>{
  const calls=[];
  const service=youtubeMetadata({key:'secret',fetcher:async(url,options)=>{
    calls.push(url);
    assert.equal(url.origin,'https://www.googleapis.com');
    assert.equal(options.headers['X-Goog-Api-Key'],'secret');
    assert.equal(options.redirect,'error');
    assert.equal(url.searchParams.has('key'),false);
    if(calls.length===1)return response([{id:{videoId:id}},{id:{videoId:id}},{id:{videoId:'bad'}}]);
    assert.equal(url.searchParams.get('id'),id);
    return response([{id,status:{privacyStatus:'public',uploadStatus:'processed'}},{id,status:{privacyStatus:'private',uploadStatus:'processed'}},{id:'12345678901',status:{privacyStatus:'public',uploadStatus:'processed'}}]);
  }});
  assert.equal((await service.search('Song & Artist')).items.length,1);
  assert.equal(calls[0].searchParams.get('q'),'Song & Artist');
  assert.equal(calls[0].pathname,'/youtube/v3/search');
  assert.equal(calls[1].pathname,'/youtube/v3/videos');
});
test('empty search avoids detail request',async()=>{
  let calls=0;
  const service=youtubeMetadata({key:'secret',fetcher:async()=>{calls++;return response([]);}});
  assert.deepEqual(await service.search('song'),{items:[]});
  assert.equal(calls,1);
});
test('quota and unavailable errors are distinct and sanitized',async()=>{
  for(const [fetcher,code] of [
    [async()=>Response.json({error:{errors:[{reason:'quotaExceeded'}]}},{status:403}),'metadata_quota'],
    [async()=>new Response('bad',{status:502}),'metadata_unavailable'],
    [async()=>{throw Error('secret');},'metadata_unavailable'],
    [async()=>new Response('x'.repeat(256001)),'metadata_unavailable']
  ])await assert.rejects(youtubeMetadata({key:'secret',fetcher}).search('song'),{code});
  await assert.rejects(youtubeMetadata({key:''}).search('song'),{code:'metadata_not_configured'});
});
