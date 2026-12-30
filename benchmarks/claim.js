import {sleep} from 'k6';
import http from 'k6/http';
import exec from 'k6/execution';
import {Trend} from 'k6/metrics';
const n=+__ENV.N,v=+__ENV.V,run=__ENV.RUN;
const net=new Trend('request_ms',true),start=new Trend('post_start'),end=new Trend('post_end');
export const options={scenarios:{bench:{executor:'per-vu-iterations',vus:v,iterations:n,maxDuration:'120s'}},systemTags:['status','method','scenario']};
export default function(){
 const root='http://127.0.0.1:18088/api/quota/packages/';
 const i=exec.scenario.iterationInTest;
 if(__ITER===0){sleep(__VU/500);http.get(root+'1001');sleep(Math.max(0,(exec.scenario.startTime+2300-Date.now())/1000));}
 const t=Date.now();
 const r=http.post(root+__ENV.PKG+'/claim',JSON.stringify({tenantId:__ENV.MODE==='dup'?'same':'tenant'+i}),{headers:{'Content-Type':'application/json'},timeout:'15s'});
 const e=Date.now();
 let code='err'+r.status;
 try{const b=r.json();if(r.status===200 && b.code)code=(b.code==='QUEUED'&&(!b.success || !b.orderNo))?'invalid':b.code;}catch(_){}
 net.add(r.timings.duration,{outcome:code});start.add(t);end.add(e);
}
export function handleSummary(data){return {[run+'.json']:JSON.stringify({metrics:data.metrics,state:data.state},null,2)};}
