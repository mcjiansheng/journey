// A trip destination is one shared text; several cities are listed in it, e.g. “南京、常州、上海”.
// “·” does not separate cities: it usually joins levels, as in “云南·大理”.
const SEPARATOR = /[、,，;；/|]/;
// Each city costs map requests on every member's device.
export const MAX_CITIES = 12;

const listed = (value) => [
  ...new Set(
    (typeof value === 'string' ? value : '')
      .split(SEPARATOR)
      .map((name) => name.trim())
      .filter(Boolean),
  ),
];
export const splitDestinations = (value) => listed(value).slice(0, MAX_CITIES);
export const tooManyDestinations = (value) => listed(value).length > MAX_CITIES;

// AMap limits requests per second, so cities are queried two at a time. One city failing
// does not hide the others: every city reports its own {value} or {error}.
export async function eachCity(cities, run) {
  const outcomes = [];
  let next = 0;
  async function worker() {
    while (next < cities.length) {
      const index = next++;
      try {
        outcomes[index] = { value: await run(cities[index]) };
      } catch (error) {
        outcomes[index] = { error };
      }
    }
  }
  await Promise.all([worker(), worker()]);
  return outcomes;
}

// Exact names first, then the best match of every city in turn, each place once.
export function mergeCityPlaces(groups, query) {
  const seen = new Set(),
    merged = [];
  for (let rank = 0; groups.some((group) => rank < group.length); rank++)
    for (const group of groups) {
      const place = group[rank];
      if (!place) continue;
      const key = place.id || `${place.name}|${place.location}`;
      if (seen.has(key)) continue;
      seen.add(key);
      merged.push(place);
    }
  const exact = (place) => place.name === query;
  return [...merged.filter(exact), ...merged.filter((place) => !exact(place))];
}

// “中山东路321号” does not say which city it is in once results come from several.
export function addressWithCity({ cityname, adname, address }) {
  return [cityname, adname]
    .filter((part) => typeof part === 'string' && part)
    .reduceRight(
      (text, part) => (text.includes(part) ? text : part + text),
      typeof address === 'string' ? address : '',
    );
}

const points = (text) =>
  (typeof text === 'string' ? text : '')
    .split(';')
    .map((pair) => pair.split(',').map(Number))
    .filter((pair) => pair.length === 2 && pair.every(Number.isFinite));
// AMap writes a missing value as an empty list, which Number() would turn into 0.
const amount = (value) => (typeof value === 'string' && value ? Number(value) : NaN);
// The first plan of AMap's transit answer, including rail legs between cities.
export function transitPlan(answer) {
  const plan = answer?.route?.transits?.[0],
    seconds = amount(plan?.duration),
    distance = amount(plan?.distance);
  if (!Number.isFinite(seconds)) return null;
  const path = [];
  for (const { walking, bus, railway } of plan.segments || []) {
    for (const step of walking?.steps || []) path.push(...points(step.polyline));
    for (const line of bus?.buslines || []) path.push(...points(line.polyline));
    for (const stop of [
      railway?.departure_stop,
      ...(railway?.via_stops || []),
      railway?.arrival_stop,
    ])
      path.push(...points(stop?.location));
  }
  return {
    minutes: Math.ceil(seconds / 60),
    distance: Number.isFinite(distance) ? distance : null,
    path,
  };
}
