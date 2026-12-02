import {opaqueId} from './security.mjs';

// Single-process serialization of rotating refresh tokens. Deploy one service instance.
export function designs({store,vault,adapter,clock=Date.now}){
  const locks=new Map();
  async function serial(owner,action){
    const previous=locks.get(owner)||Promise.resolve();
    const current=previous.catch(()=>{}).then(action);
    locks.set(owner,current);
    try{return await current;}finally{if(locks.get(owner)===current)locks.delete(owner);}
  }
  async function token(owner){
    const key='credentials:'+owner;
    const record=await store.get(key);
    if(!record)throw Error('Connect Canva first');
    let credentials=vault.open(owner,record.envelope);
    if(!Number.isFinite(credentials.expiresAt)||credentials.expiresAt<=clock()+60000){
      const next=await adapter.refresh(credentials.refresh_token);
      if(!next.access_token||!next.refresh_token||!Number.isFinite(next.expires_in)||next.expires_in<=0)throw Error('Invalid refresh response');
      credentials={...next,expiresAt:clock()+next.expires_in*1000};
      await store.put(key,{envelope:vault.seal(owner,credentials)});
    }
    return credentials.access_token;
  }
  async function own(owner,kind,id){
    if(typeof id!=='string'||!id||id.length>256)throw Error('Resource not found');
    const record=await store.get(kind+':'+id);
    if(!record||record.owner!==owner)throw Error('Resource not found');
    return record;
  }
  function authenticated(owner,action){
    if(typeof owner!=='string'||!owner)throw Error('Authentication required');
    return serial(owner,action);
  }
  return {
    create(owner,input){return authenticated(owner,async()=>{
      const {title,width,height}=input;
      const design=await adapter.create(await token(owner),{title,width,height});
      const url=new URL(design.editUrl);
      if(url.protocol!=='https:'||url.hostname!=='www.canva.com'||url.username||url.password)throw Error('Invalid editor URL');
      const id=opaqueId();
      await store.put('design:'+id,{owner,upstreamId:design.id,editUrl:design.editUrl,width,height});
      return {id,editUrl:design.editUrl};
    });},
    export(owner,id){return authenticated(owner,async()=>{
      const design=await own(owner,'design',id);
      const upstreamId=await adapter.export(await token(owner),design.upstreamId);
      const jobId=opaqueId();
      await store.put('export:'+jobId,{owner,upstreamId,designId:id});
      return {jobId};
    });},
    status(owner,id){return authenticated(owner,async()=>{
      const job=await own(owner,'export',id);
      const result=await adapter.status(await token(owner),job.upstreamId);
      if(result.status==='failed')return {status:'failed'};
      if(result.status!=='success')return {status:'in_progress'};
      if(!Array.isArray(result.urls)||result.urls.length!==1)throw Error('Expected single-page export');
      // Download URLs remain internal; a separate validated download service is required.
      return {status:'success',upstreamUrl:result.urls[0]};
    });}
  };
}
