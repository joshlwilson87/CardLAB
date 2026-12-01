import {randomBytes,createHash,createCipheriv,createDecipheriv} from 'node:crypto';
export const opaqueId=()=>randomBytes(32).toString('base64url');
export const digest=value=>createHash('sha256').update(value).digest('hex');
export function vault(key){
  if(!Buffer.isBuffer(key)||key.length!==32)throw Error('Expected 32-byte encryption key');
  return {
    seal(owner,value){
      const iv=randomBytes(12),cipher=createCipheriv('aes-256-gcm',key,iv);
      cipher.setAAD(Buffer.from(owner));
      const data=Buffer.concat([cipher.update(JSON.stringify(value),'utf8'),cipher.final()]);
      return [iv,cipher.getAuthTag(),data].map(x=>x.toString('base64url')).join('.');
    },
    open(owner,envelope){
      const parts=envelope.split('.');
      if(parts.length!==3)throw Error('Invalid credential envelope');
      const [iv,tag,data]=parts.map(x=>Buffer.from(x,'base64url'));
      if(iv.length!==12||tag.length!==16)throw Error('Invalid credential envelope');
      const decipher=createDecipheriv('aes-256-gcm',key,iv);
      decipher.setAAD(Buffer.from(owner));decipher.setAuthTag(tag);
      return JSON.parse(Buffer.concat([decipher.update(data),decipher.final()]).toString('utf8'));
    }
  };
}
// Storage interface must provide durable atomic take and put operations.
export function sessions(store,{clock=Date.now,ttl=3600000}={}){
  return {
    async issue(owner){if(!owner)throw Error('Missing owner');const token=opaqueId();await store.put('session:'+digest(token),{owner,expires:clock()+ttl});return token;},
    async authenticate(header){
      const token=/^Bearer ([A-Za-z0-9_-]{43})$/.exec(header||'')?.[1];
      if(!token)return null;
      const record=await store.get('session:'+digest(token));
      return record&&record.expires>clock()?record.owner:null;
    },
    async revoke(token){await store.take('session:'+digest(token));},
    async own(owner,kind,id){const record=await store.get(kind+':'+id);if(!record||record.owner!==owner)throw Error('Resource not found');return record;}
  };
}
