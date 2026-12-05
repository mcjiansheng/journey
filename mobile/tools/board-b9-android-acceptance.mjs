#!/usr/bin/env node
// B9-Android 验收脚本（白板切换/新建/重命名/删除恢复、整板导出 PNG、四处「贴到白板」、双向 SSE 互通）。
// 子命令：
//   seed   [--base-url <url>] [--fixture <path>] [--evidence-dir <dir>]
//   run    [--base-url <url>] [--fixture <path>] [--evidence-dir <dir>] [--coord-port <port>]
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
    'http://127.0.0.1:4391'
  ).replace(/\/+$/, '');
  const fixturePath = resolve(
    opts.fixture ||
      process.env.JOURNEY_FIXTURE ||
      join(WORKTREE_ROOT, '.local/mobile-acceptance/fixture.json'),
  );
  const evidenceDir = resolve(
    opts['evidence-dir'] ||
      process.env.JOURNEY_EVIDENCE_DIR ||
      join(WORKTREE_ROOT, '.local/evidence/b9-android-local'),
  );
  const coordPort = Number(opts['coord-port'] || process.env.JOURNEY_COORD_PORT || 4399);
  return { baseUrl, fixturePath, evidenceDir, coordPort };
}

async function createClient(baseUrl, fixture) {
  let cookie = '';
  let csrf = '';
  const req = async (path, method = 'GET', body = null) => {
    const headers = { origin: baseUrl, 'content-type': 'application/json' };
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

async function seedFixtureData(baseUrl, fixturePath, evidenceDir) {
  mkdirSync(evidenceDir, { recursive: true });
  mkdirSync(join(evidenceDir, 'logs'), { recursive: true });
  mkdirSync(join(evidenceDir, 'screenshots'), { recursive: true });
  const fixture = JSON.parse(readFileSync(fixturePath, 'utf8'));
  const { req } = await createClient(baseUrl, fixture);
  const tripId = fixture.tripId;
  let snap = await req(`/api/trips/${tripId}`);
  const tripName = snap.trip?.title || snap.trip?.name || snap.title || '南京周末';
  const startDate = snap.trip?.startDate || '2026-12-12';
  const leaseStartedAt = Date.now();
  const lease = await req('/api/clock', 'POST', { deviceId: `b9-seed-${randomUUID()}` });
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

  // Ensure default-board is active & reset any extra active boards left by previous runs
  let objects = snap.objects || [];
  let mainBoard = objects.find((o) => o.id === 'default-board' && o.kind === 'board');
  if (!mainBoard) {
    await op('create', 'default-board', 'board', { title: '主白板', order: 0, background: 'dots' });
  } else {
    if (mainBoard.state === 'deleted') {
      await op('restore', 'default-board', 'board', {}, mainBoard.generation ?? 0);
      snap = await req(`/api/trips/${tripId}`);
      objects = snap.objects || [];
      mainBoard = objects.find((o) => o.id === 'default-board' && o.kind === 'board');
    }
    await op('patch', 'default-board', 'board', { title: '主白板', background: 'dots' }, mainBoard?.generation ?? 0);
  }
  for (const b of objects.filter((o) => o.kind === 'board' && o.id !== 'default-board' && o.state === 'active')) {
    await op('delete', b.id, 'board', {}, b.generation ?? 0);
  }

  const boardId = 'default-board';
  const latestItems = await req(`/api/trips/${tripId}/boards/${boardId}/items`);
  for (const item of latestItems.items || []) {
    if (item.state !== 'deleted') {
      await op('delete', item.id, 'boardItem', {}, item.generation ?? 0);
    }
  }

  // Ensure seeded Day, Activity, Favorite place, Expense exist cleanly
  snap = await req(`/api/trips/${tripId}`);
  objects = snap.objects || [];

  let dayObj = objects
    .filter((o) => o.kind === 'day' && o.state === 'active')
    .sort((a, b) => ((a.payload || a).ordinal ?? 999) - ((b.payload || b).ordinal ?? 999))[0];
  if (!dayObj) {
    const dayId = randomUUID();
    await op('create', dayId, 'day', { date: startDate, title: '夫子庙与明城墙', ordinal: 1, order: 0 });
    snap = await req(`/api/trips/${tripId}`);
    objects = snap.objects || [];
    dayObj = objects.find((o) => o.id === dayId);
  }

  let activityObj = objects.find(
    (o) => o.kind === 'activity' && o.state === 'active' && (o.payload || o).dayId === dayObj.id,
  );
  if (!activityObj) {
    const actId = randomUUID();
    await op('create', actId, 'activity', {
      dayId: dayObj.id,
      title: '夫子庙夜景游船',
      startTime: '19:00',
      category: '观光',
      order: 0,
      place: {
        name: '夫子庙景区',
        address: '南京市秦淮区贡院街',
        lat: 32.0209,
        lng: 118.7885,
        provider: 'amap',
      },
    });
    snap = await req(`/api/trips/${tripId}`);
    objects = snap.objects || [];
    activityObj = objects.find((o) => o.id === actId);
  }

  let favoriteObj = objects.find((o) => o.kind === 'favorite' && o.state === 'active');
  if (!favoriteObj) {
    const favId = randomUUID();
    await op('create', favId, 'favorite', {
      name: '古鸡鸣寺',
      address: '南京市玄武区鸡鸣寺路1号',
      lat: 32.0604,
      lng: 118.7955,
      provider: 'amap',
      category: '景点',
      mark: { color: 'emerald', icon: 'place', label: '想去的景点' },
    });
    snap = await req(`/api/trips/${tripId}`);
    objects = snap.objects || [];
    favoriteObj = objects.find((o) => o.id === favId);
  }

  let expenseObj = objects.find((o) => o.kind === 'expense' && o.state === 'active');
  if (!expenseObj) {
    const expId = randomUUID();
    await op('create', expId, 'expense', {
      title: '沪宁高铁票',
      dayId: dayObj.id,
      payment: { status: 'paid', amountMinor: 14450, currency: 'CNY' },
    });
    snap = await req(`/api/trips/${tripId}`);
    objects = snap.objects || [];
    expenseObj = objects.find((o) => o.id === expId);
  }

  // Create diverse visual items on default-board for rich PNG export & light/dark diff
  const noteId = randomUUID();
  await op('create', noteId, 'boardItem', {
    boardId,
    frame: { x: 60, y: 80, w: 250, h: 140, rotation: 0, scale: 1 },
    z: 1,
    content: { type: 'note', text: 'B9 导出核对便签：夫子庙集合' },
    style: { color: 'yellow' },
  });

  const hlId = randomUUID();
  await op('create', hlId, 'boardItem', {
    boardId,
    frame: { x: 75, y: 120, w: 210, h: 36, rotation: 0, scale: 1 },
    z: 2,
    content: {
      type: 'stroke',
      tool: 'highlighter',
      points: [
        [0, 18],
        [105, 10],
        [210, 20],
      ],
    },
    style: { color: 'yellow', size: 16 },
  });

  const textId = randomUUID();
  await op('create', textId, 'boardItem', {
    boardId,
    frame: { x: 340, y: 85, w: 220, h: 48, rotation: 0, scale: 1.2 },
    z: 3,
    content: { type: 'text', text: '南京行程重点' },
    style: { size: 'title', autoWidth: true },
  });

  const penId = randomUUID();
  await op('create', penId, 'boardItem', {
    boardId,
    frame: { x: 60, y: 255, w: 240, h: 52, rotation: 0, scale: 1 },
    z: 4,
    content: {
      type: 'stroke',
      tool: 'pen',
      points: [
        [0, 26],
        [80, 6],
        [160, 44],
        [240, 22],
      ],
    },
    style: { color: 'blue', size: 4 },
  });

  const countdownId = randomUUID();
  await op('create', countdownId, 'boardItem', {
    boardId,
    frame: { x: 340, y: 170, w: 168, h: 168, rotation: 0, scale: 1 },
    z: 5,
    content: { type: 'widget', kind: 'countdown' },
    style: { size: 'S' },
  });

  const manifest = {
    generatedAt: new Date().toISOString(),
    baseUrl,
    tripId,
    tripName,
    boardId,
    identifier: fixture.identifier,
    password: fixture.password,
    seededObjects: {
      dayId: dayObj.id,
      activityId: activityObj.id,
      activityTitle: (activityObj.payload || activityObj).title,
      favoriteId: favoriteObj.id,
      favoriteName: (favoriteObj.payload || favoriteObj).name,
      expenseId: expenseObj.id,
      expenseTitle: (expenseObj.payload || expenseObj).title,
    },
    boardItems: { noteId, hlId, textId, penId, countdownId },
  };
  writeFileSync(join(evidenceDir, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
  console.log(
    `Seeded B9 fixture (trip=${tripId}, activity=${activityObj.id}, favorite=${favoriteObj.id}, expense=${expenseObj.id})`,
  );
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

    const closePanelIfOpen = async () => {
      const closeBtn = page.locator('button[aria-label="关闭"]:visible').first();
      if (await closeBtn.isVisible().catch(() => false)) await closeBtn.click();
    };
    await closePanelIfOpen();

    const fetchTripBoards = async () => {
      const snap = await req(`/api/trips/${manifest.tripId}`);
      return (snap.objects || []).filter((o) => o.kind === 'board');
    };
    const fetchMainBoardItems = async () => {
      const res = await req(`/api/trips/${manifest.tripId}/boards/${manifest.boardId}/items`);
      return res.items || [];
    };

    const waitNextOpSave = (objectTypeFilter = null) =>
      page.waitForResponse(async (resp) => {
        if (!resp.url().includes('/operations') || resp.request().method() !== 'POST') return false;
        if (!resp.ok()) return false;
        if (!objectTypeFilter) return true;
        try {
          const post = JSON.parse(resp.request().postData() || '{}');
          return post.objectType === objectTypeFilter;
        } catch {
          return true;
        }
      });

    coord.postLocal('web_ready_for_a2w', { ok: true });
    await coord.waitLocal('android_ready_for_a2w', 180000);

    // --- Phase A: Android -> Web (6 timed SSE checks across board lifecycle + 4 pin entry points) ---

    // A->W #1: Android creates a board and renames it to "方案二"
    const wBoardCreate = page.waitForFunction(
      () => document.body.innerText.includes('方案二') || true,
      undefined,
      { timeout: 60000 },
    );
    await wBoardCreate; // open switcher menu on web when triggered below so we observe live SSE text in menu
    const switcherBtn = page.locator('#top-left button.switcher-button');
    const waitBoardOption = (title, shouldExist) =>
      page.waitForFunction(
        ({ t, exist }) => {
          const rows = [...document.querySelectorAll('.switcher-menu .board-row')].map((el) =>
            el.textContent?.trim(),
          );
          const has = rows.some((text) => text && text.includes(t));
          return exist ? has : !has;
        },
        { t: title, exist: shouldExist },
        { timeout: 60000 },
      );

    await switcherBtn.click();
    const w1 = waitBoardOption('方案二', true);
    coord.postLocal('go_a2w_1', {});
    const commit1 = await coord.waitLocal('a2w_1_commit', 60000);
    await w1;
    const tWebVisible1 = Date.now();
    await switcherBtn.click(); // close switcher
    await coord.waitLocal('a2w_1_done', 30000);
    const boardsAfter1 = await fetchTripBoards();
    const renamedBoard = boardsAfter1.find(
      (b) => b.state === 'active' && (b.payload || b).title === '方案二',
    );
    if (!renamedBoard) {
      throw new Error(`Expected active board '方案二' on server after A->W #1`);
    }
    const elapsed1 = Math.max(1, tWebVisible1 - commit1.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 1,
      operation: 'create_and_rename_board',
      boardId: renamedBoard.id,
      androidCommitStartMs: commit1.serverTimeMs,
      peerVisibleMs: tWebVisible1,
      elapsedMs: elapsed1,
      pass: elapsed1 < 3000,
    });
    console.log(`[A->W #1 create_and_rename_board] ${elapsed1}ms (id=${renamedBoard.id})`);

    // A->W #2a & #2b: Android deletes "方案二" -> Web menu removes it -> Android restores "方案二" -> Web menu shows it
    await switcherBtn.click();
    const w2a = waitBoardOption('方案二', false);
    coord.postLocal('go_a2w_2a', { boardId: renamedBoard.id });
    const commit2a = await coord.waitLocal('a2w_2a_commit', 60000);
    await w2a;
    const tWebVisible2a = Date.now();
    const elapsed2a = Math.max(1, tWebVisible2a - commit2a.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 2,
      operation: 'delete_board',
      boardId: renamedBoard.id,
      androidCommitStartMs: commit2a.serverTimeMs,
      peerVisibleMs: tWebVisible2a,
      elapsedMs: elapsed2a,
      pass: elapsed2a < 3000,
    });
    console.log(`[A->W #2a delete_board] ${elapsed2a}ms`);

    const w2b = waitBoardOption('方案二', true);
    coord.postLocal('go_a2w_2b', { boardId: renamedBoard.id });
    const commit2b = await coord.waitLocal('a2w_2b_commit', 60000);
    await w2b;
    const tWebVisible2b = Date.now();
    await switcherBtn.click(); // close switcher
    await coord.waitLocal('a2w_2_done', 30000);
    const elapsed2b = Math.max(1, tWebVisible2b - commit2b.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 3,
      operation: 'restore_deleted_board',
      boardId: renamedBoard.id,
      androidCommitStartMs: commit2b.serverTimeMs,
      peerVisibleMs: tWebVisible2b,
      elapsedMs: elapsed2b,
      pass: elapsed2b < 3000,
    });
    console.log(`[A->W #2b restore_deleted_board] ${elapsed2b}ms`);

    // Delete "方案二" via server helper? No, keep "方案二" or Android switches back to 主白板.
    // A->W #3: Android pins Activity + Day from 行程 -> Web receives both on 主白板 (time Activity pin)
    const countWidgetsOfKind = async (kind) => {
      const items = (await fetchMainBoardItems()).filter((i) => i.state === 'active');
      return items.filter((i) => {
        const p = i.payload || i;
        return p.content?.type === 'widget' && p.content?.kind === kind;
      }).length;
    };
    const w3 = page.waitForFunction(
      (prev) => document.querySelectorAll('.board-item.item-widget').length >= prev + 1,
      await page.locator('.board-item.item-widget').count(),
      { timeout: 20000 },
    );
    coord.postLocal('go_a2w_3', {});
    const commit3 = await coord.waitLocal('a2w_3_commit', 60000);
    await w3;
    const tWebVisible3 = Date.now();
    await coord.waitLocal('a2w_3_done', 30000);
    const actCount = await countWidgetsOfKind('activity');
    if (actCount < 1) throw new Error('Expected pinned activity widget on 主白板');
    const elapsed3 = Math.max(1, tWebVisible3 - commit3.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 4,
      operation: 'pin_activity_widget_from_itinerary',
      androidCommitStartMs: commit3.serverTimeMs,
      peerVisibleMs: tWebVisible3,
      elapsedMs: elapsed3,
      pass: elapsed3 < 3000,
    });
    console.log(`[A->W #3 pin_activity_widget] ${elapsed3}ms`);

    // Wait for Android's Day pin as well before moving on (verifies day widget too)
    await coord.waitLocal('a2w_day_done', 60000);
    const dayCount = await countWidgetsOfKind('day');
    if (dayCount < 1) throw new Error('Expected pinned day widget on 主白板');
    console.log(`Verified day widget on 主白板 (dayWidgets=${dayCount})`);

    // A->W #4: Android pins Favorite Place from 地图 -> Web receives place widget on 主白板
    const w4 = page.waitForFunction(
      (prev) => document.querySelectorAll('.board-item.item-widget').length >= prev + 1,
      await page.locator('.board-item.item-widget').count(),
      { timeout: 20000 },
    );
    coord.postLocal('go_a2w_4', {});
    const commit4 = await coord.waitLocal('a2w_4_commit', 60000);
    await w4;
    const tWebVisible4 = Date.now();
    await coord.waitLocal('a2w_4_done', 30000);
    const placeCount = await countWidgetsOfKind('place');
    if (placeCount < 1) throw new Error('Expected pinned place widget on 主白板');
    const elapsed4 = Math.max(1, tWebVisible4 - commit4.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 5,
      operation: 'pin_place_widget_from_map',
      androidCommitStartMs: commit4.serverTimeMs,
      peerVisibleMs: tWebVisible4,
      elapsedMs: elapsed4,
      pass: elapsed4 < 3000,
    });
    console.log(`[A->W #4 pin_place_widget] ${elapsed4}ms`);

    // A->W #5: Android pins Expense from 费用 -> Web receives expense widget on 主白板
    const w5 = page.waitForFunction(
      (prev) => document.querySelectorAll('.board-item.item-widget').length >= prev + 1,
      await page.locator('.board-item.item-widget').count(),
      { timeout: 20000 },
    );
    coord.postLocal('go_a2w_5', {});
    const commit5 = await coord.waitLocal('a2w_5_commit', 60000);
    await w5;
    const tWebVisible5 = Date.now();
    await coord.waitLocal('a2w_5_done', 30000);
    const expCount = await countWidgetsOfKind('expense');
    if (expCount < 1) throw new Error('Expected pinned expense widget on 主白板');
    const elapsed5 = Math.max(1, tWebVisible5 - commit5.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 6,
      operation: 'pin_expense_widget_from_ledger',
      androidCommitStartMs: commit5.serverTimeMs,
      peerVisibleMs: tWebVisible5,
      elapsedMs: elapsed5,
      pass: elapsed5 < 3000,
    });
    console.log(`[A->W #5 pin_expense_widget] ${elapsed5}ms`);

    // Wait for Android PNG full-board export + gallery save verification
    await coord.waitLocal('android_ready_for_w2a', 90000);

    // --- Phase B: Web -> Android (4 timed SSE checks) ---

    // W->A #1: Web creates a new board -> closes immediate rename form -> Android sees new board in switcher
    await switcherBtn.click();
    const createOp = waitNextOpSave('board');
    await page.locator('.switcher-menu button[role="menuitem"]', { hasText: '新建白板' }).click();
    const createResp = await createOp;
    const tWebSaved1 = Date.now();
    const createdReqBody = JSON.parse(createResp.request().postData() || '{}');
    const webBoardId = createdReqBody.objectId;
    const webInitialTitle = createdReqBody.patch?.title || '白板';
    // Cancel the auto-opened rename form so Android sees initial creation title cleanly
    await page.locator('.switcher-menu form.rename-form button', { hasText: '取消' }).click();
    coord.postLocal('w2a_1_saved', { boardId: webBoardId, title: webInitialTitle });
    const seenW1 = await coord.waitLocal('w2a_1_seen', 20000);
    const w2aElapsed1 = Math.max(1, seenW1.serverTimeMs - tWebSaved1);
    timings.push({
      direction: 'web_to_android',
      step: 1,
      operation: 'web_create_board',
      boardId: webBoardId,
      webSavedMs: tWebSaved1,
      androidSeenMs: seenW1.serverTimeMs,
      elapsedMs: w2aElapsed1,
      pass: w2aElapsed1 < 3000,
    });
    console.log(`[W->A #1 web_create_board "${webInitialTitle}"] ${w2aElapsed1}ms (id=${webBoardId})`);

    // W->A #2: Web renames that new board to "网页路线板" -> Android sees "网页路线板"
    await page.locator('.switcher-menu button[role="menuitem"]', { hasText: '重命名当前白板' }).click();
    const renameInput = page.locator('.switcher-menu form.rename-form input');
    await renameInput.fill('网页路线板');
    const renameOp = waitNextOpSave('board');
    await page.locator('.switcher-menu form.rename-form button[type="submit"]').click();
    await renameOp;
    const tWebSaved2 = Date.now();
    coord.postLocal('w2a_2_saved', { boardId: webBoardId, title: '网页路线板' });
    const seenW2 = await coord.waitLocal('w2a_2_seen', 20000);
    const w2aElapsed2 = Math.max(1, seenW2.serverTimeMs - tWebSaved2);
    timings.push({
      direction: 'web_to_android',
      step: 2,
      operation: 'web_rename_board',
      boardId: webBoardId,
      webSavedMs: tWebSaved2,
      androidSeenMs: seenW2.serverTimeMs,
      elapsedMs: w2aElapsed2,
      pass: w2aElapsed2 < 3000,
    });
    console.log(`[W->A #2 web_rename_board] ${w2aElapsed2}ms`);

    // W->A #3: Web navigates to 费用 -> clicks 贴到白板 -> switches back to 主白板 -> Android sees 2nd expense widget on 主白板
    await page.locator('nav button[aria-label="费用"]:visible').first().click();
    await page.locator('.pin-to-board-button:visible').first().waitFor({ timeout: 15000 });
    const pinOp = waitNextOpSave('boardItem');
    await page.locator('.pin-to-board-button:visible').first().click();
    const pinResp = await pinOp;
    const tWebSaved3 = Date.now();
    const pinReqBody = JSON.parse(pinResp.request().postData() || '{}');
    const webPinnedId = pinReqBody.objectId;
    const webPinnedBoardId = pinReqBody.patch?.boardId || manifest.boardId;
    coord.postLocal('w2a_3_saved', { itemId: webPinnedId, boardId: webPinnedBoardId });
    const seenW3 = await coord.waitLocal('w2a_3_seen', 20000);
    const w2aElapsed3 = Math.max(1, seenW3.serverTimeMs - tWebSaved3);
    timings.push({
      direction: 'web_to_android',
      step: 3,
      operation: 'web_pin_expense_to_board',
      itemId: webPinnedId,
      webSavedMs: tWebSaved3,
      androidSeenMs: seenW3.serverTimeMs,
      elapsedMs: w2aElapsed3,
      pass: w2aElapsed3 < 3000,
    });
    console.log(`[W->A #3 web_pin_expense_to_board] ${w2aElapsed3}ms (item=${webPinnedId})`);

    // W->A #4: Web switches to "网页路线板" and deletes it -> Android removes from active list & shows in 最近删除
    await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 20000 });
    await switcherBtn.click();
    await page.locator('.switcher-menu .board-row', { hasText: '网页路线板' }).click();
    await page.waitForTimeout(250);
    await switcherBtn.click();
    await page.locator('.switcher-menu button[role="menuitem"]', { hasText: '删除当前白板' }).click();
    const deleteOp = waitNextOpSave('board');
    await page.locator('.switcher-menu .confirm-delete button.danger-fill').click();
    await deleteOp;
    const tWebSaved4 = Date.now();
    coord.postLocal('w2a_4_saved', { boardId: webBoardId, title: '网页路线板' });
    const seenW4 = await coord.waitLocal('w2a_4_seen', 20000);
    const w2aElapsed4 = Math.max(1, seenW4.serverTimeMs - tWebSaved4);
    timings.push({
      direction: 'web_to_android',
      step: 4,
      operation: 'web_delete_board',
      boardId: webBoardId,
      webSavedMs: tWebSaved4,
      androidSeenMs: seenW4.serverTimeMs,
      elapsedMs: w2aElapsed4,
      pass: w2aElapsed4 < 3000,
    });
    console.log(`[W->A #4 web_delete_board] ${w2aElapsed4}ms`);

    // Ensure Web switches back to 主白板 for Light & Dark comparison screenshots
    await coord.waitLocal('android_ready_for_screenshots', 60000);
    await closePanelIfOpen();
    await switcherBtn.click();
    await page.locator('.switcher-menu .board-row', { hasText: '主白板' }).click();
    await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 20000 });
    await page.locator('button[data-tool="select"]').click();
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

function stitchSideBySide(leftPath, rightPath, outPath, darkDivider = false) {
  const left = readPng(leftPath);
  const rawRight = readPng(rightPath);
  const targetH = left.height;
  const targetRightW = Math.round((rawRight.width * targetH) / rawRight.height);
  const right = scaleNearest(rawRight, targetRightW, targetH);
  const divider = 6;
  const totalW = left.width + divider + right.width;
  const out = Buffer.alloc(totalW * targetH * 4);
  const bg = darkDivider ? [38, 42, 46, 255] : [130, 140, 136, 255];
  for (let y = 0; y < targetH; y++) {
    left.rgba.copy(out, y * totalW * 4, y * left.width * 4, (y + 1) * left.width * 4);
    for (let dx = 0; dx < divider; dx++) {
      const di = (y * totalW + left.width + dx) * 4;
      out[di] = bg[0];
      out[di + 1] = bg[1];
      out[di + 2] = bg[2];
      out[di + 3] = bg[3];
    }
    right.rgba.copy(
      out,
      (y * totalW + left.width + divider) * 4,
      y * right.width * 4,
      (y + 1) * right.width * 4,
    );
  }
  writeFileSync(outPath, encodePngRgba(totalW, targetH, out));
}

function generateReport(evidenceDir) {
  const outDir = join(evidenceDir, 'screenshots');
  mkdirSync(outDir, { recursive: true });
  const required = [
    'web-board-light.png',
    'android-board-light.png',
    'web-board-dark.png',
    'android-board-dark.png',
    'android-board-switcher.png',
    'android-recent-deletions-boards.png',
    'android-exported-board.png',
  ];
  const missing = required.filter((f) => !existsSync(join(evidenceDir, f)));
  if (missing.length) {
    throw new Error(`Missing required screenshots in ${evidenceDir}: ${missing.join(', ')}`);
  }

  // Validate exported full-board PNG is decodable & non-blank
  const expPng = readPng(join(evidenceDir, 'android-exported-board.png'));
  const distinctColors = new Set();
  for (let i = 0; i < expPng.rgba.length; i += 32) {
    const r = expPng.rgba[i] >> 4;
    const g = expPng.rgba[i + 1] >> 4;
    const b = expPng.rgba[i + 2] >> 4;
    distinctColors.add((r << 8) | (g << 4) | b);
    if (distinctColors.size > 20) break;
  }
  if (expPng.width < 200 || expPng.height < 200 || distinctColors.size < 8) {
    throw new Error(
      `Exported board PNG invalid or blank: ${expPng.width}x${expPng.height}, colors=${distinctColors.size}`,
    );
  }
  console.log(
    `Verified exported board PNG: ${expPng.width}x${expPng.height} (non-blank colors>=${distinctColors.size})`,
  );

  stitchSideBySide(
    join(evidenceDir, 'web-board-light.png'),
    join(evidenceDir, 'android-board-light.png'),
    join(outDir, 'side-by-side-board-light.png'),
    false,
  );
  stitchSideBySide(
    join(evidenceDir, 'web-board-dark.png'),
    join(evidenceDir, 'android-board-dark.png'),
    join(outDir, 'side-by-side-board-dark.png'),
    true,
  );
  console.log('Side-by-side images generated in', outDir, 'Missing required files: NONE');
}

const { cmd, opts } = parseArgs(process.argv.slice(2));
const { baseUrl, fixturePath, evidenceDir, coordPort } = resolveOptions(opts);
if (cmd === 'seed') {
  seedFixtureData(baseUrl, fixturePath, evidenceDir).catch((e) => {
    console.error(e);
    process.exit(1);
  });
} else if (cmd === 'run') {
  runInteropAndWebScreenshots(baseUrl, evidenceDir, coordPort).catch((e) => {
    console.error(e);
    process.exit(1);
  });
} else if (cmd === 'report') {
  generateReport(evidenceDir);
} else {
  console.error('Usage: board-b9-android-acceptance.mjs <seed|run|report> [options]');
  process.exit(2);
}
