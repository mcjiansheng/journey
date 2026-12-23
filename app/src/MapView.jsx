import React, { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import {
  Search,
  Check,
  Star,
  Plus,
  X,
  LocateFixed,
  SlidersHorizontal,
  ChevronUp,
  ChevronDown,
  MapPin,
  Navigation,
  RefreshCw,
  ArrowLeft,
  List,
  Tags,
} from 'lucide-react';
import {
  loadAmap,
  normalizePlace,
  searchPlaces,
  suggestPlaces,
  placeDetail,
  reverseGeocode,
  estimateRoute,
  locateCity,
  locatedCity,
} from './amap';
import {
  orderedActivities,
  visibleDays,
  dayLabel,
  routeSignature,
  endpointSignature,
} from './domain';
import {
  destinationKey,
  validCenter,
  planMapCamera,
  resolveMapCamera,
  cameraContext,
  currentCityFromAmap,
  staysInCity,
  cityBounds,
  CITY_ZOOM,
} from './map-camera.js';
import { splitDestinations, eachCity } from './destinations.js';
import MapRoutePicker from './components/MapRoutePicker.jsx';
import SelectionTrack from './components/SelectionTrack.jsx';
import MapCitySwitch from './components/MapCitySwitch.jsx';
import { reducedMotion } from './usePageNavigation.js';
import { createMapMarker } from './map-marker.js';
import PlaceInformation from './components/PlaceInformation.jsx';
import FavoriteMarkEditor from './components/FavoriteMarkEditor.jsx';
import MarkPicker, { MarkSymbol } from './components/MarkPicker.jsx';
import { markKey, defaultMark, markLabel } from './marks.js';
import { clusterPlaces } from './map-clusters.js';
import { Modal } from './components/ui.jsx';
import { pinWidgetToBoard } from './board-sync.js';
import './map.css';
import './map-markers.css';

const located = (p) => Number.isFinite(p?.lng) && Number.isFinite(p?.lat);
const keyOf = (p) =>
  p?.providerPlaceId
    ? `amap:${p.providerPlaceId}`
    : JSON.stringify([p?.name, p?.address, p?.lng, p?.lat]);
// Keep in step with the `@media (max-width: 760px)` map layout in map.css.
const MOBILE_MAP_QUERY = '(max-width: 760px)';
const category = (p) =>
  /餐|食|咖啡|茶/.test(p.category)
    ? '餐饮'
    : /住宿|酒店/.test(p.category)
      ? '住宿'
      : /景|公园|博物|文化/.test(p.category)
        ? '景点'
        : /交通|机场|车站/.test(p.category)
          ? '交通'
          : '其他';
export default function MapView({
  journey: j,
  onEditActivity,
  active = true,
  onMobileNavChange,
  exitSubViewRef,
}) {
  const { snapshot, context } = j,
    trip = snapshot.trip,
    initial = context.map || {};
  const initialPlace = initial.selectedActivityId
    ? snapshot.objects.find((o) => o.id === initial.selectedActivityId)?.payload.place
    : initial.selected;
  const [query, setQuery] = useState(initial.query || ''),
    [results, setResults] = useState([]),
    [suggestions, setSuggestions] = useState([]),
    [selected, setSelected] = useState(initialPlace || null),
    [mode, setMode] = useState(initialPlace ? 'detail' : 'browse'),
    [expanded, setExpanded] = useState(false),
    [error, setError] = useState(''),
    [mapError, setMapError] = useState(''),
    [busy, setBusy] = useState(false),
    [ready, setReady] = useState(0),
    [mapEpoch, setMapEpoch] = useState(0),
    [routeDay, setRouteDay] = useState(initial.dayId || initial.routeDay || ''),
    [filter, setFilter] = useState({
      layer: '全部',
      category: '全部',
      arranged: '全部',
      ...initial.filter,
    }),
    [filterDraft, setFilterDraft] = useState(filter),
    [manual, setManual] = useState({ name: '', address: '' }),
    [keyboardOpen, setKeyboardOpen] = useState(false),
    [isMobile, setIsMobile] = useState(() =>
      typeof window !== 'undefined' ? window.matchMedia(MOBILE_MAP_QUERY).matches : false,
    ),
    [sheetExpanded, setSheetExpanded] = useState(false),
    [legendOpen, setLegendOpen] = useState(false),
    [cameraChoice, setCameraChoice] = useState(null),
    [cameraLoading, setCameraLoading] = useState(false);
  const [markEditor, setMarkEditor] = useState(null),
    [clusterList, setClusterList] = useState(null),
    [mapRender, setMapRender] = useState(0);
  const setMarkFilter = (mark) => setFilter((previous) => ({ ...previous, mark }));
  const previousClusters = useRef([]);
  const presets = snapshot.objects
    .filter((o) => o.kind === 'markPreset' && o.state === 'active')
    .sort((a, b) => (a.payload.order || 0) - (b.payload.order || 0));
  const markFilter = presets.some((p) => markKey(p.payload) === filter.mark) ? filter.mark : null;
  useEffect(() => {
    if (filter.mark && !presets.some((p) => markKey(p.payload) === filter.mark))
      setFilter((previous) => ({ ...previous, mark: null }));
  }, [filter.mark, snapshot.objects]);
  const effectiveMark = (p) => p.mark || defaultMark();
  const presetName = (p) =>
    presets.find((o) => markKey(o.payload) === markKey(p.mark))?.payload.name ||
    markLabel(effectiveMark(p));
  const panelAnimation = useRef(null),
    panelHeight = useRef(null),
    filterButton = useRef(null);
  const [composing, setComposing] = useState(false),
    [searchStatus, setSearchStatus] = useState('idle'),
    [searchAttempt, setSearchAttempt] = useState(0),
    [placeLoading, setPlaceLoading] = useState(false);
  const [placeInformation, setPlaceInformation] = useState(null),
    [guideDismissed, setGuideDismissed] = useState(!!initial.guideDismissed);
  const pendingFit = useRef(null);
  const restoredInformation = useRef(false);
  const activeRef = useRef(active),
    externalMap = useRef(context.map),
    completedSearch = useRef(null);
  const [destination, setDestination] = useState(trip.destination);
  if (active && destination !== trip.destination) setDestination(trip.destination);
  // The city chosen on the map, or '' for all of them. It is also where places are searched.
  const [chosenCity, setChosenCity] = useState(initial.city || '');
  const cities = useMemo(() => splitDestinations(destination), [destination]);
  const multiCity = cities.length > 1,
    city = multiCity && cities.includes(chosenCity) ? chosenCity : '',
    searchArea = city || trip.destination;
  activeRef.current = active;
  const canvas = useRef(null),
    mapRoot = useRef(null),
    panel = useRef(null),
    topDock = useRef(null),
    sheetSurface = useRef(null),
    peekBar = useRef(null),
    legendPopover = useRef(null),
    legendToggle = useRef(null),
    dragState = useRef(null),
    dragCleanup = useRef(null),
    peekDragY = useRef(null),
    justDragged = useRef(false),
    map = useRef(null),
    markers = useRef([]),
    lines = useRef([]),
    labels = useRef(null),
    searchSeq = useRef(0),
    selectionSeq = useRef(0),
    pointClickTimer = useRef(null),
    cameraTimer = useRef(null),
    lastContext = useRef(initial),
    alive = useRef(true),
    snapshotRef = useRef(snapshot),
    selectRef = useRef(null),
    pickRef = useRef(null),
    leaveCityRef = useRef(null),
    cityApproach = useRef(0),
    cityTimer = useRef(null),
    modeRef = useRef(mode);
  modeRef.current = mode;
  snapshotRef.current = snapshot;
  if (externalMap.current !== context.map) {
    externalMap.current = context.map;
    lastContext.current = context.map || {};
  }
  const cameraGeneration = useRef(0),
    cameraIntent = useRef(0),
    activityIntent = useRef(initial.selectedActivityId || null),
    consumedChoice = useRef(null),
    cameraRequest = useRef(0);
  const favorites = snapshot.objects.filter((x) => x.kind === 'favorite' && x.state === 'active');
  const usedPresets = presets.filter((p) =>
    favorites.some((o) => markKey(o.payload.mark) === markKey(p.payload)),
  );
  const days = visibleDays(snapshot);
  const activeDayIds = new Set(
    snapshot.objects.filter((x) => x.kind === 'day' && x.state === 'active').map((x) => x.id),
  );
  const activities = snapshot.objects.filter(
    (x) => x.kind === 'activity' && x.state === 'active' && activeDayIds.has(x.payload.dayId),
  );
  const isArranged = (p) =>
    activities.some((a) => a.payload.place && keyOf(a.payload.place) === keyOf(p));
  const visibleFavorites = favorites.filter(
    (o) =>
      (!markFilter || markKey(o.payload.mark) === markFilter) &&
      (filter.category === '全部' || category(o.payload) === filter.category) &&
      (filter.arranged === '全部' || isArranged(o.payload) === (filter.arranged === '已安排')),
  );
  useEffect(() => {
    const mq = window.matchMedia(MOBILE_MAP_QUERY);
    const sync = () => setIsMobile(mq.matches);
    sync();
    mq.addEventListener('change', sync);
    return () => mq.removeEventListener('change', sync);
  }, []);
  useEffect(() => {
    if (!legendOpen) return;
    const onPointerDown = (event) => {
      if (
        !legendPopover.current?.contains(event.target) &&
        !legendToggle.current?.contains(event.target)
      )
        setLegendOpen(false);
    };
    const onKeyDown = (event) => {
      if (event.key === 'Escape') {
        setLegendOpen(false);
        legendToggle.current?.focus();
      }
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [legendOpen]);
  const hasSheet = mode !== 'browse' || expanded;
  const showCities = multiCity && !mapError && !['filter', 'manual'].includes(mode);
  const hideMobileNav = active && isMobile && (mode !== 'browse' || expanded || keyboardOpen);
  useEffect(() => {
    onMobileNavChange?.(hideMobileNav);
  }, [hideMobileNav, onMobileNavChange]);
  useEffect(() => () => onMobileNavChange?.(false), [onMobileNavChange]);
  useLayoutEffect(() => {
    const root = mapRoot.current;
    if (!root) return;
    const updateClearance = () => {
      if (!window.matchMedia(MOBILE_MAP_QUERY).matches) {
        root.style.removeProperty('--map-top-clearance');
        root.style.removeProperty('--map-bottom-clearance');
        root.classList.remove('map-tools-hidden');
        return;
      }
      const topRect = topDock.current?.getBoundingClientRect();
      const topClearance = topRect ? Math.ceil(topRect.bottom) : 118;
      const bottomNav = document.querySelector('.bottom-nav')?.getBoundingClientRect();
      const navTop = bottomNav?.height ? bottomNav.top : window.innerHeight;
      const sheetActive = hasSheet && mode !== 'search' && mode !== 'pick';
      const panelRect = sheetActive ? panel.current?.getBoundingClientRect() : null;
      const pickRect = mode === 'pick' ? panel.current?.getBoundingClientRect() : null;
      const peekRect = !hasSheet ? peekBar.current?.getBoundingClientRect() : null;
      const sheetTop =
        panelRect && panelRect.height > 0
          ? panelRect.top
          : pickRect && pickRect.height > 0
            ? pickRect.top
            : peekRect && peekRect.height > 0
              ? peekRect.top
              : navTop;
      const bottomClearance = Math.max(12, Math.ceil(window.innerHeight - sheetTop));
      root.style.setProperty('--map-top-clearance', `${topClearance}px`);
      root.style.setProperty('--map-bottom-clearance', `${bottomClearance}px`);
      const hideTools =
        keyboardOpen ||
        mode === 'search' ||
        mode === 'filter' ||
        mode === 'manual' ||
        (sheetActive && sheetTop < topClearance + 132);
      root.classList.toggle('map-tools-hidden', hideTools);
    };
    updateClearance();
    const ro = typeof ResizeObserver === 'function' ? new ResizeObserver(updateClearance) : null;
    if (topDock.current) ro?.observe(topDock.current);
    if (panel.current) ro?.observe(panel.current);
    if (peekBar.current) ro?.observe(peekBar.current);
    window.addEventListener('resize', updateClearance);
    return () => {
      ro?.disconnect();
      window.removeEventListener('resize', updateClearance);
    };
  }, [
    active,
    isMobile,
    mode,
    hasSheet,
    hideMobileNav,
    sheetExpanded,
    expanded,
    selected,
    results.length,
    suggestions.length,
    keyboardOpen,
    usedPresets.length,
    guideDismissed,
    placeInformation,
    mapError,
  ]);
  // Measure the new natural size, then continue from the currently visible height.
  useLayoutEffect(() => {
    const element = panel.current;
    if (!active || isMobile) {
      panelAnimation.current?.cancel();
      panelHeight.current = null;
      return;
    }
    const before =
      panelAnimation.current?.playState === 'running'
        ? element.getBoundingClientRect().height
        : panelHeight.current;
    panelAnimation.current?.cancel();
    const after = element.getBoundingClientRect().height;
    panelHeight.current = after;
    if (before !== null && Math.abs(after - before) > 1 && !reducedMotion())
      panelAnimation.current = element.animate(
        [{ height: `${before}px` }, { height: `${after}px` }],
        { duration: 220, easing: 'cubic-bezier(.2,.7,.2,1)' },
      );
  }, [
    active,
    isMobile,
    mode,
    expanded,
    selected,
    results,
    suggestions,
    error,
    filter,
    favorites.length,
  ]);
  useEffect(() => () => panelAnimation.current?.cancel(), []);
  useLayoutEffect(() => {
    if (active && (mode === 'filter' || mode === 'pick'))
      panel.current.querySelector('.map-panel-title button')?.focus();
  }, [active, mode]);
  useLayoutEffect(() => {
    if (active) return;
    cameraIntent.current++;
    clearTimeout(cameraTimer.current);
    clearTimeout(pointClickTimer.current);
    map.current?.stopMove?.();
  }, [active]);
  const routeActivities = useMemo(
    () =>
      routeDay &&
      snapshot.objects.some((x) => x.id === routeDay && x.kind === 'day' && x.state === 'active')
        ? orderedActivities(snapshot, routeDay)
        : [],
    [snapshot, routeDay],
  );
  const mapActivities = (routeDay ? days.filter((day) => day.id === routeDay) : days)
    .flatMap((day) =>
      orderedActivities(snapshot, day.id).map((activity, index) => ({
        activity,
        order: index + 1,
      })),
    )
    .filter(
      ({ activity }) =>
        filter.layer !== '收藏' &&
        filter.arranged !== '未安排' &&
        (filter.category === '全部' || category(activity.payload.place || {}) === filter.category),
    );
  const saveMap = (patch) => {
    if (!activeRef.current) return;
    lastContext.current = { ...lastContext.current, ...patch };
    j.setContext({ map: lastContext.current });
  };
  selectRef.current = (p, options) => choose(p, options);
  pickRef.current = (point) => pickAt(point);
  leaveCityRef.current = leaveCity;
  useEffect(() => {
    const resize = () => {
      const v = window.visualViewport,
        nextHeight = v?.height || innerHeight;
      document.documentElement.style.setProperty('--visual-height', `${nextHeight}px`);
      setKeyboardOpen(!!v && innerHeight - v.height - v.offsetTop > 100);
    };
    resize();
    window.visualViewport?.addEventListener('resize', resize);
    return () => window.visualViewport?.removeEventListener('resize', resize);
  }, []);
  useEffect(() => {
    const dayId = context.map?.dayId;
    if (!active || !dayId || context.map?.selectedActivityId) return;
    setRouteDay(dayId);
    saveMap({ dayId: null, routeDay: dayId });
  }, [active, context.map?.dayId, context.map?.selectedActivityId]);
  useEffect(() => {
    if (active && !context.map?.selectedActivityId && !context.map?.dayId)
      saveMap({ query, selected, routeDay, filter, ...(multiCity ? { city } : {}) });
  }, [
    active,
    query,
    selected,
    routeDay,
    filter,
    city,
    context.map?.selectedActivityId,
    context.map?.dayId,
  ]);
  useEffect(() => {
    if (!active || !ready || restoredInformation.current) return;
    restoredInformation.current = true;
    if (selected?.providerPlaceId && modeRef.current === 'detail' && !placeLoading)
      hydratePlace(selected, selectionSeq.current, false, cameraIntent.current, true);
  }, [active, ready]);
  // Activity links are new navigation intents even when the map already exists.
  useEffect(() => {
    const id = context.map?.selectedActivityId;
    if (!active || !ready || !map.current || !id) return;
    const activity = activities.find((o) => o.id === id);
    saveMap({
      selectedActivityId: null,
      dayId: null,
      ...(activity?.payload.place
        ? { routeDay: activity.payload.dayId, selected: activity.payload.place }
        : {}),
    });
    if (!activity?.payload.place) return;
    setRouteDay(activity.payload.dayId);
    choose(activity.payload.place, { moveCamera: true, preservePlace: true });
  }, [active, ready, context.map?.selectedActivityId]);
  useEffect(() => {
    alive.current = true;
    let instance,
      disposed = false,
      initialized = false,
      userMoved = false;
    const generation = ++cameraGeneration.current,
      entryIntent = cameraIntent.current,
      entryActivityId = activityIntent.current,
      controller = new AbortController();
    setMapError('');
    setCameraLoading(true);
    const currentActivity = activityIntent.current
      ? snapshotRef.current.objects.find(
          (o) =>
            o.id === activityIntent.current &&
            o.kind === 'activity' &&
            o.state === 'active' &&
            snapshotRef.current.objects.some(
              (d) => d.id === o.payload.dayId && d.state === 'active',
            ),
        )
      : null;
    let plan = planMapCamera({
      destination,
      saved: lastContext.current,
      activityPlace: currentActivity?.payload.place,
      userPlace:
        cameraChoice &&
        cameraChoice !== consumedChoice.current &&
        cameraChoice.destination === destinationKey(destination)
          ? cameraChoice.place
          : null,
      favorites: snapshotRef.current.objects.filter(
        (o) => o.kind === 'favorite' && o.state === 'active',
      ),
    });
    const existingPlace = [
      ...activities.map((activity) => activity.payload.place),
      ...favorites.map((favorite) => favorite.payload),
    ].find(located);
    if (
      ['destination', 'empty'].includes(plan.source) &&
      existingPlace &&
      lastContext.current.cameraDestination === undefined
    )
      plan = { ...plan, source: 'markers', center: [existingPlace.lng, existingPlace.lat] };
    if (
      ['destination', 'markers', 'empty'].includes(plan.source) &&
      !currentActivity &&
      lastContext.current.cameraDestination !== destinationKey(destination)
    ) {
      setSelected(null);
      setMode('browse');
    }
    function current() {
      return !disposed && generation === cameraGeneration.current;
    }
    function persistCamera(source = 'viewport', extra = {}) {
      if (!current() || map.current !== instance || !initialized) return;
      const center = instance.getCenter(),
        point = [center.lng, center.lat];
      if (validCenter(point))
        saveMap({
          ...cameraContext({
            center: point,
            zoom: instance.getZoom(),
            destination: destinationKey(destination),
            source,
          }),
          ...extra,
        });
    }
    (async () => {
      const AMap = await loadAmap(j.config);
      if (!current()) return;
      const camera = await resolveMapCamera(
        plan,
        (name, signal) => locateCity(name, { signal }),
        controller.signal,
        () => currentCityFromAmap(AMap),
      );
      if (!current()) return;
      instance = new AMap.Map(canvas.current, {
        viewMode: '2D',
        zoom: camera.zoom,
        center: camera.center,
        resizeEnable: true,
        isHotspot: true,
      });
      map.current = instance;
      instance.on('complete', () => {
        if (!current() || initialized || map.current !== instance) return;
        initialized = true;
        activityIntent.current = null;
        consumedChoice.current = cameraChoice;
        if (
          !userMoved &&
          entryIntent === cameraIntent.current &&
          ['markers', 'favorite'].includes(camera.source)
        )
          pendingFit.current = { generation, intent: entryIntent };
        setReady((v) => v + 1);
        setCameraLoading(false);
        if (
          !userMoved &&
          entryIntent === cameraIntent.current &&
          (camera.source === 'activity' || camera.source === 'place')
        )
          shiftCamera(camera.place);
        if (camera.bounds && !userMoved && entryIntent === cameraIntent.current)
          fitBounds(camera.bounds, true);
        const consumedActivity =
          entryActivityId &&
          lastContext.current.selectedActivityId === entryActivityId &&
          entryIntent === cameraIntent.current;
        persistCamera(
          camera.source,
          consumedActivity ? { selectedActivityId: null, dayId: null } : {},
        );
      });
      instance.on('moveend', () => {
        persistCamera();
        setMapRender((n) => n + 1);
        if (current()) leaveCityRef.current();
      });
      instance.on('zoomend', () => {
        persistCamera();
        setMapRender((n) => n + 1);
        if (current()) leaveCityRef.current();
      });
      instance.on('dragstart', () => {
        userMoved = true;
        cityApproach.current = 0;
        cameraIntent.current++;
        clearTimeout(cameraTimer.current);
        instance.stopMove?.();
      });
      // Also invalidate pending navigation on wheel, pinch or zoom-control input.
      // Do not stopMove here: this event also accompanies our own camera transition.
      instance.on('zoomstart', () => {
        userMoved = true;
        cameraIntent.current++;
        clearTimeout(cameraTimer.current);
      });
      instance.on('hotspotclick', (event) => {
        if (
          !activeRef.current ||
          !current() ||
          !['browse', 'search', 'detail', 'pick', 'list'].includes(modeRef.current)
        )
          return;
        clearTimeout(pointClickTimer.current);
        selectRef.current(normalizePlace({ ...event, location: event.lnglat }), {
          details: true,
          moveCamera: false,
        });
      });
      instance.on('click', (event) => {
        if (!activeRef.current || !current() || modeRef.current !== 'pick') return;
        // A hotspot can also emit a map click. Let its named POI take priority.
        clearTimeout(pointClickTimer.current);
        pointClickTimer.current = setTimeout(() => {
          if (current() && modeRef.current === 'pick') pickRef.current(event.lnglat);
        }, 0);
      });
      instance.addControl(new AMap.Scale({ position: 'LT', offset: new AMap.Pixel(16, 96) }));
    })().catch((error) => {
      if (current()) {
        instance?.destroy();
        if (map.current === instance) map.current = null;
        setCameraLoading(false);
        setMapError(error.message);
      }
    });
    return () => {
      alive.current = false;
      disposed = true;
      controller.abort();
      clearTimeout(cameraTimer.current);
      clearTimeout(cityTimer.current);
      clearTimeout(pointClickTimer.current);
      searchSeq.current++;
      selectionSeq.current++;
      instance?.destroy();
      if (map.current === instance) {
        map.current = null;
        markers.current = [];
        lines.current = [];
        labels.current = null;
      }
    };
  }, [trip.id, destination, mapEpoch, cameraChoice]);
  useEffect(() => {
    const observer = new MutationObserver(() => setMapRender((n) => n + 1));
    observer.observe(document.documentElement, {
      attributes: true,
      attributeFilter: ['data-palette'],
    });
    return () => observer.disconnect();
  }, []);
  useEffect(() => {
    if (!active || !map.current || !window.AMap) return;
    const AMap = window.AMap,
      m = map.current;
    m.remove(markers.current);
    m.remove(lines.current);
    if (labels.current) {
      m.remove(labels.current);
      labels.current = null;
    }
    const labelNodes = [];
    markers.current = [];
    lines.current = [];
    const add = (p, options = {}) => {
      if (!located(p)) return;
      const node = createMapMarker(p, options);
      const label = options.selected ? p.name : options.label;
      if (label && (options.selected || options.labelSide)) {
        node.querySelector('.marker-label')?.remove();
        labelNodes.push(
          new AMap.LabelMarker({
            position: [p.lng, p.lat],
            rank: options.selected ? 30 : options.order != null ? 20 : 10,
            text: {
              content: [...label].slice(0, 8).join('') + ([...label].length > 8 ? '…' : ''),
              direction: options.labelSide || 'right',
              offset: options.labelSide === 'left' ? [-20, 0] : [20, 0],
              style: { fontSize: 13, fillColor: '#1b3442', strokeColor: '#ffffff', strokeWidth: 3 },
            },
          }),
        );
      }
      const marker = new AMap.Marker({
        position: [p.lng, p.lat],
        content: node,
        offset: new AMap.Pixel(-22, options.selected ? -44 : -22),
        zIndex: options.selected ? 30 : options.order !== undefined ? 20 : 10,
      });
      marker.on('click', () =>
        options.onClick
          ? options.onClick()
          : selectRef.current(p, { preservePlace: true, moveCamera: false }),
      );
      markers.current.push(marker);
    };
    const isSelected = (p) => selected && keyOf(p) === keyOf(selected);
    const candidates =
      filter.layer === '行程'
        ? []
        : visibleFavorites.filter(
            (o) =>
              located(o.payload) &&
              !isSelected(o.payload) &&
              !mapActivities.some(
                ({ activity }) => keyOf(activity.payload.place) === keyOf(o.payload),
              ),
          );
    const points = candidates.map((o) => {
      const pixel = m.lngLatToContainer([o.payload.lng, o.payload.lat]);
      return {
        id: o.id,
        x: pixel.x,
        y: pixel.y,
        name: o.payload.name,
        mark: effectiveMark(o.payload),
        presetName:
          presets.find((p) => markKey(p.payload) === markKey(o.payload.mark))?.payload.name || '',
        object: o,
      };
    });
    const reserved = mapActivities
      .filter(
        ({ activity }) => located(activity.payload.place) && !isSelected(activity.payload.place),
      )
      .map(({ activity }) => ({ id: activity.id, place: activity.payload.place, priority: 1 }));
    if (selected && located(selected))
      reserved.unshift({ id: 'selected', place: selected, priority: 2 });
    for (const item of reserved) {
      const pixel = m.lngLatToContainer([item.place.lng, item.place.lat]);
      points.push({
        id: item.id,
        x: pixel.x,
        y: pixel.y,
        name: item.place.name,
        priority: item.priority,
        mark: null,
      });
    }
    const groups = clusterPlaces(points, previousClusters.current);
    previousClusters.current = groups.map((g) => g.points.map((p) => p.id));
    groups
      .filter((g) => !g.points[0].priority)
      .forEach((g) => {
        const first = g.points[0],
          items = g.points.map((p) => p.object),
          count = items.length;
        const counts = new Map();
        g.points.forEach((p) =>
          counts.set(markKey(p.mark), (counts.get(markKey(p.mark)) || 0) + 1),
        );
        const sorted = [...counts].sort((a, b) => b[1] - a[1]);
        const p =
          count === 1
            ? first.object.payload
            : {
                ...first.object.payload,
                lng: items.reduce((sum, o) => sum + o.payload.lng, 0) / count,
                lat: items.reduce((sum, o) => sum + o.payload.lat, 0) / count,
                name: sorted
                  .map(
                    ([key, n]) =>
                      (presets.find((o) => markKey(o.payload) === key)?.payload.name ||
                        markLabel(g.points.find((p) => markKey(p.mark) === key).mark)) +
                      ' ' +
                      n,
                  )
                  .join('，'),
              };
        add(p, {
          saved: true,
          mark: first.mark,
          count,
          label: count === 1 ? p.name : sorted.length === 1 ? first.presetName : null,
          labelSide: g.labelSide,
          mixed:
            sorted.length > 1
              ? sorted.slice(0, 3).map(([key]) => {
                  const [icon, color] = key.split(':');
                  return { icon, color };
                })
              : null,
          arranged: count === 1 && isArranged(p),
          onClick:
            count === 1
              ? null
              : () => {
                  if (
                    m.getZoom() >= 18 ||
                    Math.max(...g.points.map((p) => Math.hypot(p.x - first.x, p.y - first.y))) < 2
                  )
                    setClusterList(items);
                  else {
                    const bounds = new AMap.Bounds(
                      [
                        Math.min(...items.map((o) => o.payload.lng)),
                        Math.min(...items.map((o) => o.payload.lat)),
                      ],
                      [
                        Math.max(...items.map((o) => o.payload.lng)),
                        Math.max(...items.map((o) => o.payload.lat)),
                      ],
                    );
                    m.setBounds(bounds, reducedMotion(), [80, 80, 80, 80], 18);
                  }
                },
        });
      });
    mapActivities.forEach(({ activity, order }) => {
      if (located(activity.payload.place) && !isSelected(activity.payload.place))
        add(activity.payload.place, {
          order,
          label: activity.payload.place.name,
          labelSide: groups.find((g) => g.points[0].id === activity.id)?.labelSide,
        });
    });
    if (selected) {
      const favorite = favorites.find((o) => keyOf(o.payload) === keyOf(selected));
      add(selected, {
        selected: true,
        saved: !!favorite,
        mark: favorite ? effectiveMark(favorite.payload) : undefined,
      });
    }
    for (let i = 1; filter.layer !== '收藏' && i < routeActivities.length; i++) {
      const from = routeActivities[i - 1],
        to = routeActivities[i];
      if (
        !mapActivities.some(({ activity }) => activity.id === from.id) ||
        !mapActivities.some(({ activity }) => activity.id === to.id)
      )
        continue;
      if (!located(from.payload.place) || !located(to.payload.place)) continue;
      const route = snapshot.objects.find(
        (x) =>
          x.kind === 'route' &&
          x.state === 'active' &&
          x.payload.fromId === from.id &&
          x.payload.toId === to.id,
      );
      if (
        !route?.payload.path?.length ||
        route.payload.inputSignature !== routeSignature(from, to, route.payload.mode)
      )
        continue;
      lines.current.push(
        new AMap.Polyline({
          path: route.payload.path,
          strokeColor: getComputedStyle(document.documentElement)
            .getPropertyValue('--map-route')
            .trim(),
          strokeWeight: 5,
          strokeOpacity: 0.8,
          showDir: true,
        }),
      );
    }
    m.add([...lines.current, ...markers.current]);
    if (labelNodes.length) {
      labels.current = new AMap.LabelsLayer({ collision: true, allowCollision: true });
      labels.current.add(labelNodes);
      m.add(labels.current);
    }
    const fit = pendingFit.current;
    if (fit && fit.generation === cameraGeneration.current) {
      pendingFit.current = null;
      if (fit.intent === cameraIntent.current && markers.current.length)
        m.setFitView(markers.current, reducedMotion(), viewPadding(), 15);
    }
  }, [active, ready, snapshot, routeDay, filter, selected, mapRender, markFilter]);
  useEffect(() => {
    if (!active || !routeDay || !navigator.onLine || !map.current) return;
    let disposed = false;
    (async () => {
      for (let i = 1; i < routeActivities.length && !disposed; i++) {
        const from = routeActivities[i - 1],
          to = routeActivities[i];
        if (!located(from.payload.place) || !located(to.payload.place)) continue;
        const old = snapshotRef.current.objects.find(
          (x) => x.kind === 'route' && x.payload.fromId === from.id && x.payload.toId === to.id,
        );
        if (old?.state === 'deleted') continue;
        const mode = old?.payload.mode || 'walking',
          signature = routeSignature(from, to, mode);
        if (old?.payload.inputSignature === signature) continue;
        // A manual duration survives mode/time changes while its endpoints stay fixed.
        if (old?.payload.manual) {
          try {
            if (JSON.parse(old.payload.inputSignature)[0] === endpointSignature(from, to)) continue;
          } catch {}
        }
        try {
          const route = await estimateRoute(
            from.payload.place,
            to.payload.place,
            mode,
            trip.destination,
          );
          if (disposed || !alive.current) return;
          const currentFrom = snapshotRef.current.objects.find((x) => x.id === from.id),
            currentTo = snapshotRef.current.objects.find((x) => x.id === to.id);
          if (routeSignature(currentFrom, currentTo, mode) !== signature) continue;
          const current = snapshotRef.current.objects.find((x) => x.id === old?.id);
          if (current?.payload.manual && current.payload.inputSignature === signature) continue;
          await j.mutate({
            kind: old ? 'patch' : 'create',
            objectId: old?.id || crypto.randomUUID(),
            objectType: 'route',
            patch: {
              fromId: from.id,
              toId: to.id,
              mode,
              ...route,
              manual: false,
              inputSignature: signature,
            },
          });
        } catch (e) {
          if (!disposed) setError(e.message);
        }
      }
    })();
    return () => {
      disposed = true;
    };
  }, [
    active,
    routeDay,
    routeActivities.map((x) => x.id + keyOf(x.payload.place)).join('|'),
    ready,
  ]);
  useEffect(() => {
    const seq = ++searchSeq.current;
    if (!active) return;
    const searchKey = JSON.stringify([query, searchArea, searchAttempt]);
    if (mode === 'search' && !composing && completedSearch.current === searchKey) return;
    completedSearch.current = null;
    setResults([]);
    setSuggestions([]);
    setSearchStatus('idle');
    if (mode !== 'search' || composing || !query.trim()) return;
    setSearchStatus('loading');
    setError('');
    const timer = setTimeout(async () => {
      const [search, suggest] = await Promise.allSettled([
        searchPlaces(query.trim(), searchArea),
        suggestPlaces(query.trim(), searchArea),
      ]);
      if (seq !== searchSeq.current || !alive.current) return;
      completedSearch.current = searchKey;
      const places = search.status === 'fulfilled' ? search.value : [],
        tips = suggest.status === 'fulfilled' ? suggest.value.filter((t) => t.name) : [];
      setResults(places);
      setSuggestions(
        tips
          .filter(
            (t) =>
              t.name &&
              !places.some(
                (p) => keyOf(p) === keyOf(t) || (!t.providerPlaceId && p.name === t.name),
              ),
          )
          .slice(0, 5),
      );
      setSearchStatus(
        !places.length &&
          !tips.length &&
          (search.status === 'rejected' || suggest.status === 'rejected')
          ? 'error'
          : 'success',
      );
    }, 350);
    return () => {
      clearTimeout(timer);
      searchSeq.current++;
    };
  }, [active, query, mode, searchArea, composing, searchAttempt]);
  // Space the panels cover at each edge: [top, bottom, left, right], the order AMap expects.
  function viewPadding() {
    const bounds = panel.current.getBoundingClientRect();
    if (!window.matchMedia(MOBILE_MAP_QUERY).matches) return [100, 40, bounds.right + 40, 40];
    const top = (topDock.current || panel.current).getBoundingClientRect().bottom + 24;
    const bottom = document.querySelector('.bottom-nav')?.getBoundingClientRect();
    const peek = peekBar.current?.getBoundingClientRect();
    const sheetVisible = modeRef.current !== 'browse' && modeRef.current !== 'search';
    return [
      top,
      sheetVisible
        ? Math.max(40, innerHeight - bounds.top + 24)
        : peek?.height
          ? innerHeight - peek.top + 24
          : bottom?.height
            ? innerHeight - bottom.top + 30
            : 40,
      34,
      34,
    ];
  }
  function fitBounds([southWest, northEast], immediate) {
    map.current?.setBounds(
      new window.AMap.Bounds(southWest, northEast),
      immediate,
      viewPadding(),
      CITY_ZOOM,
    );
  }
  // From the middle of the canvas to the middle of the area the panels leave open.
  function openAreaOffset() {
    const r = panel.current?.getBoundingClientRect(),
      canvasBounds = canvas.current?.getBoundingClientRect();
    if (!r || !canvasBounds) return null;
    if (!window.matchMedia(MOBILE_MAP_QUERY).matches)
      return [(r.right - canvasBounds.left + 40) / 2, 0];
    const topBounds = (topDock.current || r).getBoundingClientRect();
    const sheetVisible =
      modeRef.current !== 'browse' && modeRef.current !== 'search' && r.height > 0;
    const viewport = window.visualViewport,
      viewportBottom = (viewport?.offsetTop || 0) + (viewport?.height || innerHeight);
    const navigation = document.querySelector('.bottom-nav')?.getBoundingClientRect();
    const navTop = navigation?.height ? navigation.top : viewportBottom;
    const peek = peekBar.current?.getBoundingClientRect();
    const peekTop = peek?.height ? peek.top : Infinity;
    const sheetTop = sheetVisible && r.top > topBounds.bottom + 48 ? r.top : Infinity;
    const bottom = Math.min(viewportBottom, navTop, peekTop, sheetTop);
    // Center the whole selected pin inside the open band between top bar and sheet.
    return [0, (topBounds.bottom + bottom) / 2 - (canvasBounds.top + canvasBounds.height / 2) + 20];
  }
  function shiftCamera(p, allowInitialize = false, cityZoom = null) {
    if (!activeRef.current || !located(p)) return;
    if (!map.current) {
      if (allowInitialize)
        setCameraChoice({ place: p, destination: destinationKey(trip.destination) });
      return;
    }
    clearTimeout(cameraTimer.current);
    const targetMap = map.current,
      intent = cameraIntent.current,
      request = ++cameraRequest.current;
    cameraTimer.current = setTimeout(async () => {
      // One camera transition targets the space beside/below the settled panel.
      // Panel updates themselves never change the user's viewport.
      while (panelAnimation.current?.playState === 'running')
        await panelAnimation.current.finished.catch(() => {});
      if (
        !activeRef.current ||
        map.current !== targetMap ||
        cameraIntent.current !== intent ||
        cameraRequest.current !== request
      )
        return;
      const offset = openAreaOffset();
      if (!offset) return;
      const [offsetX, offsetY] = offset;
      const zoom = cityZoom ?? Math.max(15, targetMap.getZoom());
      const point = targetMap.lngLatToPixel([p.lng, p.lat], zoom);
      const center = targetMap.pixelToLngLat(
        new window.AMap.Pixel(point.x - offsetX, point.y - offsetY),
        zoom,
      );
      targetMap.setZoomAndCenter(zoom, center, reducedMotion(), 360);
    }, 60);
  }

  async function showCity(name) {
    if (modeRef.current === 'detail') {
      // These details would stay open for somewhere the map no longer shows.
      setSelected(null);
      setExpanded(false);
      beginTask('browse');
    } else {
      // Other tasks go on, including a search that is still running.
      cameraIntent.current++;
      clearTimeout(cameraTimer.current);
      map.current?.stopMove?.();
      setError('');
    }
    const intent = cameraIntent.current;
    setChosenCity(name);
    // A move that was still under way may end only now, so being somewhere else does not undo
    // the choice until the map has had time to reach the city.
    cityApproach.current = performance.now() + 1500;
    const outcomes = await eachCity(name ? [name] : cities, (target) => locateCity(target));
    if (!alive.current || !map.current || intent !== cameraIntent.current) return;
    cityApproach.current = performance.now() + 1500;
    const places = outcomes.map(({ value }) => value).filter(located);
    if (places.length > 1) fitBounds(cityBounds(places), reducedMotion());
    else if (places.length) shiftCamera(places[0], false, CITY_ZOOM);
    else
      setError(
        outcomes.find(({ error: reason }) => reason)?.error.message ||
          `地图上没有找到${name || '这些城市'}，请检查目的地名称`,
      );
  }
  // Once the map looks elsewhere, the city no longer describes the view or the search area.
  function leaveCity() {
    const m = map.current,
      offset = city && m && openAreaOffset();
    if (!offset) return;
    const zoom = m.getZoom(),
      point = m.lngLatToPixel(m.getCenter(), zoom);
    const middle = m.pixelToLngLat(
      new window.AMap.Pixel(point.x + offset[0], point.y + offset[1]),
      zoom,
    );
    const placed = cities.map((name) => ({ ...locatedCity(name), name }));
    if (staysInCity(city, { cities: placed, center: [middle.lng, middle.lat], zoom }))
      cityApproach.current = 0;
    else {
      const remaining = cityApproach.current - performance.now();
      clearTimeout(cityTimer.current);
      if (remaining > 0) cityTimer.current = setTimeout(() => leaveCityRef.current(), remaining);
      else setChosenCity('');
    }
  }

  // A city restored with the last viewport has no known position yet.
  useEffect(() => {
    if (!ready || !city || locatedCity(city)) return;
    locateCity(city).then(
      () => alive.current && leaveCityRef.current(),
      () => {},
    );
  }, [ready]);

  function beginTask(nextMode) {
    selectionSeq.current++;
    searchSeq.current++;
    cameraIntent.current++;
    clearTimeout(cameraTimer.current);
    clearTimeout(pointClickTimer.current);
    map.current?.stopMove?.();
    setBusy(false);
    setPlaceLoading(false);
    setError('');
    setSheetExpanded(false);
    setLegendOpen(false);
    modeRef.current = nextMode;
    setMode(nextMode);
  }
  const dismissToBrowse = () => {
    setSelected(null);
    beginTask('browse');
    setExpanded(false);
    document.activeElement?.blur?.();
  };
  useEffect(() => {
    if (exitSubViewRef) exitSubViewRef.current = dismissToBrowse;
  });
  function showPlace(p, moveCamera) {
    setSelected(p);
    setPlaceInformation(null);
    modeRef.current = 'detail';
    setMode('detail');
    setExpanded(false);
    setSheetExpanded(false);
    document.activeElement?.blur?.();
    if (moveCamera) shiftCamera(p, true);
  }
  async function choose(p, { moveCamera = true, preservePlace = false } = {}) {
    beginTask('detail');
    const sequence = selectionSeq.current,
      intent = cameraIntent.current;
    showPlace(p, moveCamera);
    if (p.providerPlaceId)
      await hydratePlace(p, sequence, moveCamera && !located(p), intent, preservePlace);
  }
  async function hydratePlace(p, sequence, moveCamera, intent, preservePlace = false) {
    setPlaceLoading(true);
    try {
      const detail = await placeDetail(p.providerPlaceId);
      if (sequence !== selectionSeq.current || !alive.current) return;
      if (detail) {
        const { information, ...place } = detail;
        setSelected(preservePlace && located(p) ? p : place);
        setPlaceInformation(information);
        if (moveCamera && cameraIntent.current === intent) shiftCamera(place, true);
      }
    } catch (e) {
      if (sequence === selectionSeq.current && alive.current) setError(e.message);
    } finally {
      if (sequence === selectionSeq.current && alive.current) setPlaceLoading(false);
    }
  }
  async function pickAt(point) {
    const p = normalizePlace({ name: '选定位置', location: point });
    if (!located(p)) return;
    beginTask('detail');
    const sequence = selectionSeq.current;
    showPlace(p, false);
    setPlaceLoading(true);
    try {
      const detail = await reverseGeocode(p.lng, p.lat);
      if (sequence === selectionSeq.current && alive.current)
        setSelected({ ...detail, name: detail.name || p.name });
    } catch (e) {
      if (sequence === selectionSeq.current && alive.current) setError(e.message);
    } finally {
      if (sequence === selectionSeq.current && alive.current) setPlaceLoading(false);
    }
  }
  function updateQuery(value) {
    searchSeq.current++;
    if (value === query) setSearchAttempt((n) => n + 1);
    setQuery(value);
    setResults([]);
    setSuggestions([]);
    setSearchStatus('idle');
  }
  async function favorite() {
    if (!selected) return;
    setBusy(true);
    setError('');
    try {
      const existing = snapshot.objects.find(
        (x) => x.kind === 'favorite' && keyOf(x.payload) === keyOf(selected),
      );
      if (existing) {
        if (existing.state === 'deleted') setError('此收藏已删除，可在旅程管理的已删除内容中恢复');
        return;
      }
      await j.mutate({
        kind: 'create',
        objectId: crypto.randomUUID(),
        objectType: 'favorite',
        patch: {
          ...selected,
          mark: null,
        },
      });
    } catch (e) {
      setError(e.message);
    } finally {
      setBusy(false);
    }
  }
  const selectedFavorite =
    selected &&
    snapshot.objects.find((o) => o.kind === 'favorite' && keyOf(o.payload) === keyOf(selected));
  const member = snapshot.members.find((x) => x.userId === j.user.id),
    canDelete = trip.ownerId === j.user.id || (trip.teamMode === 'admin' && member?.isAdmin);
  const arranged = selected
    ? activities.filter((a) => a.payload.place && keyOf(a.payload.place) === keyOf(selected))
    : [];
  async function removeFavorite() {
    const favorite = selectedFavorite,
      scope = j.captureScope();
    try {
      await j.mutate(
        canDelete
          ? { kind: 'delete', objectId: favorite.id, generation: favorite.generation }
          : {
              kind: 'express',
              objectId: favorite.id,
              generation: favorite.generation,
              expression: { wishDelete: true },
            },
        scope,
      );
      if (canDelete)
        j.notify?.({
          message: '已取消收藏',
          actionLabel: '撤销',
          onAction: () =>
            j.mutate(
              { kind: 'restore', objectId: favorite.id, generation: favorite.generation + 1 },
              scope,
            ),
        });
    } catch (e) {
      setError(e.message);
    }
  }
  function closeTask() {
    beginTask(selected ? 'detail' : 'browse');
    setExpanded(false);
    if (mode === 'filter') filterButton.current?.focus();
    else document.activeElement?.blur?.();
  }
  const startActivity = async () => {
    const { mark: _mark, ...activityPlace } = selected;
    const target = context.map?.addingActivity;
    if (target) {
      const existing = snapshot.objects.find((o) => o.id === target && o.kind === 'activity');
      const draft = context.drafts?.[`activity:${target}`] || existing?.payload || {};
      const next = { ...draft, place: activityPlace };
      j.setDraft(`activity:${target}`, next);
      if (existing)
        await j.mutate({ kind: 'patch', objectId: target, patch: { place: activityPlace } });
      saveMap({ addingActivity: null });
      onEditActivity(existing || null, { ...next, _draftId: target });
    } else
      onEditActivity(null, {
        place: (({ mark, ...place }) => place)(selected),
        title: selected.name,
        ...(routeDay ? { dayId: routeDay } : {}),
      });
  };
  function locate() {
    setError('');
    if (!navigator.geolocation) {
      setError('此浏览器无法定位，请通过搜索选择地点');
      return;
    }
    const generation = cameraGeneration.current,
      intent = ++cameraIntent.current;
    const current = () =>
      alive.current && generation === cameraGeneration.current && intent === cameraIntent.current;
    navigator.geolocation.getCurrentPosition(
      async (pos) => {
        if (!current()) return;
        try {
          const AMap = await loadAmap();
          if (!current()) return;
          AMap.convertFrom([pos.coords.longitude, pos.coords.latitude], 'gps', (status, result) => {
            if (!current()) return;
            const p = result.locations?.[0];
            if (status === 'complete' && p)
              shiftCamera(
                { name: '当前位置', lng: p.getLng?.() ?? p.lng, lat: p.getLat?.() ?? p.lat },
                true,
              );
            else setError('定位转换未完成，请重试');
          });
        } catch (e) {
          if (current()) setError(e.message);
        }
      },
      () => {
        if (current()) setError('未取得定位权限，请通过搜索选择地点');
      },
      { timeout: 12000, maximumAge: 30000 },
    );
  }
  const mobileSheetDraggable =
    isMobile && !keyboardOpen && ['detail', 'list', 'filter', 'manual'].includes(mode);
  const currentDay = days.find((d) => d.id === routeDay);
  const currentRouteDayLabel = currentDay ? dayLabel(currentDay, trip) : '';
  const listRouteStops = routeDay
    ? mapActivities.filter(({ activity }) => activity.payload.place?.name)
    : [];
  const arrangedLocationCount = mapActivities.filter(
    ({ activity }) => activity.payload.place,
  ).length;

  function clearSheetDragStyles() {
    const surface = sheetSurface.current;
    const panelEl = panel.current;
    if (surface) {
      surface.classList.remove('is-dragging');
      surface.style.removeProperty('--sheet-drag-y');
    }
    if (panelEl) {
      panelEl.classList.remove('is-sheet-dragging');
      panelEl.style.removeProperty('--sheet-drag-height');
    }
  }

  function getSheetMetrics() {
    const topClearance = topDock.current?.getBoundingClientRect().bottom || 118;
    const vh = window.visualViewport?.height || window.innerHeight;
    // Leave the map strip that holds the AMap logo, copyright and scale (map.css).
    const reserve =
      parseFloat(
        getComputedStyle(mapRoot.current || document.body).getPropertyValue('--map-footer-reserve'),
      ) || 96;
    const maxHeight = Math.max(260, Math.round(vh - topClearance - reserve));
    const halfHeight = Math.min(Math.round(vh * 0.46), 380, maxHeight);
    return { maxHeight, halfHeight };
  }

  function startSheetDrag(clientY, pointerId = null, source = 'header') {
    const surface = sheetSurface.current;
    if (!surface || !mobileSheetDraggable) return;
    dragCleanup.current?.();
    const rect = surface.getBoundingClientRect();
    const { maxHeight, halfHeight } = getSheetMetrics();
    dragState.current = {
      active: true,
      dragging: false,
      pointerId,
      source,
      startY: clientY,
      lastY: clientY,
      startTime: performance.now(),
      startHeight: rect.height,
      maxHeight,
      halfHeight,
    };
    if (pointerId != null) {
      const onMove = (e) => {
        if (e.pointerId === pointerId) moveSheetDrag(e.clientY, e);
      };
      const onUp = (e) => {
        if (e.pointerId === pointerId) endSheetDrag(false);
      };
      const onCancel = (e) => {
        if (e.pointerId === pointerId) endSheetDrag(true);
      };
      window.addEventListener('pointermove', onMove, { passive: false });
      window.addEventListener('pointerup', onUp);
      window.addEventListener('pointercancel', onCancel);
      dragCleanup.current = () => {
        window.removeEventListener('pointermove', onMove);
        window.removeEventListener('pointerup', onUp);
        window.removeEventListener('pointercancel', onCancel);
        dragCleanup.current = null;
      };
    }
  }

  useEffect(() => () => dragCleanup.current?.(), []);

  function moveSheetDrag(clientY, event) {
    const d = dragState.current;
    if (!d?.active) return;
    const dy = clientY - d.startY;
    d.lastY = clientY;
    if (!d.dragging) {
      if (Math.abs(dy) < 6) return;
      d.dragging = true;
      const surface = sheetSurface.current;
      surface?.classList.add('is-dragging');
      panel.current?.classList.add('is-sheet-dragging');
    }
    if (event?.cancelable) event.preventDefault();
    const surface = sheetSurface.current;
    const panelEl = panel.current;
    if (!surface || !panelEl) return;
    const targetHeight = d.startHeight - dy;
    if (targetHeight >= d.halfHeight) {
      const clamped = Math.min(d.maxHeight, targetHeight);
      panelEl.style.setProperty('--sheet-drag-height', `${Math.round(clamped)}px`);
      surface.style.setProperty('--sheet-drag-y', '0px');
    } else {
      const translateY = Math.max(0, Math.round(d.halfHeight - targetHeight));
      panelEl.style.setProperty('--sheet-drag-height', `${Math.round(d.halfHeight)}px`);
      surface.style.setProperty('--sheet-drag-y', `${translateY}px`);
    }
  }

  function endSheetDrag(cancelled = false) {
    dragCleanup.current?.();
    const d = dragState.current;
    if (!d) return;
    dragState.current = null;
    const wasDragging = d.dragging;
    clearSheetDragStyles();
    if (!wasDragging || cancelled) return;
    justDragged.current = true;
    setTimeout(() => {
      justDragged.current = false;
    }, 120);
    const dy = d.lastY - d.startY;
    const elapsed = Math.max(16, performance.now() - d.startTime);
    const velocity = dy / elapsed;
    const targetHeight = d.startHeight - dy;
    const dismissFloor = d.halfHeight - 60;
    if (sheetExpanded) {
      if (targetHeight < d.halfHeight - 80) {
        dismissToBrowse();
        return;
      }
      if (dy > 48 || velocity > 0.35 || targetHeight < (d.halfHeight + d.maxHeight) / 2) {
        setSheetExpanded(false);
      }
      return;
    }
    if (targetHeight < dismissFloor || dy > 64 || (velocity > 0.45 && dy > 24)) {
      dismissToBrowse();
      return;
    }
    if (targetHeight > (d.halfHeight + d.maxHeight) / 2 || (velocity < -0.35 && dy < -28)) {
      setSheetExpanded(true);
    }
  }

  const handleHeaderPointerDown = (e) => {
    if (!mobileSheetDraggable) return;
    if (e.pointerType === 'mouse' && e.button !== 0) return;
    if (e.target.closest('button:not(.map-sheet-handle), a, input, select, textarea')) return;
    startSheetDrag(e.clientY, e.pointerId, 'header');
  };

  const renderPlaceActions = () => (
    <div className="map-actions">
      <button
        className="primary"
        disabled={placeLoading && !located(selected)}
        onClick={startActivity}
      >
        <Plus size={17} />
        加入行程
      </button>
      <button
        disabled={
          busy || (placeLoading && !located(selected)) || selectedFavorite?.state === 'active'
        }
        onClick={favorite}
      >
        <Star size={17} />
        {selectedFavorite?.state === 'active' ? '已收藏' : '收藏'}
      </button>
      {selectedFavorite?.state === 'active' && (
        <button
          className="pin-to-board-button"
          onClick={() =>
            pinWidgetToBoard(j, { kind: 'place', favoriteId: selectedFavorite.id }, 'S')
          }
        >
          贴到白板
        </button>
      )}
    </div>
  );

  const renderSheetHandle = () =>
    isMobile && ['detail', 'list', 'filter', 'manual'].includes(mode) ? (
      <button
        type="button"
        className="map-sheet-handle"
        aria-label={
          ['filter', 'manual'].includes(mode)
            ? '下拉关闭面板'
            : sheetExpanded
              ? '收起底部面板'
              : '展开底部面板'
        }
        aria-expanded={['filter', 'manual'].includes(mode) ? undefined : sheetExpanded}
        onClick={() => {
          if (justDragged.current) return;
          if (['filter', 'manual'].includes(mode)) dismissToBrowse();
          else setSheetExpanded((v) => !v);
        }}
      >
        <span aria-hidden="true" />
      </button>
    ) : null;

  return (
    <section
      ref={mapRoot}
      className={`journey-map ${active && mode === 'search' ? 'map-searching' : ''} ${active && keyboardOpen ? 'map-keyboard-open' : ''} ${mapError ? 'map-unavailable' : ''} ${isMobile && hasSheet ? 'map-has-sheet' : ''} ${showCities ? 'has-cities' : ''}`}
      aria-label="地图与共享收藏"
      aria-hidden={!active}
      inert={!active}
    >
      <div ref={canvas} className="map-canvas" />
      {markEditor && <MarkPicker journey={j} onClose={() => setMarkEditor(null)} />}
      {clusterList && (
        <Modal title="选择收藏" onClose={() => setClusterList(null)}>
          {clusterList.map((o) => (
            <button
              className="map-result"
              key={o.id}
              onClick={() => {
                choose(o.payload, { preservePlace: true });
                setClusterList(null);
              }}
            >
              <MarkSymbol mark={effectiveMark(o.payload)} />
              {o.payload.name} · {presetName(o.payload)}
            </button>
          ))}
        </Modal>
      )}
      {usedPresets.length > 0 && (!isMobile || legendOpen) && (
        <div
          ref={legendPopover}
          id="map-legend-popover"
          className="map-legend"
          aria-label="标记图例"
        >
          {usedPresets.map((preset) => {
            const key = markKey(preset.payload);
            const items = favorites.filter((o) => markKey(o.payload.mark) === key);
            return (
              <button
                key={key}
                aria-pressed={markFilter === key}
                onClick={() => {
                  setMarkFilter(markFilter === key ? null : key);
                  if (isMobile) setLegendOpen(false);
                }}
              >
                <MarkSymbol mark={effectiveMark(items[0].payload)} />
                <span className="map-legend-name">{preset.payload.name}</span>
                <span className="map-legend-count">{items.length}</span>
                <Check className="map-legend-check" size={14} aria-hidden="true" />
              </button>
            );
          })}
        </div>
      )}
      {cameraLoading && (
        <div className="map-load-error glass" role="status">
          <MapPin size={22} />
          <span>正在定位地图…</span>
        </div>
      )}
      {mapError && (
        <section className="map-offline-places">
          <div className="map-offline-message" role="status">
            <MapPin size={22} />
            <span>地图暂时无法加载</span>
            <button className="text-button" onClick={() => setMapEpoch((v) => v + 1)}>
              <RefreshCw size={16} />
              重试
            </button>
          </div>
          <h2>{routeDay ? '当天地点' : '行程地点'}</h2>
          {mapActivities
            .filter(({ activity }) => activity.payload.place)
            .map(({ activity }) => (
              <article key={activity.id}>
                <button onClick={() => onEditActivity(activity)}>
                  <strong>{activity.payload.title}</strong>
                  <span>{activity.payload.place.name}</span>
                </button>
                {located(activity.payload.place) && (
                  <a
                    target="_blank"
                    rel="noreferrer"
                    aria-label={`导航到${activity.payload.place.name}`}
                    href={`https://uri.amap.com/navigation?to=${activity.payload.place.lng},${activity.payload.place.lat},${encodeURIComponent(activity.payload.place.name)}&mode=car&coordinate=gaode&callnative=1`}
                  >
                    <Navigation size={16} />
                    导航
                  </a>
                )}
              </article>
            ))}
          {!mapActivities.some(({ activity }) => activity.payload.place) && (
            <p className="muted">这一天还没有添加地点。</p>
          )}
          {visibleFavorites.length > 0 && (
            <>
              <h2>共享收藏</h2>
              <button onClick={() => setMarkEditor(true)}>管理预设</button>
              {visibleFavorites.map((o) => (
                <article key={o.id}>
                  <button onClick={() => choose(o.payload, { preservePlace: true })}>
                    <strong>{o.payload.name}</strong>
                    <span>{o.payload.address}</span>
                  </button>
                  {located(o.payload) && (
                    <a
                      target="_blank"
                      rel="noreferrer"
                      aria-label={`导航到${o.payload.name}`}
                      href={`https://uri.amap.com/navigation?to=${o.payload.lng},${o.payload.lat},${encodeURIComponent(o.payload.name)}&mode=car&coordinate=gaode&callnative=1`}
                    >
                      <Navigation size={16} />
                      导航
                    </a>
                  )}
                </article>
              ))}
            </>
          )}
        </section>
      )}
      {!mapError && !cameraLoading && (
        <div className="map-tools glass">
          <button className="map-icon" aria-label="放大地图" onClick={() => map.current?.zoomIn()}>
            <Plus size={20} />
          </button>
          <button className="map-icon" aria-label="缩小地图" onClick={() => map.current?.zoomOut()}>
            −
          </button>
          <button className="map-icon" aria-label="定位到我" onClick={locate}>
            <LocateFixed size={20} />
          </button>
        </div>
      )}
      <div
        id="map-place-panel"
        ref={panel}
        onKeyDown={(e) => {
          if (
            e.key === 'Escape' &&
            !e.nativeEvent.isComposing &&
            !composing &&
            ['filter', 'pick', 'search'].includes(mode)
          ) {
            e.preventDefault();
            closeTask();
          }
        }}
        className={`map-panel glass ${expanded || mode === 'search' || mode === 'filter' || mode === 'manual' ? 'expanded' : ''} ${sheetExpanded ? 'sheet-expanded' : ''} ${hasSheet ? 'has-sheet' : ''} mode-${mode}`}
      >
        <div ref={topDock} className="map-top-dock">
          <div className="map-upper-controls">
            <MapRoutePicker
              value={routeDay}
              options={[
                { value: '', label: '全部地点' },
                ...days.map((d) => ({
                  value: d.id,
                  label: `${dayLabel(d, trip)}路线`,
                  date: d.payload.date,
                  compactLabel: `${dayLabel(d, trip)}${d.payload.date ? ' · ' + d.payload.date.slice(5).replace('-', '/') : ''}`,
                })),
              ]}
              onChange={setRouteDay}
            />
            <button
              ref={filterButton}
              className={`map-icon map-filter-toggle ${filter.layer !== '全部' || filter.category !== '全部' || filter.arranged !== '全部' || filter.mark ? 'has-filter' : ''}`}
              aria-label="筛选地点"
              aria-expanded={mode === 'filter'}
              aria-controls="map-place-panel"
              onClick={() => {
                if (mode === 'filter') {
                  closeTask();
                  return;
                }
                setFilterDraft(filter);
                beginTask('filter');
                setExpanded(true);
              }}
            >
              <SlidersHorizontal size={17} />
              <span className="map-mobile-chip-text">筛选</span>
            </button>
            {isMobile && usedPresets.length > 0 && (
              <button
                ref={legendToggle}
                type="button"
                className={`map-legend-toggle ${markFilter ? 'has-filter' : ''}`}
                aria-label="标记图例开关"
                aria-expanded={legendOpen}
                aria-controls="map-legend-popover"
                onClick={() => setLegendOpen((open) => !open)}
              >
                <Tags size={15} />
                <span>
                  {markFilter
                    ? presets.find((p) => markKey(p.payload) === markFilter)?.payload.name || '图例'
                    : `图例 ${usedPresets.length}`}
                </span>
                <ChevronDown size={14} />
              </button>
            )}
          </div>
          {!['filter', 'manual', 'pick'].includes(mode) && (
            <div className="map-search-row">
              {isMobile && mode === 'search' ? (
                <button
                  type="button"
                  className="map-icon map-search-back"
                  aria-label="取消"
                  onClick={closeTask}
                >
                  <ArrowLeft size={19} />
                </button>
              ) : (
                <Search size={19} />
              )}
              <input
                aria-label="搜索地点"
                placeholder="搜索地点或地址"
                value={query}
                onFocus={() => {
                  if (mode !== 'search') beginTask('search');
                  setExpanded(true);
                }}
                onChange={(e) => updateQuery(e.target.value)}
                onCompositionStart={() => {
                  searchSeq.current++;
                  setComposing(true);
                  setResults([]);
                  setSuggestions([]);
                  setSearchStatus('idle');
                }}
                onCompositionEnd={(e) => {
                  setComposing(false);
                  updateQuery(e.currentTarget.value);
                }}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' && !e.nativeEvent.isComposing && !composing) {
                    e.preventDefault();
                    setSearchAttempt((n) => n + 1);
                  }
                }}
              />
              {mode === 'search' ? (
                isMobile ? (
                  query ? (
                    <button
                      type="button"
                      className="map-icon map-search-clear"
                      aria-label="清空搜索"
                      onClick={() => updateQuery('')}
                    >
                      <X size={17} />
                    </button>
                  ) : null
                ) : (
                  <button onClick={closeTask}>取消</button>
                )
              ) : (
                <button
                  className={`map-icon ${mode === 'list' ? 'is-active' : ''}`}
                  aria-label="查看收藏列表"
                  aria-expanded={mode === 'list'}
                  onClick={() => {
                    if (mode === 'list') closeTask();
                    else {
                      beginTask('list');
                      setExpanded(true);
                    }
                  }}
                >
                  <List size={20} />
                </button>
              )}
            </div>
          )}
          {showCities && (
            <MapCitySwitch
              cities={cities}
              value={city}
              disabled={cameraLoading}
              onChange={showCity}
            />
          )}
          {!hasSheet && !guideDismissed && activities.length === 0 && favorites.length === 0 && (
            <div className="map-first-guide">
              <p>搜索想去的地点，收藏后随时加入行程</p>
              <button
                className="map-icon"
                aria-label="关闭地图提示"
                onClick={() => {
                  setGuideDismissed(true);
                  saveMap({ guideDismissed: true });
                }}
              >
                <X size={15} />
              </button>
            </div>
          )}
          {/* Phones in browse mode have no panel open; desktop shows the error in the panel below. */}
          {isMobile && !hasSheet && error && (
            <p className="map-error map-error-inline" role="alert">
              {error}
            </p>
          )}
        </div>
        {(hasSheet || (!isMobile && error)) && (
          <div ref={sheetSurface} className="map-sheet-surface">
            {mode === 'filter' ? (
              <>
                <div className="map-sheet-header" onPointerDown={handleHeaderPointerDown}>
                  {renderSheetHandle()}
                  <div className="map-panel-title">
                    <h2>筛选地点</h2>
                    <button onClick={closeTask}>取消</button>
                  </div>
                </div>
                <fieldset>
                  <legend>显示</legend>
                  <SelectionTrack className="map-chips" activeKey={filterDraft.layer}>
                    {['全部', '行程', '收藏'].map((layer) => (
                      <button
                        key={layer}
                        className={filterDraft.layer === layer ? 'selected' : ''}
                        aria-pressed={filterDraft.layer === layer}
                        onClick={() => setFilterDraft({ ...filterDraft, layer })}
                      >
                        {layer}
                      </button>
                    ))}
                  </SelectionTrack>
                </fieldset>
                {usedPresets.length > 0 && (
                  <fieldset>
                    <legend>标记</legend>
                    <div className="map-chips">
                      <button
                        aria-pressed={!filterDraft.mark}
                        onClick={() => setFilterDraft({ ...filterDraft, mark: null })}
                      >
                        全部
                      </button>
                      {usedPresets.map((preset) => {
                        const key = markKey(preset.payload);
                        return (
                          <button
                            key={key}
                            aria-pressed={filterDraft.mark === key}
                            onClick={() => setFilterDraft({ ...filterDraft, mark: key })}
                          >
                            <MarkSymbol mark={preset.payload} />
                            {preset.payload.name}
                          </button>
                        );
                      })}
                    </div>
                  </fieldset>
                )}
                <fieldset>
                  <legend>类别</legend>
                  <SelectionTrack className="map-chips" activeKey={filterDraft.category}>
                    {['全部', '餐饮', '景点', '住宿', '交通', '其他'].map((c) => (
                      <button
                        key={c}
                        className={filterDraft.category === c ? 'selected' : ''}
                        aria-pressed={filterDraft.category === c}
                        onClick={() => setFilterDraft({ ...filterDraft, category: c })}
                      >
                        {c}
                      </button>
                    ))}
                  </SelectionTrack>
                </fieldset>
                <fieldset>
                  <legend>安排状态</legend>
                  <SelectionTrack className="map-chips" activeKey={filterDraft.arranged}>
                    {['全部', '已安排', '未安排'].map((c) => (
                      <button
                        key={c}
                        className={filterDraft.arranged === c ? 'selected' : ''}
                        aria-pressed={filterDraft.arranged === c}
                        onClick={() => setFilterDraft({ ...filterDraft, arranged: c })}
                      >
                        {c}
                      </button>
                    ))}
                  </SelectionTrack>
                </fieldset>
                <button
                  className="primary"
                  onClick={() => {
                    setFilter(filterDraft);
                    closeTask();
                  }}
                >
                  完成
                </button>
              </>
            ) : mode === 'manual' ? (
              <>
                <div className="map-sheet-header" onPointerDown={handleHeaderPointerDown}>
                  {renderSheetHandle()}
                  <div className="map-panel-title">
                    <h2>{selected ? '编辑地点' : '手动填写地点'}</h2>
                    <button onClick={closeTask}>取消</button>
                  </div>
                </div>
                <label>
                  名称
                  <input
                    value={manual.name}
                    onChange={(e) => setManual({ ...manual, name: e.target.value })}
                  />
                </label>
                <label>
                  地址
                  <input
                    value={manual.address}
                    onChange={(e) => setManual({ ...manual, address: e.target.value })}
                  />
                </label>
                <label>
                  类别
                  <select
                    value={manual.category || selected?.category || ''}
                    onChange={(e) => setManual({ ...manual, category: e.target.value })}
                  >
                    <option value="">未分类</option>
                    {['餐饮', '景点', '住宿', '交通', '其他'].map((c) => (
                      <option key={c}>{c}</option>
                    ))}
                  </select>
                </label>
                <button
                  className="primary"
                  disabled={!manual.name.trim()}
                  onClick={async () => {
                    const p = {
                      lng: null,
                      lat: null,
                      provider: null,
                      providerPlaceId: null,
                      sourceUrl: '',
                      fetchedAt: null,
                      coordSystem: 'GCJ-02',
                      ...selected,
                      ...manual,
                    };
                    if (selectedFavorite?.state === 'active')
                      await j.mutate({
                        kind: 'patch',
                        objectId: selectedFavorite.id,
                        patch: manual,
                      });
                    setSelected(p);
                    setMode('detail');
                    setExpanded(false);
                  }}
                >
                  完成
                </button>
              </>
            ) : mode === 'pick' ? (
              <div className="map-panel-title">
                <h2>点击地图选择位置</h2>
                <button onClick={closeTask}>取消</button>
              </div>
            ) : mode === 'search' ? (
              <div className="map-panel-scroll">
                <div className="map-small-actions">
                  <button
                    onClick={() => {
                      beginTask('pick');
                      setExpanded(false);
                      document.activeElement?.blur?.();
                    }}
                    disabled={!map.current}
                  >
                    <MapPin size={16} />
                    地图选点
                  </button>
                  <button
                    onClick={() => {
                      setSelected(null);
                      setManual({ name: query, address: '' });
                      beginTask('manual');
                    }}
                  >
                    手动填写
                  </button>
                </div>
                {searchStatus === 'loading' && <p role="status">正在查找…</p>}
                {searchStatus === 'error' && (
                  <div className="map-search-error">
                    <p role="alert">地点搜索暂时不可用，请重试</p>
                    <button onClick={() => setSearchAttempt((n) => n + 1)}>
                      <RefreshCw size={16} />
                      重试
                    </button>
                  </div>
                )}
                {searchStatus === 'success' && results.length === 0 && suggestions.length === 0 && (
                  <p className="map-empty" role="status">
                    没有找到相关地点
                  </p>
                )}
                {suggestions.map((p, i) => (
                  <button
                    key={keyOf(p) + i}
                    className="map-result"
                    onClick={() => {
                      const match = results.find((r) => r.name === p.name);
                      p.providerPlaceId || located(p)
                        ? choose(p)
                        : match
                          ? choose(match)
                          : updateQuery(p.name);
                    }}
                  >
                    <Search size={17} />
                    <span>
                      <strong>{p.name}</strong>
                      {p.address && <small>{p.address}</small>}
                    </span>
                  </button>
                ))}
                {results.map((p, i) => (
                  <button key={keyOf(p) + i} className="map-result" onClick={() => choose(p)}>
                    <MapPin size={18} />
                    <span>
                      <strong>{p.name}</strong>
                      {p.address && <small>{p.address}</small>}
                    </span>
                  </button>
                ))}
              </div>
            ) : mode === 'detail' && selected ? (
              <>
                <div className="map-sheet-header" onPointerDown={handleHeaderPointerDown}>
                  {renderSheetHandle()}
                  <div className="map-panel-title">
                    <h2>{selected.name}</h2>
                    <div className="map-title-actions">
                      {isMobile && located(selected) && (
                        <a
                          className="map-icon map-quick-nav"
                          target="_blank"
                          rel="noreferrer"
                          aria-label={`导航到${selected.name}`}
                          title="外部地图导航"
                          href={`https://uri.amap.com/navigation?to=${selected.lng},${selected.lat},${encodeURIComponent(selected.name)}&mode=car&coordinate=gaode&callnative=1`}
                        >
                          <Navigation size={17} />
                        </a>
                      )}
                      <button className="map-icon" aria-label="关闭地点" onClick={dismissToBrowse}>
                        <X size={18} />
                      </button>
                    </div>
                  </div>
                  {selected.address && <p className="place-address">{selected.address}</p>}
                  {isMobile && renderPlaceActions()}
                </div>
                <div className="map-panel-scroll">
                  <PlaceInformation
                    place={{ ...selected, information: placeInformation }}
                    expanded={expanded || (isMobile && sheetExpanded)}
                  />
                  {placeLoading && <p role="status">正在载入地点…</p>}
                  {!isMobile && renderPlaceActions()}
                  {selectedFavorite?.state === 'active' && (
                    <FavoriteMarkEditor
                      key={selectedFavorite.id}
                      journey={j}
                      favorite={selectedFavorite}
                      collapsible={isMobile}
                      onExpandRequest={() => setSheetExpanded(true)}
                      onManage={() => setMarkEditor(true)}
                    />
                  )}
                  {arranged.length > 0 && (
                    <div className="place-visits">
                      {arranged.map((a) => (
                        <button key={a.id} onClick={() => onEditActivity(a)}>
                          {snapshot.objects.find((d) => d.id === a.payload.dayId)?.payload.date ||
                            dayLabel(
                              snapshot.objects.find((d) => d.id === a.payload.dayId) || {
                                payload: { ordinal: 1 },
                              },
                              trip,
                            )}{' '}
                          · {a.payload.title}
                        </button>
                      ))}
                    </div>
                  )}
                  <button
                    className="map-details-toggle"
                    aria-expanded={expanded}
                    onClick={() => {
                      const next = !expanded;
                      setExpanded(next);
                      if (isMobile && next) setSheetExpanded(true);
                    }}
                  >
                    {expanded ? '收起操作' : '更多操作'}
                    {expanded ? <ChevronUp size={16} /> : <ChevronDown size={16} />}
                  </button>
                  {expanded && (
                    <>
                      <button
                        className="map-text-action"
                        onClick={() => {
                          setManual({
                            name: selected.name,
                            address: selected.address,
                            category: selected.category,
                          });
                          beginTask('manual');
                        }}
                      >
                        编辑地点资料
                      </button>
                      {located(selected) && (
                        <a
                          className="map-text-action"
                          target="_blank"
                          rel="noreferrer"
                          href={`https://uri.amap.com/navigation?to=${selected.lng},${selected.lat},${encodeURIComponent(selected.name)}&mode=car&coordinate=gaode&callnative=1`}
                        >
                          <Navigation size={16} />
                          导航到这里
                        </a>
                      )}
                      {selectedFavorite?.state === 'active' && (
                        <button className="map-text-action" onClick={removeFavorite}>
                          {canDelete ? '取消团队收藏' : '希望删除此收藏'}
                        </button>
                      )}
                    </>
                  )}
                </div>
              </>
            ) : mode === 'list' || expanded ? (
              <>
                <div className="map-sheet-header" onPointerDown={handleHeaderPointerDown}>
                  {renderSheetHandle()}
                  <div className="map-panel-title">
                    <h2>共享收藏</h2>
                    <div className="map-title-actions">
                      <button onClick={() => setMarkEditor(true)}>管理预设</button>
                      <button
                        onClick={() => {
                          setSelected(null);
                          setManual({ name: '', address: '' });
                          beginTask('manual');
                        }}
                      >
                        <Plus size={18} />
                        添加
                      </button>
                      {isMobile && (
                        <button
                          className="map-icon"
                          aria-label="关闭列表"
                          onClick={dismissToBrowse}
                        >
                          <X size={18} />
                        </button>
                      )}
                    </div>
                  </div>
                </div>
                <div className="map-panel-scroll">
                  {isMobile && listRouteStops.length > 0 && (
                    <div className="map-list-section">
                      <h3 className="map-list-subheading">
                        {currentRouteDayLabel}行程点 · {listRouteStops.length}
                      </h3>
                      {listRouteStops.map(({ activity, order }) => (
                        <button
                          key={activity.id}
                          className="map-result map-route-stop"
                          onClick={() => choose(activity.payload.place, { preservePlace: true })}
                        >
                          <span className="map-stop-badge">{order}</span>
                          <span>
                            <strong>{activity.payload.title || activity.payload.place.name}</strong>
                            {activity.payload.place.name &&
                              activity.payload.title &&
                              activity.payload.title !== activity.payload.place.name && (
                                <small>{activity.payload.place.name}</small>
                              )}
                            {activity.payload.place.address && (
                              <small>{activity.payload.place.address}</small>
                            )}
                          </span>
                        </button>
                      ))}
                      <h3 className="map-list-subheading">共享收藏 · {visibleFavorites.length}</h3>
                    </div>
                  )}
                  {visibleFavorites.length === 0 ? (
                    <p className="map-empty">
                      {favorites.length ? '没有符合筛选的收藏' : '还没有收藏地点'}
                    </p>
                  ) : (
                    visibleFavorites.map((o) => (
                      <button
                        className="map-result"
                        key={o.id}
                        onClick={() => choose(o.payload, { preservePlace: true })}
                      >
                        <MarkSymbol mark={effectiveMark(o.payload)} />
                        <span>
                          <strong>{o.payload.name}</strong>
                          {o.payload.address && <small>{o.payload.address}</small>}
                          <small>
                            {category(o.payload)}
                            {isArranged(o.payload) ? ' · 已安排' : ''}
                          </small>
                        </span>
                      </button>
                    ))
                  )}
                </div>
              </>
            ) : null}
            {error && (
              <p className="map-error" role="alert">
                {error}
              </p>
            )}
          </div>
        )}
      </div>
      {isMobile && !hasSheet && !mapError && (
        <button
          ref={peekBar}
          type="button"
          className="map-peek-bar glass"
          aria-label="展开地点列表"
          onClick={() => {
            beginTask('list');
            setExpanded(true);
          }}
          onPointerDown={(e) => {
            peekDragY.current = e.clientY;
          }}
          onPointerUp={(e) => {
            if (peekDragY.current === null) return;
            const dy = e.clientY - peekDragY.current;
            peekDragY.current = null;
            if (dy < -24) {
              e.preventDefault();
              beginTask('list');
              setExpanded(true);
            }
          }}
        >
          <span className="map-peek-grip" aria-hidden="true" />
          <span className="map-peek-row">
            <span className="map-peek-summary">
              {activities.length === 0 && favorites.length === 0
                ? '暂无收藏地点 · 点击查看列表'
                : routeDay
                  ? `${currentRouteDayLabel} · ${arrangedLocationCount} 个行程点 · ${visibleFavorites.length} 个收藏`
                  : `${visibleFavorites.length} 个共享收藏 · ${arrangedLocationCount} 个行程点`}
            </span>
            <span className="map-peek-action" aria-hidden="true">
              列表
              <ChevronUp size={16} />
            </span>
          </span>
        </button>
      )}
    </section>
  );
}
