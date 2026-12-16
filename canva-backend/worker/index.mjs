import {publicAccounts} from '../enrollment.mjs';
import {canvaReturns} from '../returns.mjs';
import {canvaConfiguration} from '../config.mjs';
import {adapter} from '../canva.mjs';
import {vault,sessions} from '../security.mjs';
import {oauth} from '../oauth.mjs';
import {designs} from '../designs.mjs';
import {pngStream} from '../download.mjs';
import {json,rateLimited,router} from '../router.mjs';
import {youtubeMetadata} from '../youtube.mjs';
import {sharedMetadata} from '../metadata-cache.mjs';
import {d1Store} from './d1.mjs';

export default {
  async fetch(request,env){
    try{
      const url=new URL(request.url);
      if(request.url.length>8192)return json(414,{error:'Request URL too long'});
      let headerSize=0;
      for(const [name,value] of request.headers)headerSize+=name.length+value.length+4;
      if(headerSize>8192)return json(431,{error:'Request headers too large'});
      const callback=request.method==='GET'&&(url.pathname==='/oauth/callback'||url.pathname==='/canva/return');
      const ip=request.headers.get('CF-Connecting-IP')??'unknown';
      if(!(await env.IP_LIMIT.limit({key:ip})).success||
         !(await env.GATEWAY_LIMIT.limit({key:'gateway'})).success)return rateLimited();
      const enrollmentRoute=(request.method==='GET'&&url.pathname==='/enrollment/status')||
        (env.CANVA_PUBLIC_ENROLLMENT==='true'&&request.method==='POST'&&
          ['/enrollment/begin','/enrollment/claim'].includes(url.pathname));
      if(!callback&&!enrollmentRoute&&!/^Bearer [A-Za-z0-9_-]{43}$/.test(request.headers.get('Authorization')??'')){
        return json(401,{error:'Authentication required'});
      }

      const config=canvaConfiguration(env);
      const store=d1Store(env.DB),encryption=vault(config.key),api=adapter(config);
      const shared={store,vault:encryption,adapter:api,serial:store.serial};
      const service=designs({...shared,brandTemplates:config.brandTemplates});
      const metadataOwners=new Set((env.YOUTUBE_ALLOWED_OWNERS??'').split(',').map(v=>v.trim()).filter(Boolean));
      const metadata=env.YOUTUBE_API_KEY&&metadataOwners.size
        ? sharedMetadata({store,upstream:youtubeMetadata({key:env.YOUTUBE_API_KEY})})
        : null;
      return await router({
        metadata,metadataAllowed:owner=>metadataOwners.has(owner),
        sessions:sessions(store),store,download:pngStream(config),
        oauth:oauth({...config,...shared}),
        designs:service,
        accounts:publicAccounts({...config,store,vault:encryption,adapter:api}),
        publicEnrollment:config.publicEnrollment,
        enrollmentLimit:async ()=>(await env.ENROLL_LIMIT.limit({key:ip})).success,
        returns:config.returnNavigation?canvaReturns({...config,store,designs:service}):null,
        ownerLimit:async owner=>(await env.OWNER_LIMIT.limit({key:owner})).success
      })(request);
    }catch{
      return json(503,{error:'Gateway unavailable'});
    }
  },
  async scheduled(_event,env){
    await d1Store(env.DB).purgeExpired();
  }
};
