import AMapLoader from '@amap/amap-jsapi-loader';
import { api } from './sync';
import { knownTripTimezone, timezoneFromGeocodes } from './destination-timezone.js';
import {
  splitDestinations,
  eachCity,
  mergeCityPlaces,
  addressWithCity,
  transitPlan,
} from './destinations.js';
import { normalizePlaceInformation } from './place-information.js';

let promise;
export async function loadAmap(config) {
  if (!promise)
    promise = (async () => {
      const c = config || (await api('/api/config'));
      if (!c.amapKey) throw new Error('地图暂时无法载入，请稍后重试');
      window._AMapSecurityConfig = {
        serviceHost:
          location.origin + import.meta.env.BASE_URL.replace(/\/$/, '') + '/_AMapService',
      };
      const AMap = await AMapLoader.load({ key: c.amapKey, version: '2.0' });
      const plugins = [
        'AMap.PlaceSearch',
        'AMap.AutoComplete',
        'AMap.Geocoder',
        'AMap.Walking',
        'AMap.Driving',
        'AMap.Riding',
        'AMap.Transfer',
        'AMap.Scale',
      ];
      await new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('地图工具载入超时，请重试')), 20000);
        AMap.plugin(plugins, () => {
          clearTimeout(timer);
          plugins.every((p) => typeof AMap[p.split('.')[1]] === 'function')
            ? resolve()
            : reject(new Error('地图工具未能载入，请重试'));
        });
      });
      return AMap;
    })().catch((e) => {
      promise = null;
      throw e;
    });
  return promise;
}
const str = (v) => (typeof v === 'string' ? v : '');
const num = (v) => (Number.isFinite(Number(v)) && v !== '' && v !== null ? Number(v) : null);
export function normalizePlace(p) {
  const coords = p.location;
  const lng =
    coords?.getLng?.() ??
    coords?.lng ??
    (typeof coords === 'string' ? num(coords.split(',')[0]) : null);
  const lat =
    coords?.getLat?.() ??
    coords?.lat ??
    (typeof coords === 'string' ? num(coords.split(',')[1]) : null);
  const category = str(p.type).split(';')[0] || '';
  return {
    name: str(p.name),
    address: str(p.address) || str(p.district),
    lng: num(lng),
    lat: num(lat),
    provider: 'amap',
    providerPlaceId: str(p.id) || null,
    category,
    sourceUrl: '',
    fetchedAt: Date.now(),
    coordSystem: 'GCJ-02',
  };
}
function call(service, method, args, { signal } = {}) {
  return new Promise((resolve, reject) => {
    let settled = false,
      timer;
    const finish = (handler, value) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      signal?.removeEventListener('abort', abort);
      handler(value);
    };
    const abort = () =>
      finish(reject, signal.reason || new DOMException('地图查询已取消', 'AbortError'));
    if (signal?.aborted) {
      abort();
      return;
    }
    signal?.addEventListener('abort', abort, { once: true });
    timer = setTimeout(() => finish(reject, new Error('地图查询超时，请重试')), 15000);
    try {
      service[method](...args, (status, result) => {
        if (status === 'complete') finish(resolve, result);
        else if (status === 'no_data') finish(resolve, null);
        else {
          const error = new Error('地图查询未完成，请重试');
          error.info = typeof result === 'string' ? result : result?.info || '';
          finish(reject, error);
        }
      });
    } catch (error) {
      finish(reject, error);
    }
  });
}
const searchCity = (city) => {
  const value = str(city).trim();
  if (!value || value === '全国') return '';
  return /[\u4e00-\u9fff]|^\d{3,6}$/.test(value) ? value : '';
};
// AMap takes one city per search.
const searchCities = (destination) =>
  splitDestinations(destination).map(searchCity).filter(Boolean);
const isCityLookupError = (error) =>
  /ABROAD|INVALID|ENGINE_RESPONSE_DATA_ERROR/i.test(str(error?.info));
// Several cities mean a burst of requests. When AMap refuses one for exceeding its per-second
// limit, the same request works a moment later.
async function withinLimit(request) {
  try {
    return await request();
  } catch (error) {
    if (!/QPS|TOO_FREQUENT/i.test(str(error?.info))) throw error;
    await new Promise((resolve) => setTimeout(resolve, 1000));
    return request();
  }
}
export async function searchPlaces(query, destination = '') {
  const text = str(query).trim();
  if (!text) return [];
  const AMap = await loadAmap();
  const cities = searchCities(destination);
  const run = (c, options) =>
    call(
      new AMap.PlaceSearch({ city: c, pageSize: 20, extensions: 'base', ...options }),
      'search',
      [text],
    );
  if (cities.length > 1) {
    // Only the detailed answer says which city a place is in.
    const outcomes = await eachCity(cities, (c) =>
      withinLimit(() => run(c, { pageSize: 10, extensions: 'all' })),
    );
    const answered = outcomes.filter((outcome) => !outcome.error);
    if (answered.length)
      return mergeCityPlaces(
        answered.map(({ value }) => value?.poiList?.pois || []),
        text,
      ).map((poi) => normalizePlace({ ...poi, address: addressWithCity(poi) }));
    const failure = outcomes.find(({ error }) => !isCityLookupError(error));
    if (failure) throw failure.error;
  }
  const targetCity = cities.length === 1 ? cities[0] : '';
  let result;
  try {
    result = await run(targetCity);
  } catch (error) {
    if (!targetCity || !isCityLookupError(error)) throw error;
    result = await run('');
  }
  return result?.poiList?.pois?.map(normalizePlace) || [];
}
export async function suggestPlaces(query, destination = '') {
  const text = str(query).trim();
  if (!text) return [];
  const cities = searchCities(destination);
  // Without a city AMap suggests places nationwide; the merged search already covers these cities.
  if (cities.length > 1) return [];
  const AMap = await loadAmap();
  const targetCity = cities[0] || '';
  const run = (c) => call(new AMap.AutoComplete({ city: c }), 'search', [text]);
  let result;
  try {
    result = await run(targetCity);
  } catch (error) {
    if (!targetCity || !isCityLookupError(error)) throw error;
    result = await run('');
  }
  return result?.tips?.map(normalizePlace) || [];
}
export async function placeDetail(id) {
  const AMap = await loadAmap();
  const result = await call(new AMap.PlaceSearch({ extensions: 'all' }), 'getDetails', [id]);
  const poi = result?.poiList?.pois?.[0];
  return poi ? { ...normalizePlace(poi), information: normalizePlaceInformation(poi) } : null;
}
async function geocodeResponse(address, city = '', { signal } = {}) {
  if (signal?.aborted) throw signal.reason || new DOMException('地图查询已取消', 'AbortError');
  const AMap = await loadAmap();
  const geocoder = new AMap.Geocoder({ city: city || '全国' });
  if (
    typeof geocoder._geocodingComplete === 'function' &&
    typeof geocoder._onError === 'function' &&
    geocoder.url &&
    AMap.WebService?.get
  ) {
    return call(
      {
        getLocation(target, callback) {
          if (!target) {
            callback?.('error', 'NO_PARAMS');
            return;
          }
          const params = {
            key: geocoder.config?.key,
            s: 'rsv3',
            language: geocoder.opt?.lang || 'zh_cn',
            address: Array.isArray(target) ? target.join('|') : target,
            ...(geocoder.opt?.city ? { city: geocoder.opt.city } : {}),
          };
          if (Array.isArray(target)) params.batch = true;
          AMap.WebService.get(`${geocoder.url}/geo`, params, (status, data) => {
            if (status === 'complete' && data?.status) geocoder._geocodingComplete(data, callback);
            else geocoder._onError(data || { info: status }, callback);
          });
        },
      },
      'getLocation',
      [address],
      { signal },
    );
  }
  return call(geocoder, 'getLocation', [address], { signal });
}
export async function geocode(address, city = '', { signal } = {}) {
  const result = await geocodeResponse(address, city, { signal });
  const p = result?.geocodes?.[0];
  return p ? normalizePlace({ ...p, name: address, address: p.formattedAddress }) : null;
}
const cityPlaces = new Map();
export const locatedCity = (name) => cityPlaces.get(name) || null;
// Cities do not move, so a position found once is reused until the page reloads.
export async function locateCity(name, { signal } = {}) {
  if (cityPlaces.has(name)) return cityPlaces.get(name);
  const place = await withinLimit(() => geocode(name, '', { signal }));
  if (Number.isFinite(place?.lng) && Number.isFinite(place?.lat)) cityPlaces.set(name, place);
  return place;
}
export async function resolveDestinationTimezone(destination, { signal } = {}) {
  const known = knownTripTimezone(destination);
  if (known) return known;
  const first = splitDestinations(destination)[0] || destination;
  const result = await geocodeResponse(first, '', { signal });
  const timezone = timezoneFromGeocodes(result?.geocodes);
  if (!timezone) throw new Error('未能确定目的地时区');
  return timezone;
}
export async function reverseGeocode(lng, lat) {
  const AMap = await loadAmap();
  const result = await call(new AMap.Geocoder({ extensions: 'base' }), 'getAddress', [[lng, lat]]);
  const address = result?.regeocode?.formattedAddress || '';
  return {
    name: address,
    address,
    lng,
    lat,
    provider: 'amap',
    providerPlaceId: null,
    category: '',
    sourceUrl: '',
    fetchedAt: Date.now(),
    coordSystem: 'GCJ-02',
  };
}
async function cityCodeAt({ lng, lat }) {
  const AMap = await loadAmap();
  const geocoder = new AMap.Geocoder({ extensions: 'base' });
  const result = await call(geocoder, 'getAddress', [[lng, lat]]);
  const code = str(result?.regeocode?.addressComponent?.citycode);
  if (!code) throw new Error('未能确定地点所在的城市，可自行填写通勤时间');
  return code;
}
// In a trip with several cities the two places decide which cities the ride connects. The SDK
// turns the arrival city into a number (“021” becomes 21), so this asks our proxy directly.
async function transitBetween(from, to) {
  const city = await cityCodeAt(from),
    cityd = await cityCodeAt(to);
  const point = ({ lng, lat }) => `${lng.toFixed(6)},${lat.toFixed(6)}`;
  const answer = await api(
    `/_AMapService/v3/direction/transit/integrated?${new URLSearchParams({
      origin: point(from),
      destination: point(to),
      city,
      cityd,
      extensions: 'base',
      s: 'rsv3',
    })}`,
  );
  if (answer?.status !== '1') throw new Error('地图查询未完成，请重试');
  const route = transitPlan(answer);
  if (!route) throw new Error('未找到可用路线，可自行填写通勤时间');
  return route;
}
export async function estimateRoute(from, to, mode = 'walking', destination = '') {
  if (![from?.lng, from?.lat, to?.lng, to?.lat].every(Number.isFinite))
    throw new Error('请先为两处地点选择地图位置');
  const AMap = await loadAmap();
  const Service = {
    walking: AMap.Walking,
    driving: AMap.Driving,
    bicycling: AMap.Riding,
    transit: AMap.Transfer,
  }[mode];
  if (!Service) throw new Error('请选择交通方式');
  const [city, ...otherCities] = splitDestinations(destination);
  if (mode === 'transit' && !city) throw new Error('请先填写旅程目的地，以查询公交路线');
  if (mode === 'transit' && otherCities.length) return transitBetween(from, to);
  const service = new Service({ ...(mode === 'transit' ? { city } : {}), extensions: 'base' });
  const result = await call(service, 'search', [
    [from.lng, from.lat],
    [to.lng, to.lat],
  ]);
  const route = result?.routes?.[0] || result?.plans?.[0];
  if (!route || !Number.isFinite(route.time)) throw new Error('未找到可用路线，可自行填写通勤时间');
  const coords = [];
  const append = (values) => {
    for (const p of values || []) {
      const lng = p.getLng?.() ?? p.lng ?? p[0];
      const lat = p.getLat?.() ?? p.lat ?? p[1];
      if (Number.isFinite(lng) && Number.isFinite(lat)) coords.push([lng, lat]);
    }
  };
  for (const step of route.steps || route.rides || []) append(step.path);
  for (const segment of route.segments || []) {
    for (const s of segment.walking?.steps || []) append(s.path);
    for (const b of segment.bus?.buslines || []) append(b.path);
  }
  if (!coords.length) append(route.path);
  return {
    minutes: Math.ceil(route.time / 60),
    distance: Number.isFinite(route.distance) ? route.distance : null,
    path: coords,
  };
}
