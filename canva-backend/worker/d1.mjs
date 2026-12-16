import {isPublicOwner} from '../enrollment.mjs';
import {opaqueId} from '../security.mjs';
import {CanvaWorkflowError} from '../templates.mjs';

const leaseMillis=90000;
const databaseTime="CAST(unixepoch('subsec') * 1000 AS INTEGER)";
const upsert=' ON CONFLICT(key) DO UPDATE SET value=excluded.value, expires_at=excluded.expires_at';
const expiry=record=>record.expires??null;

export function d1Store(db){
  // This adapter belongs to one request. The lease itself lives in D1 and is
  // shared by all isolates. Each mutation checks the holder in its SQL statement.
  let lease;
  function fence(){
    return lease
      ? ['EXISTS (SELECT 1 FROM owner_leases WHERE owner=? AND holder=?)',[lease.owner,lease.holder]]
      : ['1',[]];
  }
  function putStatement(key,record,{insertOnly=false,receiptKey}={}){
    let [guard,args]=fence();
    if(isPublicOwner(record.owner)&&key!=='public-account:'+record.owner&&!key.startsWith('enroll-claim:')){
      guard+=' AND EXISTS (SELECT 1 FROM records WHERE key=?)';
      args=[...args,'public-account:'+record.owner];
    }
    if(receiptKey){
      guard+=' AND EXISTS (SELECT 1 FROM records WHERE key=?)';
      args=[...args,receiptKey];
    }
    return db.prepare('INSERT INTO records(key,value,expires_at) SELECT ?,?,? WHERE '+guard+(insertOnly?'':upsert))
      .bind(key,JSON.stringify(record),expiry(record),...args);
  }
  function requireWrite(result){
    if(result.meta.changes!==1)throw new CanvaWorkflowError(429,'owner_busy');
  }
  return {
    async get(key){
      const row=await db.prepare('SELECT value FROM records WHERE key=?').bind(key).first();
      return row ? JSON.parse(row.value) : null;
    },
    async put(key,record){
      requireWrite(await putStatement(key,record).run());
    },
    async replace(key,before,after){
      const [guard,args]=fence();
      const result=await db.prepare('UPDATE records SET value=?,expires_at=? WHERE key=? AND value=? AND '+guard)
        .bind(JSON.stringify(after),expiry(after),key,JSON.stringify(before),...args).run();
      return result.meta.changes===1;
    },
    async take(key){
      const [guard,args]=fence();
      const row=await db.prepare('DELETE FROM records WHERE key=? AND '+guard+' RETURNING value')
        .bind(key,...args).first();
      return row ? JSON.parse(row.value) : null;
    },
    async claimCredentials(owner,key,credentials,receipt){
      if(lease?.owner!==owner)throw Error('Owner lease required');
      const [guard,args]=fence();
      const consume=receipt ? putStatement(key,receipt)
        : db.prepare('DELETE FROM records WHERE key=? AND '+guard).bind(key,...args);
      // The batch is transactional, so a failed write leaves both rows alone.
      const results=await db.batch([putStatement('credentials:'+owner,credentials),consume]);
      requireWrite(results[0]);
    },
    async activeDevices(owner,now){
      const {results}=await db.prepare(`SELECT key,value FROM records
        WHERE json_extract(value,'$.owner')=? AND key>='session:' AND key<'session;' AND expires_at>?
        ORDER BY key LIMIT 5`).bind(owner,now).all();
      return results.map(({key,value})=>({key,record:JSON.parse(value)}));
    },
    async completeEnrollment(owner,receiptKey,credentials,sessionKey,device){
      if(lease?.owner!==owner)throw Error('Owner lease required');
      const [guard,args]=fence();
      const results=await db.batch([
        putStatement('public-account:'+owner,{owner},{receiptKey}),
        putStatement('credentials:'+owner,credentials,{receiptKey}),
        putStatement(sessionKey,device,{insertOnly:true,receiptKey}),
        db.prepare('DELETE FROM records WHERE key=? AND '+guard).bind(receiptKey,...args)
      ]);
      requireWrite(results[2]);
      requireWrite(results[3]);
    },
    async removePublicAccount(owner,now){
      if(lease?.owner!==owner)throw Error('Owner lease required');
      const [guard,args]=fence();
      const results=await db.batch([
        putStatement('public-deleted:'+owner,{deletedAt:now,expires:now+1800000}),
        db.prepare("DELETE FROM records WHERE json_extract(value,'$.owner')=? AND "+guard).bind(owner,...args)
      ]);
      requireWrite(results[0]);
    },
    async serial(owner,action){
      if(lease)throw Error('Nested owner lease');
      const holder=opaqueId();
      const acquired=await db.prepare(
        `INSERT INTO owner_leases(owner,holder,expires_at) VALUES (?,?,${databaseTime}+?)
         ON CONFLICT(owner) DO UPDATE SET holder=excluded.holder, expires_at=excluded.expires_at
         WHERE owner_leases.expires_at<=${databaseTime}`
      ).bind(owner,holder,leaseMillis).run();
      requireWrite(acquired);
      lease={owner,holder};
      try{
        return await action();
      }finally{
        lease=undefined;
        // A storage outage can delay release. The lease expires on its own.
        await db.prepare('DELETE FROM owner_leases WHERE owner=? AND holder=?')
          .bind(owner,holder).run().catch(()=>{});
      }
    },
    async purgeExpired(now=Date.now()){
      await db.batch([
        db.prepare('DELETE FROM records WHERE key IN (SELECT key FROM records WHERE expires_at<=? ORDER BY expires_at LIMIT 200)').bind(now),
        db.prepare('DELETE FROM owner_leases WHERE owner IN (SELECT owner FROM owner_leases WHERE expires_at<=? ORDER BY expires_at LIMIT 50)').bind(now)
      ]);
    }
  };
}
