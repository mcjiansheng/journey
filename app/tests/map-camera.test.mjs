import test from 'node:test';
import assert from 'node:assert/strict';
import {destinationKey,validCenter,planMapCamera,resolveMapCamera,cameraContext,currentCityFromAmap,staysInCity,cityBounds} from '../src/map-camera.js';
const nanjing={name:'南京',lng:118.7969,lat:32.0603};
const hangzhou={name:'杭州',lng:120.1551,lat:30.2741};
const beijing=[116.4074,39.9042];

test('first entry resolves the destination before a center is available, ahead of unrelated favorites',async()=>{
 const plan=planMapCamera({destination:' 南京 ',favorites:[{payload:hangzhou}]});
 assert.equal(plan.source,'destination');assert.equal(plan.center,undefined);assert.equal(plan.destination,'南京');
 let queried;
 const camera=await resolveMapCamera(plan,async value=>{queried=value;return nanjing});
 assert.equal(queried,'南京');assert.deepEqual(camera.center,[nanjing.lng,nanjing.lat]);
 assert.deepEqual(cameraContext(camera),{center:[nanjing.lng,nanjing.lat],zoom:12,cameraDestination:'南京',cameraSource:'destination'});
});
test('a marked viewport restores its exact position and zoom across leaving and returning',()=>{
 const saved={center:[118.81,32.08],zoom:16,cameraDestination:'南京',selected:hangzhou};
 const plan=planMapCamera({destination:'南京',saved});
 assert.equal(plan.source,'viewport');assert.deepEqual(plan.center,saved.center);assert.equal(plan.zoom,16);
 plan.center[0]=0;assert.equal(saved.center[0],118.81);
});
test('an unmarked legacy default and a changed destination require fresh destination resolution',async()=>{
 for(const saved of [{center:beijing,zoom:12},{center:[nanjing.lng,nanjing.lat],zoom:16,cameraDestination:'南京',selected:nanjing}]){
  const plan=planMapCamera({destination:'杭州',saved,favorites:[nanjing]});
  assert.equal(plan.source,'destination');assert.equal(plan.center,undefined);
  const camera=await resolveMapCamera(plan,async()=>hangzhou);
  assert.deepEqual(camera.center,[hangzhou.lng,hangzhou.lat]);assert.equal(camera.zoom,12);
 }
});
test('an explicit activity and a newer user selection override the saved viewport',()=>{
 const input={destination:'南京',saved:{center:beijing,cameraDestination:'南京'},activityPlace:hangzhou};
 assert.deepEqual(planMapCamera(input).center,[hangzhou.lng,hangzhou.lat]);
 const selected=planMapCamera({...input,userPlace:nanjing});
 assert.equal(selected.source,'place');assert.deepEqual(selected.center,[nanjing.lng,nanjing.lat]);
});
test('empty destinations fall back to the current city without geocoding',async()=>{
 const empty=planMapCamera({destination:'',saved:{center:beijing}});
 assert.equal(empty.source,'empty');assert.equal(empty.center,undefined);
 const fallback=await resolveMapCamera(empty,()=>assert.fail('must not geocode empty destination'),undefined,()=>nanjing);
 assert.equal(fallback.source,'current-city');assert.deepEqual(fallback.center,[nanjing.lng,nanjing.lat]);assert.equal(fallback.zoom,12);
 assert.equal(planMapCamera({destination:'',favorites:[nanjing]}).source,'favorite');
 const saved={center:[118.8,32.1],zoom:14,cameraDestination:''};
 assert.equal(planMapCamera({destination:null,saved}).source,'viewport');
});
test('invalid coordinates cannot become a saved viewport or a geocoded destination',async()=>{
 for(const point of [null,[118],['118',32],[181,32],[118,91],[NaN,32]])assert.equal(validCenter(point),false);
 const plan=planMapCamera({destination:'南京',saved:{center:[999,99],cameraDestination:'南京'}});
 assert.equal(plan.source,'destination');
 for(const value of [{lng:null,lat:null},null]){
  const fallback=await resolveMapCamera(plan,async()=>value,undefined,()=>hangzhou);
  assert.equal(fallback.source,'current-city');assert.deepEqual(fallback.center,[hangzhou.lng,hangzhou.lat]);
 }
 assert.throws(()=>cameraContext({center:beijing.slice(0,1)}),/坐标无效/);
 assert.equal(destinationKey(' 南京 '),'南京');
});
test('a cancelled geocode result never supplies a late camera center',async()=>{
 const abort=new AbortController();let finish;
 const pending=resolveMapCamera(planMapCamera({destination:'南京'}),()=>new Promise(resolve=>{finish=resolve}),abort.signal);
 abort.abort();finish(nanjing);
 await assert.rejects(pending,{name:'AbortError'});
 const alreadyCancelled=new AbortController();alreadyCancelled.abort();
 await assert.rejects(resolveMapCamera(planMapCamera({destination:'南京'}),()=>assert.fail('cancelled lookup'),alreadyCancelled.signal),{name:'AbortError'});
});
test('geocoding failures fall back to the user current city and retry destination on next unmoved entry',async()=>{
 const plan=planMapCamera({destination:'nju'});
 const fallback=await resolveMapCamera(plan,async()=>{throw new Error('地图查询未完成，请重试')},undefined,()=>currentCityFromAmap({getConfig:()=>({defaultLocation:[118.36,31.22,119.24,32.61,nanjing.lng,nanjing.lat]})}));
 assert.equal(fallback.source,'current-city');assert.deepEqual(fallback.center,[nanjing.lng,nanjing.lat]);assert.equal(fallback.zoom,12);
 const savedFallback=cameraContext(fallback);
 assert.equal(planMapCamera({destination:'nju',saved:savedFallback}).source,'destination');
 const moved={...savedFallback,cameraSource:'viewport',zoom:15};
 assert.equal(planMapCamera({destination:'nju',saved:moved}).source,'viewport');
 for(const invalid of [[0,0],[0,0,0,0,0,0],null,undefined,[-190,0]]){
  const zero=currentCityFromAmap({getConfig:()=>({defaultLocation:invalid})});
  assert.equal(zero.name,'当前城市');assert.equal(zero.lng,116.397128);assert.equal(zero.lat,39.916527);
 }
});
const changzhou={name:'常州',lng:119.9742,lat:31.8112},shanghai={name:'上海',lng:121.4737,lat:31.2304};
const cityLookup=async name=>({南京:nanjing,常州:changzhou,上海:shanghai})[name]||null;
test('several cities are looked up one by one and the first view covers all of them',async()=>{
 const queried=[],plan=planMapCamera({destination:'南京、常州、上海'});
 const camera=await resolveMapCamera(plan,async name=>{queried.push(name);return cityLookup(name)});
 assert.deepEqual(queried,['南京','常州','上海']);
 assert.deepEqual(camera.bounds,cityBounds([nanjing,changzhou,shanghai]));
 const [[west,south],[east,north]]=camera.bounds;
 for(const city of [nanjing,changzhou,shanghai])assert.ok(city.lng>west&&city.lng<east&&city.lat>south&&city.lat<north);
 assert.ok(camera.center[0]>nanjing.lng&&camera.center[0]<shanghai.lng);assert.ok(camera.zoom<12&&camera.zoom>=3);
 assert.equal(cameraContext(camera).cameraDestination,'南京、常州、上海');
});
test('cities that cannot be found leave the others on the map',async()=>{
 const partial=await resolveMapCamera(planMapCamera({destination:'南京、没有这座城、上海'}),async name=>{if(name==='没有这座城')throw new Error('地图查询未完成');return cityLookup(name)});
 assert.deepEqual(partial.bounds,cityBounds([nanjing,shanghai]));
 const single=await resolveMapCamera(planMapCamera({destination:'没有这座城、上海'}),cityLookup);
 assert.deepEqual(single.center,[shanghai.lng,shanghai.lat]);assert.equal(single.zoom,12);assert.equal(single.bounds,undefined);
 const none=await resolveMapCamera(planMapCamera({destination:'甲地、乙地'}),cityLookup,undefined,()=>hangzhou);
 assert.equal(none.source,'current-city');assert.deepEqual(none.center,[hangzhou.lng,hangzhou.lat]);
});
test('a chosen city holds while the map shows it and ends when the map moves elsewhere',()=>{
 const cities=[nanjing,changzhou,shanghai],stays=(center,zoom=12)=>staysInCity('常州',{cities,center,zoom});
 assert.equal(stays([changzhou.lng,changzhou.lat]),true);
 assert.equal(stays([120.0021,31.8263],15),true);
 assert.equal(stays([shanghai.lng,shanghai.lat]),false);assert.equal(stays([116.4074,39.9042]),false);
 assert.equal(stays([changzhou.lng,changzhou.lat],7),false);
 const zhuhai={name:'珠海',lng:113.5767,lat:22.2707},macau={name:'澳门',lng:113.5439,lat:22.1987};
 assert.equal(staysInCity('珠海',{cities:[zhuhai,macau],center:[macau.lng,macau.lat],zoom:13}),false);
 assert.equal(staysInCity('珠海',{cities:[zhuhai,macau],center:[zhuhai.lng,zhuhai.lat],zoom:13}),true);
 assert.equal(staysInCity('常州',{cities:[nanjing,{name:'常州'}],center:[shanghai.lng,shanghai.lat],zoom:12}),true);
});
test('unanswered lookups do not hold back the map once a single lookup would have timed out',async t=>{
 t.mock.timers.enable({apis:['setTimeout']});
 const pending=resolveMapCamera(planMapCamera({destination:'南京、常州、上海、苏州'}),name=>name==='南京'?cityLookup(name):new Promise(()=>{}));
 for(let i=0;i<10;i++)await Promise.resolve();
 t.mock.timers.tick(15000);const camera=await pending;
 assert.equal(camera.source,'destination');assert.deepEqual(camera.center,[nanjing.lng,nanjing.lat]);
});
