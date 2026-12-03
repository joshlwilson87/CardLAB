// Only explicitly configured Canva export hosts are accepted. Never follow redirects.
export function pngDownloader({hosts,fetcher=fetch,maxBytes=25*1024*1024}){
  const allowed=new Set(hosts);
  return async function download(raw){
    const url=new URL(raw);
    if(url.protocol!=='https:'||url.username||url.password||url.port||!allowed.has(url.hostname))throw Error('Unapproved export host');
    const response=await fetcher(url,{redirect:'error',signal:AbortSignal.timeout(30000)});
    if(!response.ok||response.headers.get('content-type')?.split(';')[0].trim()!=='image/png')throw Error('Invalid export response');
    if(Number(response.headers.get('content-length'))>maxBytes)throw Error('Export too large');
    const reader=response.body.getReader(),chunks=[];
    let size=0;
    try{
      while(true){
        const {done,value}=await reader.read();if(done)break;
        size+=value.byteLength;if(size>maxBytes)throw Error('Export too large');
        chunks.push(Buffer.from(value));
      }
    }finally{await reader.cancel().catch(()=>{});reader.releaseLock();}
    const bytes=Buffer.concat(chunks,size);
    if(size<33||!bytes.subarray(0,8).equals(Buffer.from([137,80,78,71,13,10,26,10]))||bytes.readUInt32BE(8)!==13||bytes.toString('ascii',12,16)!=='IHDR')throw Error('Invalid PNG');
    const width=bytes.readUInt32BE(16),height=bytes.readUInt32BE(20);
    if(!width||!height||width>8000||height>8000||width*height>25000000)throw Error('Invalid PNG dimensions');
    return bytes;
  };
}
