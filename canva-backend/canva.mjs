// Node 22+, server only. Never expose credentials or upstream tokens to Android.
import {randomBytes,createHash} from 'node:crypto';
const api='https://api.canva.com/rest/v1/';
export function pkce(){
  const verifier=randomBytes(48).toString('base64url');
  return {verifier,challenge:createHash('sha256').update(verifier).digest('base64url'),state:randomBytes(32).toString('base64url')};
}
export function authorizationUrl({clientId,redirectUri,state,challenge}){
  const u=new URL('https://www.canva.com/api/oauth/authorize');
  u.search=new URLSearchParams({client_id:clientId,redirect_uri:redirectUri,response_type:'code',state,code_challenge:challenge,code_challenge_method:'S256',scope:'design:content:write design:content:read design:meta:read asset:write asset:read'});
  return u.toString();
}
export function adapter({clientId,clientSecret,redirectUri,fetcher=fetch}){
  if(!clientId||!clientSecret||!redirectUri)throw Error('Missing server configuration');
  async function request(path,{token,method='GET',body,form}={}){
    const headers={Accept:'application/json'};
    if(form){headers.Authorization='Basic '+Buffer.from(clientId+':'+clientSecret).toString('base64');headers['Content-Type']='application/x-www-form-urlencoded';}
    else {if(!token)throw Error('Missing Canva token');headers.Authorization='Bearer '+token;if(body)headers['Content-Type']='application/json';}
    const r=await fetcher(new URL(path,api),{method,headers,body:form?new URLSearchParams(form):body?JSON.stringify(body):undefined,redirect:'error',signal:AbortSignal.timeout(20000)});
    if(!r.ok)throw Error('Canva HTTP '+r.status);
    return r.json();
  }
  return {
    exchange:(code,verifier)=>request('oauth/token',{method:'POST',form:{grant_type:'authorization_code',code,code_verifier:verifier,redirect_uri:redirectUri}}),
    refresh:refreshToken=>request('oauth/token',{method:'POST',form:{grant_type:'refresh_token',refresh_token:refreshToken}}),
    async create(token,{title,width,height,assetId}){
      if(!Number.isInteger(width)||!Number.isInteger(height)||width<40||height<40||width>8000||height>8000||width*height>25000000)throw Error('Invalid design dimensions');
      const body={design_type:{type:'custom',width,height},title:String(title).slice(0,255)};
      if(assetId)body.asset_id=assetId;
      const {design}=await request('designs',{token,method:'POST',body});
      return {id:design.id,editUrl:design.urls.edit_url};
    },
    async export(token,id){const {job}=await request('exports',{token,method:'POST',body:{design_id:id,format:{type:'png'}}});return job.id;},
    async status(token,id){const {job}=await request('exports/'+encodeURIComponent(id),{token});return job;}
  };
}
