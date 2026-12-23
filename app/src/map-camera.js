import { splitDestinations, eachCity } from './destinations.js';

// Camera provenance lives in personal navigation context, never shared trip data.
export const destinationKey = (value) => (typeof value === 'string' ? value.trim() : '');
export const validCenter = (value) =>
  Array.isArray(value) &&
  value.length === 2 &&
  value.every(Number.isFinite) &&
  Math.abs(value[0]) <= 180 &&
  Math.abs(value[1]) <= 90;
export const locatedPlace = (place) => validCenter([place?.lng, place?.lat]);
export const DEFAULT_CITY_CENTER = [116.397128, 39.916527];
export const CITY_ZOOM = 12;
// South-west and north-east corners around several cities, with about 10 km for the cities
// themselves: their positions are only center points.
export function cityBounds(places) {
  const lng = places.map((place) => place.lng),
    lat = places.map((place) => place.lat);
  return [
    [Math.min(...lng) - 0.1, Math.min(...lat) - 0.1],
    [Math.max(...lng) + 0.1, Math.max(...lat) + 0.1],
  ];
}
function kilometres(place, [lng, lat]) {
  const x = (place.lng - lng) * Math.cos((((place.lat + lat) / 2) * Math.PI) / 180);
  return Math.hypot(x, place.lat - lat) * 111;
}
// Whether the map still looks at the city chosen on it: close enough to see a city, and
// nearer to this one than to the trip's other cities.
export function staysInCity(name, { cities, center, zoom }) {
  if (zoom < 9) return false;
  const chosen = cities.find((city) => city.name === name);
  if (!locatedPlace(chosen)) return true;
  const distance = kilometres(chosen, center);
  return (
    distance <= 80 &&
    cities.every((city) => !locatedPlace(city) || kilometres(city, center) >= distance)
  );
}
export function currentCityFromAmap(AMap = globalThis.window?.AMap) {
  const location = AMap?.getConfig?.()?.defaultLocation;
  if (Array.isArray(location) && location.length >= 2) {
    const point = location.slice(-2).map(Number);
    if (validCenter(point) && (point[0] !== 0 || point[1] !== 0))
      return { name: '当前城市', lng: point[0], lat: point[1] };
  }
  return { name: '当前城市', lng: DEFAULT_CITY_CENTER[0], lat: DEFAULT_CITY_CENTER[1] };
}
const zoomOf = (value, fallback) =>
  Number.isFinite(value) && value >= 2 && value <= 20 ? value : fallback;
const atPlace = (source, place, destination) => ({
  source,
  place,
  destination,
  center: [place.lng, place.lat],
  zoom: 15,
});

export function planMapCamera({
  destination,
  saved = {},
  activityPlace = null,
  userPlace = null,
  favorites = [],
}) {
  const key = destinationKey(destination);
  // A selection made while initialization is pending supersedes the older entry intent.
  if (locatedPlace(userPlace)) return atPlace('place', userPlace, key);
  if (locatedPlace(activityPlace)) return atPlace('activity', activityPlace, key);
  const marked =
    typeof saved.cameraDestination === 'string' &&
    saved.cameraDestination === key &&
    (!key || saved.cameraSource !== 'current-city');
  if (marked && validCenter(saved.center))
    return {
      source: 'viewport',
      destination: key,
      center: [...saved.center],
      zoom: zoomOf(saved.zoom, CITY_ZOOM),
    };
  // Unmarked legacy centers may be the SDK's Beijing default and are not evidence of a destination.
  if (key) return { source: 'destination', destination: key, zoom: CITY_ZOOM };
  if (locatedPlace(saved.selected)) return atPlace('place', saved.selected, key);
  const favorite = favorites.map((value) => value?.payload || value).find(locatedPlace);
  if (favorite) return atPlace('favorite', favorite, key);
  return { source: 'empty', destination: key, zoom: 12 };
}
function checkAbort(signal) {
  if (signal?.aborted) throw signal.reason || new DOMException('地图初始化已取消', 'AbortError');
}
async function resolveFallbackCamera(plan, fallback = currentCityFromAmap, signal) {
  checkAbort(signal);
  let city = null;
  try {
    city = typeof fallback === 'function' ? await fallback(signal) : fallback;
  } catch {
    checkAbort(signal);
  }
  checkAbort(signal);
  const center = locatedPlace(city)
    ? [city.lng, city.lat]
    : validCenter(city)
      ? [...city]
      : [...DEFAULT_CITY_CENTER];
  return {
    ...plan,
    source: 'current-city',
    center,
    zoom: zoomOf(plan.zoom, 12),
  };
}
export async function resolveMapCamera(plan, lookup, signal, fallback) {
  checkAbort(signal);
  if (plan.source === 'empty') return resolveFallbackCamera(plan, fallback, signal);
  if (plan.source !== 'destination') return plan;
  const names = splitDestinations(plan.destination),
    places = [];
  const lookups = eachCity(names.length ? names : [plan.destination], async (name) => {
    const place = await lookup(name, signal);
    if (locatedPlace(place)) places.push(place);
  });
  // However many cities there are, the map waits no longer than one lookup may take.
  let timer;
  await Promise.race([
    lookups,
    new Promise((resolve) => {
      timer = setTimeout(resolve, 15000);
    }),
  ]);
  clearTimeout(timer);
  checkAbort(signal);
  if (!places.length) return resolveFallbackCamera(plan, fallback, signal);
  if (places.length === 1) return { ...plan, center: [places[0].lng, places[0].lat] };
  // The map fits these bounds exactly once its panels are measured; start close to that view.
  const bounds = cityBounds(places),
    [[west, south], [east, north]] = bounds,
    span = Math.max(east - west, (north - south) * 1.3);
  return {
    ...plan,
    center: [(west + east) / 2, (south + north) / 2],
    zoom: Math.min(CITY_ZOOM, Math.max(3, Math.floor(Math.log2(360 / span)))),
    bounds,
  };
}
export function cameraContext(camera) {
  if (!validCenter(camera.center)) throw new Error('地图视口坐标无效');
  return {
    center: [...camera.center],
    zoom: zoomOf(camera.zoom, 12),
    cameraDestination: camera.destination,
    cameraSource: camera.source,
  };
}
