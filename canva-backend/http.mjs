import {CanvaHttpError} from './canva.mjs';
import {CanvaWorkflowError,templateBodyLimit} from './templates.mjs';
import {digest,opaqueId} from './security.mjs';
export function handler({sessions,oauth,designs,store,download,clock=Date.now}){
  const json=(res,status,value)=>{res.writeHead(status,{'Content-Type':'application/json','Cache-Control':'no-store'});res.end(JSON.stringify(value));};
  async function body(req,limit=16384){
    if(req.headers['content-type']?.split(';')[0]!=='application/json')throw Error('Expected JSON');
    const chunks=[];let size=0;
    for await(const chunk of req){size+=chunk.length;if(size>limit)throw Error('Request too large');chunks.push(chunk);}
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  }
  return async(req,res)=>{
    try{
      const url=new URL(req.url,'https://localhost'),path=url.pathname,method=req.method;
      if(method==='GET'&&path==='/oauth/callback'){
        const ticket=await oauth.callback(url.searchParams.get('state'),url.searchParams.get('code'));
        if(ticket)return json(res,200,{ticket});
        res.writeHead(200,{'Content-Type':'text/plain; charset=utf-8','Cache-Control':'no-store','Referrer-Policy':'no-referrer'});
        return res.end('Authorization received. Return to CardLAB to finish connecting Canva.');
      }
      const owner=await sessions.authenticate(req.headers.authorization);
      if(!owner)return json(res,401,{error:'Authentication required'});
      const session=digest(req.headers.authorization);
      if(method==='POST'&&path==='/oauth/begin'){
        const attempt=req.headers['content-type'] ? (await body(req)).attempt??null : null;
        return json(res,200,{url:await oauth.begin(owner,session,attempt),automatic:attempt!==null});
      }
      if(method==='POST'&&path==='/oauth/claim')return json(res,200,await oauth.claim(owner,session,(await body(req)).attempt));
      if(method==='GET'&&path==='/session/status'){
        const credential=await store.get('credentials:'+owner);
        const info=await sessions.maintain(req.headers.authorization);
        if(!info)return json(res,401,{error:'Authentication required'});
        return json(res,200,{connected:!!credential,expires:info.expires});
      }
      if(method==='POST'&&path==='/oauth/complete')return json(res,200,await oauth.complete(owner,session,(await body(req)).ticket));
      if(method==='POST'&&path==='/designs')return json(res,201,await designs.create(owner,await body(req)));
      if(method==='GET'&&path==='/templates'){
        return json(res,200,await designs.templates.list(owner,url.searchParams.get('query'),url.searchParams.get('continuation')));
      }
      if(method==='GET'&&path==='/templates/fields'){
        return json(res,200,await designs.templates.fields(owner,url.searchParams.get('id')));
      }
      if(method==='POST'&&path==='/autofills')return json(res,202,await designs.templates.start(owner,await body(req,templateBodyLimit)));
      let match=/^\/autofills\/([A-Za-z0-9_-]{43})$/.exec(path);
      if(method==='GET'&&match)return json(res,200,await designs.templates.status(owner,match[1]));
      match=/^\/designs\/([A-Za-z0-9_-]{43})\/editor$/.exec(path);
      if(method==='GET'&&match)return json(res,200,await designs.editor(owner,match[1]));
      match=/^\/designs\/([A-Za-z0-9_-]{43})\/exports$/.exec(path);
      if(method==='POST'&&match){
        if((await body(req)).format!=='png')throw Error('Unsupported format');
        return json(res,202,await designs.export(owner,match[1]));
      }
      match=/^\/exports\/([A-Za-z0-9_-]{43})$/.exec(path);
      if(method==='GET'&&match){
        const result=await designs.status(owner,match[1]);
        if(result.status!=='success')return json(res,200,{status:result.status,reason:result.reason});
        const id=opaqueId();
        await store.put('download:'+id,{owner,url:result.upstreamUrl,expires:clock()+300000});
        return json(res,200,{status:'success',downloadId:id});
      }
      match=/^\/downloads\/([A-Za-z0-9_-]{43})$/.exec(path);
      if(method==='GET'&&match){
        const key='download:'+match[1],record=await store.get(key);
        if(!record||record.owner!==owner||record.expires<=clock())return json(res,404,{error:'Download unavailable'});
        const bytes=await download(record.url);
        res.writeHead(200,{'Content-Type':'image/png','Content-Length':bytes.length,'Cache-Control':'no-store'});return res.end(bytes);
      }
      return json(res,404,{error:'Not found'});
    }catch(error){
      if(res.headersSent)return res.destroy();
      if(error instanceof CanvaWorkflowError)return json(res,error.status,{error:error.code});
      if(error instanceof CanvaHttpError){
        if(error.status===401)return json(res,409,{error:'canva_disconnected'});
        if(error.status===403)return json(res,403,{error:'canva_permission'});
        if(error.status===404)return json(res,404,{error:'resource_unavailable'});
        if(error.status===429)return json(res,429,{error:'canva_rate_limit'});
      }
      json(res,400,{error:'Canva operation failed'});
    }
  };
}
