// Cap buffered JSON before parsing it. A slow upload cannot hold a request indefinitely.
export async function readJson(message, limit, timeout=25000) {
  const declared=Number(message.headers.get('content-length'));
  if(declared>limit||!message.body)throw Error('Invalid JSON body');
  const reader=message.body.getReader();
  const chunks=[];
  let size=0, timedOut=false;
  const timer=setTimeout(()=>{
    timedOut=true;
    reader.cancel().catch(()=>{});
  },timeout);
  try{
    while(true){
      const {done,value}=await reader.read();
      if(timedOut)throw Error('JSON body timed out');
      if(done)break;
      size+=value.byteLength;
      if(size>limit)throw Error('JSON body exceeds limit');
      chunks.push(value);
    }
    return JSON.parse(Buffer.concat(chunks,size).toString('utf8'));
  }finally{
    clearTimeout(timer);
    reader.cancel().catch(()=>{});
    reader.releaseLock();
  }
}
