import {isPublicOwner} from './enrollment.mjs';
import {CanvaWorkflowError,templates} from './templates.mjs';
import {CanvaHttpError} from './canva.mjs';
import {ownerLock} from './locks.mjs';
import {opaqueId} from './security.mjs';

// The Worker injects a D1 lease. The standalone service uses a single-process lock.
export function designs({store,vault,adapter,clock=Date.now,brandTemplates=false,serial=ownerLock()}){
  async function token(owner,forTemplates=false){
    const key='credentials:'+owner;
    const record=await store.get(key);
    if(!record||record.refreshing)throw new CanvaWorkflowError(409,'canva_disconnected');
    if(forTemplates&&isPublicOwner(owner)&&record.templates!==true)throw new CanvaWorkflowError(403,'templates_unavailable');
    let credentials=vault.open(owner,record.envelope);
    if(!Number.isFinite(credentials.expiresAt)||credentials.expiresAt<=clock()+60000){
      // Claim the one-use refresh token before sending it. If Canva rotates it
      // and the response or credential write is lost, require reauthorization.
      const pending={...record,refreshing:true};
      if(!await store.replace(key,record,pending))throw new CanvaWorkflowError(429,'owner_busy');
      let next;
      try{next=await adapter.refresh(credentials.refresh_token);}
      catch(error){
        if(error instanceof CanvaHttpError&&[400,401].includes(error.status)){
          throw new CanvaWorkflowError(409,'canva_disconnected');
        }
        throw error;
      }
      if(!next.access_token||!next.refresh_token||!Number.isFinite(next.expires_in)||next.expires_in<=0)throw Error('Invalid refresh response');
      credentials={...next,expiresAt:clock()+next.expires_in*1000};
      if(!await store.replace(key,pending,{...record,envelope:vault.seal(owner,credentials)})){
        throw new CanvaWorkflowError(429,'owner_busy');
      }
    }
    return credentials.access_token;
  }
  async function own(owner,kind,id){
    if(typeof id!=='string'||!id||id.length>256)throw new CanvaWorkflowError(404,'Resource not found');
    const record=await store.get(kind+':'+id);
    if(!record||record.owner!==owner||(record.expires!=null&&record.expires<=clock()))throw new CanvaWorkflowError(404,'Resource not found');
    return record;
  }
  function authenticated(owner,action){
    if(typeof owner!=='string'||!owner)throw Error('Authentication required');
    return serial(owner,action);
  }
  function editorUrl(value){
    const url=new URL(value);
    if(url.origin!=='https://www.canva.com'||url.username||url.password)throw Error('Invalid editor URL');
    return url.toString();
  }
  async function saveDesign(owner,id,design,{width,height}){
    const editUrl=editorUrl(design.editUrl);
    await store.put('design:'+id,{owner,upstreamId:design.id,editUrl,width,height});
    return {id,editUrl};
  }
  return {
    templates:templates({enabled:brandTemplates,adapter,store,clock,authenticated,token,own,saveDesign}),
    create(owner,input){return authenticated(owner,async()=>{
      const {title,width,height}=input;
      const design=await adapter.create(await token(owner),{title,width,height});
      return saveDesign(owner,opaqueId(),design,{width,height});
    });},
    returnContext(owner,id,prepare){return authenticated(owner,async()=>{
      const design=await own(owner,'design',id);
      const access=await token(owner);
      const user=await adapter.currentUser(access);
      return prepare({editUrl:editorUrl(await adapter.editor(access,design.upstreamId)),upstreamId:design.upstreamId,user});
    });},
    editor(owner,id){return authenticated(owner,async()=>{
      const design=await own(owner,'design',id);
      return {editUrl:editorUrl(await adapter.editor(await token(owner),design.upstreamId))};
    });},
    export(owner,id){return authenticated(owner,async()=>{
      const design=await own(owner,'design',id);
      const upstreamId=await adapter.export(await token(owner),design.upstreamId);
      const jobId=opaqueId();
      await store.put('export:'+jobId,{owner,upstreamId,designId:id,expires:clock()+48*3600000});
      return {jobId};
    });},
    status(owner,id){return authenticated(owner,async()=>{
      const job=await own(owner,'export',id);
      const result=await adapter.status(await token(owner),job.upstreamId);
      if(result.status==='failed')return {status:'failed'};
      if(result.status!=='success')return {status:'in_progress'};
      if(!Array.isArray(result.urls)||result.urls.length!==1)return {status:'failed',reason:'single_page_required'};
      const downloadId=opaqueId();
      await store.put('download:'+downloadId,{owner,url:result.urls[0],expires:clock()+300000});
      return {status:'success',downloadId};
    });}
  };
}
