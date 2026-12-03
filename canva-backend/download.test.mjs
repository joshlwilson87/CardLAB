import test from 'node:test';
import assert from 'node:assert/strict';
import {pngDownloader} from './download.mjs';
function header(width=100,height=100){
  const b=Buffer.alloc(33);Buffer.from([137,80,78,71,13,10,26,10]).copy(b);
  b.writeUInt32BE(13,8);b.write('IHDR',12);b.writeUInt32BE(width,16);b.writeUInt32BE(height,20);return b;
}
test('only approved HTTPS hosts are contacted',async()=>{
  let calls=0;
  const download=pngDownloader({hosts:['exports.example.com'],fetcher:async(url,options)=>{
    calls++;assert.equal(options.redirect,'error');return new Response(header(),{headers:{'content-type':'image/png'}});
  }});
  for(const url of ['http://exports.example.com/a','https://exports.example.com.evil.test/a','https://user@exports.example.com/a','https://exports.example.com:444/a'])await assert.rejects(download(url));
  assert.equal(calls,0);
  assert.deepEqual(await download('https://exports.example.com/a'),header());
});
test('rejects oversized, malformed and mislabeled images',async()=>{
  for(const [bytes,type] of [[header(9000,1),'image/png'],[header(6000,6000),'image/png'],[Buffer.alloc(33),'image/png'],[Buffer.alloc(65),'image/png'],[header(),'text/html']]){
    const download=pngDownloader({hosts:['exports.example.com'],maxBytes:64,fetcher:async()=>new Response(bytes,{headers:{'content-type':type}})});
    await assert.rejects(download('https://exports.example.com/a'));
  }
});
