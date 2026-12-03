import {ownerLock} from './locks.mjs';
import {pkce,authorizationUrl} from './canva.mjs';
import {opaqueId,digest} from './security.mjs';

// All owner and session identifiers must originate from authenticated server context.
export function oauth({store,vault,adapter,clientId,redirectUri,clock=Date.now,ttl=600000,serial=ownerLock()}){
  const valid=value=>typeof value==='string' && /^[A-Za-z0-9_-]{43}$/.test(value);
  return {
    async begin(owner,session){
      if(!owner||!session)throw Error('Authentication required');
      const {state,verifier,challenge}=pkce();
      await store.put('oauth:'+digest(state),{owner,session,verifier:vault.seal(owner,verifier),expires:clock()+ttl});
      return authorizationUrl({clientId,redirectUri,state,challenge});
    },
    async callback(state,code){
      if(!valid(state)||typeof code!=='string'||!code||code.length>4096)throw Error('Invalid authorization');
      const record=await store.take('oauth:'+digest(state));
      if(!record||record.expires<=clock())throw Error('Authorization expired');
      const tokens=await adapter.exchange(code,vault.open(record.owner,record.verifier));
      if(!tokens.access_token||!tokens.refresh_token||!Number.isFinite(tokens.expires_in)||tokens.expires_in<=0)throw Error('Invalid token response');
      const ticket=opaqueId();
      await store.put('exchange:'+digest(ticket),{owner:record.owner,session:record.session,
        credentials:vault.seal(record.owner,{...tokens,expiresAt:clock()+tokens.expires_in*1000}),expires:clock()+ttl});
      return ticket;
    },
    async complete(owner,session,ticket){
      if(!valid(ticket)||!owner||!session)throw Error('Invalid exchange');
      const key='exchange:'+digest(ticket);
      const pending=await store.get(key);
      if(!pending||pending.owner!==owner||pending.session!==session||pending.expires<=clock())throw Error('Invalid exchange');
      const record=await store.take(key);
      if(!record||record.owner!==owner||record.session!==session||record.expires<=clock())throw Error('Invalid exchange');
      await serial(owner,()=>store.put('credentials:'+owner,{envelope:record.credentials}));
      return {connected:true};
    }
  };
}
