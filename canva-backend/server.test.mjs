import {test} from 'node:test';
import assert from 'node:assert/strict';
import {configuration,service} from './server.mjs';
const env={CARDLAB_VAULT_KEY:'ab'.repeat(32),CANVA_REDIRECT_URI:'https://gateway.example.org/oauth/callback',CANVA_EXPORT_HOSTS:'exports.example.org',CANVA_CLIENT_ID:'test',CANVA_CLIENT_SECRET:'test',CARDLAB_DATABASE:':memory:'};
test('configuration rejects unsafe settings',()=>{
  assert.throws(()=>configuration({...env,CARDLAB_VAULT_KEY:'bad'}));
  assert.throws(()=>configuration({...env,CANVA_REDIRECT_URI:'http://gateway.example.org/oauth/callback'}));
  assert.throws(()=>configuration({...env,CANVA_EXPORT_HOSTS:'*.example.org'}));
  assert.throws(()=>configuration({...env,PORT:'0'}));
});
test('composed server starts and authenticates OAuth initiation',async()=>{
  const {server,auth,store}=service(configuration(env));
  try{
    await new Promise((resolve,reject)=>{server.once('error',reject);server.listen(0,'127.0.0.1',resolve);});
    const base='http://127.0.0.1:'+server.address().port;
    const request=token=>fetch(base+'/oauth/begin',{method:'POST',headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},body:'{}'});
    assert.equal((await request()).status,401);
    const response=await request(await auth.issue('test-owner'));
    assert.equal(response.status,200);
    const {url}=await response.json();
    assert.equal(new URL(url).hostname,'www.canva.com');
    assert.equal(new URL(url).searchParams.get('code_challenge_method'),'S256');
  }finally{
    await new Promise(resolve=>server.close(resolve));store.close();
  }
});
