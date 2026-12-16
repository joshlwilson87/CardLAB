// Server only. Never expose credentials or upstream tokens to Android.
import {randomBytes,createHash} from 'node:crypto';
import {readJson} from './body.mjs';
const api='https://api.canva.com/rest/v1/';
export function pkce(){
  const verifier=randomBytes(48).toString('base64url');
  return {verifier,challenge:createHash('sha256').update(verifier).digest('base64url'),state:randomBytes(32).toString('base64url')};
}
export function authorizationUrl({clientId,redirectUri,state,challenge,brandTemplates=false,basic=false}){
  const u=new URL('https://www.canva.com/api/oauth/authorize');
  u.search=new URLSearchParams({client_id:clientId,redirect_uri:redirectUri,response_type:'code',state,code_challenge:challenge,code_challenge_method:'S256',scope:'design:content:write design:content:read design:meta:read'+(basic?'':' asset:write asset:read')+
    (brandTemplates ? ' brandtemplate:meta:read brandtemplate:content:read' : '')});
  return u.toString();
}
export function adapter({clientId,clientSecret,redirectUri,fetcher=fetch}){
  if(!clientId||!clientSecret||!redirectUri)throw Error('Missing server configuration');
  async function request(path,{token,method='GET',body,form,bytes}={}){
    const headers={Accept:'application/json'};
    if(form){headers.Authorization='Basic '+Buffer.from(clientId+':'+clientSecret).toString('base64');headers['Content-Type']='application/x-www-form-urlencoded';}
    else {if(!token)throw Error('Missing Canva token');headers.Authorization='Bearer '+token;if(body)headers['Content-Type']='application/json';}
    if(bytes){
      headers['Content-Type']='application/octet-stream';
      headers['Asset-Upload-Metadata']=JSON.stringify({name_base64:Buffer.from('CardLAB playlist cover.jpg').toString('base64')});
    }
    const r=await fetcher(new URL(path,api),{method,headers,body:form?new URLSearchParams(form):bytes ?? (body ? JSON.stringify(body) : undefined),redirect:'error',signal:AbortSignal.timeout(20000)});
    if(!r.ok){
      r.body?.cancel().catch(()=>{});
      throw new CanvaHttpError(r.status);
    }
    if(r.status===204||path==='oauth/revoke')return;
    return readJson(r,262144);
  }
  return {
    exchange:(code,verifier)=>request('oauth/token',{method:'POST',form:{grant_type:'authorization_code',code,code_verifier:verifier,redirect_uri:redirectUri}}),
    revoke:refreshToken=>request('oauth/revoke',{method:'POST',form:{token:refreshToken}}),
    refresh:refreshToken=>request('oauth/token',{method:'POST',form:{grant_type:'refresh_token',refresh_token:refreshToken}}),
    async templates(token,query,continuation){
      const params=new URLSearchParams({limit:'25'});
      if(query)params.set('query',query);
      if(continuation)params.set('continuation',continuation);
      return request('brand-templates?'+params,{token});
    },
    async dataset(token,id){
      const {dataset}=await request('brand-templates/'+encodeURIComponent(id)+'/dataset',{token});
      return dataset;
    },
    async uploadCover(token,bytes){
      const {job}=await request('asset-uploads',{token,method:'POST',bytes});
      return job;
    },
    async uploadStatus(token,id){
      const {job}=await request('asset-uploads/'+encodeURIComponent(id),{token});
      return job;
    },
    async autofill(token,templateId,title,data){
      const {job}=await request('autofills',{token,method:'POST',body:{
        type:'create_from_brand_template',brand_template_id:templateId,title,data
      }});
      return job;
    },
    async autofillStatus(token,id){
      const {job}=await request('autofills/'+encodeURIComponent(id),{token});
      return job;
    },
    async currentUser(token){
      const {team_user}=await request('users/me',{token});
      return team_user;
    },
    async editor(token,id){
      const {design}=await request('designs/'+encodeURIComponent(id),{token});
      return design.urls.edit_url;
    },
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

export class CanvaHttpError extends Error {
  constructor(status){super('Canva HTTP '+status);this.status=status;}
}
