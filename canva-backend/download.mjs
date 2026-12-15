const signature=Buffer.from([137,80,78,71,13,10,26,10]);
const pngHeaders={'Content-Type':'image/png','Cache-Control':'no-store','X-Content-Type-Options':'nosniff'};

function validatePng(header){
  if(!header.subarray(0,8).equals(signature)||header.readUInt32BE(8)!==13||
     header.toString('ascii',12,16)!=='IHDR')throw Error('Invalid PNG');
  const width=header.readUInt32BE(16),height=header.readUInt32BE(20);
  if(!width||!height||width>8000||height>8000||width*height>25000000)throw Error('Invalid PNG dimensions');
}

// Inspect the PNG header before sending 200. A late overrun or upstream error
// errors the stream, so a client cannot import a successfully truncated body.
export function pngStream({hosts,fetcher=fetch,maxBytes=25*1024*1024}){
  const allowed=new Set(hosts);
  return async function download(raw){
    const url=new URL(raw);
    if(url.protocol!=='https:'||url.username||url.password||url.port||!allowed.has(url.hostname))throw Error('Unapproved export host');
    const upstream=await fetcher(url,{
      headers:{'Accept-Encoding':'identity'},redirect:'error',signal:AbortSignal.timeout(30000)
    });
    const length=upstream.headers.get('content-length');
    if(!upstream.ok||upstream.headers.get('content-type')?.split(';')[0].trim()!=='image/png'||
       !upstream.body||(length!==null&&Number(length)>maxBytes)){
      upstream.body?.cancel().catch(()=>{});
      throw Error('Invalid export response');
    }
    const reader=upstream.body.getReader(),header=Buffer.alloc(33);
    let size=0,headSize=0,remainder;
    const read=async()=>{
      const {done,value}=await reader.read();
      if(done)return null;
      size+=value.byteLength;
      if(size>maxBytes)throw Error('Export too large');
      return value;
    };
    try{
      while(headSize<header.length){
        const chunk=await read();
        if(!chunk)throw Error('Invalid PNG');
        const count=Math.min(chunk.byteLength,header.length-headSize);
        header.set(chunk.subarray(0,count),headSize);
        headSize+=count;
        if(count<chunk.byteLength)remainder=chunk.subarray(count);
      }
      validatePng(header);
    }catch(error){
      reader.cancel().catch(()=>{});
      throw error;
    }
    return new Response(new ReadableStream({
      start(controller){
        controller.enqueue(header);
        if(remainder)controller.enqueue(remainder);
        remainder=undefined;
      },
      async pull(controller){
        try{
          const chunk=await read();
          if(chunk)controller.enqueue(chunk);
          else{
            if(length!==null&&!upstream.headers.has('content-encoding')&&size!==Number(length))throw Error('Incomplete PNG');
            controller.close();
          }
        }catch{
          reader.cancel().catch(()=>{});
          controller.error(new Error('PNG download interrupted'));
        }
      },
      cancel(reason){return reader.cancel(reason);}
    }),{headers:pngHeaders});
  };
}

export function pngDownloader(config){
  const stream=pngStream(config);
  return async raw=>Buffer.from(await (await stream(raw)).arrayBuffer());
}
