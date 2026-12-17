const api='https://api.cloudflare.com/client/v4';

export function cloudflare({account,token,fetcher=fetch}){
  if(!/^[a-f0-9]{32}$/i.test(account??'')||!token)throw Error('Configure the Cloudflare account ID and API token');
  async function request(path,description,body,method=body===undefined?'GET':'POST'){
    try{
      const response=await fetcher(api+'/accounts/'+account+path,{
        method,redirect:'error',signal:AbortSignal.timeout(20000),
        headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},
        body:body===undefined?undefined:JSON.stringify(body)
      });
      const data=await response.json();
      if(response.ok&&data.success===true)return data.result;
    }catch{
      // API responses and transport errors may contain details from secret operations.
    }
    throw Error('Cloudflare could not '+description+'. Check the account ID, token permissions and resource.');
  }
  return {
    async database(name){
      const rows=await request('/d1/database?name='+encodeURIComponent(name),'find the D1 database');
      if(!Array.isArray(rows))throw Error('Cloudflare did not return a D1 database list');
      const matches=rows.filter(row=>row.name===name);
      if(matches.length!==1||!/^[a-f\d]{8}(?:-[a-f\d]{4}){3}-[a-f\d]{12}$/i.test(matches[0].uuid)){
        throw Error('Expected one matching D1 database');
      }
      return matches[0].uuid;
    },
    async bindings(name){
      const worker='/workers/scripts/'+encodeURIComponent(name);
      const [settings,secrets]=await Promise.all([
        request(worker+'/settings','read Worker bindings'),
        request(worker+'/secrets','list Worker secrets')
      ]);
      if(!Array.isArray(settings?.bindings)||!Array.isArray(secrets))throw Error('Cloudflare did not return Worker bindings');
      return [...settings.bindings.filter(binding=>binding.type!=='secret_text'),...secrets];
    },
    async putSecret(worker,name,value){
      await request('/workers/scripts/'+encodeURIComponent(worker)+'/secrets','set the Worker secret',
        {name,text:value,type:'secret_text'},'PUT');
    },
    async query(database,sql,params=[]){
      const result=await request('/d1/database/'+database+'/query','access the D1 data',{sql,params});
      if(result?.length!==1||result[0].success!==true||!Array.isArray(result[0].results)){
        throw Error('D1 did not confirm the query');
      }
      return result[0].results;
    }
  };
}
