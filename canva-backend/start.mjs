import {configuration,service} from './server.mjs';
const config=configuration(process.env);
const {server,store}=service(config);
server.listen(config.port,'127.0.0.1',()=>console.log('CardLAB gateway listening on loopback port '+config.port));
let closing=false;
function shutdown(){
  if(closing)return;closing=true;
  server.close(()=>{store.close();process.exit(0);});
  setTimeout(()=>process.exit(1),35000).unref();
}
process.on('SIGTERM',shutdown);process.on('SIGINT',shutdown);
