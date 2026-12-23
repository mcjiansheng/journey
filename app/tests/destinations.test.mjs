import test from 'node:test';
import assert from 'node:assert/strict';
import {MAX_CITIES,splitDestinations,tooManyDestinations,eachCity,mergeCityPlaces,addressWithCity,transitPlan} from '../src/destinations.js';

test('a destination lists its cities in the written order, once each',()=>{
 for(const text of ['南京、常州、上海','南京,常州，上海','南京;常州；上海','南京/常州|上海',' 南京 、 常州、、上海、','南京、常州、上海、南京'])assert.deepEqual(splitDestinations(text),['南京','常州','上海'],text);
 assert.deepEqual(splitDestinations('南京'),['南京']);
 for(const empty of ['',' 、，',null,undefined,42])assert.deepEqual(splitDestinations(empty),[]);
});
test('levels, spaces and names that contain connecting words stay one destination',()=>{
 for(const text of ['云南·大理','New York','呼和浩特','江苏 南京','南京-常州'])assert.deepEqual(splitDestinations(text),[text]);
});
test('the number of cities is bounded and an overlong list is reported',()=>{
 const names=Array.from({length:MAX_CITIES+3},(_,index)=>`城市${index}`);
 assert.equal(splitDestinations(names.join('、')).length,MAX_CITIES);
 assert.equal(tooManyDestinations(names.join('、')),true);assert.equal(tooManyDestinations(names.slice(0,MAX_CITIES).join('、')),false);
});
test('cities are queried two at a time, in order, and one failure leaves the others usable',async()=>{
 let running=0,peak=0;
 const outcomes=await eachCity(['南京','常州','上海','苏州'],async name=>{running++;peak=Math.max(peak,running);await new Promise(resolve=>setTimeout(resolve,name==='南京'?20:5));running--;if(name==='常州')throw new Error('查询失败');return name+'市';});
 assert.equal(peak,2);assert.equal(outcomes[0].value,'南京市');assert.equal(outcomes[1].error.message,'查询失败');assert.deepEqual(outcomes.slice(2).map(o=>o.value),['上海市','苏州市']);
});
test('results of several cities alternate, exact names lead and a repeated place appears once',()=>{
 const poi=(id,name)=>({id,name});
 const merged=mergeCityPlaces([[poi('n1','外滩咖啡'),poi('n2','外滩酒店')],[],[poi('s1','外滩'),poi('n1','外滩咖啡'),poi('s2','外滩源')]],'外滩');
 assert.deepEqual(merged.map(p=>p.id),['s1','n1','n2','s2']);
 const unnamed=mergeCityPlaces([[{name:'码头',location:'1,2'}],[{name:'码头',location:'1,2'},{name:'码头',location:'3,4'}]],'x');assert.equal(unnamed.length,2);
});
test('an address gains the city and district it does not already mention',()=>{
 assert.equal(addressWithCity({cityname:'南京市',adname:'玄武区',address:'中山东路321号'}),'南京市玄武区中山东路321号');
 assert.equal(addressWithCity({cityname:'南京市',adname:'玄武区',address:'玄武区中山东路321号'}),'南京市玄武区中山东路321号');
 assert.equal(addressWithCity({cityname:'上海市',adname:'黄浦区',address:'上海市黄浦区中山东一路'}),'上海市黄浦区中山东一路');
 assert.equal(addressWithCity({cityname:[],adname:undefined,address:[]}),'');assert.equal(addressWithCity({cityname:'常州市',adname:'新北区',address:[]}),'常州市新北区');
});
test('a transit answer yields time, distance and the line through walks, buses and trains',()=>{
 const answer={status:'1',route:{transits:[{duration:'7261',distance:'301000',segments:[
  {walking:{steps:[{polyline:'118.79,32.08;118.80,32.09'}]},bus:{buslines:[]},railway:{spaces:[]}},
  {walking:[],bus:{buslines:[]},railway:{name:'G7001',departure_stop:{location:'118.80,32.09'},via_stops:[{location:'119.97,31.78'}],arrival_stop:{location:'121.45,31.25'}}},
  {walking:[],bus:{buslines:[{polyline:'121.45,31.25;121.47,31.23'}]},railway:[]}]}]}};
 assert.deepEqual(transitPlan(answer),{minutes:122,distance:301000,path:[[118.79,32.08],[118.8,32.09],[118.8,32.09],[119.97,31.78],[121.45,31.25],[121.45,31.25],[121.47,31.23]]});
 for(const none of [null,{},{route:{transits:[]}},{route:[]},{route:{transits:[{duration:[]}]}}])assert.equal(transitPlan(none),null);
});
