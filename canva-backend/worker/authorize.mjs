import {execFileSync} from 'node:child_process';
import {appendFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';

const requestPath='canva-backend/operator-request.txt';
const requestPattern=/^(none|deploy|deploy-and-provision|provision|revoke|provision-family|split-family-canva|deploy-metadata|enable-family-metadata) ([0-9]{1,9})\n?$/;

export function authorize({paths,before,after}){
  if(paths.length!==1||paths[0]!==requestPath)throw Error('Change only the operator request file');
  const prior=requestPattern.exec(before),next=requestPattern.exec(after);
  if(!prior||!next||next[1]==='none'||Number(next[2])!==Number(prior[2])+1){
    throw Error('Choose an operator action and advance the request number by one');
  }
  return next[1];
}

if(process.argv[1]===fileURLToPath(import.meta.url)){
  function git(...args){return execFileSync('git',args,{encoding:'utf8'});}
  const before=git('rev-parse','HEAD^').trim();
  if(before!==process.env.BEFORE_SHA||git('rev-parse','HEAD').trim()!==process.env.GITHUB_SHA){
    throw Error('Authorize with a single direct commit to the Studio branch');
  }
  const action=authorize({
    paths:git('diff','--name-only',before,'HEAD').trim().split('\n'),
    before:git('show',before+':'+requestPath),
    after:git('show','HEAD:'+requestPath)
  });
  appendFileSync(process.env.GITHUB_OUTPUT,'action='+action+'\n');
}
