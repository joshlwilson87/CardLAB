import {ownerLock} from './locks.mjs';
import {pkce,authorizationUrl} from './canva.mjs';
import {opaqueId,digest} from './security.mjs';

// All owner and session identifiers must originate from authenticated server context.
export function oauth({store,vault,adapter,clientId,redirectUri,brandTemplates,clock=Date.now,ttl=600000,serial=ownerLock()}){
  const valid=value=>typeof value==='string' && /^[A-Za-z0-9_-]{43}$/.test(value);
  return {
    async begin(owner,session,attempt=null){
      if(!owner||!session||(attempt!==null&&!valid(attempt)))throw Error('Invalid authorization');
      const {state,verifier,challenge}=pkce();
      await store.put('oauth:'+digest(state),{owner,session,attempt,verifier:vault.seal(owner,verifier),expires:clock()+ttl});
      return authorizationUrl({clientId,redirectUri,state,challenge,brandTemplates});
    },
    async callback(state,code){
      if(!valid(state)||typeof code!=='string'||!code||code.length>4096)throw Error('Invalid authorization');
      const record=await store.take('oauth:'+digest(state));
      if(!record||record.expires<=clock())throw Error('Authorization expired');
      const tokens=await adapter.exchange(code,vault.open(record.owner,record.verifier));
      if(!tokens.access_token||!tokens.refresh_token||!Number.isFinite(tokens.expires_in)||tokens.expires_in<=0)throw Error('Invalid token response');
      const ticket=record.attempt || opaqueId();
      const key=record.attempt ? claimKey(record.session,ticket) : 'exchange:'+digest(ticket);
      await store.put(key,{owner:record.owner,session:record.session,
        credentials:vault.seal(record.owner,{...tokens,expiresAt:clock()+tokens.expires_in*1000}),expires:clock()+ttl});
      return record.attempt ? null : ticket;
    },
    async complete(owner,session,ticket){
      if(!valid(ticket)||!owner||!session)throw Error('Invalid exchange');
      const key='exchange:'+digest(ticket);
      return claim(owner,session,key,false);
    },
    async claim(owner,session,attempt){
      if(!valid(attempt)||!owner||!session)throw Error('Invalid exchange');
      return claim(owner,session,claimKey(session,attempt),true);
    }
  };

  function claimKey(session,attempt){return 'claim:'+digest(session+':'+attempt);}
  async function claim(owner,session,key,optional){
    return serial(owner,async()=>{
      const pending=await store.get(key);
      if(!pending||pending.owner!==owner||pending.session!==session||pending.expires<=clock()){
        if(optional)return {connected:false};
        throw Error('Invalid exchange');
      }
      if(optional&&pending.connected)return {connected:true};
      // Write first so a transient storage failure leaves the pending exchange recoverable.
      await store.put('credentials:'+owner,{envelope:pending.credentials});
      if(optional)await store.put(key,{owner,session,expires:pending.expires,connected:true});
      else await store.take(key);
      return {connected:true};
    });
  }
}
