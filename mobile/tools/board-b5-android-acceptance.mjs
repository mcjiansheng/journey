#!/usr/bin/env node
// B5-Android 验收脚本（图片、GIF 与表情库）。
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
    'http://127.0.0.1:4351'
  ).replace(/\/+$/, '');
  const fixturePath = resolve(
    opts.fixture ||
      process.env.JOURNEY_FIXTURE ||
      join(WORKTREE_ROOT, '.local/mobile-acceptance/fixture.json'),
  );
  const evidenceDir = resolve(
    opts['evidence-dir'] ||
      process.env.JOURNEY_EVIDENCE_DIR ||
      join(WORKTREE_ROOT, '.local/evidence/b5-android-local'),
  );
  const coordPort = Number(opts['coord-port'] || process.env.JOURNEY_COORD_PORT || 4359);
  return { baseUrl, fixturePath, evidenceDir, coordPort };
}

async function createClient(baseUrl, fixture) {
  let cookie = '';
  let csrf = '';
  const req = async (path, method = 'GET', body = null, rawContentType = null) => {
    const headers = { origin: baseUrl };
    if (!rawContentType) headers['content-type'] = 'application/json';
    else headers['content-type'] = rawContentType;
    if (cookie) headers.cookie = cookie;
    if (method !== 'GET' && csrf) headers['x-csrf-token'] = csrf;
    const res = await fetch(`${baseUrl}${path}`, {
      method,
      headers,
      body:
        body === null
          ? undefined
          : rawContentType || typeof body === 'string'
            ? body
            : JSON.stringify(body),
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

function makeSamplePng(width, height, fillRgba, borderRgba = null) {
  const buf = Buffer.alloc(width * height * 4);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const isBorder =
        borderRgba && (x < 6 || x >= width - 6 || y < 6 || y >= height - 6);
      const [r, g, b, a] = isBorder ? borderRgba : fillRgba;
      const off = (y * width + x) * 4;
      buf[off] = r;
      buf[off + 1] = g;
      buf[off + 2] = b;
      buf[off + 3] = a;
    }
  }
  return encodePngRgba(width, height, buf);
}

async function seedB5(baseUrl, fixturePath, evidenceDir) {
  const fixture = JSON.parse(readFileSync(fixturePath, 'utf8'));
  const { req } = await createClient(baseUrl, fixture);
  mkdirSync(evidenceDir, { recursive: true });
  mkdirSync(join(evidenceDir, 'logs'), { recursive: true });
  mkdirSync(join(evidenceDir, 'screenshots'), { recursive: true });

  const tripId = fixture.tripId;
  let tripSnap = await req(`/api/trips/${tripId}`);
  const tripName = tripSnap.trip?.title || tripSnap.title || '南京周末';
  const leaseStartedAt = Date.now();
  const lease = await req('/api/clock', 'POST', { deviceId: `b5-seed-${randomUUID()}` });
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

  // Clear existing boardItems for crisp media testing & screenshots
  const latestItems = await req(`/api/trips/${tripId}/boards/${boardId}/items`);
  for (const item of latestItems.items || []) {
    if (item.state !== 'deleted') {
      await op('delete', item.id, 'boardItem', {}, item.generation ?? 0);
    }
  }

  // Clear existing user stickers, then seed 1 personal sticker
  const sess = await req('/api/session');
  for (const st of sess.user?.preferences?.stickers || []) {
    if (st?.id) await req(`/api/me/stickers/${st.id}`, 'DELETE');
  }
  const seedStickerPng = makeSamplePng(140, 140, [46, 160, 130, 230], [255, 255, 255, 255]);
  const seedStickerId = randomUUID();
  await req(`/api/me/stickers/${seedStickerId}?w=140&h=140`, 'PUT', seedStickerPng, 'image/png');

  // Upload seedPhoto asset (320x240)
  const photoAssetId = randomUUID();
  const photoPng = makeSamplePng(320, 240, [215, 118, 72, 255], [255, 240, 225, 255]);
  await req(`/api/trips/${tripId}/assets/${photoAssetId}?variant=full`, 'PUT', photoPng, 'image/png');
  await req(`/api/trips/${tripId}/assets/${photoAssetId}?variant=thumb`, 'PUT', photoPng, 'image/png');
  const seedPhotoId = randomUUID();
  const seedPhotoFrame = { x: 40, y: 40, w: 260, h: 195, rotation: 0, scale: 1 };
  const seedPhotoContent = {
    type: 'image',
    assetId: photoAssetId,
    mime: 'image/png',
    width: 320,
    height: 240,
    animated: false,
    caption: '金陵秋叶',
  };
  await op('create', seedPhotoId, 'boardItem', {
    boardId,
    frame: seedPhotoFrame,
    z: 1,
    content: seedPhotoContent,
    style: { frameStyle: 'none' },
  });

  // Upload seedGallery initial photo (320x240)
  const galAssetId = randomUUID();
  const galPng = makeSamplePng(320, 240, [74, 134, 210, 255], [230, 242, 255, 255]);
  await req(`/api/trips/${tripId}/assets/${galAssetId}?variant=full`, 'PUT', galPng, 'image/png');
  await req(`/api/trips/${tripId}/assets/${galAssetId}?variant=thumb`, 'PUT', galPng, 'image/png');
  const seedGalleryId = randomUUID();
  const seedGalleryFrame = { x: 40, y: 600, w: 260, h: 195, rotation: 0, scale: 1 };
  const seedGalleryContent = {
    type: 'gallery',
    images: [
      {
        assetId: galAssetId,
        mime: 'image/png',
        width: 320,
        height: 240,
        animated: false,
        crop: { x: 0, y: 0, zoom: 1 },
      },
    ],
  };
  await op('create', seedGalleryId, 'boardItem', {
    boardId,
    frame: seedGalleryFrame,
    z: 2,
    content: seedGalleryContent,
    style: { ratio: '4:3', frameStyle: 'none' },
  });

  const manifest = {
    generatedAt: new Date().toISOString(),
    baseUrl,
    tripId,
    tripName,
    boardId,
    identifier: fixture.identifier,
    password: fixture.password,
    seedStickerId,
    items: {
      seedPhoto: { id: seedPhotoId, assetId: photoAssetId, frame: seedPhotoFrame },
      seedGallery: { id: seedGalleryId, assetId: galAssetId, frame: seedGalleryFrame },
    },
  };
  writeFileSync(join(evidenceDir, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
  console.log(`Seeded B5 media items on board ${boardId} (seedPhoto=${seedPhotoId}, seedGallery=${seedGalleryId}, seedSticker=${seedStickerId})`);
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

  // Generate temp PNG upload fixtures for Playwright file inputs
  const webUploadPng1 = join(evidenceDir, 'web-upload-1.png');
  const webUploadPng2 = join(evidenceDir, 'web-upload-2.png');
  writeFileSync(webUploadPng1, makeSamplePng(300, 220, [94, 175, 130, 255], [255, 255, 255, 255]));
  writeFileSync(webUploadPng2, makeSamplePng(320, 240, [185, 98, 170, 255], [250, 235, 255, 255]));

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

    // --- Phase A: Android -> Web (4 timed SSE steps) ---

    // A->W #1: Android uploads 2 images (transparent PNG + multi-frame GIF) -> Web renders both (`>= 3` images total)
    const w1 = page.waitForFunction(
      () => document.querySelectorAll('.board-item.item-image').length >= 3,
      undefined,
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_1', {});
    const commit1 = await coord.waitLocal('a2w_1_commit', 60000);
    await w1;
    const tWebVisible1 = Date.now();
    await coord.waitLocal('a2w_1_done', 30000);
    const itemsAfter1 = await fetchBoardItems();
    const uploadedGif = itemsAfter1.find(
      (it) => it.state === 'active' && (it.payload?.content || it.content)?.animated === true,
    );
    if (!uploadedGif) throw new Error('Uploaded animated GIF item not found in server items');
    const elapsed1 = Math.max(1, tWebVisible1 - commit1.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 1,
      operation: 'upload_png_and_gif_images',
      itemId: uploadedGif.id,
      androidCommitStartMs: commit1.serverTimeMs,
      peerVisibleMs: tWebVisible1,
      elapsedMs: elapsed1,
      pass: elapsed1 < 3000,
    });
    console.log(`[A->W #1 upload_png_and_gif_images] ${elapsed1}ms`);

    // A->W #2: Android changes seedPhoto frameStyle -> polaroid
    const w2 = page.waitForFunction(
      (id) => Boolean(document.querySelector(`.board-item[data-item-id="${id}"] .image-sticker.frame-polaroid`)),
      manifest.items.seedPhoto.id,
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
      operation: 'change_image_frame_polaroid',
      itemId: manifest.items.seedPhoto.id,
      androidCommitStartMs: commit2.serverTimeMs,
      peerVisibleMs: tWebVisible2,
      elapsedMs: elapsed2,
      pass: elapsed2 < 3000,
    });
    console.log(`[A->W #2 change_image_frame_polaroid] ${elapsed2}ms`);

    // A->W #3: Android creates new gallery (2 imgs), crops + sets frameStyle card + snaps ratio via east handle
    const w3 = page.waitForFunction(
      (seedId) => {
        const items = [...document.querySelectorAll('.board-item.item-gallery')];
        return items.some((el) => {
          if (el.getAttribute('data-item-id') === seedId) return false;
          const card = el.querySelector('.gallery-sticker.frame-card');
          if (!card || el.querySelectorAll('.gallery-dots button').length !== 2) return false;
          const rect = el.getBoundingClientRect();
          return rect.height > 0 && rect.width / rect.height > 1.55;
        });
      },
      manifest.items.seedGallery.id,
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_3', {});
    const commit3 = await coord.waitLocal('a2w_3_commit', 60000);
    await w3;
    const tWebVisible3 = Date.now();
    await coord.waitLocal('a2w_3_done', 30000);
    const itemsAfter3 = await fetchBoardItems();
    const newGal = itemsAfter3.find(
      (it) =>
        it.state === 'active' &&
        it.id !== manifest.items.seedGallery.id &&
        (it.payload?.content || it.content)?.type === 'gallery',
    );
    if (!newGal) throw new Error('Created gallery missing on server');
    const newGalContent = newGal.payload?.content || newGal.content;
    const newGalStyle = newGal.payload?.style || newGal.style;
    if ((newGalContent.images?.[0]?.crop?.zoom || 1) <= 1.05) {
      throw new Error(`Expected gallery crop zoom > 1.05, got ${JSON.stringify(newGalContent.images?.[0]?.crop)}`);
    }
    if (!newGalStyle.ratio || newGalStyle.ratio === '4:3') {
      throw new Error(`Expected gallery ratio snapped away from 4:3, got ${newGalStyle.ratio}`);
    }
    const elapsed3 = Math.max(1, tWebVisible3 - commit3.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 3,
      operation: 'gallery_create_crop_card_and_ratio_snap',
      itemId: newGal.id,
      ratio: newGalStyle.ratio,
      frameStyle: newGalStyle.frameStyle,
      androidCommitStartMs: commit3.serverTimeMs,
      peerVisibleMs: tWebVisible3,
      elapsedMs: elapsed3,
      pass: elapsed3 < 3000,
    });
    console.log(`[A->W #3 gallery_create_crop_card_and_ratio_snap] ${elapsed3}ms (ratio=${newGalStyle.ratio})`);

    // A->W #4: Android saves seedPhoto to stickers (incl. duplicate guard), uploads custom sticker, places on board (`frame-sticker`)
    const w4 = page.waitForFunction(
      () => document.querySelectorAll('.board-item .image-sticker.frame-sticker').length >= 1,
      undefined,
      { timeout: 60000 },
    );
    coord.postLocal('go_a2w_4', {});
    const commit4 = await coord.waitLocal('a2w_4_commit', 60000);
    await w4;
    const tWebVisible4 = Date.now();
    await coord.waitLocal('a2w_4_done', 30000);
    const sessAfter4 = await req('/api/session');
    const stickerCount = (sessAfter4.user?.preferences?.stickers || []).length;
    if (stickerCount < 2) {
      throw new Error(`Expected at least 2 account stickers after save + upload, got ${stickerCount}`);
    }
    const elapsed4 = Math.max(1, tWebVisible4 - commit4.serverTimeMs);
    timings.push({
      direction: 'android_to_web',
      step: 4,
      operation: 'save_upload_and_place_custom_sticker',
      stickerCount,
      androidCommitStartMs: commit4.serverTimeMs,
      peerVisibleMs: tWebVisible4,
      elapsedMs: elapsed4,
      pass: elapsed4 < 3000,
    });
    console.log(`[A->W #4 save_upload_and_place_custom_sticker] ${elapsed4}ms (stickers=${stickerCount})`);

    // --- Phase B: Web -> Android (4 timed SSE steps) ---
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

    // W->A #1: Web uploads an image file -> Android receives via SSE
    const countBeforeW1 = (await fetchBoardItems()).filter((i) => i.state === 'active').length;
    const saveOp1 = waitNextOpSave('boardItem');
    await page.locator('input[aria-label="上传图片"]').setInputFiles(webUploadPng1);
    await saveOp1;
    const tWebSaved1 = Date.now();
    coord.postLocal('w2a_1_saved', { expectedMinCount: countBeforeW1 + 1 });
    const seen1 = await coord.waitLocal('w2a_1_seen', 20000);
    const w2aElapsed1 = Math.max(0, seen1.serverTimeMs - tWebSaved1);
    timings.push({
      direction: 'web_to_android',
      step: 1,
      operation: 'web_upload_image',
      webSavedMs: tWebSaved1,
      androidSeenMs: seen1.serverTimeMs,
      elapsedMs: w2aElapsed1,
      pass: w2aElapsed1 < 3000,
    });
    console.log(`[W->A #1 web_upload_image] ${w2aElapsed1}ms`);

    // W->A #2: Web changes seedPhoto frame -> tape
    const seedPhotoLoc = page.locator(`.board-item[data-item-id="${manifest.items.seedPhoto.id}"]`).first();
    await seedPhotoLoc.scrollIntoViewIfNeeded();
    const fitBtnPre = page.locator('button[aria-label="适应全板"]:visible').first();
    if (await fitBtnPre.isVisible().catch(() => false)) await fitBtnPre.click();
    await page.waitForTimeout(200);
    await seedPhotoLoc.click({ position: { x: 24, y: 24 } });
    await page.waitForTimeout(320);
    await seedPhotoLoc.click({ position: { x: 24, y: 24 } });
    await page.locator('#actions button[aria-label="样式"]').waitFor({ timeout: 10000 });
    await page.locator('#actions button[aria-label="样式"]').click();
    await page.locator('.style-pop .style-chip.f-tape').waitFor({ timeout: 10000 });
    const saveOp2 = waitNextOpSave('boardItem');
    await page.locator('.style-pop .style-chip.f-tape').click();
    await saveOp2;
    const tWebSaved2 = Date.now();
    coord.postLocal('w2a_2_saved', { itemId: manifest.items.seedPhoto.id, frameStyle: 'tape' });
    const seen2 = await coord.waitLocal('w2a_2_seen', 20000);
    const w2aElapsed2 = Math.max(0, seen2.serverTimeMs - tWebSaved2);
    timings.push({
      direction: 'web_to_android',
      step: 2,
      operation: 'web_change_frame_tape',
      itemId: manifest.items.seedPhoto.id,
      webSavedMs: tWebSaved2,
      androidSeenMs: seen2.serverTimeMs,
      elapsedMs: w2aElapsed2,
      pass: w2aElapsed2 < 3000,
    });
    console.log(`[W->A #2 web_change_frame_tape] ${w2aElapsed2}ms`);

    // W->A #3: Web opens Sticker panel -> Emoji tab -> clicks my-sticker to place on board
    const countBeforeW3 = (await fetchBoardItems()).filter((i) => i.state === 'active').length;
    await page.locator('.board-stage, .board-container').first().click({ position: { x: 8, y: 80 } });
    await page.keyboard.press('s');
    await page.getByRole('tab', { name: '表情' }).click();
    const myStickerBtn = page.locator('.my-stickers button.my-sticker:not(.removing)').first();
    await myStickerBtn.waitFor({ timeout: 10000 });
    const saveOp3 = waitNextOpSave('boardItem');
    await myStickerBtn.click();
    await saveOp3;
    const tWebSaved3 = Date.now();
    await closePanelIfOpen();
    coord.postLocal('w2a_3_saved', { expectedMinCount: countBeforeW3 + 1 });
    const seen3 = await coord.waitLocal('w2a_3_seen', 20000);
    const w2aElapsed3 = Math.max(0, seen3.serverTimeMs - tWebSaved3);
    timings.push({
      direction: 'web_to_android',
      step: 3,
      operation: 'web_place_my_sticker',
      webSavedMs: tWebSaved3,
      androidSeenMs: seen3.serverTimeMs,
      elapsedMs: w2aElapsed3,
      pass: w2aElapsed3 < 3000,
    });
    console.log(`[W->A #3 web_place_my_sticker] ${w2aElapsed3}ms`);

    // W->A #4: Web adds a second photo to seedGallery -> Android shows next arrow button
    const seedGalLoc = page.locator(`.board-item[data-item-id="${manifest.items.seedGallery.id}"]`).first();
    if (await fitBtnPre.isVisible().catch(() => false)) await fitBtnPre.click();
    await page.waitForTimeout(200);
    await seedGalLoc.click({ position: { x: 24, y: 24 } });
    await page.waitForTimeout(320);
    await seedGalLoc.click({ position: { x: 24, y: 24 } });
    const addImgBtn = page.locator('#actions button[aria-label="添加图片"]').first();
    await addImgBtn.waitFor({ timeout: 10000 });
    const saveOp4 = waitNextOpSave('boardItem');
    const [fc] = await Promise.all([page.waitForEvent('filechooser'), addImgBtn.click()]);
    await fc.setFiles(webUploadPng2);
    await saveOp4;
    const tWebSaved4 = Date.now();
    coord.postLocal('w2a_4_saved', { galleryId: manifest.items.seedGallery.id });
    const seen4 = await coord.waitLocal('w2a_4_seen', 20000);
    const w2aElapsed4 = Math.max(0, seen4.serverTimeMs - tWebSaved4);
    timings.push({
      direction: 'web_to_android',
      step: 4,
      operation: 'web_append_gallery_image',
      itemId: manifest.items.seedGallery.id,
      webSavedMs: tWebSaved4,
      androidSeenMs: seen4.serverTimeMs,
      elapsedMs: w2aElapsed4,
      pass: w2aElapsed4 < 3000,
    });
    console.log(`[W->A #4 web_append_gallery_image] ${w2aElapsed4}ms`);

    // --- Phase C: Same-viewport Light & Dark screenshots with all panels closed ---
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
    'android-gallery-editor.png',
    'android-my-stickers.png',
  ];
  const missing = required.filter((f) => !existsSync(join(evidenceDir, f)));
  console.log('Side-by-side images generated in', screensDir, 'Missing required files:', missing.length ? missing : 'NONE');
  if (missing.length) process.exitCode = 1;
}

const { cmd, opts } = parseArgs(process.argv.slice(2));
const { baseUrl, fixturePath, evidenceDir, coordPort } = resolveOptions(opts);

if (cmd === 'seed') {
  await seedB5(baseUrl, fixturePath, evidenceDir);
} else if (cmd === 'run' || cmd === 'interop-web') {
  await runInteropAndWebScreenshots(baseUrl, evidenceDir, coordPort);
} else if (cmd === 'report') {
  buildReport(evidenceDir);
} else {
  console.error('Usage: board-b5-android-acceptance.mjs <seed|run|report> [--base-url URL] [--fixture PATH] [--evidence-dir DIR] [--coord-port PORT]');
  process.exit(1);
}
