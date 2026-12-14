import {opaqueId} from './security.mjs';

export const templateBodyLimit=720000;
const ttl=60*60*1000;
const titleField='playlist_title';
const coverField='playlist_cover';

export class CanvaWorkflowError extends Error {
  constructor(status,code){super(code);this.status=status;this.code=code;}
}

function coverBytes(encoded){
  if(typeof encoded!=='string'||encoded.length>700000||
     !/^[A-Za-z0-9+/]+={0,2}$/.test(encoded))throw new CanvaWorkflowError(400,'invalid_cover');
  const bytes=Buffer.from(encoded,'base64');
  if(bytes.toString('base64')!==encoded||bytes.length<4||
     bytes[0]!==0xff||bytes[1]!==0xd8||bytes.at(-2)!==0xff||bytes.at(-1)!==0xd9){
    throw new CanvaWorkflowError(400,'invalid_cover');
  }
  return bytes;
}

export function templates({enabled,adapter,store,clock,authenticated,token,own,saveDesign}){
  function run(owner,action){
    if(!enabled)throw new CanvaWorkflowError(403,'templates_disabled');
    return authenticated(owner,async()=>action(await token(owner)));
  }
  async function templateFields(access,templateId){
    if(typeof templateId!=='string'||!templateId||templateId.length>256||templateId==='.'||templateId==='..'){
      throw new CanvaWorkflowError(400,'invalid_template_input');
    }
    const dataset=await adapter.dataset(access,templateId);
    if(dataset?.[titleField]?.type!=='text'||
       (Object.hasOwn(dataset,coverField)&&dataset[coverField]?.type!=='image')){
      throw new CanvaWorkflowError(422,'incompatible_template');
    }
    return {coverField:dataset[coverField]?.type==='image'};
  }
  async function startAutofill(access,record,assetId){
    const data={[titleField]:{type:'text',text:record.playlistTitle}};
    if(assetId)data[coverField]={type:'image',asset_id:assetId};
    const job=await adapter.autofill(access,record.templateId,record.title,data);
    return {...record,stage:'autofill',upstreamId:job.id};
  }
  return {
    list(owner,query,continuation){return run(owner,async access=>{
      if((query?.length??0)>200||(continuation?.length??0)>4096){
        throw new CanvaWorkflowError(400,'invalid_template_query');
      }
      const page=await adapter.templates(access,query,continuation);
      return {
        items:page.items.map(({id,title})=>({id,title})),
        continuation:page.continuation??null
      };
    });},
    fields(owner,templateId){return run(owner,access=>templateFields(access,templateId));},
    start(owner,input){return run(owner,async access=>{
      const {templateId,title,playlistTitle,width,height,cover}=input;
      if(typeof title!=='string'||!title.trim()||title.length>255||
         typeof playlistTitle!=='string'||!playlistTitle.trim()||playlistTitle.length>255||
         !Number.isInteger(width)||!Number.isInteger(height)||
         width<40||height<40||width>8000||height>8000||width*height>25000000){
        throw new CanvaWorkflowError(400,'invalid_template_input');
      }
      const fields=await templateFields(access,templateId);
      if(cover!=null&&!fields.coverField)throw new CanvaWorkflowError(422,'incompatible_template');
      const jobId=opaqueId();
      const key='autofill:'+jobId;
      let record={owner,templateId,title,playlistTitle,width,height,expires:clock()+ttl};
      if(cover!=null){
        const upload=await adapter.uploadCover(access,coverBytes(cover));
        record={...record,stage:'upload',upstreamId:upload.id};
      }else{
        record=await startAutofill(access,record);
      }
      await store.put(key,record);
      return {jobId};
    });},
    status(owner,id){return run(owner,async access=>{
      const key='autofill:'+id;
      const record=await own(owner,'autofill',id);
      if(record.expires<=clock())throw new CanvaWorkflowError(404,'resource_unavailable');
      const saved=await store.get('design:'+id);
      if(saved?.owner===owner)return {status:'success',design:{id,editUrl:saved.editUrl}};
      if(record.stage==='failed')return {status:'failed',reason:record.reason};
      async function fail(reason){
        await store.put(key,{owner,stage:'failed',reason,expires:record.expires});
        return {status:'failed',reason};
      }
      if(record.stage==='upload'){
        const job=await adapter.uploadStatus(access,record.upstreamId);
        if(job.status==='failed')return fail('cover_upload_failed');
        if(job.status==='in_progress')return {status:'in_progress'};
        if(job.status!=='success'||!job.asset?.id)throw Error('Invalid asset job');
        // The template author may have changed the dataset while the cover was uploading.
        const dataset=await adapter.dataset(access,record.templateId);
        if(dataset?.[titleField]?.type!=='text'||dataset?.[coverField]?.type!=='image'){
          return fail('incompatible_template');
        }
        await store.put(key,await startAutofill(access,record,job.asset.id));
        return {status:'in_progress'};
      }
      const job=await adapter.autofillStatus(access,record.upstreamId);
      if(job.status==='failed')return fail('autofill_failed');
      if(job.status==='in_progress')return {status:'in_progress'};
      const design=job.result?.design;
      if(job.status!=='success'||job.result?.type!=='create_design'||!design?.id)throw Error('Invalid autofill job');
      const pages=await adapter.pages(access,design.id);
      const dimensions=pages[0]?.dimensions;
      if(pages.length!==1||(design.page_count!=null&&design.page_count!==1)||
         dimensions?.width!==record.width||dimensions?.height!==record.height){
        return fail('incompatible_template_size');
      }
      return {status:'success',design:await saveDesign(owner,id,{id:design.id,editUrl:design.urls?.edit_url},record)};
    });}
  };
}
