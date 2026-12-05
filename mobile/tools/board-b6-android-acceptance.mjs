#!/usr/bin/env node
// B6-Android 验收脚本（画笔、荧光笔、橡皮、缩放点集与双向 SSE 互通）。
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
    'http://127.0.0.1:4361'
  ).replace(/\/+$/, '');
  const fixturePath = resolve(
    opts.fixture ||
      process.env.JOURNEY_FIXTURE ||
      join(WORKTREE_ROOT, '.local/mobile-acceptance/fixture.json'),
  );
  const evidenceDir = resolve(
    opts['evidence-dir'] ||
      process.env.JOURNEY_EVIDENCE_DIR ||
      join(WORKTREE_ROOT, '.local/evidence/b6-android-local'),
  );
  const coordPort = Number(opts['coord-port'] || process.env.JOURNEY_COORD_PORT || 4369);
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
  const tripName = snap.trip?.title || snap.title || '南京周末';
  const leaseStartedAt = Date.now();
  const lease = await req('/api/clock', 'POST', { deviceId: `b6-seed-${randomUUID()}` });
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

  let objects = snap.objects || [];
  let existingBoard = objects.find((o) => o.kind === 'board' && o.state === 'active');
  if (!existingBoard) {
    await op('create', 'default-board', 'board', { title: '主白板', background: 'dots' });
    snap = await req(`/api/trips/${tripId}`);
    objects = snap.objects || [];
    existingBoard = objects.find((o) => o.kind === 'board' && o.state === 'active');
  }
  const boardId = existingBoard?.id || 'default-board';
  await op('patch', boardId, 'board', { background: 'dots' }, existingBoard?.generation ?? 0);

  const latestItems = await req(`/api/trips/${tripId}/boards/${boardId}/items`);
  for (const item of latestItems.items || []) {
    if (item.state !== 'deleted') {
      await op('delete', item.id, 'boardItem', {}, item.generation ?? 0);
    }
  }

  const seedNoteId = randomUUID();
  const seedNoteFrame = { x: 60, y: 100, w: 280, h: 150, rotation: 0, scale: 1 };
  await op('create', seedNoteId, 'boardItem', {
    boardId,
    frame: seedNoteFrame,
    z: 1,
    content: { type: 'note', text: '高光笔叠压测试便签' },
    style: { color: 'yellow' },
  });

  const seedUnlockedStrokeId = randomUUID();
  const seedUnlockedFrame = { x: 60, y: 400, w: 260, h: 55, rotation: 0, scale: 1 };
  await op('create', seedUnlockedStrokeId, 'boardItem', {
    boardId,
    frame: seedUnlockedFrame,
    z: 2,
    content: {
      type: 'stroke',
      tool: 'pen',
      points: [
        [0, 28],
        [85, 8],
        [175, 48],
        [260, 28],
      ],
    },
    style: { color: 'accent', size: 4 },
  });

  const seedLockedStrokeId = randomUUID();
  const seedLockedFrame = { x: 60, y: 495, w: 260, h: 55, rotation: 0, scale: 1 };
  await op('create', seedLockedStrokeId, 'boardItem', {
    boardId,
    frame: seedLockedFrame,
    z: 3,
    content: {
      type: 'stroke',
      tool: 'pen',
      points: [
        [0, 28],
        [85, 8],
        [175, 48],
        [260, 28],
      ],
    },
    style: { color: 'orange', size: 4, locked: true },
  });

  const manifest = {
    generatedAt: new Date().toISOString(),
    baseUrl,
    tripId,
    tripName,
    boardId,
    identifier: fixture.identifier,
    password: fixture.password,
    items: {
      seedNote: { id: seedNoteId, frame: seedNoteFrame },
      seedUnlockedStroke: { id: seedUnlockedStrokeId, frame: seedUnlockedFrame },
      seedLockedStroke: { id: seedLockedStrokeId, frame: seedLockedFrame },
    },
  };
  writeFileSync(join(evidenceDir, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
  console.log(
    `Seeded B6 draw items on board ${boardId} (seedNote=${seedNoteId}, unlockedStroke=${seedUnlockedStrokeId}, lockedStroke=${seedLockedStrokeId})`,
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

    const fetchBoardItems = async () => {
      const res = await req(`/api/trips/${manifest.tripId}/boards/${manifest.boardId}/items`);
      return res.items || [];
    };

    coord.postLocal('web_ready_for_a2w', { ok: true });
    await coord.waitLocal('android_ready_for_a2w', 180000);

    // --- Phase A: Android -> Web (4 timed SSE steps) ---

    // A->W #1: Android draws a red 8px pen stroke -> Web renders 3rd active stroke
    const w1 = page.waitForFunction(
      () => document.querySelectorAll('.board-item.item-stroke').length >= 3,
      undefined,
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_1', {});
    const commit1 = await coord.waitLocal('a2w_1_commit', 60000);
    await w1;
    const tWebVisible1 = Date.now();
    await coord.waitLocal('a2w_1_done', 30000);
    const itemsAfter1 = (await fetchBoardItems()).filter((i) => i.state === 'active');
    const redStroke = itemsAfter1.find((i) => {
      const p = i.payload || i;
      return (
        p.content?.type === 'stroke' &&
        p.content?.tool === 'pen' &&
        p.style?.color === 'red' &&
        p.style?.size === 8
      );
    });
    if (!redStroke) {
      throw new Error(`Expected red 8px pen stroke on server after A->W #1, got ${JSON.stringify(itemsAfter1)}`);
    }
    const redStrokePayload = redStroke.payload || redStroke;
    const elapsed1 = Math.max(1, tWebVisible1 - commit1.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 1,
      operation: 'draw_red_8px_pen_stroke',
      itemId: redStroke.id,
      androidCommitStartMs: commit1.serverTimeMs,
      peerVisibleMs: tWebVisible1,
      elapsedMs: elapsed1,
      pass: elapsed1 < 3000,
    });
    console.log(`[A->W #1 draw_red_8px_pen_stroke] ${elapsed1}ms (id=${redStroke.id})`);

    // A->W #2: Android draws a yellow highlighter stroke across seedNote -> Web renders highlighter SVG
    const w2 = page.waitForFunction(
      () => document.querySelectorAll('.board-item .stroke-container.highlighter').length >= 1,
      undefined,
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_2', {});
    const commit2 = await coord.waitLocal('a2w_2_commit', 60000);
    await w2;
    const tWebVisible2 = Date.now();
    await coord.waitLocal('a2w_2_done', 30000);
    const itemsAfter2 = (await fetchBoardItems()).filter((i) => i.state === 'active');
    const hlYellow = itemsAfter2.find((i) => {
      const p = i.payload || i;
      return (
        p.content?.type === 'stroke' &&
        p.content?.tool === 'highlighter' &&
        p.style?.color === 'yellow' &&
        p.style?.size === 16
      );
    });
    if (!hlYellow) {
      throw new Error(`Expected yellow highlighter stroke on server after A->W #2`);
    }
    const elapsed2 = Math.max(1, tWebVisible2 - commit2.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 2,
      operation: 'draw_yellow_highlighter_over_note',
      itemId: hlYellow.id,
      androidCommitStartMs: commit2.serverTimeMs,
      peerVisibleMs: tWebVisible2,
      elapsedMs: elapsed2,
      pass: elapsed2 < 3000,
    });
    console.log(`[A->W #2 draw_yellow_highlighter_over_note] ${elapsed2}ms`);

    // A->W #3: Android sweeps eraser over unlocked + locked strokes -> unlocked disappears on Web, locked stays; then Android undoes
    const unlockedId = manifest.items.seedUnlockedStroke.id;
    const lockedId = manifest.items.seedLockedStroke.id;
    const w3 = page.waitForFunction(
      ({ uId, lId }) =>
        !document.querySelector(`.board-item[data-item-id="${uId}"]`) &&
        Boolean(document.querySelector(`.board-item[data-item-id="${lId}"]`)),
      { uId: unlockedId, lId: lockedId },
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_3', {});
    const commit3 = await coord.waitLocal('a2w_3_commit', 60000);
    await w3;
    const tWebVisible3 = Date.now();
    // Wait for Android Undo to restore unlockedId
    await page.waitForFunction(
      (uId) => Boolean(document.querySelector(`.board-item[data-item-id="${uId}"]`)),
      unlockedId,
      { timeout: 30000 },
    );
    await coord.waitLocal('a2w_3_done', 30000);
    const elapsed3 = Math.max(1, tWebVisible3 - commit3.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 3,
      operation: 'eraser_sweep_unlocked_preserve_locked',
      itemId: unlockedId,
      androidCommitStartMs: commit3.serverTimeMs,
      peerVisibleMs: tWebVisible3,
      elapsedMs: elapsed3,
      pass: elapsed3 < 3000,
    });
    console.log(`[A->W #3 eraser_sweep_unlocked_preserve_locked] ${elapsed3}ms`);

    // A->W #4: Android resizes redStroke via SE corner handle -> Web sees frame & scaled points change
    const beforeRedW = redStrokePayload.frame.w;
    const beforeRedPts = JSON.stringify(redStrokePayload.content.points);
    const w4 = page.waitForFunction(
      ({ id, prevW }) => {
        const el = document.querySelector(`.board-item[data-item-id="${id}"]`);
        if (!el) return false;
        const w = parseFloat(el.style.width || '0');
        return w > prevW + 5;
      },
      { id: redStroke.id, prevW: beforeRedW },
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_4', { strokeId: redStroke.id });
    const commit4 = await coord.waitLocal('a2w_4_commit', 60000);
    await w4;
    const tWebVisible4 = Date.now();
    await coord.waitLocal('a2w_4_done', 30000);
    const resizedServer = (await fetchBoardItems()).find((i) => i.id === redStroke.id);
    const resizedPayload = resizedServer?.payload || resizedServer;
    const afterRedPts = JSON.stringify(resizedPayload?.content?.points || []);
    if (!resizedPayload || resizedPayload.frame.w <= beforeRedW || afterRedPts === beforeRedPts) {
      throw new Error(
        `Expected resized frame & scaled points for ${redStroke.id}: w=${resizedPayload?.frame?.w} vs ${beforeRedW}`,
      );
    }
    const elapsed4 = Math.max(1, tWebVisible4 - commit4.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 4,
      operation: 'resize_stroke_scales_frame_and_points',
      itemId: redStroke.id,
      beforeW: beforeRedW,
      afterW: resizedPayload.frame.w,
      androidCommitStartMs: commit4.serverTimeMs,
      peerVisibleMs: tWebVisible4,
      elapsedMs: elapsed4,
      pass: elapsed4 < 3000,
    });
    console.log(
      `[A->W #4 resize_stroke_scales_frame_and_points] ${elapsed4}ms (w: ${beforeRedW} -> ${resizedPayload.frame.w})`,
    );

    // --- Phase B: Web -> Android (3 timed SSE steps) ---
    await coord.waitLocal('android_ready_for_w2a', 120000);
    await closePanelIfOpen();

    const fitBtnPre = page.locator('button[aria-label="适应全板"]:visible').first();
    if (await fitBtnPre.isVisible().catch(() => false)) await fitBtnPre.click();
    await page.waitForTimeout(250);

    const waitNextOpSave = (matchKind = null) =>
      page.waitForResponse(
        async (r) => {
          if (
            !r.url().includes(`/api/trips/${manifest.tripId}/operations`) ||
            r.request().method() !== 'POST' ||
            !r.ok()
          ) {
            return false;
          }
          if (!matchKind) return true;
          try {
            const post = JSON.parse(r.request().postData() || '{}');
            return post.objectType === matchKind;
          } catch {
            return true;
          }
        },
        { timeout: 20000 },
      );

    // W->A #1: Web draws a blue 4px pen stroke in clear space beside red stroke
    const noteBox = await page.locator(`.board-item[data-item-id="${manifest.items.seedNote.id}"]`).boundingBox();
    const unlockedBox = await page.locator(`.board-item[data-item-id="${unlockedId}"]`).boundingBox();
    if (!noteBox || !unlockedBox) {
      throw new Error('Could not locate seedNote or seedUnlockedStroke boundingBox on Web');
    }
    const drawY = (noteBox.y + noteBox.height + unlockedBox.y) / 2;
    const penStartX = noteBox.x + noteBox.width * 0.65;
    const penEndX = noteBox.x + noteBox.width * 0.98;

    await page.locator('button[data-tool="pen"]').click();
    await page.locator('button[aria-label="画笔颜色：蓝"]').click();
    await page.locator('button[aria-label="粗细 4 像素"]').click();
    const saveOpW1 = waitNextOpSave('boardItem');
    await page.mouse.move(penStartX, drawY - 10);
    await page.mouse.down();
    await page.mouse.move((penStartX + penEndX) / 2, drawY + 14, { steps: 4 });
    await page.mouse.move(penEndX, drawY - 8, { steps: 4 });
    await page.mouse.up();
    await saveOpW1;
    const tWebSaved1 = Date.now();
    coord.postLocal('w2a_1_saved', {});
    const seenW1 = await coord.waitLocal('w2a_1_seen', 20000);
    const w2aElapsed1 = Math.max(0, seenW1.serverTimeMs - tWebSaved1);
    timings.push({
      direction: 'web_to_android',
      step: 1,
      operation: 'web_draw_blue_4px_pen_stroke',
      webSavedMs: tWebSaved1,
      androidSeenMs: seenW1.serverTimeMs,
      elapsedMs: w2aElapsed1,
      pass: w2aElapsed1 < 3000,
    });
    console.log(`[W->A #1 web_draw_blue_4px_pen_stroke] ${w2aElapsed1}ms`);

    // W->A #2: Web draws a pink highlighter stroke across lower half of seedNote
    await page.locator('button[data-tool="highlighter"]').click();
    await page.locator('button[aria-label="荧光笔颜色：粉"]').click();
    const hlY = noteBox.y + noteBox.height * 0.68;
    const saveOpW2 = waitNextOpSave('boardItem');
    await page.mouse.move(noteBox.x + 20, hlY);
    await page.mouse.down();
    await page.mouse.move(noteBox.x + noteBox.width / 2, hlY - 6, { steps: 4 });
    await page.mouse.move(noteBox.x + noteBox.width - 20, hlY + 4, { steps: 4 });
    await page.mouse.up();
    await saveOpW2;
    const tWebSaved2 = Date.now();
    coord.postLocal('w2a_2_saved', {});
    const seenW2 = await coord.waitLocal('w2a_2_seen', 20000);
    const w2aElapsed2 = Math.max(0, seenW2.serverTimeMs - tWebSaved2);
    timings.push({
      direction: 'web_to_android',
      step: 2,
      operation: 'web_draw_pink_highlighter_over_note',
      webSavedMs: tWebSaved2,
      androidSeenMs: seenW2.serverTimeMs,
      elapsedMs: w2aElapsed2,
      pass: w2aElapsed2 < 3000,
    });
    console.log(`[W->A #2 web_draw_pink_highlighter_over_note] ${w2aElapsed2}ms`);

    // W->A #3: Web sweeps eraser through seedUnlockedStroke -> Android removes it via SSE
    await page.locator('button[data-tool="eraser"]').click();
    const eraseX = unlockedBox.x + unlockedBox.width / 2;
    const saveOpW3 = waitNextOpSave('boardItem');
    await page.mouse.move(eraseX, unlockedBox.y - 20);
    await page.mouse.down();
    await page.mouse.move(eraseX, unlockedBox.y + unlockedBox.height + 20, { steps: 6 });
    await page.mouse.up();
    await saveOpW3;
    const tWebSaved3 = Date.now();
    coord.postLocal('w2a_3_saved', { deletedId: unlockedId });
    const seenW3 = await coord.waitLocal('w2a_3_seen', 20000);
    const w2aElapsed3 = Math.max(0, seenW3.serverTimeMs - tWebSaved3);
    timings.push({
      direction: 'web_to_android',
      step: 3,
      operation: 'web_erase_unlocked_stroke',
      itemId: unlockedId,
      webSavedMs: tWebSaved3,
      androidSeenMs: seenW3.serverTimeMs,
      elapsedMs: w2aElapsed3,
      pass: w2aElapsed3 < 3000,
    });
    console.log(`[W->A #3 web_erase_unlocked_stroke] ${w2aElapsed3}ms`);

    // --- Phase C: Same-viewport Light & Dark screenshots with all panels closed & SELECT tool ---
    await coord.waitLocal('android_ready_for_screenshots', 60000);
    await closePanelIfOpen();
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
    'android-pen-options.png',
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
  console.error('Usage: board-b6-android-acceptance.mjs <seed|run|report> [options]');
  process.exit(2);
}
