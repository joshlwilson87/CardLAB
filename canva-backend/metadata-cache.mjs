import {digest} from './security.mjs';
import {MetadataError,normalizeQuery} from './youtube.mjs';

const hour=3600000,day=24*hour;
const budgetKey='metadata:youtube:budget';
export function sharedMetadata({store,upstream,clock=Date.now,maxSearches=80}){
  if(!Number.isInteger(maxSearches)||maxSearches<1||maxSearches>80)throw Error('Invalid metadata budget');
  return {async search(input){
    const query=normalizeQuery(input);
    const key='metadata:youtube:cache:'+digest(query.toLowerCase());
    const cached=async()=>{
      const entry=await store.get(key);
      return entry&&entry.expires>clock()?entry.result:null;
    };
    const hit=await cached();
    if(hit)return hit;
    return store.serial('metadata:youtube:global',async()=>{
      const hit=await cached();
      if(hit)return hit;
      const now=clock();
      const previous=await store.get(budgetKey);
      const searches=(previous?.searches??[]).filter(t=>t>now-day);
      const blockedUntil=previous?.blockedUntil??0;
      if(blockedUntil>now||searches.length>=maxSearches)throw new MetadataError(429,'metadata_quota');
      searches.push(now);
      // Reserve before upstream access, including failed or interrupted calls.
      await store.put(budgetKey,{searches,blockedUntil:0,expires:now+day});
      try{
        const result=await upstream.search(query);
        await store.put(key,{result,expires:clock()+(result.items.length?hour:300000)});
        return result;
      }catch(error){
        if(error instanceof MetadataError&&error.status===429)
          await store.put(budgetKey,{searches,blockedUntil:clock()+15*60000,expires:clock()+day});
        throw error;
      }
    });
  }};
}
