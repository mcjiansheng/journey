#!/usr/bin/env node
// B3-Android 验收脚本（入库可复跑）。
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
    'http://127.0.0.1:4331'
  ).replace(/\/+$/, '');
  const fixturePath = resolve(
    opts.fixture ||
      process.env.JOURNEY_FIXTURE ||
      join(WORKTREE_ROOT, '.local/mobile-acceptance/fixture.json'),
  );
  const evidenceDir = resolve(
    opts['evidence-dir'] ||
      process.env.JOURNEY_EVIDENCE_DIR ||
      join(WORKTREE_ROOT, '.local/evidence/b3-android-local'),
  );
  const coordPort = Number(opts['coord-port'] || process.env.JOURNEY_COORD_PORT || 4339);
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

async function seedB3(baseUrl, fixturePath, evidenceDir) {
  const fixture = JSON.parse(readFileSync(fixturePath, 'utf8'));
  const { req } = await createClient(baseUrl, fixture);
  mkdirSync(evidenceDir, { recursive: true });
  mkdirSync(join(evidenceDir, 'logs'), { recursive: true });

  const tripId = fixture.tripId;
  const tripSnap = await req(`/api/trips/${tripId}`);
  const tripName = tripSnap.trip?.title || tripSnap.title || '南京周末';
  let board = (tripSnap.objects || []).find((o) => o.kind === 'board' && o.state === 'active');
  const leaseStartedAt = Date.now();
  const lease = await req('/api/clock', 'POST', { deviceId: `b3-seed-${randomUUID()}` });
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

  if (!board) {
    await op('create', 'default-board', 'board', {
      title: '白板',
      background: 'dots',
    });
    const refreshed = await req(`/api/trips/${tripId}`);
    board = (refreshed.objects || []).find((o) => o.kind === 'board' && o.state === 'active');
  }
  const boardId = board?.id || 'default-board';

  // Ensure dot grid background matches B3 default board layout.
  await op('patch', boardId, 'board', { background: 'dots' }, board?.generation ?? 0);

  // Soft-delete existing items on this board so repeated runs are deterministic.
  const latestItems = await req(`/api/trips/${tripId}/boards/${boardId}/items`);
  for (const item of latestItems.items || []) {
    if (item.state !== 'deleted') {
      await op('delete', item.id, 'boardItem', {}, item.generation ?? 0);
    }
  }

  const firstPlace = (tripSnap.objects || []).find((o) => o.kind === 'favorite' && o.state !== 'deleted');

  const specs = [
    {
      key: 'plainNote',
      z: 2,
      frame: { x: 40, y: 80, w: 200, h: 200, rotation: 0, scale: 1 },
      content: { type: 'note', text: '普通便签', html: '<div>普通便签</div>' },
      style: { color: 'yellow', variant: 'plain', fontSize: 'm' },
    },
    {
      key: 'alignTargetNote',
      z: 3,
      frame: { x: 300, y: 80, w: 200, h: 200, rotation: 0, scale: 1 },
      content: { type: 'note', text: '对齐参考便签', html: '<div>对齐参考便签</div>' },
      style: { color: 'green', variant: 'plain', fontSize: 'm' },
    },
    {
      key: 'richNote',
      z: 4,
      frame: { x: 540, y: 80, w: 200, h: 200, rotation: 0, scale: 1 },
      content: { type: 'note', text: '加粗格式便签', html: '<div><b>加粗</b>格式便签</div>' },
      style: { color: 'purple', variant: 'plain', fontSize: 'm' },
    },
    {
      key: 'textItem',
      z: 5,
      frame: { x: 40, y: 315, w: 140, h: 36, rotation: 0, scale: 1 },
      content: { type: 'text', text: '初始文字' },
      style: { size: 'body', variant: 'plain', autoWidth: true },
    },
    {
      key: 'todoItem',
      z: 6,
      frame: { x: 220, y: 310, w: 260, h: 180, rotation: 0, scale: 1 },
      content: {
        type: 'todo',
        title: '行李清单',
        items: [
          { id: 't1', text: '带护照', done: false },
          { id: 't2', text: '充电宝', done: true },
        ],
      },
      style: { color: 'gray', variant: 'plain' },
    },
    {
      key: 'sectionItem',
      z: 1,
      frame: { x: 20, y: 520, w: 500, h: 250, rotation: 0, scale: 1 },
      content: { type: 'section', title: '行程分区' },
      style: { color: 'blue', variant: 'plain' },
    },
    {
      key: 'innerNote',
      z: 7,
      frame: { x: 50, y: 560, w: 180, h: 160, rotation: 0, scale: 1 },
      content: { type: 'note', text: '分区内卡片', html: '<div>分区内卡片</div>' },
      style: { color: 'pink', variant: 'plain', fontSize: 'm' },
    },
    {
      key: 'lockedNote',
      z: 8,
      frame: { x: 260, y: 560, w: 180, h: 160, rotation: 0, scale: 1 },
      content: { type: 'note', text: '已锁定便签', html: '<div>已锁定便签</div>' },
      style: { color: 'blue', variant: 'plain', fontSize: 'm', locked: true },
    },
    {
      key: 'emojiItem',
      z: 9,
      frame: { x: 560, y: 320, w: 80, h: 80, rotation: 0, scale: 1 },
      content: { type: 'emoji', char: '🗺️' },
      style: { variant: 'plain' },
    },
    {
      key: 'strokeItem',
      z: 10,
      frame: { x: 540, y: 520, w: 160, h: 80, rotation: 0, scale: 1 },
      content: {
        type: 'stroke',
        tool: 'pen',
        points: [
          [0, 10],
          [80, 65],
          [160, 15],
        ],
      },
      style: { color: 'blue', size: 4 },
    },
    {
      key: 'widgetItem',
      z: 11,
      frame: { x: 540, y: 625, w: 168, h: 145, rotation: 0, scale: 1 },
      content: firstPlace
        ? { type: 'widget', kind: 'place', favoriteId: firstPlace.id }
        : { type: 'widget', kind: 'countdown' },
      style: { size: 'S' },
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

  // Also seed one deleted item so 最近删除 has an initial entry as well.
  const deletedSeedId = randomUUID();
  const createdDeleted = await op('create', deletedSeedId, 'boardItem', {
    boardId,
    frame: { x: 760, y: 80, w: 200, h: 200, rotation: 0, scale: 1 },
    z: 12,
    content: { type: 'note', text: '初始已删便签', html: '<div>初始已删便签</div>' },
    style: { color: 'yellow', variant: 'plain' },
  });
  await op('delete', deletedSeedId, 'boardItem', {}, createdDeleted?.object?.generation ?? 0);
  created.deletedSeedNote = { id: deletedSeedId };

  const manifest = {
    generatedAt: new Date().toISOString(),
    baseUrl,
    tripId,
    tripName,
    boardId,
    identifier: fixture.identifier,
    password: fixture.password,
    items: created,
  };
  writeFileSync(join(evidenceDir, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
  console.log(`Seeded ${specs.length} active + 1 deleted items on board ${boardId}; wrote manifest.json`);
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

    // Wait for Android to finish local B3 UI test steps and signal readiness for A->W interop
    coord.postLocal('web_ready_for_a2w', { ok: true });
    await coord.waitLocal('android_ready_for_a2w', 180000);

    // Ensure clean state on Web before watching Android -> Web changes
    const closePanelIfOpen = async () => {
      const closeBtn = page.locator('button[aria-label="关闭"]:visible').first();
      if (await closeBtn.isVisible().catch(() => false)) await closeBtn.click();
    };
    await closePanelIfOpen();

    // --- Phase A: Android -> Web (4 timed SSE updates) ---
    const waitTextOnWeb = (text, timeout = 20000) =>
      page.waitForFunction(
        (t) => (document.querySelector('.board-container')?.textContent || '').includes(t),
        text,
        { timeout },
      );

    const fetchBoardItems = async () => {
      const res = await req(`/api/trips/${manifest.tripId}/boards/${manifest.boardId}/items`);
      return res.items || [];
    };

    // Step 1: Android creates a new note via Sticker sheet with unique text
    const a2w1Text = '安卓互通便签1';
    const w1 = waitTextOnWeb(a2w1Text);
    coord.postLocal('go_a2w_1', { text: a2w1Text });
    const commit1 = await coord.waitLocal('a2w_1_commit', 30000);
    await w1;
    const tWebVisible1 = Date.now();
    await coord.waitLocal('a2w_1_done', 30000);
    const items1 = await fetchBoardItems();
    const item1 = items1.find((it) => ((it.payload?.content || it.content)?.text || '').includes(a2w1Text));
    const elapsed1 = Math.max(1, tWebVisible1 - commit1.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 1,
      operation: 'create_note',
      itemId: item1?.id || null,
      androidCommitStartMs: commit1.serverTimeMs,
      peerVisibleMs: tWebVisible1,
      elapsedMs: elapsed1,
      pass: elapsed1 < 3000,
    });
    console.log(`[A->W #1 create_note] ${elapsed1}ms`);

    // Step 2: Android edits that note's text
    const a2w2Text = '安卓已编辑文本2';
    const w2 = waitTextOnWeb(a2w2Text);
    coord.postLocal('go_a2w_2', { text: a2w2Text });
    const commit2 = await coord.waitLocal('a2w_2_commit', 30000);
    await w2;
    const tWebVisible2 = Date.now();
    await coord.waitLocal('a2w_2_done', 30000);
    const items2 = await fetchBoardItems();
    const item2 = items2.find((it) => ((it.payload?.content || it.content)?.text || '').includes(a2w2Text));
    const elapsed2 = Math.max(1, tWebVisible2 - commit2.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 2,
      operation: 'edit_note_text',
      itemId: item2?.id || null,
      androidCommitStartMs: commit2.serverTimeMs,
      peerVisibleMs: tWebVisible2,
      elapsedMs: elapsed2,
      pass: elapsed2 < 3000,
    });
    console.log(`[A->W #2 edit_note_text] ${elapsed2}ms`);

    // Step 3: Android renames section via UI
    const a2w3Text = '安卓改名分区3';
    const w3 = waitTextOnWeb(a2w3Text);
    coord.postLocal('go_a2w_3', { text: a2w3Text });
    const commit3 = await coord.waitLocal('a2w_3_commit', 30000);
    await w3;
    const tWebVisible3 = Date.now();
    await coord.waitLocal('a2w_3_done', 30000);
    const items3 = await fetchBoardItems();
    const item3 = items3.find((it) => ((it.payload?.content || it.content)?.title || '').includes(a2w3Text));
    const elapsed3 = Math.max(1, tWebVisible3 - commit3.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 3,
      operation: 'rename_section',
      itemId: item3?.id || null,
      androidCommitStartMs: commit3.serverTimeMs,
      peerVisibleMs: tWebVisible3,
      elapsedMs: elapsed3,
      pass: elapsed3 < 3000,
    });
    console.log(`[A->W #3 rename_section] ${elapsed3}ms`);

    // Step 4: Android deletes note a2w2Text
    const targetDeleteId = item2?.id;
    const w4 = page.waitForFunction(
      (txt) => !(document.querySelector('.board-container')?.textContent || '').includes(txt),
      a2w2Text,
      { timeout: 20000 },
    );
    coord.postLocal('go_a2w_4', { text: a2w2Text });
    const commit4 = await coord.waitLocal('a2w_4_commit', 30000);
    await w4;
    const tWebVisible4 = Date.now();
    await coord.waitLocal('a2w_4_done', 30000);
    const elapsed4 = Math.max(1, tWebVisible4 - commit4.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 4,
      operation: 'delete_note',
      itemId: targetDeleteId,
      androidCommitStartMs: commit4.serverTimeMs,
      peerVisibleMs: tWebVisible4,
      elapsedMs: elapsed4,
      pass: elapsed4 < 3000,
    });
    console.log(`[A->W #4 delete_note] ${elapsed4}ms`);

    // --- Phase B: Web -> Android (4 timed SSE updates while Android stays on 白板 tab) ---
    await coord.waitLocal('android_ready_for_w2a', 60000);
    await closePanelIfOpen();
    const fitBtn0 = page.locator('button[aria-label="适应全板"]:visible').first();
    if (await fitBtn0.isVisible().catch(() => false)) await fitBtn0.click();
    await page.waitForTimeout(250);

    const waitNextOpSave = () =>
      page.waitForResponse(
        (r) =>
          r.url().includes(`/api/trips/${manifest.tripId}/operations`) &&
          r.request().method() === 'POST' &&
          r.ok(),
        { timeout: 15000 },
      );

    // W2A Step 1: Web creates a yellow note via Sticker Panel UI + sets text via editor
    const w2aText1 = '网页新建便签W1';
    await page.locator('button[aria-label="贴纸与小组件"]:visible').first().click();
    await page.getByRole('tab', { name: '便签' }).click();
    const saveOp1Promise = waitNextOpSave();
    await page.locator('button[aria-label="添加暖黄便签"]:visible').first().click();
    const createRes1 = await saveOp1Promise;
    const reqBody1 = JSON.parse(createRes1.request().postData() || '{}');
    const createdId1 = reqBody1.objectId || null;
    await closePanelIfOpen();

    // Edit newly created note text cleanly
    const item1El = createdId1
      ? page.locator(`.board-item[data-item-id="${createdId1}"]`).first()
      : page.locator('.board-item').last();
    await item1El.waitFor({ timeout: 10000 });
    let editable1 = item1El.locator('[contenteditable="true"]').first();
    if (!(await editable1.isVisible().catch(() => false))) {
      await item1El.dblclick();
      editable1 = item1El.locator('[contenteditable="true"]').first();
    }
    await editable1.waitFor({ timeout: 10000 });
    await editable1.fill(w2aText1);
    const saveOp1EditPromise = waitNextOpSave();
    await editable1.evaluate((el) => el.blur());
    await saveOp1EditPromise;
    const tWebSaved1 = Date.now();
    coord.postLocal('w2a_1_saved', { text: w2aText1 });
    const seen1 = await coord.waitLocal('w2a_1_seen', 20000);
    const w2aElapsed1 = Math.max(0, seen1.serverTimeMs - tWebSaved1);
    timings.push({
      direction: 'web_to_android',
      step: 1,
      operation: 'create_and_fill_note',
      objectId: createdId1,
      webSavedMs: tWebSaved1,
      androidSeenMs: seen1.serverTimeMs,
      elapsedMs: w2aElapsed1,
      pass: w2aElapsed1 < 3000,
    });
    console.log(`[W->A #1 create_and_fill_note] ${w2aElapsed1}ms`);

    // W2A Step 2: Web edits existing seeded plainNote text via double-click in Web UI
    const w2aText2 = '网页改字W2';
    const noteEl2 = page.locator(`.board-item[data-item-id="${manifest.items.plainNote.id}"]`).first();
    await noteEl2.dblclick();
    const editable2 = noteEl2.locator('[contenteditable="true"]').first();
    await editable2.waitFor({ timeout: 10000 });
    await editable2.fill(w2aText2);
    const saveOp2Promise = waitNextOpSave();
    await editable2.evaluate((el) => el.blur());
    await saveOp2Promise;
    const tWebSaved2 = Date.now();
    coord.postLocal('w2a_2_saved', { text: w2aText2 });
    const seen2 = await coord.waitLocal('w2a_2_seen', 20000);
    const w2aElapsed2 = Math.max(0, seen2.serverTimeMs - tWebSaved2);
    timings.push({
      direction: 'web_to_android',
      step: 2,
      operation: 'edit_note_text',
      objectId: manifest.items.plainNote.id,
      webSavedMs: tWebSaved2,
      androidSeenMs: seen2.serverTimeMs,
      elapsedMs: w2aElapsed2,
      pass: w2aElapsed2 < 3000,
    });
    console.log(`[W->A #2 edit_note_text] ${w2aElapsed2}ms`);

    // W2A Step 3: Web edits alignTargetNote text via double-click in Web UI
    const w2aText3 = '网页改字W3';
    const noteEl3 = page.locator(`.board-item[data-item-id="${manifest.items.alignTargetNote.id}"]`).first();
    await noteEl3.dblclick();
    const editable3 = noteEl3.locator('[contenteditable="true"]').first();
    await editable3.waitFor({ timeout: 10000 });
    await editable3.fill(w2aText3);
    const saveOp3Promise = waitNextOpSave();
    await editable3.evaluate((el) => el.blur());
    await saveOp3Promise;
    const tWebSaved3 = Date.now();
    coord.postLocal('w2a_3_saved', { text: w2aText3 });
    const seen3 = await coord.waitLocal('w2a_3_seen', 20000);
    const w2aElapsed3 = Math.max(0, seen3.serverTimeMs - tWebSaved3);
    timings.push({
      direction: 'web_to_android',
      step: 3,
      operation: 'edit_second_note',
      objectId: manifest.items.alignTargetNote.id,
      webSavedMs: tWebSaved3,
      androidSeenMs: seen3.serverTimeMs,
      elapsedMs: w2aElapsed3,
      pass: w2aElapsed3 < 3000,
    });
    console.log(`[W->A #3 edit_second_note] ${w2aElapsed3}ms`);

    // W2A Step 4: Web deletes w2aText1 note via action rail Delete button
    const w2aItem1 = page.locator('.board-item').filter({ hasText: w2aText1 }).first();
    await w2aItem1.click();
    await page.waitForTimeout(320);
    await w2aItem1.click();
    const delBtn = page.locator('button[aria-label="删除"]:visible').first();
    await delBtn.waitFor({ timeout: 10000 });
    const saveOp4Promise = waitNextOpSave();
    await delBtn.click();
    await saveOp4Promise;
    const tWebSaved4 = Date.now();
    coord.postLocal('w2a_4_saved', { deletedText: w2aText1 });
    const seen4 = await coord.waitLocal('w2a_4_seen', 20000);
    const w2aElapsed4 = Math.max(0, seen4.serverTimeMs - tWebSaved4);
    timings.push({
      direction: 'web_to_android',
      step: 4,
      operation: 'delete_note',
      webSavedMs: tWebSaved4,
      androidSeenMs: seen4.serverTimeMs,
      elapsedMs: w2aElapsed4,
      pass: w2aElapsed4 < 3000,
    });
    console.log(`[W->A #4 delete_note] ${w2aElapsed4}ms`);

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
  composeSideBySide(
    join(evidenceDir, 'web-board-light.png'),
    join(evidenceDir, 'android-board-light.png'),
    join(evidenceDir, 'side-by-side-board-light.png'),
  );
  composeSideBySide(
    join(evidenceDir, 'web-board-dark.png'),
    join(evidenceDir, 'android-board-dark.png'),
    join(evidenceDir, 'side-by-side-board-dark.png'),
  );
  const required = [
    'manifest.json',
    'interop-timing.json',
    'web-board-light.png',
    'web-board-dark.png',
    'android-board-light.png',
    'android-board-dark.png',
    'side-by-side-board-light.png',
    'side-by-side-board-dark.png',
    'android-board-selected-actions.png',
    'android-board-marquee.png',
    'android-board-guides.png',
    'android-board-recent-deletions.png',
  ];
  const missing = required.filter((f) => !existsSync(join(evidenceDir, f)));
  console.log('Side-by-side images generated. Missing required files:', missing.length ? missing : 'NONE');
  if (missing.length) process.exitCode = 1;
}

const { cmd, opts } = parseArgs(process.argv.slice(2));
const { baseUrl, fixturePath, evidenceDir, coordPort } = resolveOptions(opts);

if (cmd === 'seed') {
  await seedB3(baseUrl, fixturePath, evidenceDir);
} else if (cmd === 'run' || cmd === 'interop-web') {
  await runInteropAndWebScreenshots(baseUrl, evidenceDir, coordPort);
} else if (cmd === 'report') {
  buildReport(evidenceDir);
} else {
  console.error('Usage: board-b3-android-acceptance.mjs <seed|run|report> [--base-url URL] [--fixture PATH] [--evidence-dir DIR] [--coord-port PORT]');
  process.exit(1);
}
