#!/usr/bin/env node
// B7-Android 验收脚本（入库可复跑）。
// 子命令：
//   seed [--base-url <url>] [--fixture <path>] [--evidence-dir <dir>]
//   run  [--base-url <url>] [--fixture <path>] [--evidence-dir <dir>] [--coord-port <port>]
//   report [--evidence-dir <dir>]

import { randomUUID } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { deflateSync, inflateSync } from 'node:zlib';

const __dirname = dirname(fileURLToPath(import.meta.url));
const WORKTREE_ROOT = resolve(__dirname, '../..');

function parseArgs(argv) {
  const cmd = argv[0];
  const opts = {};
  for (let i = 1; i < argv.length; i++) {
    const a = argv[i];
    if (a.startsWith('--') && i + 1 < argv.length && !argv[i + 1].startsWith('--')) {
      opts[a.slice(2)] = argv[++i];
    } else if (a.startsWith('--')) {
      opts[a.slice(2)] = 'true';
    }
  }
  return { cmd, opts };
}

function resolveOptions(opts) {
  const baseUrl = (
    opts['base-url'] ||
    process.env.JOURNEY_TEST_BASE_URL ||
    'http://127.0.0.1:4371'
  ).replace(/\/+$/, '');
  const fixturePath = resolve(
    opts.fixture ||
      process.env.JOURNEY_FIXTURE ||
      join(WORKTREE_ROOT, '.local/mobile-acceptance/fixture.json'),
  );
  const evidenceDir = resolve(
    opts['evidence-dir'] ||
      process.env.JOURNEY_EVIDENCE_DIR ||
      join(WORKTREE_ROOT, '.local/evidence/b7-android-local'),
  );
  const coordPort = Number(opts['coord-port'] || process.env.JOURNEY_COORD_PORT || 4379);
  return { baseUrl, fixturePath, evidenceDir, coordPort };
}

async function createClient(baseUrl, fixture) {
  let cookie = '';
  let csrf = '';
  const req = async (path, method = 'GET', body = null) => {
    const headers = { 'content-type': 'application/json', origin: baseUrl };
    if (cookie) headers.cookie = cookie;
    if (method !== 'GET' && csrf) headers['x-csrf-token'] = csrf;
    const res = await fetch(`${baseUrl}${path}`, {
      method,
      headers,
      body: body === null ? undefined : typeof body === 'string' ? body : JSON.stringify(body),
    });
    const setCookies = res.headers.getSetCookie?.() || [];
    if (setCookies.length) {
      const merged = new Map();
      for (const part of cookie.split(';').map((s) => s.trim()).filter(Boolean)) {
        const idx = part.indexOf('=');
        if (idx > 0) merged.set(part.slice(0, idx), part.slice(idx + 1));
      }
      for (const sc of setCookies) {
        const kv = sc.split(';')[0];
        const idx = kv.indexOf('=');
        if (idx > 0) merged.set(kv.slice(0, idx), kv.slice(idx + 1));
      }
      cookie = [...merged.entries()].map(([k, v]) => `${k}=${v}`).join('; ');
    }
    const text = await res.text();
    const json = text ? JSON.parse(text) : null;
    if (!res.ok) {
      throw new Error(`${method} ${path} -> ${res.status}: ${text}`);
    }
    return json;
  };
  const auth = await req('/api/auth/login', 'POST', {
    identifier: fixture.identifier,
    password: fixture.password,
  });
  csrf = auth.csrfToken || '';
  return { req };
}

async function seedB7(baseUrl, fixturePath, evidenceDir) {
  const fixture = JSON.parse(readFileSync(fixturePath, 'utf8'));
  const { req } = await createClient(baseUrl, fixture);
  mkdirSync(evidenceDir, { recursive: true });
  mkdirSync(join(evidenceDir, 'logs'), { recursive: true });
  mkdirSync(join(evidenceDir, 'screenshots'), { recursive: true });

  const tripId = fixture.tripId;
  let tripSnap = await req(`/api/trips/${tripId}`);
  const tripName = tripSnap.trip?.title || tripSnap.title || '南京周末';
  const leaseStartedAt = Date.now();
  const lease = await req('/api/clock', 'POST', { deviceId: `b7-seed-${randomUUID()}` });
  let lastElapsed = 0;

  const op = async (kind, objectId, objectType, patch, generation = undefined) => {
    lastElapsed = Math.max(lastElapsed + 1, Date.now() - leaseStartedAt);
    const body = {
      id: randomUUID(),
      objectId,
      kind,
      objectType,
      patch,
      clock: { leaseId: lease.leaseId, elapsedMs: lastElapsed, uncertaintyMs: 0 },
    };
    if (generation !== undefined) body.generation = generation;
    return req(`/api/trips/${tripId}/operations`, 'POST', body);
  };

  let objects = tripSnap.objects || [];
  let board = objects.find((o) => o.kind === 'board' && o.state === 'active');
  if (!board) {
    await op('create', 'default-board', 'board', { title: '主白板', background: 'dots' });
    tripSnap = await req(`/api/trips/${tripId}`);
    objects = tripSnap.objects || [];
    board = objects.find((o) => o.kind === 'board' && o.state === 'active');
  }
  const boardId = board?.id || 'default-board';
  await op('patch', boardId, 'board', { background: 'dots' }, board?.generation ?? 0);

  // Ensure Day 1 & Day 2
  const days = objects
    .filter((o) => o.kind === 'day' && o.state === 'active')
    .sort((a, b) => (a.payload?.date || '').localeCompare(b.payload?.date || ''));
  const day1 = days[0];
  let day2 = days[1];
  if (!day2) {
    const id2 = `plan-day-${tripId}-b7-day2`;
    await op('create', id2, 'day', { title: '第二天', date: '2026-11-08', order: 2 });
    day2 = { id: id2, payload: { title: '第二天', date: '2026-11-08' } };
  }

  // Ensure MarkPresets for PlaceGroups
  const presets = objects.filter((o) => o.kind === 'markPreset' && o.state === 'active');
  if (!presets.some((p) => p.payload?.icon === 'circle' && p.payload?.color === 'coral')) {
    await op('create', randomUUID(), 'markPreset', {
      icon: 'circle',
      color: 'coral',
      name: '必吃',
      order: 1,
    });
  }
  if (!presets.some((p) => p.payload?.icon === 'triangle' && p.payload?.color === 'blue')) {
    await op('create', randomUUID(), 'markPreset', {
      icon: 'triangle',
      color: 'blue',
      name: '机位',
      order: 2,
    });
  }

  // Ensure an unlinked favorite with coral circle mark for `places` + `place 加入行程`
  const oldTargetFav = objects.find(
    (o) => o.kind === 'favorite' && o.state === 'active' && o.payload?.name === '老门东历史街区',
  );
  if (oldTargetFav) {
    // Also clean any old activities named 老门东历史街区 so re-runs stay idempotent
    for (const a of objects.filter(
      (o) => o.kind === 'activity' && o.state === 'active' && o.payload?.title === '老门东历史街区',
    )) {
      await op('delete', a.id, 'activity', {}, a.generation ?? 0);
    }
    await op('delete', oldTargetFav.id, 'favorite', {}, oldTargetFav.generation ?? 0);
  }
  const favPlaceId = randomUUID();
  await op('create', favPlaceId, 'favorite', {
    name: '老门东历史街区',
    address: '秦淮区剪子巷63-2号',
    lng: 118.7868,
    lat: 32.0128,
    provider: 'amap',
    providerPlaceId: null,
    category: '景点',
    sourceUrl: '',
    fetchedAt: null,
    coordSystem: 'GCJ-02',
    mark: { icon: 'circle', color: 'coral' },
  });

  // Ensure activities on Day 1 (including 逛南京博物院 reset to baseline title + 2nd stop with coords)
  let act1 = objects.find((o) => o.kind === 'activity' && o.state === 'active' && o.payload?.dayId === day1.id);
  const act1Id = act1?.id || randomUUID();
  const act1BaseTitle = '逛南京博物院';
  if (!act1) {
    await op('create', act1Id, 'activity', {
      dayId: day1.id,
      order: 1,
      title: act1BaseTitle,
      time: { mode: 'precise', start: '09:30', end: '12:00' },
      place: {
        name: '南京博物院',
        address: '玄武区中山东路321号',
        lng: 118.8253,
        lat: 32.0405,
        coordSystem: 'GCJ-02',
      },
    });
  } else {
    await op(
      'patch',
      act1Id,
      'activity',
      {
        title: act1BaseTitle,
        time: { mode: 'precise', start: '09:30', end: '12:00' },
        place: {
          name: '南京博物院',
          address: '玄武区中山东路321号',
          lng: 118.8253,
          lat: 32.0405,
          coordSystem: 'GCJ-02',
        },
      },
      act1.generation ?? 0,
    );
  }

  const day1Acts = objects.filter(
    (o) => o.kind === 'activity' && o.state === 'active' && o.payload?.dayId === day1.id && o.id !== act1Id,
  );
  if (day1Acts.length === 0) {
    await op('create', randomUUID(), 'activity', {
      dayId: day1.id,
      order: 2,
      title: '夫子庙夜游',
      time: { mode: 'precise', start: '18:30', end: '20:30' },
      place: {
        name: '夫子庙秦淮风光带',
        address: '秦淮区贡院街152号',
        lng: 118.7892,
        lat: 32.0209,
        coordSystem: 'GCJ-02',
      },
    });
  }

  // Ensure deletable activity for Web delete -> Android `已移除` test
  for (const oldDel of objects.filter(
    (o) => o.kind === 'activity' && o.state === 'active' && o.payload?.title === '待删打卡点',
  )) {
    await op('delete', oldDel.id, 'activity', {}, oldDel.generation ?? 0);
  }
  const actDeleteId = randomUUID();
  await op('create', actDeleteId, 'activity', {
    dayId: day1.id,
    order: 99,
    title: '待删打卡点',
    time: { mode: 'flexible', period: 'afternoon' },
  });

  // Delete old seeded B7 expenses (`秦淮船票W3`) and snapshot paid CNY minor total
  for (const oldExp of objects.filter(
    (o) => o.kind === 'expense' && o.state === 'active' && (o.payload?.title || '').includes('秦淮船票W3'),
  )) {
    await op('delete', oldExp.id, 'expense', {}, oldExp.generation ?? 0);
  }
  tripSnap = await req(`/api/trips/${tripId}`);
  const activeExpenses = (tripSnap.objects || []).filter((o) => o.kind === 'expense' && o.state === 'active');
  if (activeExpenses.length === 0) {
    await op('create', randomUUID(), 'expense', {
      title: '午餐',
      payment: { status: 'paid', currency: 'CNY', amountMinor: 5000 },
    });
    tripSnap = await req(`/api/trips/${tripId}`);
  }
  const paidMinorBefore = (tripSnap.objects || [])
    .filter((o) => o.kind === 'expense' && o.state === 'active' && o.payload?.payment?.status === 'paid')
    .reduce((acc, o) => acc + (Number(o.payload?.payment?.amountMinor) || 0), 0);

  // Clear existing boardItems cleanly before seeding widgets
  const latestItems = await req(`/api/trips/${tripId}/boards/${boardId}/items`);
  for (const item of latestItems.items || []) {
    if (item.state !== 'deleted') {
      await op('delete', item.id, 'boardItem', {}, item.generation ?? 0);
    }
  }

  // Seed 8 widgets around the perimeter (center left free for new spawns)
  const specs = [
    {
      key: 'wCountdown',
      z: 1,
      frame: { x: 40, y: 40, w: 168, h: 168, rotation: 0, scale: 1 },
      content: { type: 'widget', kind: 'countdown' },
      style: { size: 'S', variant: 'plain' },
    },
    {
      key: 'wClock',
      z: 2,
      frame: { x: 230, y: 40, w: 168, h: 168, rotation: 0, scale: 1 },
      content: { type: 'widget', kind: 'clock' },
      style: { size: 'S', variant: 'plain' },
    },
    {
      key: 'wExpense',
      z: 3,
      frame: { x: 420, y: 40, w: 168, h: 168, rotation: 0, scale: 1 },
      content: { type: 'widget', kind: 'expense' },
      style: { size: 'S', variant: 'receipt' },
    },
    {
      key: 'wDay',
      z: 4,
      frame: { x: 610, y: 40, w: 352, h: 168, rotation: 0, scale: 1 },
      content: { type: 'widget', kind: 'day', dayId: day1.id },
      style: { size: 'M' },
    },
    {
      key: 'wActivity',
      z: 5,
      frame: { x: 40, y: 245, w: 168, h: 168, rotation: 0, scale: 1 },
      content: { type: 'widget', kind: 'activity', activityId: act1Id },
      style: { size: 'S' },
    },
    {
      key: 'wActivityDelete',
      z: 6,
      frame: { x: 794, y: 245, w: 168, h: 168, rotation: 0, scale: 1 },
      content: { type: 'widget', kind: 'activity', activityId: actDeleteId },
      style: { size: 'S' },
    },
    {
      key: 'wPlace',
      z: 7,
      frame: { x: 40, y: 460, w: 352, h: 168, rotation: 0, scale: 1 },
      content: { type: 'widget', kind: 'place', favoriteId: favPlaceId },
      style: { size: 'M', variant: 'polaroid', mapStyle: 'sketch' },
    },
    {
      key: 'wRoute',
      z: 8,
      frame: { x: 610, y: 460, w: 352, h: 168, rotation: 0, scale: 1 },
      content: { type: 'widget', kind: 'route', dayId: day1.id },
      style: { size: 'M', variant: 'flat', mapStyle: 'sketch' },
    },
  ];

  const created = {};
  for (const s of specs) {
    const id = randomUUID();
    await op('create', id, 'boardItem', {
      boardId,
      frame: s.frame,
      z: s.z,
      content: s.content,
      style: s.style,
    });
    created[s.key] = { id, frame: s.frame, content: s.content, style: s.style, z: s.z };
  }

  const addedExpenseAmount = 188;
  const expectedNewPaidCny = String(Math.round((paidMinorBefore + addedExpenseAmount * 100) / 100));

  const manifest = {
    generatedAt: new Date().toISOString(),
    baseUrl,
    tripId,
    tripName,
    boardId,
    identifier: fixture.identifier,
    password: fixture.password,
    day1Id: day1.id,
    day2Id: day2.id,
    favPlaceId,
    act1Id,
    act1BaseTitle,
    actDeleteId,
    actDeleteTitle: '待删打卡点',
    paidMinorBefore,
    addedExpenseAmount,
    expectedNewPaidCny,
    items: created,
  };
  writeFileSync(join(evidenceDir, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
  console.log(`Seeded ${specs.length} widgets on board ${boardId}; paidBefore=${paidMinorBefore}, expectedPaidAfter=${expectedNewPaidCny}`);
}

function startCoordServer(port) {
  const events = new Map();
  const waiters = new Map();

  const notify = (name, payload) => {
    events.set(name, payload);
    const list = waiters.get(name);
    if (list && list.length) {
      waiters.delete(name);
      for (const resolveWait of list) resolveWait(payload);
    }
  };

  const server = createServer(async (req, res) => {
    const u = new URL(req.url || '/', `http://127.0.0.1:${port}`);
    if (req.method === 'POST' && u.pathname === '/event') {
      let raw = '';
      for await (const chunk of req) raw += chunk;
      const body = raw ? JSON.parse(raw) : {};
      const name = body.name || u.searchParams.get('name');
      if (!name) {
        res.writeHead(400).end('missing name');
        return;
      }
      const payload = {
        name,
        data: body.data || {},
        serverTimeMs: Date.now(),
      };
      notify(name, payload);
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify(payload));
      return;
    }

    if (req.method === 'GET' && u.pathname === '/wait') {
      const name = u.searchParams.get('name');
      const timeoutMs = Number(u.searchParams.get('timeoutMs') || 60000);
      if (!name) {
        res.writeHead(400).end('missing name');
        return;
      }
      if (events.has(name)) {
        res.writeHead(200, { 'content-type': 'application/json' });
        res.end(JSON.stringify(events.get(name)));
        return;
      }
      const payload = await new Promise((resolveWait, rejectWait) => {
        const timer = setTimeout(() => {
          const list = waiters.get(name) || [];
          const idx = list.indexOf(onEvent);
          if (idx >= 0) list.splice(idx, 1);
          rejectWait(new Error(`Timeout waiting for event "${name}" after ${timeoutMs}ms`));
        }, timeoutMs);
        const onEvent = (p) => {
          clearTimeout(timer);
          resolveWait(p);
        };
        if (!waiters.has(name)) waiters.set(name, []);
        waiters.get(name).push(onEvent);
      }).catch((err) => ({ error: err.message }));

      if (payload.error) {
        res.writeHead(504, { 'content-type': 'application/json' });
        res.end(JSON.stringify(payload));
      } else {
        res.writeHead(200, { 'content-type': 'application/json' });
        res.end(JSON.stringify(payload));
      }
      return;
    }

    if (req.method === 'GET' && u.pathname === '/health') {
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ ok: true }));
      return;
    }

    res.writeHead(404).end('not found');
  });

  const waitLocal = (name, timeoutMs = 120000) => {
    if (events.has(name)) return Promise.resolve(events.get(name));
    return new Promise((resolveWait, rejectWait) => {
      const timer = setTimeout(() => {
        const list = waiters.get(name) || [];
        const idx = list.indexOf(onEvent);
        if (idx >= 0) list.splice(idx, 1);
        rejectWait(new Error(`Timeout waiting for coord event "${name}" (${timeoutMs}ms)`));
      }, timeoutMs);
      const onEvent = (p) => {
        clearTimeout(timer);
        resolveWait(p);
      };
      if (!waiters.has(name)) waiters.set(name, []);
      waiters.get(name).push(onEvent);
    });
  };

  const postLocal = (name, data = {}) => {
    const payload = { name, data, serverTimeMs: Date.now() };
    notify(name, payload);
    return payload;
  };

  return new Promise((resolveStart) => {
    server.listen(port, '127.0.0.1', () => {
      resolveStart({ server, waitLocal, postLocal });
    });
  });
}

async function runInteropAndWebScreenshots(baseUrl, evidenceDir, coordPort) {
  const manifestPath = join(evidenceDir, 'manifest.json');
  const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'));
  const { req } = await createClient(baseUrl, manifest);
  const { launchChrome } = await import('../../app/scripts/browser-runtime.mjs');

  const coord = await startCoordServer(coordPort);
  console.log(`Coord server listening on http://127.0.0.1:${coordPort}`);

  const browser = await launchChrome();
  const timings = [];

  try {
    const context = await browser.newContext({
      viewport: { width: 411, height: 844 },
      deviceScaleFactor: 2,
      colorScheme: 'light',
      locale: 'zh-CN',
      timezoneId: 'Asia/Shanghai',
    });
    const page = await context.newPage();
    await page.goto(baseUrl);
    await page.getByLabel('手机号或邮箱').fill(manifest.identifier);
    await page.getByLabel('密码', { exact: true }).fill(manifest.password);
    await page.getByRole('button', { name: '登录并继续' }).click();
    await page.getByText(manifest.tripName).first().waitFor({ timeout: 20000 });
    await page.getByText(manifest.tripName).first().click();
    await page.locator('nav button[aria-label="白板"]:visible').first().waitFor({ timeout: 20000 });
    await page.locator('nav button[aria-label="白板"]:visible').first().click();
    await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 20000 });
    await page.evaluate(() => document.fonts.ready);

    coord.postLocal('web_ready_for_a2w', { ok: true });
    await coord.waitLocal('android_ready_for_a2w', 180000);

    const closePanelIfOpen = async () => {
      const closeBtn = page.locator('button[aria-label="关闭"]:visible').first();
      if (await closeBtn.isVisible().catch(() => false)) await closeBtn.click();
    };
    await closePanelIfOpen();

    const fetchBoardItems = async () => {
      const res = await req(`/api/trips/${manifest.tripId}/boards/${manifest.boardId}/items`);
      return res.items || [];
    };

    // --- Phase A: Android -> Web (4 timed SSE updates) ---

    // A->W #1: Android adds `places` widget (整类加入) from Widget Library
    const w1 = page.waitForFunction(
      () => [...document.querySelectorAll('.board-item .w-places')].some((el) => (el.textContent || '').includes('老门东')),
      undefined,
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_1', {});
    const commit1 = await coord.waitLocal('a2w_1_commit', 60000);
    await w1;
    const tWebVisible1 = Date.now();
    await coord.waitLocal('a2w_1_done', 30000);
    const items1 = await fetchBoardItems();
    const addedPlaces = items1.find((it) => (it.payload?.content || it.content)?.kind === 'places');
    const elapsed1 = Math.max(1, tWebVisible1 - commit1.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 1,
      operation: 'add_places_widget_from_library',
      itemId: addedPlaces?.id || null,
      androidCommitStartMs: commit1.serverTimeMs,
      peerVisibleMs: tWebVisible1,
      elapsedMs: elapsed1,
      pass: elapsed1 < 3000,
    });
    console.log(`[A->W #1 add_places_widget] ${elapsed1}ms`);

    // A->W #2: Android changes wPlace variant -> outline and mapStyle -> dark
    const w2 = page.waitForFunction(
      (id) => {
        const el = document.querySelector(`.board-item[data-item-id="${id}"]`);
        return Boolean(el && el.querySelector('.w.v-outline.map-dark') && el.querySelector('.map-look-dark'));
      },
      manifest.items.wPlace.id,
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_2', {});
    const commit2 = await coord.waitLocal('a2w_2_commit', 60000);
    await w2;
    const tWebVisible2 = Date.now();
    await coord.waitLocal('a2w_2_done', 30000);
    const elapsed2 = Math.max(1, tWebVisible2 - commit2.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 2,
      operation: 'change_place_variant_outline_and_map_style_dark',
      itemId: manifest.items.wPlace.id,
      androidCommitStartMs: commit2.serverTimeMs,
      peerVisibleMs: tWebVisible2,
      elapsedMs: elapsed2,
      pass: elapsed2 < 3000,
    });
    console.log(`[A->W #2 variant_outline_and_map_dark] ${elapsed2}ms`);

    // A->W #3: Android resizes wActivity S -> M via edge handle
    const w3 = page.waitForFunction(
      (id) => Boolean(document.querySelector(`.board-item[data-item-id="${id}"] .w-act.m`)),
      manifest.items.wActivity.id,
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_3', {});
    const commit3 = await coord.waitLocal('a2w_3_commit', 60000);
    await w3;
    const tWebVisible3 = Date.now();
    await coord.waitLocal('a2w_3_done', 30000);
    const elapsed3 = Math.max(1, tWebVisible3 - commit3.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 3,
      operation: 'reshape_activity_widget_S_to_M',
      itemId: manifest.items.wActivity.id,
      androidCommitStartMs: commit3.serverTimeMs,
      peerVisibleMs: tWebVisible3,
      elapsedMs: elapsed3,
      pass: elapsed3 < 3000,
    });
    console.log(`[A->W #3 reshape_activity_S_to_M] ${elapsed3}ms`);

    // A->W #4: Android schedules wPlace into Day 2 (creates activity + links linkedActivityId)
    const w4 = page.waitForFunction(
      (id) => Boolean(document.querySelector(`.board-item[data-item-id="${id}"] .pill.sched, .board-item[data-item-id="${id}"] .status.on`)),
      manifest.items.wPlace.id,
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_4', {});
    const commit4 = await coord.waitLocal('a2w_4_commit', 60000);
    await w4;
    const tWebVisible4 = Date.now();
    await coord.waitLocal('a2w_4_done', 30000);
    const tripAfterA2w4 = await req(`/api/trips/${manifest.tripId}`);
    const scheduledAct = (tripAfterA2w4.objects || []).find(
      (o) => o.kind === 'activity' && o.state === 'active' && o.payload?.title === '老门东历史街区',
    );
    if (!scheduledAct) throw new Error('Scheduled activity 老门东历史街区 missing from trip snapshot');
    const elapsed4 = Math.max(1, tWebVisible4 - commit4.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 4,
      operation: 'schedule_place_to_day2',
      itemId: manifest.items.wPlace.id,
      createdActivityId: scheduledAct.id,
      androidCommitStartMs: commit4.serverTimeMs,
      peerVisibleMs: tWebVisible4,
      elapsedMs: elapsed4,
      pass: elapsed4 < 3000,
    });
    console.log(`[A->W #4 schedule_place_to_day2] ${elapsed4}ms`);

    // --- Phase B: Web -> Android (4 timed SSE updates) ---
    await coord.waitLocal('android_ready_for_w2a', 120000);
    await closePanelIfOpen();

    const waitNextOpSave = (matchKind = null) =>
      page.waitForResponse(
        async (r) => {
          if (!r.url().includes(`/api/trips/${manifest.tripId}/operations`) || r.request().method() !== 'POST' || !r.ok()) {
            return false;
          }
          if (!matchKind) return true;
          try {
            const post = JSON.parse(r.request().postData() || '{}');
            return post.objectType === matchKind || post.kind === 'patch' || post.kind === 'delete';
          } catch {
            return true;
          }
        },
        { timeout: 20000 },
      );

    // W->A #1: Web opens Sticker/Widget panel ('s') and clicks the clock tile in gallery
    await page.keyboard.press('s');
    const clockTile = page.locator('.widget-gallery button.tile:has(.w-clock)').first();
    await clockTile.waitFor({ timeout: 10000 });
    const saveOp1 = waitNextOpSave('boardItem');
    await clockTile.click();
    await saveOp1;
    const tWebSaved1 = Date.now();
    await closePanelIfOpen();
    coord.postLocal('w2a_1_saved', { expectedClockCount: 2 });
    const seen1 = await coord.waitLocal('w2a_1_seen', 20000);
    const w2aElapsed1 = Math.max(0, seen1.serverTimeMs - tWebSaved1);
    timings.push({
      direction: 'web_to_android',
      step: 1,
      operation: 'web_add_clock_widget',
      webSavedMs: tWebSaved1,
      androidSeenMs: seen1.serverTimeMs,
      elapsedMs: w2aElapsed1,
      pass: w2aElapsed1 < 3000,
    });
    console.log(`[W->A #1 web_add_clock_widget] ${w2aElapsed1}ms`);

    // W->A #2: Web navigates to 行程 tab, edits act1 title -> '南京博物院·特展W2', saves -> Android wActivity updates
    await page.locator('nav button[aria-label="行程"]:visible').first().click();
    const act1Menu = page.locator(`summary[aria-label="活动更多操作：${manifest.act1BaseTitle}"]`).first();
    await act1Menu.waitFor({ timeout: 10000 });
    await act1Menu.click();
    await page.locator(`details[open] button:has-text("编辑")`).first().click();
    const actTitleInput = page.getByLabel('活动名称');
    await actTitleInput.waitFor({ timeout: 10000 });
    const updatedActTitle = '南京博物院·特展W2';
    await actTitleInput.fill(updatedActTitle);
    const saveOp2 = waitNextOpSave('activity');
    await page.locator('button.editor-done').click();
    await saveOp2;
    const tWebSaved2 = Date.now();
    coord.postLocal('w2a_2_saved', { title: updatedActTitle });
    const seen2 = await coord.waitLocal('w2a_2_seen', 20000);
    const w2aElapsed2 = Math.max(0, seen2.serverTimeMs - tWebSaved2);
    timings.push({
      direction: 'web_to_android',
      step: 2,
      operation: 'edit_activity_title_live_widget_update',
      objectId: manifest.act1Id,
      webSavedMs: tWebSaved2,
      androidSeenMs: seen2.serverTimeMs,
      elapsedMs: w2aElapsed2,
      pass: w2aElapsed2 < 3000,
    });
    console.log(`[W->A #2 edit_activity_title] ${w2aElapsed2}ms`);

    // W->A #3: Web navigates to 费用 tab, adds 188 CNY expense -> Android wExpense updates total
    await page.locator('nav button[aria-label="费用"]:visible').first().click();
    const addExpBtn = page.getByRole('button', { name: '记一笔' }).first();
    await addExpBtn.waitFor({ timeout: 10000 });
    await addExpBtn.click();
    await page.getByLabel('费用名称').fill('秦淮船票W3');
    const paidBtn = page.getByRole('button', { name: '已支付' }).first();
    if (await paidBtn.isVisible().catch(() => false)) await paidBtn.click();
    await page.locator('input.amount-with-currency').fill(String(manifest.addedExpenseAmount));
    const saveOp3 = waitNextOpSave('expense');
    await page.locator('button.editor-done').click();
    await saveOp3;
    const tWebSaved3 = Date.now();
    coord.postLocal('w2a_3_saved', { expectedTotal: manifest.expectedNewPaidCny });
    const seen3 = await coord.waitLocal('w2a_3_seen', 20000);
    const w2aElapsed3 = Math.max(0, seen3.serverTimeMs - tWebSaved3);
    timings.push({
      direction: 'web_to_android',
      step: 3,
      operation: 'add_expense_live_widget_total',
      webSavedMs: tWebSaved3,
      androidSeenMs: seen3.serverTimeMs,
      elapsedMs: w2aElapsed3,
      pass: w2aElapsed3 < 3000,
    });
    console.log(`[W->A #3 add_expense_live_total] ${w2aElapsed3}ms`);

    // W->A #4: Web navigates to 行程 tab, deletes `待删打卡点` -> Android wActivityDelete shows `已移除`
    await page.locator('nav button[aria-label="行程"]:visible').first().click();
    const delMenu = page.locator(`summary[aria-label="活动更多操作：${manifest.actDeleteTitle}"]`).first();
    await delMenu.waitFor({ timeout: 10000 });
    await delMenu.click();
    const saveOp4 = waitNextOpSave('activity');
    await page.locator('details[open] button:has-text("删除")').first().click();
    await saveOp4;
    const tWebSaved4 = Date.now();
    coord.postLocal('w2a_4_saved', { deletedItemId: manifest.items.wActivityDelete.id });
    const seen4 = await coord.waitLocal('w2a_4_seen', 20000);
    const w2aElapsed4 = Math.max(0, seen4.serverTimeMs - tWebSaved4);
    timings.push({
      direction: 'web_to_android',
      step: 4,
      operation: 'delete_source_activity_gone_badge',
      objectId: manifest.items.wActivityDelete.id,
      webSavedMs: tWebSaved4,
      androidSeenMs: seen4.serverTimeMs,
      elapsedMs: w2aElapsed4,
      pass: w2aElapsed4 < 3000,
    });
    console.log(`[W->A #4 delete_source_activity_gone_badge] ${w2aElapsed4}ms`);

    // Return Web to 白板 for Light & Dark comparison screenshots
    await page.locator('nav button[aria-label="白板"]:visible').first().click();
    await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 20000 });

    // --- Phase C: Same-viewport Light & Dark screenshots after all panels closed ---
    await coord.waitLocal('android_ready_for_screenshots', 60000);
    await closePanelIfOpen();
    await page.locator('.board-stage, .board-container').first().click({ position: { x: 8, y: 80 } });

    const setTheme = async (theme) => {
      await page.emulateMedia({ colorScheme: theme });
      await page.waitForTimeout(200);
      await page.evaluate(async (t) => {
        document.documentElement.dataset.theme = t;
        await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r)));
      }, theme);
      await page.waitForTimeout(350);
    };
    const fitBtn = page.locator('button[aria-label="适应全板"]:visible').first();

    await setTheme('light');
    if (await fitBtn.isVisible().catch(() => false)) await fitBtn.click();
    await page.mouse.move(0, 0);
    await page.waitForTimeout(450);
    await page.screenshot({ path: join(evidenceDir, 'web-board-light.png') });

    await setTheme('dark');
    if (await fitBtn.isVisible().catch(() => false)) await fitBtn.click();
    await page.mouse.move(0, 0);
    await page.waitForTimeout(450);
    await page.screenshot({ path: join(evidenceDir, 'web-board-dark.png') });
    console.log('Captured web-board-light.png and web-board-dark.png');

    await coord.waitLocal('android_done', 60000);

    const a2wSamples = timings.filter((t) => t.direction === 'android_to_web');
    const w2aSamples = timings.filter((t) => t.direction === 'web_to_android');
    const report = {
      generatedAt: new Date().toISOString(),
      thresholdMs: 3000,
      pollFallbackIntervalMs: 12000,
      summary: {
        androidToWebCount: a2wSamples.length,
        androidToWebMaxMs: Math.max(...a2wSamples.map((t) => t.elapsedMs)),
        webToAndroidCount: w2aSamples.length,
        webToAndroidMaxMs: Math.max(...w2aSamples.map((t) => t.elapsedMs)),
        allPassUnder3000ms:
          a2wSamples.length >= 3 &&
          w2aSamples.length >= 3 &&
          timings.every((t) => t.elapsedMs < 3000),
      },
      timings,
    };
    writeFileSync(join(evidenceDir, 'interop-timing.json'), JSON.stringify(report, null, 2) + '\n');
    console.log('Wrote interop-timing.json:', JSON.stringify(report.summary));
    if (!report.summary.allPassUnder3000ms) {
      throw new Error(`SSE timing check failed: ${JSON.stringify(report.summary)}`);
    }
  } finally {
    await browser.close();
    coord.server.close();
  }
}

// --- Zero-dependency PNG utilities ---
const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    t[n] = c >>> 0;
  }
  return t;
})();

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type, body) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(body.length, 0);
  const name = Buffer.from(type, 'latin1');
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([name, body])), 0);
  return Buffer.concat([len, name, body, crc]);
}

function encodePngRgba(width, height, rgba) {
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8;
  ihdr[9] = 6;
  const stride = width * 4;
  const raw = Buffer.alloc(height * (1 + stride));
  for (let y = 0; y < height; y++) {
    raw[y * (1 + stride)] = 0;
    rgba.copy(raw, y * (1 + stride) + 1, y * stride, (y + 1) * stride);
  }
  const idat = deflateSync(raw);
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    pngChunk('IHDR', ihdr),
    pngChunk('IDAT', idat),
    pngChunk('IEND', Buffer.alloc(0)),
  ]);
}

function readPng(file) {
  const data = readFileSync(file);
  let pos = 8;
  let width = 0;
  let height = 0;
  let depth = 0;
  let type = 0;
  let interlace = 0;
  const idat = [];
  while (pos < data.length) {
    const length = data.readUInt32BE(pos);
    const kind = data.toString('latin1', pos + 4, pos + 8);
    const body = data.subarray(pos + 8, pos + 8 + length);
    pos += 12 + length;
    if (kind === 'IHDR') {
      width = body.readUInt32BE(0);
      height = body.readUInt32BE(4);
      depth = body[8];
      type = body[9];
      interlace = body[12];
    } else if (kind === 'IDAT') idat.push(body);
    else if (kind === 'IEND') break;
  }
  if (depth !== 8 || (type !== 2 && type !== 6) || interlace !== 0) {
    throw new Error(`${file}: unsupported PNG depth=${depth} type=${type} interlace=${interlace}`);
  }
  const bpp = type === 6 ? 4 : 3;
  const stride = width * bpp;
  const raw = inflateSync(Buffer.concat(idat));
  const px = Buffer.alloc(height * stride);
  let prev = Buffer.alloc(stride);
  for (let y = 0, i = 0; y < height; y++) {
    const filter = raw[i++];
    const line = Buffer.from(raw.subarray(i, i + stride));
    i += stride;
    for (let x = 0; x < stride; x++) {
      const a = x >= bpp ? line[x - bpp] : 0;
      const b = prev[x];
      const c = x >= bpp ? prev[x - bpp] : 0;
      let pred = 0;
      if (filter === 1) pred = a;
      else if (filter === 2) pred = b;
      else if (filter === 3) pred = (a + b) >> 1;
      else if (filter === 4) {
        const p = a + b - c;
        const pa = Math.abs(p - a);
        const pb = Math.abs(p - b);
        const pc = Math.abs(p - c);
        pred = pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
      }
      line[x] = (line[x] + pred) & 255;
    }
    line.copy(px, y * stride);
    prev = line;
  }
  const rgba = Buffer.alloc(width * height * 4);
  for (let p = 0; p < width * height; p++) {
    rgba[p * 4] = px[p * bpp];
    rgba[p * 4 + 1] = px[p * bpp + 1];
    rgba[p * 4 + 2] = px[p * bpp + 2];
    rgba[p * 4 + 3] = bpp === 4 ? px[p * bpp + 3] : 255;
  }
  return { width, height, rgba };
}

function scaleNearest(img, targetW, targetH) {
  const out = Buffer.alloc(targetW * targetH * 4);
  for (let y = 0; y < targetH; y++) {
    const sy = Math.min(img.height - 1, Math.floor((y * img.height) / targetH));
    for (let x = 0; x < targetW; x++) {
      const sx = Math.min(img.width - 1, Math.floor((x * img.width) / targetW));
      const si = (sy * img.width + sx) * 4;
      const di = (y * targetW + x) * 4;
      out[di] = img.rgba[si];
      out[di + 1] = img.rgba[si + 1];
      out[di + 2] = img.rgba[si + 2];
      out[di + 3] = 255;
    }
  }
  return { width: targetW, height: targetH, rgba: out };
}

function composeSideBySide(leftPath, rightPath, outPath) {
  const left = readPng(leftPath);
  const rightRaw = readPng(rightPath);
  const targetH = left.height;
  const rightW = Math.round((rightRaw.width * targetH) / rightRaw.height);
  const right = rightRaw.height === targetH ? rightRaw : scaleNearest(rightRaw, rightW, targetH);
  const gap = 16;
  const totalW = left.width + gap + right.width;
  const out = Buffer.alloc(totalW * targetH * 4);
  for (let i = 0; i < totalW * targetH; i++) {
    out[i * 4] = 128;
    out[i * 4 + 1] = 132;
    out[i * 4 + 2] = 128;
    out[i * 4 + 3] = 255;
  }
  for (let y = 0; y < targetH; y++) {
    left.rgba.copy(out, y * totalW * 4, y * left.width * 4, (y + 1) * left.width * 4);
    right.rgba.copy(out, (y * totalW + left.width + gap) * 4, y * right.width * 4, (y + 1) * right.width * 4);
  }
  writeFileSync(outPath, encodePngRgba(totalW, targetH, out));
}

function buildReport(evidenceDir) {
  const screensDir = existsSync(join(evidenceDir, 'screenshots')) ? join(evidenceDir, 'screenshots') : evidenceDir;
  composeSideBySide(
    join(evidenceDir, 'web-board-light.png'),
    join(evidenceDir, 'android-board-light.png'),
    join(screensDir, 'side-by-side-board-light.png'),
  );
  composeSideBySide(
    join(evidenceDir, 'web-board-dark.png'),
    join(evidenceDir, 'android-board-dark.png'),
    join(screensDir, 'side-by-side-board-dark.png'),
  );
  const required = [
    'manifest.json',
    'interop-timing.json',
    'web-board-light.png',
    'web-board-dark.png',
    'android-board-light.png',
    'android-board-dark.png',
    'android-board-widget-library.png',
    'android-board-map-style-pop.png',
  ];
  const missing = required.filter((f) => !existsSync(join(evidenceDir, f)));
  console.log('Side-by-side images generated in', screensDir, 'Missing required files:', missing.length ? missing : 'NONE');
  if (missing.length) process.exitCode = 1;
}

const { cmd, opts } = parseArgs(process.argv.slice(2));
const { baseUrl, fixturePath, evidenceDir, coordPort } = resolveOptions(opts);

if (cmd === 'seed') {
  await seedB7(baseUrl, fixturePath, evidenceDir);
} else if (cmd === 'run' || cmd === 'interop-web') {
  await runInteropAndWebScreenshots(baseUrl, evidenceDir, coordPort);
} else if (cmd === 'report') {
  buildReport(evidenceDir);
} else {
  console.error('Usage: board-b7-android-acceptance.mjs <seed|run|report> [--base-url URL] [--fixture PATH] [--evidence-dir DIR] [--coord-port PORT]');
  process.exit(1);
}
