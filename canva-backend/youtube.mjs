const base='https://www.googleapis.com/youtube/v3/';
const videoId=/^[A-Za-z0-9_-]{11}$/;
export class MetadataError extends Error {
  constructor(status,code){super(code);this.status=status;this.code=code;}
}
export function normalizeQuery(input){
  if(typeof input!=='string'||input.length>200)throw new MetadataError(400,'invalid_query');
  const query=input.trim().replace(/\s+/g,' ');
  if(!query||/[\x00-\x1f\x7f]/.test(query))throw new MetadataError(400,'invalid_query');
  return query;
}
export function youtubeMetadata({key,fetcher=fetch}){
  async function request(endpoint,params){
    if(!key)throw new MetadataError(503,'metadata_not_configured');
    const url=new URL(endpoint,base);
    for(const [name,value] of Object.entries(params))url.searchParams.set(name,value);
    try{
      const response=await fetcher(url,{headers:{'X-Goog-Api-Key':key},redirect:'error',signal:AbortSignal.timeout(8000)});
      const reader=response.body?.getReader();
      if(!reader)throw Error('missing body');
      const decoder=new TextDecoder();let size=0,raw='';
      try{
        while(true){
          const {done,value}=await reader.read();if(done)break;
          size+=value.byteLength;if(size>256000)throw Error('oversize');
          raw+=decoder.decode(value,{stream:true});
        }
        raw+=decoder.decode();
      }finally{await reader.cancel().catch(()=>{});}
      const data=JSON.parse(raw);
      if(!response.ok){
        const reasons=(data.error?.errors??[]).map(e=>e.reason);
        if(response.status===429||reasons.some(r=>['quotaExceeded','dailyLimitExceeded','rateLimitExceeded','userRateLimitExceeded'].includes(r)))throw new MetadataError(429,'metadata_quota');
        throw new MetadataError(503,'metadata_unavailable');
      }
      if(!Array.isArray(data.items))throw Error('invalid response');
      return data.items;
    }catch(error){
      if(error instanceof MetadataError)throw error;
      throw new MetadataError(503,'metadata_unavailable');
    }
  }
  return {async search(input){
    const q=normalizeQuery(input);
    const matches=await request('search',{part:'snippet',type:'video',maxResults:'10',videoCategoryId:'10',q,fields:'items(id/videoId)'});
    const ids=[...new Set(matches.map(v=>v?.id?.videoId).filter(v=>typeof v==='string'&&videoId.test(v)))].slice(0,10);
    if(!ids.length)return {items:[]};
    const videos=await request('videos',{part:'snippet,contentDetails,status',id:ids.join(','),fields:'items(id,snippet(title,channelTitle),contentDetails(duration),status(privacyStatus,uploadStatus))'});
    return {items:videos.filter(v=>ids.includes(v?.id)&&v.status?.privacyStatus==='public'&&v.status?.uploadStatus==='processed').slice(0,10)};
  }};
}
