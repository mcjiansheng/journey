import {test,expect} from '@playwright/test';
import {mkdirSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {createApp,shutdownServer} from '../../server/index.mjs';

// The real AMap SDK draws and moves the map; its search, geocoding and route answers are fixtures.
let app,server,base;
test.beforeEach(async()=>{
 app=createApp({distPath:fileURLToPath(new URL('../../dist/',import.meta.url)),databasePath:':memory:',securityPath:':memory:'});
 server=await new Promise(resolve=>{const listener=app.listen(0,'127.0.0.1',()=>resolve(listener))});
 base=`http://127.0.0.1:${server.address().port}`;app.locals.config.appOrigin=base;
});
test.afterEach(async()=>{if(server)await shutdownServer(server,app)});
const evidence='../.local/evidence/1222-多城市目的地';mkdirSync(evidence,{recursive:true});

const CITIES={南京:{point:[118.7969,32.0603],adcode:'320100',citycode:'025',cityname:'南京市',adname:'玄武区'},常州:{point:[119.9742,31.8112],adcode:'320400',citycode:'0519',cityname:'常州市',adname:'新北区'},上海:{point:[121.4737,31.2304],adcode:'310000',citycode:'021',cityname:'上海市',adname:'黄浦区'}};
const ok=extra=>({status:'1',info:'OK',infocode:'10000',...extra});
function fulfillAmap(route,data){
 const callback=new URL(route.request().url()).searchParams.get('callback');
 return route.fulfill({status:200,contentType:callback?'application/javascript':'application/json',body:callback?`${callback}(${JSON.stringify(data)})`:JSON.stringify(data)});
}
const poi=(city,name,index=0)=>({id:`B${CITIES[city].adcode}${name}`,name,address:`测试路${index+1}号`,type:'风景名胜',typecode:'110000',location:CITIES[city].point.map(value=>(value+.01*(index+1)).toFixed(4)).join(','),cityname:CITIES[city].cityname,adname:CITIES[city].adname,adcode:CITIES[city].adcode,citycode:CITIES[city].citycode,pname:'',tel:[]});
const nearest=([lng,lat])=>Object.values(CITIES).toSorted((a,b)=>Math.hypot(a.point[0]-lng,a.point[1]-lat)-Math.hypot(b.point[0]-lng,b.point[1]-lat))[0];

async function mockAmap(page){
 const calls={geocode:[],search:[],suggest:[],transit:[]};
 const query=route=>new URL(route.request().url()).searchParams;
 await page.route('**/_AMapService/v3/geocode/geo?**',route=>{
  const address=query(route).get('address'),city=CITIES[address];calls.geocode.push(address);
  return fulfillAmap(route,city?ok({count:'1',geocodes:[{formatted_address:city.cityname,country:'中国',province:city.cityname,city:city.cityname,citycode:city.citycode,district:[],township:[],neighborhood:{name:[],type:[]},building:{name:[],type:[]},street:[],number:[],adcode:city.adcode,location:city.point.join(','),level:'市'}]}):ok({count:'0',geocodes:[]}));
 });
 await page.route('**/_AMapService/v3/place/text?**',route=>{
  const city=query(route).get('city'),keywords=query(route).get('keywords');calls.search.push(city);
  return fulfillAmap(route,CITIES[city]?ok({count:'2',suggestion:{keywords:[],cities:[]},pois:[poi(city,`${city}${keywords}`),...(city==='上海'?[poi(city,keywords,1)]:[poi(city,`${city}${keywords}分馆`,1)])]}):ok({count:'0',suggestion:{keywords:[],cities:[]},pois:[]}));
 });
 await page.route('**/_AMapService/v3/assistant/inputtips?**',route=>{calls.suggest.push(query(route).get('city'));return fulfillAmap(route,ok({count:'0',tips:[]}));});
 await page.route('**/_AMapService/v3/place/detail?**',route=>fulfillAmap(route,ok({count:'0',pois:[]})));
 await page.route('**/_AMapService/v3/geocode/regeo?**',route=>{
  const city=nearest(query(route).get('location').split(',').map(Number));
  return fulfillAmap(route,ok({regeocode:{formatted_address:city.cityname,addressComponent:{country:'中国',province:city.cityname,city:[],citycode:city.citycode,district:city.adname,adcode:city.adcode,township:'',towncode:'',neighborhood:{name:[],type:[]},building:{name:[],type:[]},streetNumber:{street:[],number:[],location:'1,1',direction:[],distance:[]}},roads:[],roadinters:[],pois:[],aois:[]}}));
 });
 await page.route('**/_AMapService/v3/direction/transit/integrated?**',route=>{
  const params=query(route);calls.transit.push({city:params.get('city'),cityd:params.get('cityd')});
  return fulfillAmap(route,ok({count:'1',route:{transits:[{duration:'6000',distance:'300000',segments:[{walking:[],bus:{buslines:[]},railway:{name:'G7001',departure_stop:{location:'118.7980,32.0870'},via_stops:[],arrival_stop:{location:'121.4550,31.2490'}}}]}]}}));
 });
 await page.route('**/_AMapService/v3/direction/walking?**',route=>fulfillAmap(route,ok({count:'0',route:{paths:[]}})));
 return calls;
}
async function setup(page,{destination='南京、常州、上海',places=[],width=1440,height=900}={}){
 const calls=await mockAmap(page);
 // The app loads SDK plugins before it creates the map, which leaves time to record the instance.
 await page.addInitScript(()=>{const timer=setInterval(()=>{const Map=window.AMap?.Map;if(!Map)return;clearInterval(timer);window.AMap.Map=new Proxy(Map,{construct(Target,args){return window.__map=Reflect.construct(Target,args);}});},1);});
 await page.setViewportSize({width,height});await page.goto(base);
 await page.evaluate(async({destination,places})=>{
  const auth=await fetch('/api/auth/register',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({identifier:`map-cities-${crypto.randomUUID()}@example.test`,password:'JourneyCities2026!',displayName:'多城市验收'})}).then(r=>r.json());
  const headers={'Content-Type':'application/json','X-CSRF-Token':auth.csrfToken};
  const snapshot=await fetch('/api/trips',{method:'POST',headers,body:JSON.stringify({id:crypto.randomUUID(),name:'沪宁线三城',teamMode:'admin',timezone:'Asia/Shanghai',currency:'CNY',dayCount:3,startDate:'2027-01-01',destination})}).then(r=>r.json());
  const lease=await fetch('/api/clock',{method:'POST',headers,body:JSON.stringify({deviceId:crypto.randomUUID()})}).then(r=>r.json());
  const day=snapshot.objects.filter(o=>o.kind==='day').sort((a,b)=>a.payload.ordinal-b.payload.ordinal)[0];
  for(const [index,[name,[lng,lat]]] of places.entries()){
   const response=await fetch(`/api/trips/${snapshot.trip.id}/operations`,{method:'POST',headers,body:JSON.stringify({id:crypto.randomUUID(),objectId:crypto.randomUUID(),kind:'create',objectType:'activity',patch:{title:name,dayId:day.id,order:index*1024,place:{name,address:'',lng,lat,provider:null,providerPlaceId:null,category:'景点',sourceUrl:'',fetchedAt:null,coordSystem:'GCJ-02'}},clock:{leaseId:lease.leaseId,elapsedMs:index,uncertaintyMs:0}})});
   if(!response.ok)throw new Error(await response.text());
  }
  await fetch('/api/navigation',{method:'PUT',headers,body:JSON.stringify({lastTripId:snapshot.trip.id})});
 },{destination,places});
 await page.reload();return calls;
}
const nav=page=>page.getByRole('navigation',{name:page.viewportSize().width<=760?'手机主导航':'主导航',exact:true});
async function openMap(page){
 await page.getByRole('button',{name:/继续旅程/}).click();
 await nav(page).getByRole('button',{name:'地图',exact:true}).click();
 await expect.poll(()=>page.evaluate(()=>!!window.__map),{timeout:30000}).toBe(true);
 await expect(page.getByText('正在定位地图…',{exact:true})).toHaveCount(0,{timeout:30000});
}
const switcher=page=>page.getByRole('group',{name:'切换城市'});
const chip=(page,name)=>switcher(page).getByRole('button',{name,exact:true});
const view=page=>page.evaluate(()=>({zoom:window.__map.getZoom(),center:[window.__map.getCenter().lng,window.__map.getCenter().lat]}));
// Every given city lies in the part of the map that no panel covers.
async function expectInOpenArea(page,names){
 await expect.poll(()=>page.evaluate(({points,mobile})=>{
  const dock=document.querySelector('.map-top-dock').getBoundingClientRect(),panel=document.querySelector('.map-panel').getBoundingClientRect(),peek=document.querySelector('.map-peek-bar')?.getBoundingClientRect();
  const left=mobile?0:panel.right,top=mobile?dock.bottom:0,bottom=mobile&&peek?peek.top:innerHeight;
  return points.every(point=>{const p=window.__map.lngLatToContainer(point);return p.x>left&&p.x<innerWidth&&p.y>top&&p.y<bottom;});
 },{points:names.map(name=>CITIES[name].point),mobile:page.viewportSize().width<=760}),{timeout:10000}).toBe(true);
}

for(const [width,height] of [[390,844],[1440,900]])test(`the map frames every city and jumps between them at ${width}px`,async({page})=>{
 test.setTimeout(120000);const calls=await setup(page,{width,height});await openMap(page);
 await expect(switcher(page).getByRole('button')).toHaveText(['全部','南京','常州','上海']);
 await expect(chip(page,'全部')).toHaveAttribute('aria-pressed','true');
 await expectInOpenArea(page,['南京','常州','上海']);expect((await view(page)).zoom).toBeLessThan(10);
 expect(calls.geocode).toEqual(['南京','常州','上海']);
 await page.waitForTimeout(1500);await page.screenshot({path:`${evidence}/全部-${width}.png`,scale:'css'});
 for(const city of ['常州','上海']){
  await chip(page,city).click();await expect(chip(page,city)).toHaveAttribute('aria-pressed','true');await expect(chip(page,'全部')).toHaveAttribute('aria-pressed','false');
  await expect.poll(async()=>(await view(page)).zoom).toBe(12);await expectInOpenArea(page,[city]);
  await page.waitForTimeout(600);await expect(chip(page,city)).toHaveAttribute('aria-pressed','true');
 }
 await page.waitForTimeout(1200);await page.screenshot({path:`${evidence}/上海-${width}.png`,scale:'css'});
 await chip(page,'全部').click();await expectInOpenArea(page,['南京','常州','上海']);await expect(chip(page,'全部')).toHaveAttribute('aria-pressed','true');
 // Switching again while the map is still moving ends at the last city chosen.
 await chip(page,'常州').click();await page.waitForTimeout(150);await chip(page,'上海').click();await page.waitForTimeout(1800);
 await expect(chip(page,'上海')).toHaveAttribute('aria-pressed','true');expect((await view(page)).zoom).toBe(12);await expectInOpenArea(page,['上海']);
 // Positions found once are reused.
 expect(calls.geocode).toHaveLength(3);
});

test('places are searched in the chosen city, or in all of them with the city named',async({page})=>{
 test.setTimeout(120000);const calls=await setup(page);await openMap(page);
 const input=page.getByRole('textbox',{name:'搜索地点',exact:true});
 await input.fill('博物馆');await expect(page.locator('.map-result')).toHaveCount(6);
 expect(calls.search).toEqual(['南京','常州','上海']);expect(calls.suggest).toEqual([]);
 await expect(page.locator('.map-result strong')).toHaveText(['博物馆','南京博物馆','常州博物馆','上海博物馆','南京博物馆分馆','常州博物馆分馆']);
 await expect(page.locator('.map-result').first()).toContainText('上海市黄浦区测试路2号');
 await page.screenshot({path:`${evidence}/全部城市搜索-1440.png`,scale:'css'});
 calls.search.length=0;await chip(page,'常州').click();
 await expect(page.locator('.map-result strong')).toHaveText(['常州博物馆','常州博物馆分馆']);
 expect(calls.search).toEqual(['常州']);expect(calls.suggest).toEqual(['常州']);
 // Opening a result nearby keeps the city, so going back searches the same area.
 await page.locator('.map-result').first().click();await expect(page.getByRole('heading',{name:'常州博物馆',exact:true})).toBeVisible();
 await expect.poll(async()=>(await view(page)).zoom).toBeGreaterThanOrEqual(15);await page.waitForTimeout(500);
 await expect(chip(page,'常州')).toHaveAttribute('aria-pressed','true');
 await input.click();await expect(page.locator('.map-result strong')).toHaveText(['常州博物馆','常州博物馆分馆']);expect([...new Set(calls.search)]).toEqual(['常州']);
});

test('phone search keeps the city switch above the results',async({page})=>{
 test.setTimeout(120000);const calls=await setup(page,{width:390,height:844});await openMap(page);
 await page.getByRole('textbox',{name:'搜索地点',exact:true}).fill('公园');await expect(page.locator('.map-result')).toHaveCount(6);
 const row=await switcher(page).boundingBox(),surface=await page.locator('.map-sheet-surface').boundingBox();expect(surface.y).toBeGreaterThanOrEqual(row.y+row.height);
 await page.screenshot({path:`${evidence}/手机搜索-390.png`,scale:'css'});
 calls.search.length=0;await chip(page,'南京').click();await expect(page.locator('.map-result strong')).toHaveText(['南京公园','南京公园分馆']);expect(calls.search).toEqual(['南京']);
});

test('the chosen city ends when the map moves elsewhere and closes the open place when switched',async({page})=>{
 test.setTimeout(120000);await setup(page,{places:[['夫子庙',[118.789,32.0207]],['外滩',[121.4903,31.2363]]]});await openMap(page);
 // The first view with places covers both of them, clear of the panel.
 await expectInOpenArea(page,['南京','上海']);
 await chip(page,'南京').click();await expect.poll(async()=>(await view(page)).zoom).toBe(12);await expectInOpenArea(page,['南京']);
 await page.evaluate(point=>window.__map.setZoomAndCenter(13,point,true),CITIES.上海.point);
 await expect(chip(page,'全部')).toHaveAttribute('aria-pressed','true');
 await page.locator('.route-marker').filter({visible:true}).last().click();await expect(page.getByRole('heading',{name:'外滩',exact:true})).toBeVisible();
 await chip(page,'南京').click();await expect(page.getByRole('heading',{name:'外滩',exact:true})).toHaveCount(0);await expectInOpenArea(page,['南京']);
});

test('the end of an earlier move does not undo the city just chosen',async({page})=>{
 test.setTimeout(120000);await setup(page);await openMap(page);await expectInOpenArea(page,['南京','常州','上海']);
 // The city is chosen, the map has not left yet, and only now the previous move reports its end.
 await page.evaluate(async()=>{[...document.querySelectorAll('.map-city-track button')].find(b=>b.textContent==='常州').click();await new Promise(resolve=>setTimeout(resolve,25));window.__map.emit('moveend',{type:'moveend'});});
 await expect.poll(async()=>(await view(page)).zoom).toBe(12);await expect(chip(page,'常州')).toHaveAttribute('aria-pressed','true');
 // Once there, moving away counts at once.
 await page.evaluate(point=>window.__map.setZoomAndCenter(13,point,true),CITIES.南京.point);await expect(chip(page,'全部')).toHaveAttribute('aria-pressed','true');
});

test('a city the map cannot find says so and leaves the others usable',async({page})=>{
 test.setTimeout(120000);await setup(page,{destination:'南京、没有这座城'});await openMap(page);
 await expectInOpenArea(page,['南京']);await chip(page,'没有这座城').click();
 await expect(page.getByRole('alert')).toHaveText('地图上没有找到没有这座城，请检查目的地名称');
 await chip(page,'南京').click();await expect(page.getByRole('alert')).toHaveCount(0);await expectInOpenArea(page,['南京']);
});

test('a single destination has no city switch',async({page})=>{
 test.setTimeout(120000);await setup(page,{destination:'南京'});await openMap(page);
 await expect(page.getByRole('textbox',{name:'搜索地点',exact:true})).toBeVisible();await expect(switcher(page)).toHaveCount(0);
 await expect.poll(async()=>(await view(page)).zoom).toBe(12);
});

test('public transport between two cities is asked with both cities',async({page})=>{
 test.setTimeout(120000);const calls=await setup(page,{places:[['夫子庙',[118.789,32.0207]],['外滩',[121.4903,31.2363]]]});
 await page.getByRole('button',{name:/继续旅程/}).click();await expect(page.locator('.activity-card')).toHaveCount(2);
 await page.locator('.route-row').last().click();const dialog=page.getByRole('dialog');
 await dialog.getByLabel('交通方式').selectOption('transit');await dialog.getByRole('button',{name:'重新估算',exact:true}).click();await expect(dialog).toHaveCount(0);
 expect(calls.transit).toEqual([{city:'025',cityd:'021'}]);
 await expect(page.locator('.route-row').filter({hasText:'100 分钟'})).toHaveCount(1);
});

test('creating a trip through several cities shows what was recognised',async({page})=>{
 await mockAmap(page);await page.setViewportSize({width:390,height:844});await page.goto(base);
 await page.evaluate(()=>fetch('/api/auth/register',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({identifier:`create-cities-${crypto.randomUUID()}@example.test`,password:'JourneyCities2026!',displayName:'多城市验收'})}).then(r=>r.json()));
 await page.reload();await page.getByRole('button',{name:'创建旅程',exact:true}).click();
 const dialog=page.getByRole('dialog'),field=dialog.getByLabel('目的地',{exact:true}),create=dialog.getByRole('button',{name:'创建旅程',exact:true});
 await dialog.getByLabel('旅程名称').fill('沪宁线');await dialog.getByLabel('出发日期').fill('2027-01-01');await dialog.getByLabel('结束日期').fill('2027-01-03');
 await field.fill('上海、东京');await expect(dialog.getByText('2 个城市 · 时区按第一站上海：北京时间（UTC+08:00）',{exact:true})).toBeVisible();
 await field.fill(Array.from({length:13},(_,index)=>`城市${index+1}`).join('、'));await expect(dialog.getByRole('alert')).toHaveText('最多填写 12 个城市');
 await create.click();await expect(dialog).toBeVisible();await expect(field).toBeFocused();
 await field.fill('南京、常州、上海');await expect(dialog.getByText('3 个城市 · 北京时间（UTC+08:00）',{exact:true})).toBeVisible();
 await page.screenshot({path:`${evidence}/创建旅程-390.png`,scale:'css'});
 await create.click();await expect(dialog).toHaveCount(0);
 const trip=await page.evaluate(async()=>(await fetch('/api/trips').then(r=>r.json())).trips[0]);
 expect(trip.destination).toBe('南京、常州、上海');expect(trip.timezone).toBe('Asia/Shanghai');
});

test('adding a city in the trip settings updates the retained map',async({page})=>{
 test.setTimeout(120000);await setup(page,{destination:'南京',width:390,height:844});await openMap(page);await expect(switcher(page)).toHaveCount(0);
 await nav(page).getByRole('button',{name:'旅程设置',exact:true}).click();
 const field=page.getByRole('textbox',{name:'目的地',exact:true});await expect(page.getByText('多个城市用顿号分隔',{exact:true})).toBeVisible();
 await field.fill(Array.from({length:13},(_,index)=>`城市${index+1}`).join('、'));await field.blur();await expect(page.getByRole('alert')).toHaveText('目的地最多填写 12 个城市。');
 await field.fill('南京、常州');await field.blur();await expect(page.getByRole('alert')).toHaveCount(0);
 await page.screenshot({path:`${evidence}/旅程设置-390.png`,scale:'css'});
 await page.setViewportSize({width:1440,height:900});await page.screenshot({path:`${evidence}/旅程设置-1440.png`,scale:'css'});await page.setViewportSize({width:390,height:844});
 await nav(page).getByRole('button',{name:'地图',exact:true}).click();
 await expect(switcher(page).getByRole('button')).toHaveText(['全部','南京','常州']);await expect(page.getByText('正在定位地图…',{exact:true})).toHaveCount(0,{timeout:30000});
 await expectInOpenArea(page,['南京','常州']);
 await chip(page,'常州').click();await expect.poll(async()=>(await view(page)).zoom).toBe(12);
 // Personal map state is saved shortly after the last change; the next visit restores the city with it.
 await expect.poll(()=>page.evaluate(async()=>{const map=Object.values((await fetch('/api/trips').then(r=>r.json())).navigation.contexts)[0]?.map;return map?.zoom===12&&map.city;})).toBe('常州');
 await page.reload();if(!await page.locator('.journey-map').isVisible())await page.getByRole('button',{name:/继续旅程/}).click();
 await expect(chip(page,'常州')).toHaveAttribute('aria-pressed','true');await expect(page.getByText('正在定位地图…',{exact:true})).toHaveCount(0,{timeout:30000});await expect(chip(page,'常州')).toHaveAttribute('aria-pressed','true');
});

test('many cities scroll sideways in one row and the chosen one stays visible',async({page})=>{
 test.setTimeout(120000);await setup(page,{destination:'南京、甲城、乙城、丙城、丁城、戊城、己城、常州、上海',width:390,height:844});await page.emulateMedia({colorScheme:'dark'});await openMap(page);
 const row=switcher(page),box=await row.boundingBox();expect(box.x).toBeGreaterThanOrEqual(0);expect(box.x+box.width).toBeLessThanOrEqual(390);expect(box.height).toBeLessThanOrEqual(44);
 expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBe(390);
 await chip(page,'上海').click();await expect.poll(async()=>{const c=await chip(page,'上海').boundingBox();return c.x>=box.x&&c.x+c.width<=box.x+box.width+1;}).toBe(true);
 await expect.poll(async()=>(await view(page)).zoom).toBe(12);await page.waitForTimeout(1200);await page.screenshot({path:`${evidence}/多城市滚动-深色-390.png`,scale:'css'});
});
