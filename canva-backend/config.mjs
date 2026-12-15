export function canvaConfiguration(env){
  const required=name=>{if(!env[name])throw Error('Missing '+name);return env[name];};
  const key=required('CARDLAB_VAULT_KEY');
  if(!/^[a-fA-F0-9]{64}$/.test(key))throw Error('Vault key must be 32 bytes in hex');
  const redirectUri=required('CANVA_REDIRECT_URI'),url=new URL(redirectUri);
  if(url.protocol!=='https:'||url.pathname!=='/oauth/callback'||url.username||url.password||url.search||url.hash)throw Error('Invalid callback URL');
  const hosts=required('CANVA_EXPORT_HOSTS').split(',').map(x=>x.trim().toLowerCase());
  if(hosts.some(x=>!/^([a-z0-9-]+\.)+[a-z]{2,}$/.test(x)))throw Error('Expected exact export hostnames');
  return {publicEnrollment:env.CANVA_PUBLIC_ENROLLMENT==='true',returnNavigation:env.CANVA_RETURN_NAVIGATION==='true',brandTemplates:env.CANVA_BRAND_TEMPLATES==='true',key:Buffer.from(key,'hex'),redirectUri,hosts,clientId:required('CANVA_CLIENT_ID'),clientSecret:required('CANVA_CLIENT_SECRET')};
}
