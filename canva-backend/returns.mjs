import {createRemoteJWKSet,jwtVerify} from 'jose';
import {opaqueId} from './security.mjs';
import {CanvaWorkflowError} from './templates.mjs';

const ttl=2*3600000;
const opaque=/^[A-Za-z0-9_-]{43}$/;
const project=/^[A-Za-z0-9_-]{1,80}$/;
const unavailable=()=>new CanvaWorkflowError(404,'return_unavailable');

export function canvaReturns({store,designs,clientId,clock=Date.now,keys}){
  return {
    async begin(owner,session,designId,{projectId,back,attempt}){
      if(!project.test(projectId??'')||typeof back!=='boolean'||!opaque.test(attempt??''))throw unavailable();
      return designs.returnContext(owner,designId,async ({editUrl,upstreamId,user})=>{
        if(!user?.user_id||!user?.team_id)throw unavailable();
        const id=opaqueId(),expires=clock()+ttl;
        await store.put('canva-return:'+id,{
          owner,session,designId,projectId,back,attempt,upstreamId,user,expires,ready:false
        });
        const url=new URL(editUrl);
        url.searchParams.set('target_state',Buffer.from(JSON.stringify({
          schema:'v1',return_navigation:{correlation_state:id}
        })).toString('base64url'));
        return {id,editUrl:url.toString(),expires};
      });
    },
    async callback(token){
      if(typeof token!=='string'||token.length>4096)throw unavailable();
      let payload;
      try{
        ({payload}=await jwtVerify(token,keys??createRemoteJWKSet(new URL('https://api.canva.com/rest/v1/connect/keys'),{
          timeoutDuration:5000
        }),{audience:clientId,algorithms:['EdDSA','Ed25519'],requiredClaims:['exp','sub','jti'],
          currentDate:new Date(clock())}));
      }catch{throw unavailable();}
      const id=payload.correlation_state;
      if(payload.type!=='rti'||typeof id!=='string'||!opaque.test(id))throw unavailable();
      const key='canva-return:'+id,record=await store.get(key);
      if(!record||record.ready||record.expires<=clock()||payload.sub!==record.user.user_id||
         payload.team_id!==record.user.team_id||payload.design_id!==record.upstreamId)throw unavailable();
      if(!await store.replace(key,record,{...record,ready:true}))throw unavailable();
    },
    async status(owner,session,{id,attempt}){
      if(!opaque.test(id??'')||!opaque.test(attempt??''))throw unavailable();
      const record=await store.get('canva-return:'+id);
      if(!record||record.owner!==owner||record.session!==session||record.attempt!==attempt||
         record.expires<=clock())throw unavailable();
      return {ready:record.ready,projectId:record.projectId,back:record.back,designId:record.designId};
    }
  };
}

// This Android intent is only a navigation hint. It carries no ticket, project ID,
// session secret or authenticated identity. The app must query the gateway.
export function returnPage(title='Return to CardLAB',message='Open CardLAB to confirm the artwork update.'){
  return new Response(`<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1"><title>${title}</title>
<h1>${title}</h1><p>${message}</p>
<p><a href="intent://studio-canva#Intent;scheme=com.cardlab.android;package=com.cardlab.android;end">Open CardLAB</a></p>
<p>You can also switch back to the app manually.</p></html>`,{headers:{
    'Content-Type':'text/html; charset=utf-8','Cache-Control':'no-store',
    'Referrer-Policy':'no-referrer','Content-Security-Policy':"default-src 'none'; frame-ancestors 'none'"
  }});
}
