import {CanvaHttpError} from './canva.mjs';
import {CanvaWorkflowError,templateBodyLimit} from './templates.mjs';
import {digest} from './security.mjs';
import {isPublicOwner} from './enrollment.mjs';
import {returnPage} from './returns.mjs';
import {MetadataError} from './youtube.mjs';
import {readJson} from './body.mjs';

export function router({sessions,oauth,designs,returns,accounts,publicEnrollment=false,enrollmentLimit=async()=>true,store,download,ownerLimit=async()=>true,clock=Date.now,metadata=null,metadataAllowed=()=>false}){
  async function body(req,limit=16384){
    if(req.headers.get('content-type')?.split(';')[0]!=='application/json')throw Error('Expected JSON');
    return readJson(req,limit);
  }
  return async req=>{
    try{
      const url=new URL(req.url),path=url.pathname,method=req.method;
      if(returns&&method==='GET'&&path==='/canva/return'){
        if(url.searchParams.getAll('correlation_jwt').length!==1)return json(400,{error:'Invalid Canva return'});
        await returns.callback(url.searchParams.get('correlation_jwt'));
        return returnPage();
      }
      if(method==='GET'&&path==='/enrollment/status')return json(200,{enabled:publicEnrollment});
      if(publicEnrollment&&method==='POST'&&path==='/enrollment/begin'){
        if(!await enrollmentLimit())return rateLimited();
        return json(201,await accounts.begin(await body(req)));
      }
      if(publicEnrollment&&method==='POST'&&path==='/enrollment/claim'){
        return json(200,await accounts.claim(await body(req)));
      }
      if(method==='GET'&&path==='/oauth/callback'){
        if(publicEnrollment&&await accounts.callback(url.searchParams.get('state'),url.searchParams.get('code'))){
          return returnPage('Connect Canva in CardLAB','Open CardLAB to finish connecting your Canva account.');
        }
        const ticket=await oauth.callback(url.searchParams.get('state'),url.searchParams.get('code'));
        if(ticket)return json(200,{ticket});
        return new Response('Authorization received. Return to CardLAB to finish connecting Canva.',{
          headers:{'Content-Type':'text/plain; charset=utf-8','Cache-Control':'no-store','Referrer-Policy':'no-referrer'}
        });
      }
      const owner=await sessions.authenticate(req.headers.get('authorization'));
      if(!owner)return json(401,{error:'Authentication required'});
      if(!await ownerLimit(owner))return rateLimited();
      if(path.startsWith('/metadata/')){
        if(!metadata||!metadataAllowed(owner))return json(403,{error:'metadata_not_enabled'});
        if(!await sessions.maintain(req.headers.get('authorization')))return json(401,{error:'Authentication required'});
        if(method==='GET'&&path==='/metadata/youtube/status')return json(200,{enabled:true});
        if(method==='POST'&&path==='/metadata/youtube/search')return json(200,await metadata.search((await body(req,2048)).query));
        return json(404,{error:'Not found'});
      }
      const session=digest(req.headers.get('authorization'));
      const publicOwner=isPublicOwner(owner);
      if(publicOwner&&path.startsWith('/oauth/'))return json(403,{error:'use_enrollment'});
      if(accounts&&publicOwner){
        const key='session:'+digest(req.headers.get('authorization').slice(7));
        if(method==='GET'&&path==='/account/devices')return json(200,await accounts.devices(owner,key));
        if(method==='POST'&&path==='/account/devices/revoke')return json(200,await accounts.revoke(owner,key,(await body(req)).id));
        if(method==='POST'&&path==='/account/delete'){
          if((await body(req)).confirmed!==true)return json(400,{error:'Confirm account deletion'});
          return json(200,await accounts.deleteAccount(owner,key));
        }
      }
      if(method==='POST'&&path==='/oauth/begin'){
        const attempt=req.headers.get('content-type') ? (await body(req)).attempt??null : null;
        return json(200,{url:await oauth.begin(owner,session,attempt),automatic:attempt!==null});
      }
      if(method==='POST'&&path==='/oauth/claim')return json(200,await oauth.claim(owner,session,(await body(req)).attempt));
      if(method==='GET'&&path==='/session/status'){
        const credential=await store.get('credentials:'+owner);
        const info=await sessions.maintain(req.headers.get('authorization'));
        if(!info)return json(401,{error:'Authentication required'});
        return json(200,{connected:!!credential&&!credential.refreshing,expires:info.expires,...(publicOwner?{public:true,templates:credential?.templates===true}:{})});
      }
      if(method==='POST'&&path==='/oauth/complete')return json(200,await oauth.complete(owner,session,(await body(req)).ticket));
      if(method==='POST'&&path==='/designs')return json(201,await designs.create(owner,await body(req)));
      if(method==='GET'&&path==='/templates'){
        return json(200,await designs.templates.list(owner,url.searchParams.get('query'),url.searchParams.get('continuation')));
      }
      if(method==='GET'&&path==='/templates/fields'){
        return json(200,await designs.templates.fields(owner,url.searchParams.get('id')));
      }
      if(method==='POST'&&path==='/autofills')return json(202,await designs.templates.start(owner,await body(req,templateBodyLimit)));
      if(returns&&method==='POST'&&path==='/returns/status')return json(200,await returns.status(owner,session,await body(req)));
      let match=/^\/designs\/([A-Za-z0-9_-]{43})\/return$/.exec(path);
      if(returns&&method==='POST'&&match)return json(201,await returns.begin(owner,session,match[1],await body(req)));
      match=/^\/autofills\/([A-Za-z0-9_-]{43})$/.exec(path);
      if(method==='GET'&&match)return json(200,await designs.templates.status(owner,match[1]));
      match=/^\/designs\/([A-Za-z0-9_-]{43})\/editor$/.exec(path);
      if(method==='GET'&&match)return json(200,await designs.editor(owner,match[1]));
      match=/^\/designs\/([A-Za-z0-9_-]{43})\/exports$/.exec(path);
      if(method==='POST'&&match){
        if((await body(req)).format!=='png')throw Error('Unsupported format');
        return json(202,await designs.export(owner,match[1]));
      }
      match=/^\/exports\/([A-Za-z0-9_-]{43})$/.exec(path);
      if(method==='GET'&&match)return json(200,await designs.status(owner,match[1]));
      match=/^\/downloads\/([A-Za-z0-9_-]{43})$/.exec(path);
      if(method==='GET'&&match){
        const key='download:'+match[1],record=await store.get(key);
        if(!record||record.owner!==owner||record.expires<=clock())return json(404,{error:'Download unavailable'});
        const file=await download(record.url);
        return file instanceof Response ? file : new Response(file,{
          headers:{'Content-Type':'image/png','Content-Length':String(file.length),'Cache-Control':'no-store'}
        });
      }
      return json(404,{error:'Not found'});
    }catch(error){
      if(error instanceof MetadataError){
        if(error.status===429)return rateLimited(900,error.code);
        return json(error.status,{error:error.code});
      }
      if(error instanceof CanvaWorkflowError){
        if(error.status===429)return rateLimited(1,error.code);
        return json(error.status,{error:error.code});
      }
      if(/^D1_/.test(error?.message??''))return json(503,{error:'Gateway storage unavailable'});
      if(error instanceof CanvaHttpError){
        if(error.status===401)return json(409,{error:'canva_disconnected'});
        if(error.status===403)return json(403,{error:'canva_permission'});
        if(error.status===404)return json(404,{error:'resource_unavailable'});
        if(error.status===429)return rateLimited(60,'canva_rate_limit');
      }
      return json(400,{error:'Canva operation failed'});
    }
  };
}

export function json(status,value,headers={}){
  return Response.json(value,{status,headers:{'Cache-Control':'no-store',...headers}});
}

export function rateLimited(seconds=60,error='rate_limit'){
  return json(429,{error},{'Retry-After':String(seconds)});
}
