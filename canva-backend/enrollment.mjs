import {authorizationUrl,pkce,CanvaHttpError} from './canva.mjs';
import {digest,opaqueId} from './security.mjs';
import {CanvaWorkflowError} from './templates.mjs';

const window=86400000;
const ttl=600000;
const opaque=/^[A-Za-z0-9_-]{43}$/;
const isOpaque=value=>typeof value==='string'&&opaque.test(value);
const unavailable=()=>new CanvaWorkflowError(404,'enrollment_unavailable');
export const isPublicOwner=owner=>typeof owner==='string'&&/^public:[a-f0-9]{64}$/.test(owner);

export function publicAccounts({store,vault,adapter,clientId,redirectUri,brandTemplates,clock=Date.now}){
  const claimKey=id=>'enroll-claim:'+digest(id);
  const sessionKey=proof=>'session:'+digest(proof);
  function validSession(record,owner){
    return record?.owner===owner&&record.expires>clock();
  }
  return {
    async begin({challenge,templates=false}){
      if(typeof challenge!=='string'||!/^[a-f0-9]{64}$/.test(challenge)||typeof templates!=='boolean')throw unavailable();
      const nonce=opaqueId(),oauth=pkce(),now=clock(),requestedTemplates=brandTemplates&&templates;
      await store.put('enroll-state:'+digest(oauth.state),{
        verifier:vault.seal(challenge,oauth.verifier),challenge,nonce,startedAt:now,expires:now+ttl,
        templates:requestedTemplates
      });
      return {id:nonce,url:authorizationUrl({clientId,redirectUri,...oauth,brandTemplates:requestedTemplates,
        basic:!requestedTemplates})};
    },
    async callback(state,code){
      if(!isOpaque(state))return false;
      const pending=await store.take('enroll-state:'+digest(state));
      if(!pending)return false;
      if(pending.expires<=clock()||typeof code!=='string'||!code||code.length>4096)throw unavailable();
      const tokens=await adapter.exchange(code,vault.open(pending.challenge,pending.verifier));
      if(!tokens.access_token||!tokens.refresh_token||!Number.isFinite(tokens.expires_in)||tokens.expires_in<=0)throw unavailable();
      const identity=await adapter.currentUser(tokens.access_token);
      if(typeof identity?.user_id!=='string'||!identity.user_id||typeof identity.team_id!=='string'||!identity.team_id){
        throw unavailable();
      }
      const owner='public:'+digest(JSON.stringify([clientId,identity.user_id,identity.team_id]));
      let templates=false;
      if(pending.templates){
        try{
          // A real API permission/plan probe avoids requesting profile:read just to ask about capability.
          await adapter.templates(tokens.access_token);
          templates=true;
        }catch(error){
          if(!(error instanceof CanvaHttpError)||![400,402,403,404,429].includes(error.status))throw error;
        }
      }
      await store.serial(owner,async()=>{
        const deleted=await store.get('public-deleted:'+owner);
        if(deleted&&deleted.deletedAt>=pending.startedAt)throw unavailable();
        await store.put(claimKey(pending.nonce),{
          owner,challenge:pending.challenge,expires:pending.expires,templates,
          envelope:vault.seal(owner,{...tokens,expiresAt:clock()+tokens.expires_in*1000})
        });
      });
      return true;
    },
    async claim({id,proof}){
      if(!isOpaque(id)||!isOpaque(proof))throw unavailable();
      const key=claimKey(id),session=sessionKey(proof);
      const pending=await store.get(key);
      if(!pending){
        // A lost response may be retried by the same already-enrolled device.
        const existing=await store.get(session);
        return {connected:isPublicOwner(existing?.owner)&&existing.claimId===id&&existing.expires>clock()};
      }
      if(pending.expires<=clock()||pending.challenge!==digest(proof))throw unavailable();
      const {owner}=pending;
      return store.serial(owner,async()=>{
        const current=await store.get(key);
        if(!current||current.expires<=clock()||current.challenge!==pending.challenge)throw unavailable();
        if(await store.get(session))throw unavailable();
        const now=clock();
        const devices=await store.activeDevices(owner,now);
        if(devices.length>=5)throw new CanvaWorkflowError(409,'device_limit');
        await store.completeEnrollment(owner,key,{owner,envelope:current.envelope,templates:current.templates},session,{
          owner,claimId:id,deviceId:opaqueId(),createdAt:now,expires:now+window,renewUntil:now+30*window,window
        });
        return {connected:true};
      });
    },
    async devices(owner,session){
      const devices=await store.activeDevices(owner,clock());
      return {devices:devices.map(({key,record})=>({
        id:record.deviceId,createdAt:record.createdAt,expires:record.expires,current:key===session
      }))};
    },
    async revoke(owner,session,id){
      if(!isOpaque(id))throw unavailable();
      return store.serial(owner,async()=>{
        if(!validSession(await store.get(session),owner))throw unavailable();
        const target=(await store.activeDevices(owner,clock())).find(({record})=>record.deviceId===id);
        if(!target)throw unavailable();
        await store.take(target.key);
        return {revoked:true,current:target.key===session};
      });
    },
    async deleteAccount(owner,session){
      return store.serial(owner,async()=>{
        if(!validSession(await store.get(session),owner))throw unavailable();
        const credential=await store.get('credentials:'+owner);
        let canvaRevoked=false;
        if(credential){
          try{
            await adapter.revoke(vault.open(owner,credential.envelope).refresh_token);
            canvaRevoked=true;
          }catch{}
        }
        await store.removePublicAccount(owner,clock());
        return {deleted:true,canvaRevoked};
      });
    }
  };
}
