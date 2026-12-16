import test from 'node:test';
import assert from 'node:assert/strict';
import {createServer} from 'node:http';
import {once} from 'node:events';
import {adapter,authorizationUrl} from './canva.mjs';
import {designs} from './designs.mjs';
import {handler} from './http.mjs';
import {persistentStore} from './store.mjs';
import {vault} from './security.mjs';

const input={
  title:'Studio cover · rear',playlistTitle:'Bedtime stories',
  templateId:'template/1',width:1088,height:1720
};
const editUrl='https://www.canva.com/design/generated/edit';
const cover=Buffer.from([0xff,0xd8,0xff,0xd9]);

async function gateway(t,fetcher,enabled=true){
  const store=persistentStore(':memory:');
  const encryption=vault(Buffer.alloc(32,5));
  for(const owner of ['alice','bob']){
    await store.put('credentials:'+owner,{envelope:encryption.seal(owner,{
      access_token:'canva-'+owner,expiresAt:Date.now()+3600000
    })});
  }
  const api=adapter({clientId:'test',clientSecret:'secret',redirectUri:'https://example.com/oauth/callback',fetcher});
  const server=createServer(handler({
    sessions:{authenticate:async header=>/^Bearer (alice|bob|disconnected)$/.exec(header)?.[1]},
    designs:designs({store,vault:encryption,adapter:api,brandTemplates:enabled}),
    store
  }));
  server.listen(0,'127.0.0.1');
  await once(server,'listening');
  t.after(async()=>{await new Promise(resolve=>server.close(resolve));store.close();});
  return async function call(path,body,owner='alice'){
    const response=await fetch('http://127.0.0.1:'+server.address().port+path,{
      method:body===undefined?'GET':'POST',
      headers:{Authorization:'Bearer '+owner,'Content-Type':'application/json'},
      body:body===undefined?undefined:JSON.stringify(body)
    });
    return {status:response.status,body:await response.json()};
  };
}

test('OAuth template scopes are opt-in',()=>{
  const args={clientId:'test',redirectUri:'https://example.com/oauth/callback',state:'state',challenge:'challenge'};
  const scopes=options=>new URL(authorizationUrl({...args,...options})).searchParams.get('scope').split(' ');
  assert(!scopes({}).some(scope=>scope.startsWith('brandtemplate:')));
  assert.deepEqual(scopes({brandTemplates:true}).slice(-2),['brandtemplate:meta:read','brandtemplate:content:read']);
});

test('search, cover upload, autofill, editor refresh and PNG export share one owner-scoped gateway',async t=>{
  let uploadPolls=0,autofillPolls=0,creates=0;
  const call=await gateway(t,async (url,options)=>{
    assert.equal(options.headers.Authorization,'Bearer canva-alice');
    assert.equal(url.origin,'https://api.canva.com');
    const path=url.pathname.slice('/rest/v1'.length);
    if(path==='/brand-templates'){
      assert.equal(url.searchParams.get('query'),'sleep & stories');
      assert.equal(url.searchParams.get('continuation'),'page+2');
      return Response.json({items:[{id:input.templateId,title:'Bedtime',view_url:'https://example.com'}],continuation:'page+3'});
    }
    if(path==='/brand-templates/template%2F1/dataset'){
      return Response.json({dataset:{playlist_title:{type:'text'},playlist_cover:{type:'image'}}});
    }
    if(path==='/asset-uploads'){
      assert.equal(options.method,'POST');
      assert.equal(options.headers['Content-Type'],'application/octet-stream');
      assert.equal(Buffer.from(JSON.parse(options.headers['Asset-Upload-Metadata']).name_base64,'base64').toString(),'CardLAB playlist cover.jpg');
      assert.deepEqual(options.body,cover);
      return Response.json({job:{id:'upload/1',status:'in_progress'}});
    }
    if(path==='/asset-uploads/upload%2F1'){
      return Response.json({job:++uploadPolls===1?{status:'in_progress'}:{status:'success',asset:{id:'a1'}}});
    }
    if(path==='/autofills'){
      creates++;
      assert.deepEqual(JSON.parse(options.body),{
        type:'create_from_brand_template',brand_template_id:input.templateId,title:input.title,
        data:{playlist_title:{type:'text',text:input.playlistTitle},playlist_cover:{type:'image',asset_id:'a1'}}
      });
      return Response.json({job:{id:'af/1',status:'in_progress'}});
    }
    if(path==='/autofills/af%2F1'){
      return Response.json({job:++autofillPolls===1?{status:'in_progress'}:{
        status:'success',result:{type:'create_design',design:{id:'generated',urls:{edit_url:editUrl},page_count:1}}
      }});
    }
    if(path==='/designs/generated')return Response.json({design:{urls:{edit_url:editUrl+'?fresh=1'}}});
    if(path==='/exports'){
      assert.deepEqual(JSON.parse(options.body),{design_id:'generated',format:{type:'png'}});
      return Response.json({job:{id:'exp1'}});
    }
    if(path==='/exports/exp1')return Response.json({job:{status:'success',urls:['https://example.com/export.png']}});
    assert.fail('Unexpected Canva request '+path);
  });
  assert.deepEqual(await call('/templates?query=sleep+%26+stories&continuation=page%2B2'),{
    status:200,body:{items:[{id:input.templateId,title:'Bedtime'}],continuation:'page+3'}
  });
  assert.deepEqual((await call('/templates/fields?id=template%2F1')).body,{coverField:true});
  const started=await call('/autofills',{...input,cover:cover.toString('base64')});
  assert.equal(started.status,202);
  const {jobId}=started.body;
  assert.match(jobId,/^[A-Za-z0-9_-]{43}$/);
  assert.equal((await call('/autofills/'+jobId,undefined,'bob')).status,404);
  for(let i=0;i<3;i++)assert.deepEqual((await call('/autofills/'+jobId)).body,{status:'in_progress'});
  const completed={status:'success',design:{id:jobId,editUrl}};
  const polls=await Promise.all([call('/autofills/'+jobId),call('/autofills/'+jobId)]);
  for(const poll of polls)assert.deepEqual(poll.body,completed);
  assert.equal(creates,1);
  assert.equal((await call('/designs/'+jobId+'/editor',undefined,'bob')).status,404);
  assert.deepEqual((await call('/designs/'+jobId+'/editor')).body,{editUrl:editUrl+'?fresh=1'});
  const exported=await call('/designs/'+jobId+'/exports',{format:'png'});
  assert.equal(exported.status,202);
  const result=(await call('/exports/'+exported.body.jobId)).body;
  assert.equal(result.status,'success');
  assert.match(result.downloadId,/^[A-Za-z0-9_-]{43}$/);
  assert.equal(result.upstreamUrl,undefined);
});

test('title-only autofill and incompatible template layouts',async t=>{
  let fields={playlist_title:{type:'image'}};
  let pageCount=2;
  const call=await gateway(t,async (url,options)=>{
    if(url.pathname.endsWith('/dataset'))return Response.json({dataset:fields});
    if(url.pathname.endsWith('/autofills')){
      assert.deepEqual(JSON.parse(options.body).data,{playlist_title:{type:'text',text:'Bedtime stories'}});
      return Response.json({job:{id:'added'}});
    }
    if(url.pathname.endsWith('/autofills/added'))return Response.json({job:{status:'success',
      result:{type:'create_design',design:{id:'generated',urls:{edit_url:editUrl},page_count:pageCount}}
    }});
    if(url.pathname.endsWith('/exports'))return Response.json({job:{id:'exported'}});
    if(url.pathname.endsWith('/exports/exported'))return Response.json({job:{
      status:'success',urls:['https://example.com/first.png','https://example.com/second.png']
    }});
    assert.fail('Unexpected Canva request '+url.pathname);
  });
  assert.deepEqual(await call('/autofills',input),{status:422,body:{error:'incompatible_template'}});
  fields={playlist_title:{type:'text'},playlist_cover:{type:'image'}};
  assert.deepEqual(await call('/autofills',{...input,cover:'bm90LWEtanBlZw=='}),{status:400,body:{error:'invalid_cover'}});
  fields={playlist_title:{type:'text'}};
  assert.deepEqual((await call('/templates/fields?id=template%2F1')).body,{coverField:false});
  assert.deepEqual(await call('/autofills',{...input,cover:cover.toString('base64')}),{status:422,body:{error:'incompatible_template'}});
  const {jobId}=(await call('/autofills',input)).body;
  assert.deepEqual((await call('/autofills/'+jobId)).body,{status:'failed',reason:'incompatible_template_pages'});
  assert.equal((await call('/designs/'+jobId+'/exports',{format:'png'})).status,404);
  pageCount=undefined;
  const titleOnly=(await call('/autofills',input)).body.jobId;
  assert.deepEqual((await call('/autofills/'+titleOnly)).body,{status:'success',design:{id:titleOnly,editUrl}});
  const exported=(await call('/designs/'+titleOnly+'/exports',{format:'png'})).body.jobId;
  assert.deepEqual((await call('/exports/'+exported)).body,{status:'failed',reason:'single_page_required'});
});

test('permits manual fallback for disabled, disconnected or denied template access',async t=>{
  const disabled=await gateway(t,()=>assert.fail('Disabled gateway reached Canva'),false);
  assert.deepEqual(await disabled('/templates'),{status:403,body:{error:'templates_disabled'}});
  const denied=await gateway(t,()=>Response.json({message:'private upstream details'},{status:403}));
  assert.equal((await denied('/templates',undefined,'guest')).status,401);
  assert.deepEqual(await denied('/templates',undefined,'disconnected'),{status:409,body:{error:'canva_disconnected'}});
  assert.deepEqual(await denied('/templates'),{status:403,body:{error:'canva_permission'}});
});
