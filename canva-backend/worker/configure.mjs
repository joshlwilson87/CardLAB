import {readFile,writeFile} from 'node:fs/promises';
import {fileURLToPath} from 'node:url';

const template=new URL('../wrangler.jsonc',import.meta.url);
export const deploymentConfig=fileURLToPath(new URL('../wrangler.local.json',import.meta.url));

export async function configure(databaseId=process.env.CLOUDFLARE_D1_DATABASE_ID,{exportHosts,inheritVars=false}={}){
  if(!/^[a-f\d]{8}(?:-[a-f\d]{4}){3}-[a-f\d]{12}$/i.test(databaseId??'')||
     databaseId==='00000000-0000-0000-0000-000000000000'){
    throw Error('Set CLOUDFLARE_D1_DATABASE_ID to the cardlab-canva-db UUID');
  }
  const config=JSON.parse(await readFile(template,'utf8'));
  config.d1_databases[0].database_id=databaseId;
  if(inheritVars)config.vars={};
  if(exportHosts)config.vars.CANVA_EXPORT_HOSTS=exportHosts;
  await writeFile(deploymentConfig,JSON.stringify(config,null,2)+'\n',{mode:0o600});
  return config;
}

if(process.argv[1]===fileURLToPath(import.meta.url))await configure();
