export function ownerLock(){
  const locks=new Map();
  return async function serial(owner,action){
    const previous=locks.get(owner)||Promise.resolve();
    const current=previous.catch(()=>{}).then(action);
    locks.set(owner,current);
    try{return await current;}finally{if(locks.get(owner)===current)locks.delete(owner);}
  };
}
