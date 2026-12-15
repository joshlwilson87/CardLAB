import {Readable} from 'node:stream';
import {pipeline} from 'node:stream/promises';
import {router} from './router.mjs';

// Keep the standalone server and tests on the same HTTP contract as the Worker.
export function handler(dependencies){
  const route=router(dependencies);
  return async (req,res)=>{
    try{
      const body=req.method==='GET'||req.method==='HEAD' ? undefined : Readable.toWeb(req);
      const request=new Request(new URL(req.url,'https://localhost'),{
        method:req.method,headers:req.headers,body,duplex:'half'
      });
      const response=await route(request);
      res.writeHead(response.status,Object.fromEntries(response.headers));
      if(response.body)await pipeline(Readable.fromWeb(response.body),res);
      else res.end();
    }catch{
      if(!res.headersSent)res.writeHead(400,{'Cache-Control':'no-store'}).end();
      else res.destroy();
    }
  };
}
