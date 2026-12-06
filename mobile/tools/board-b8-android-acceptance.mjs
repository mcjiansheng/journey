#!/usr/bin/env node
// B8-Android 验收脚本（在线提示：同伴选中实线框/编辑虚线框/拖动实时位置/离开清除与15s静默过期/顶栏头像环/双向互通）。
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
    'http://127.0.0.1:4381'
  ).replace(/\/+$/, '');
  const fixturePath = resolve(
    opts.fixture ||
      process.env.JOURNEY_FIXTURE ||
      join(WORKTREE_ROOT, '.local/mobile-acceptance/fixture.json'),
  );
  const evidenceDir = resolve(
    opts['evidence-dir'] ||
      process.env.JOURNEY_EVIDENCE_DIR ||
      join(WORKTREE_ROOT, '.local/evidence/b8-android-local'),
  );
  const coordPort = Number(opts['coord-port'] || process.env.JOURNEY_COORD_PORT || 4389);
  return { baseUrl, fixturePath, evidenceDir, coordPort };
}

function createCookieRequester(baseUrl) {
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
  const setCsrf = (token) => {
    csrf = token || '';
  };
  return { req, setCsrf };
}

async function loginClient(baseUrl, identifier, password) {
  const { req, setCsrf } = createCookieRequester(baseUrl);
  const auth = await req('/api/auth/login', 'POST', { identifier, password });
  setCsrf(auth.csrfToken);
  return { req, user: auth.user };
}

async function seedFixtureData(baseUrl, fixturePath, evidenceDir) {
  mkdirSync(evidenceDir, { recursive: true });
  mkdirSync(join(evidenceDir, 'logs'), { recursive: true });
  mkdirSync(join(evidenceDir, 'screenshots'), { recursive: true });
  const fixture = JSON.parse(readFileSync(fixturePath, 'utf8'));
  const owner = await loginClient(baseUrl, fixture.identifier, fixture.password);
  const tripId = fixture.tripId;
  let snap = await owner.req(`/api/trips/${tripId}`);
  const tripName = snap.trip?.title || snap.trip?.name || snap.title || '南京周末';

  // Reuse or create second trip member ("林小满") via inviteCode
  const manifestPath = join(evidenceDir, 'manifest.json');
  let peerIdentifier = null;
  let peerPassword = null;
  let peerUserId = null;
  let peerName = '林小满';
  if (existsSync(manifestPath)) {
    try {
      const prev = JSON.parse(readFileSync(manifestPath, 'utf8'));
      if (prev.tripId === tripId && prev.peerIdentifier && prev.peerPassword) {
        const check = await loginClient(baseUrl, prev.peerIdentifier, prev.peerPassword).catch(() => null);
        if (check?.user?.id) {
          peerIdentifier = prev.peerIdentifier;
          peerPassword = prev.peerPassword;
          peerUserId = check.user.id;
          peerName = check.user.displayName || '林小满';
        }
      }
    } catch {
      // ignore invalid prior manifest
    }
  }
  if (!peerUserId) {
    peerIdentifier = `b8-peer-${randomUUID().slice(0, 8)}@example.com`;
    peerPassword = `journey-peer-${randomUUID()}`;
    const { req: peerReq, setCsrf } = createCookieRequester(baseUrl);
    const reg = await peerReq('/api/auth/register', 'POST', {
      identifier: peerIdentifier,
      password: peerPassword,
      displayName: peerName,
    });
    setCsrf(reg.csrfToken);
    peerUserId = reg.user.id;
    await peerReq('/api/invites/accept', 'POST', { code: fixture.inviteCode });
  }

  const leaseStartedAt = Date.now();
  const lease = await owner.req('/api/clock', 'POST', { deviceId: `b8-seed-${randomUUID()}` });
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
    return owner.req(`/api/trips/${tripId}/operations`, 'POST', body);
  };

  let objects = snap.objects || [];
  let mainBoard = objects.find((o) => o.id === 'default-board' && o.kind === 'board');
  if (!mainBoard) {
    await op('create', 'default-board', 'board', { title: '主白板', order: 0, background: 'dots' });
  } else {
    if (mainBoard.state === 'deleted') {
      await op('restore', 'default-board', 'board', {}, mainBoard.generation ?? 0);
      snap = await owner.req(`/api/trips/${tripId}`);
      objects = snap.objects || [];
      mainBoard = objects.find((o) => o.id === 'default-board' && o.kind === 'board');
    }
    await op('patch', 'default-board', 'board', { title: '主白板', background: 'dots' }, mainBoard?.generation ?? 0);
  }
  for (const b of objects.filter((o) => o.kind === 'board' && o.id !== 'default-board' && o.state === 'active')) {
    await op('delete', b.id, 'board', {}, b.generation ?? 0);
  }

  const boardId = 'default-board';
  const latestItems = await owner.req(`/api/trips/${tripId}/boards/${boardId}/items`);
  for (const item of latestItems.items || []) {
    if (item.state !== 'deleted') {
      await op('delete', item.id, 'boardItem', {}, item.generation ?? 0);
    }
  }

  const noteAId = randomUUID();
  const noteAFrame = { x: 60, y: 120, w: 230, h: 130, rotation: 0, scale: 1 };
  await op('create', noteAId, 'boardItem', {
    boardId,
    frame: noteAFrame,
    z: 1,
    content: { type: 'note', text: '协作核对便签 A' },
    style: { color: 'yellow' },
  });

  const noteBId = randomUUID();
  const noteBFrame = { x: 330, y: 120, w: 230, h: 130, rotation: 0, scale: 1 };
  await op('create', noteBId, 'boardItem', {
    boardId,
    frame: noteBFrame,
    z: 2,
    content: { type: 'note', text: '实时拖动便签 B' },
    style: { color: 'blue' },
  });

  const manifest = {
    generatedAt: new Date().toISOString(),
    baseUrl,
    tripId,
    tripName,
    boardId,
    ownerIdentifier: fixture.identifier,
    ownerPassword: fixture.password,
    ownerUserId: owner.user.id,
    ownerName: owner.user.displayName || '测试成员',
    peerIdentifier,
    peerPassword,
    peerUserId,
    peerName,
    noteA: { id: noteAId, frame: noteAFrame, text: '协作核对便签 A' },
    noteB: { id: noteBId, frame: noteBFrame, text: '实时拖动便签 B' },
  };
  writeFileSync(manifestPath, JSON.stringify(manifest, null, 2) + '\n');
  console.log(
    `Seeded B8 presence fixture (owner=${manifest.ownerName}, peer=${peerName}/${peerUserId}, noteA=${noteAId}, noteB=${noteBId})`,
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
  const peerClient = await loginClient(baseUrl, manifest.peerIdentifier, manifest.peerPassword);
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
    await page.getByLabel('手机号或邮箱').fill(manifest.peerIdentifier);
    await page.getByLabel('密码', { exact: true }).fill(manifest.peerPassword);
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

    const waitPresencePost = (predicate = () => true) =>
      page.waitForResponse(async (resp) => {
        if (!resp.url().includes('/presence') || resp.request().method() !== 'POST') return false;
        if (!resp.ok()) return false;
        try {
          const body = JSON.parse(resp.request().postData() || '{}');
          return predicate(body);
        } catch {
          return false;
        }
      });

    const waitOpPost = () =>
      page.waitForResponse(
        (resp) => resp.url().includes('/operations') && resp.request().method() === 'POST' && resp.ok(),
      );

    await coord.waitLocal('android_ready_on_board', 180000);

    // === Phase A: Web -> Android (select, editing dashed ring, mid-drag live frame, explicit leave, 15s silent expiry) ===

    // W->A #1: Web selects noteA -> Android shows peer ring & top-bar avatar ring
    const pSel = waitPresencePost((b) => Array.isArray(b.selected) && b.selected.includes(manifest.noteA.id));
    await page.locator(`.board-item[data-item-id="${manifest.noteA.id}"]`).click();
    await pSel;
    const tW1 = Date.now();
    coord.postLocal('w2a_1_sent', {});
    const seenW1 = await coord.waitLocal('w2a_1_seen', 20000);
    const eW1 = Math.max(1, seenW1.serverTimeMs - tW1);
    timings.push({ direction: 'web_to_android', step: 1, operation: 'select_peer_ring_and_avatar', elapsedMs: eW1, pass: eW1 < 3000 });
    console.log(`[W->A #1 select] ${eW1}ms`);

    // W->A #2: Web double-clicks noteA -> Android shows dashed editing ring
    const pEdit = waitPresencePost((b) => b.editing === manifest.noteA.id);
    await page.locator(`.board-item[data-item-id="${manifest.noteA.id}"]`).dblclick();
    await pEdit;
    const tW2 = Date.now();
    coord.postLocal('w2a_2_sent', {});
    const seenW2 = await coord.waitLocal('w2a_2_seen', 20000);
    const eW2 = Math.max(1, seenW2.serverTimeMs - tW2);
    timings.push({ direction: 'web_to_android', step: 2, operation: 'editing_dashed_ring', elapsedMs: eW2, pass: eW2 < 3000 });
    console.log(`[W->A #2 editing] ${eW2}ms`);

    // W->A #3: Web clears editing & drags noteB mid-gesture WITHOUT releasing -> Android sees live moved bounds before mouseup!
    const pBlur = waitPresencePost((b) => !b.editing);
    await page.locator('.board-stage, .board-container').first().click({ position: { x: 8, y: 80 } });
    await pBlur;
    const boxB = await page.locator(`.board-item[data-item-id="${manifest.noteB.id}"]`).boundingBox();
    if (!boxB) throw new Error('Expected noteB boundingBox on web');
    const startX = boxB.x + boxB.width / 2;
    const startY = boxB.y + boxB.height / 2;
    const pLive = waitPresencePost((b) => b.live && Boolean(b.live[manifest.noteB.id]));
    await page.mouse.move(startX, startY);
    await page.mouse.down();
    await page.mouse.move(startX + 95, startY + 75, { steps: 6 });
    await pLive;
    const tW3 = Date.now();
    coord.postLocal('w2a_3_live_sent', {});
    const seenW3 = await coord.waitLocal('w2a_3_seen', 20000);
    const eW3 = Math.max(1, seenW3.serverTimeMs - tW3);
    timings.push({ direction: 'web_to_android', step: 3, operation: 'mid_drag_live_frame', elapsedMs: eW3, pass: eW3 < 3000 });
    console.log(`[W->A #3 mid_drag_live_frame] ${eW3}ms`);

    // Finish drag & wait for frame commit on server
    const opCommit = waitOpPost();
    await page.mouse.up();
    await opCommit;
    await coord.waitLocal('w2a_3_committed_seen', 20000);

    // W->A #4: Web leaves 白板 (switches to 行程) -> Android removes peer ring & avatar ring
    const pLeave = waitPresencePost((b) => b.leave === true);
    await page.locator('nav button[aria-label="行程"]:visible').first().click();
    await pLeave;
    const tW4 = Date.now();
    coord.postLocal('w2a_4_left', {});
    const seenW4 = await coord.waitLocal('w2a_4_seen', 20000);
    const eW4 = Math.max(1, seenW4.serverTimeMs - tW4);
    timings.push({ direction: 'web_to_android', step: 4, operation: 'leave_board_clear', elapsedMs: eW4, pass: eW4 < 3000 });
    console.log(`[W->A #4 leave_board_clear] ${eW4}ms`);

    // Silent 15s Expiry Check (HTTP presence post without heartbeat/leave -> swept after 15s)
    await coord.waitLocal('android_ready_for_expiry', 20000);
    await peerClient.req(`/api/trips/${manifest.tripId}/boards/${manifest.boardId}/presence`, 'POST', {
      deviceId: 'b8-silent-expiry-device',
      selected: [manifest.noteA.id],
      editing: null,
      live: null,
    });
    const tExpiryPosted = Date.now();
    await coord.waitLocal('w2a_expiry_appeared', 15000);
    const expiryGone = await coord.waitLocal('w2a_expiry_gone', 30000);
    const expiryElapsedMs = expiryGone.serverTimeMs - tExpiryPosted;
    console.log(`[W->A silent 15s expiry] ${expiryElapsedMs}ms`);

    // === Phase B: Android -> Web (select, editing dashed ring, mid-drag live frame, leave board) ===
    await page.locator('nav button[aria-label="白板"]:visible').first().click();
    await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 20000 });
    await closePanelIfOpen();

    // A->W #1: Android selects noteA -> Web renders .box.peer + .avatar.on-board
    const wA1 = page.waitForFunction(
      ({ id }) =>
        Boolean(document.querySelector(`.board-item[data-item-id="${id}"] .box.peer`)) &&
        Boolean(document.querySelector('.members-button .avatar.on-board')),
      { id: manifest.noteA.id },
      { timeout: 20000 },
    );
    coord.postLocal('go_a2w_1', {});
    const cA1 = await coord.waitLocal('a2w_1_commit', 30000);
    await wA1;
    const tA1 = Date.now();
    const eA1 = Math.max(1, tA1 - cA1.serverTimeMs);
    timings.push({ direction: 'android_to_web', step: 1, operation: 'select_peer_ring_and_avatar', elapsedMs: eA1, pass: eA1 < 3000 });
    console.log(`[A->W #1 select] ${eA1}ms`);

    // A->W #2: Android edits noteA -> Web renders .box.peer.editing (dashed)
    const wA2 = page.waitForFunction(
      ({ id }) => Boolean(document.querySelector(`.board-item[data-item-id="${id}"] .box.peer.editing`)),
      { id: manifest.noteA.id },
      { timeout: 20000 },
    );
    coord.postLocal('go_a2w_2', {});
    const cA2 = await coord.waitLocal('a2w_2_commit', 30000);
    await wA2;
    const tA2 = Date.now();
    const eA2 = Math.max(1, tA2 - cA2.serverTimeMs);
    timings.push({ direction: 'android_to_web', step: 2, operation: 'editing_dashed_ring', elapsedMs: eA2, pass: eA2 < 3000 });
    console.log(`[A->W #2 editing] ${eA2}ms`);
    await coord.waitLocal('a2w_2_done', 30000);

    // A->W #3: Android holds drag on noteB mid-gesture BEFORE lifting pointer -> Web displays shifted rect!
    const beforeRectB = await page.locator(`.board-item[data-item-id="${manifest.noteB.id}"]`).evaluate((el) => {
      const r = el.getBoundingClientRect();
      return { left: r.left, top: r.top };
    });
    const wA3 = page.waitForFunction(
      ({ id, left0, top0 }) => {
        const el = document.querySelector(`.board-item[data-item-id="${id}"]`);
        if (!el) return false;
        const r = el.getBoundingClientRect();
        return Math.abs(r.left - left0) > 15 || Math.abs(r.top - top0) > 15;
      },
      { id: manifest.noteB.id, left0: beforeRectB.left, top0: beforeRectB.top },
      { timeout: 20000 },
    );
    coord.postLocal('go_a2w_3', {});
    const cA3 = await coord.waitLocal('a2w_3_holding', 30000);
    await wA3;
    const tA3 = Date.now();
    const eA3 = Math.max(1, tA3 - cA3.serverTimeMs);
    timings.push({ direction: 'android_to_web', step: 3, operation: 'mid_drag_live_frame', elapsedMs: eA3, pass: eA3 < 3000 });
    console.log(`[A->W #3 mid_drag_live_frame] ${eA3}ms`);
    coord.postLocal('a2w_3_seen', {});
    await coord.waitLocal('a2w_3_released', 30000);

    // A->W #4: Android leaves 白板 -> Web removes .box.peer and .avatar.on-board
    const wA4 = page.waitForFunction(
      () =>
        document.querySelectorAll('.box.peer').length === 0 &&
        document.querySelectorAll('.members-button .avatar.on-board').length === 0,
      undefined,
      { timeout: 20000 },
    );
    coord.postLocal('go_a2w_4', {});
    const cA4 = await coord.waitLocal('a2w_4_commit', 30000);
    await wA4;
    const tA4 = Date.now();
    const eA4 = Math.max(1, tA4 - cA4.serverTimeMs);
    timings.push({ direction: 'android_to_web', step: 4, operation: 'leave_board_clear', elapsedMs: eA4, pass: eA4 < 3000 });
    console.log(`[A->W #4 leave_board_clear] ${eA4}ms`);

    // === Phase C: Simultaneous peer presence Light & Dark screenshots ===
    // Fit board FIRST so clicking 适应全板 doesn't blur the rich-text editor later.
    const fitBtn = page.locator('button[aria-label="适应全板"]:visible').first();
    if (await fitBtn.isVisible().catch(() => false)) await fitBtn.click();
    await page.waitForTimeout(250);

    // Web ("林小满") edits noteA so dashed peer box shows on Android, while Android Owner selects noteB so peer box shows on Web!
    const pBoth = waitPresencePost((b) => b.editing === manifest.noteA.id);
    await page.locator(`.board-item[data-item-id="${manifest.noteA.id}"]`).dblclick();
    await pBoth;

    coord.postLocal('web_editing_for_screenshots', {});
    await coord.waitLocal('android_ready_for_screenshots', 60000);

    const setTheme = async (theme) => {
      await page.emulateMedia({ colorScheme: theme });
      await page.waitForTimeout(200);
      await page.evaluate(async (t) => {
        document.documentElement.dataset.theme = t;
        await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r)));
      }, theme);
      await page.waitForTimeout(350);
    };

    await setTheme('light');
    await page.waitForTimeout(450);
    await page.screenshot({ path: join(evidenceDir, 'web-board-light.png') });

    await setTheme('dark');
    await page.waitForTimeout(450);
    await page.screenshot({ path: join(evidenceDir, 'web-board-dark.png') });
    console.log('Captured web-board-light.png and web-board-dark.png');

    await coord.waitLocal('android_done', 60000);

    const a2wSamples = timings.filter((t) => t.direction === 'android_to_web');
    const w2aSamples = timings.filter((t) => t.direction === 'web_to_android');
    const report = {
      generatedAt: new Date().toISOString(),
      thresholdMs: 3000,
      silentExpiryThresholdMs: 25000,
      summary: {
        androidToWebCount: a2wSamples.length,
        androidToWebMaxMs: Math.max(...a2wSamples.map((t) => t.elapsedMs)),
        webToAndroidCount: w2aSamples.length,
        webToAndroidMaxMs: Math.max(...w2aSamples.map((t) => t.elapsedMs)),
        silentExpiryObservedMs: expiryElapsedMs,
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
      throw new Error(`SSE presence timing check failed: ${JSON.stringify(report.summary)}`);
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
  ];
  const missing = required.filter((f) => !existsSync(join(evidenceDir, f)));
  if (missing.length) {
    throw new Error(`Missing required screenshots in ${evidenceDir}: ${missing.join(', ')}`);
  }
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
  console.error('Usage: board-b8-android-acceptance.mjs <seed|run|report> [options]');
  process.exit(2);
}
