#!/usr/bin/env node
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { deflateSync } from 'node:zlib';
import {
  appendFileSync,
  existsSync,
  mkdirSync,
  readFileSync,
  renameSync,
  writeFileSync,
} from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const evidence = resolve(
  process.env.B5_EVIDENCE_DIR || resolve(root, '.local/evidence/1205-native-B5-ios'),
);
const fixture = JSON.parse(
  readFileSync(
    resolve(
      process.env.JOURNEY_FIXTURE_PATH || resolve(root, '.local/mobile-acceptance/fixture.json'),
    ),
    'utf8',
  ),
);
const origin = fixture.serverURL.replace(/\/+$/, '');
const receiptPath = resolve(
  process.env.JOURNEY_ACCEPTANCE_RECEIPTS || resolve(evidence, 'operation-receipts.jsonl'),
);
const mode = process.argv[2];
mkdirSync(evidence, { recursive: true });
const sleep = (ms) => new Promise((resolveSleep) => setTimeout(resolveSleep, ms));
function save(name, value) {
  const target = resolve(evidence, name);
  const temporary = target + '.' + process.pid + '.tmp';
  writeFileSync(temporary, JSON.stringify(value, null, 2) + '\n');
  renameSync(temporary, target);
}
const read = (name) => JSON.parse(readFileSync(resolve(evidence, name), 'utf8'));
const log = (line) => {
  appendFileSync(resolve(evidence, 'timeline.log'), new Date().toISOString() + ' ' + line + '\n');
  console.log(line);
};
async function api() {
  let cookie = '',
    csrf = '';
  const request = async (path, method = 'GET', body, mime, binary = false) => {
    const response = await fetch(origin + path, {
      method,
      headers: {
        Origin: origin,
        ...(cookie ? { Cookie: cookie } : {}),
        ...(csrf ? { 'X-CSRF-Token': csrf } : {}),
        ...(body === undefined ? {} : { 'Content-Type': mime || 'application/json' }),
      },
      ...(body === undefined ? {} : { body: mime ? body : JSON.stringify(body) }),
    });
    cookie = response.headers.get('set-cookie')?.split(';')[0] || cookie;
    if (response.status === 204) return null;
    if (binary && response.ok) {
      const bytes = Buffer.from(await response.arrayBuffer());
      return { mime: response.headers.get('content-type'), bytes: bytes.length };
    }
    const data = await response.json();
    assert(response.ok, `${method} ${path}: ${JSON.stringify(data)}`);
    csrf = data.csrfToken || csrf;
    return data;
  };
  await request('/api/auth/login', 'POST', {
    identifier: fixture.identifier,
    password: fixture.password,
  });
  return request;
}
const itemsPath = `/api/trips/${fixture.tripId}/boards/default-board/items`;
const tripPath = `/api/trips/${fixture.tripId}`;
const assetsPath = tripPath + '/assets';
const mediaDir = resolve(evidence, 'test-media');
const files = {
  horizontal: { name: 'journey-blue.png', mimeType: 'image/png', width: 320, height: 210 },
  vertical: { name: 'journey-green.png', mimeType: 'image/png', width: 230, height: 320 },
  transparent: { name: 'journey-coral.png', mimeType: 'image/png', width: 210, height: 210 },
  gif: { name: 'journey-motion.gif', mimeType: 'image/gif', width: 32, height: 24 },
};

function pngChunk(type, body) {
  const length = Buffer.alloc(4);
  length.writeUInt32BE(body.length);
  const bytes = Buffer.concat([Buffer.from(type), body]);
  let crc = 0xffffffff;
  for (const byte of bytes) {
    crc ^= byte;
    for (let bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
  }
  const suffix = Buffer.alloc(4);
  suffix.writeUInt32BE((crc ^ 0xffffffff) >>> 0);
  return Buffer.concat([length, bytes, suffix]);
}

function samplePNG(width, height, color, alpha = false) {
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width);
  header.writeUInt32BE(height, 4);
  header[8] = 8;
  header[9] = 6;
  const stride = 4 * width + 1;
  const pixels = Buffer.alloc(stride * height);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const offset = stride * y + 4 * x + 1;
      const band = (Math.sin((x / width) * Math.PI * 2) + Math.cos((y / height) * Math.PI)) * 20;
      const center = (x / width - 0.5) ** 2 + (y / height - 0.5) ** 2;
      for (const [channel, value] of color.entries())
        pixels[offset + channel] = Math.max(
          0,
          Math.min(255, value + band + (center < 0.042 ? 50 : 0)),
        );
      pixels[offset + 3] = alpha && center > 0.18 ? 0 : 255;
    }
  }
  return Buffer.concat([
    Buffer.from('89504e470d0a1a0a', 'hex'),
    pngChunk('IHDR', header),
    pngChunk('IDAT', deflateSync(pixels)),
    pngChunk('IEND', Buffer.alloc(0)),
  ]);
}

function sampleGIF() {
  const { width, height } = files.gif;
  const data = [
    Buffer.from('GIF89a'),
    Buffer.from([
      width,
      0,
      height,
      0,
      0x81,
      0,
      0,
      30,
      53,
      112,
      242,
      204,
      101,
      45,
      186,
      161,
      226,
      122,
      115,
    ]),
    Buffer.from('21ff0b4e45545343415045322e300301000000', 'hex'),
  ];
  for (const phase of [0, 1]) {
    data.push(
      Buffer.from([0x21, 0xf9, 4, 4, 28, 0, 0, 0, 0x2c, 0, 0, 0, 0, width, 0, height, 0, 0, 2]),
    );
    const codes = [];
    for (let y = 0; y < height; y++)
      for (let x = 0; x < width; x++)
        codes.push(4, (Math.floor(x / 8) + Math.floor(y / 8) + phase) % 4);
    codes.push(5);
    const bytes = Buffer.alloc(Math.ceil((codes.length * 3) / 8));
    for (const [index, code] of codes.entries()) {
      const offset = index * 3;
      bytes[offset >> 3] |= code << (offset & 7);
      if ((offset & 7) > 5) bytes[(offset >> 3) + 1] |= code >> (8 - (offset & 7));
    }
    for (let index = 0; index < bytes.length; index += 255) {
      const block = bytes.subarray(index, index + 255);
      data.push(Buffer.from([block.length]), block);
    }
    data.push(Buffer.from([0]));
  }
  return Buffer.concat([...data, Buffer.from([0x3b])]);
}

function prepareFiles() {
  mkdirSync(mediaDir, { recursive: true });
  const inputs = [
    ['horizontal', [46, 120, 170]],
    ['vertical', [62, 151, 102]],
    ['transparent', [185, 76, 68]],
  ];
  for (const [name, color] of inputs) {
    const { width, height, name: filename } = files[name];
    writeFileSync(
      resolve(mediaDir, filename),
      samplePNG(width, height, color, name === 'transparent'),
    );
  }
  writeFileSync(resolve(mediaDir, files.gif.name), sampleGIF());
}

function formFile(kind) {
  const { name, mimeType } = files[kind];
  return { name, mimeType, buffer: readFileSync(resolve(mediaDir, name)) };
}

async function seed() {
  prepareFiles();
  const request = await api();
  const starting = (await request(itemsPath)).items.filter((row) => row.state === 'active');
  assert.equal(starting.length, 0, 'Seed a fresh B5 test trip');
  const create = await operations(request);
  const id = {};
  const photos = {};
  for (const [kind, spec] of Object.entries(files)) {
    const assetId = randomUUID();
    const endpoint = assetsPath + '/' + assetId;
    await request(endpoint + '?variant=full', 'PUT', formFile(kind).buffer, spec.mimeType);
    await request(
      endpoint + '?variant=thumb',
      'PUT',
      kind === 'gif' ? samplePNG(spec.width, spec.height, [30, 53, 112]) : formFile(kind).buffer,
      'image/png',
    );
    photos[kind] = {
      assetId,
      mime: spec.mimeType,
      width: spec.width,
      height: spec.height,
      animated: kind === 'gif',
    };
  }
  const stickerID = randomUUID();
  await request(
    `/api/me/stickers/${stickerID}?w=210&h=210`,
    'PUT',
    formFile('transparent').buffer,
    'image/png',
  );
  const crop = { x: 0, y: 0, zoom: 1 };
  const seeds = [
    [
      'picture',
      0,
      0,
      320,
      210,
      { type: 'image', ...photos.horizontal, caption: '' },
      { frameStyle: 'none' },
    ],
    [
      'animate',
      355,
      0,
      180,
      135,
      { type: 'image', ...photos.gif, caption: '' },
      { frameStyle: 'tape' },
    ],
    [
      'gallery',
      0,
      250,
      320,
      240,
      {
        type: 'gallery',
        images: [photos.vertical, photos.transparent].map((photo) => ({ ...photo, crop })),
      },
      { ratio: '4:3' },
    ],
    [
      'sticker',
      355,
      180,
      140,
      140,
      { type: 'image', ...photos.transparent, caption: '' },
      { frameStyle: 'sticker' },
    ],
  ];
  for (const [name, x, y, w, h, content, style] of seeds)
    id[name] = await create('create', {
      boardId: 'default-board',
      z: Object.keys(id).length + 1,
      frame: { x, y, w, h, rotation: 0, scale: 1 },
      content,
      style,
    });
  save('manifest.json', {
    ids: id,
    stickerID,
    photos,
    fixture: { tripId: fixture.tripId, serverURL: origin },
    objects: (await request(itemsPath)).items,
  });
  log('Prepared PNG, transparency, GIF and gallery fixture objects');
}

async function operations(request) {
  const lease = await request('/api/clock', 'POST', { deviceId: randomUUID() });
  const originTime = performance.now();
  return async (kind, patch, existing) => {
    const objectId = existing?.id || randomUUID();
    const reply = await request(tripPath + '/operations', 'POST', {
      kind,
      objectType: 'boardItem',
      id: randomUUID(),
      objectId,
      patch,
      ...(existing ? { generation: existing.generation } : {}),
      clock: {
        leaseId: lease.leaseId,
        elapsedMs: performance.now() - originTime,
        uncertaintyMs: 0,
      },
    });
    assert.equal(reply.receipt?.changed, true, kind + ' ' + objectId);
    return objectId;
  };
}

async function activeObjects(request) {
  return (await request(itemsPath)).items.filter((row) => row.state === 'active');
}

async function prepareCapture() {
  const request = await api();
  const change = await operations(request);
  const ids = Object.values(read('manifest.json').ids);
  for (const item of await activeObjects(request))
    if (!ids.includes(item.id)) await change('delete', undefined, item);
  assert.equal((await activeObjects(request)).length, ids.length);
  log('The comparison contains just the four B5 media fixtures');
}

async function prepareActions() {
  await prepareCapture();
  const manifest = read('manifest.json');
  const request = await api();
  const change = await operations(request);
  const objects = await activeObjects(request);
  for (const id of [manifest.ids.picture, manifest.ids.gallery]) {
    const existing = objects.find((row) => row.id === id);
    const original = manifest.objects.find((row) => row.id === id).payload;
    const { content, style, frame } = original;
    if (
      ['content', 'style', 'frame'].some(
        (key) => JSON.stringify(existing.payload[key]) !== JSON.stringify(original[key]),
      )
    )
      await change('patch', { content, style, frame }, existing);
  }

  const accountStickers = (await request('/api/session')).user.preferences.stickers;
  const photo = manifest.photos.horizontal;
  for (const sticker of accountStickers) {
    if (
      sticker.id !== manifest.stickerID &&
      sticker.width === photo.width &&
      sticker.height === photo.height
    )
      await request('/api/me/stickers/' + sticker.id, 'DELETE');
  }
  log('Reset the dedicated B5 action fixture after timing');
}

function waitForFile(name, timeout) {
  return waitFor(() => (existsSync(resolve(evidence, name)) ? read(name) : null), timeout);
}

function mediaReceipt(startedAt, type, matches = () => true) {
  return waitFor(() =>
    receipts().find(
      (row) =>
        row.status === 200 &&
        row.receipt?.changed &&
        row.responseFinishedAt >= startedAt &&
        row.operation?.kind === 'create' &&
        row.operation?.objectType === 'boardItem' &&
        row.operation?.patch?.content?.type === type &&
        matches(row.operation.patch),
    ),
  );
}

async function renderedInWeb(page, id, type) {
  const image = page.locator(`#items > [data-item-id="${id}"].item-${type} img`).first();
  await image.waitFor({ state: 'visible', timeout: 10000 });
  await page.waitForFunction(
    (id) => {
      const image = document.querySelector(`#items > [data-item-id="${id}"] img`);
      return image?.complete && image.naturalWidth > 0;
    },
    id,
    { timeout: 10000 },
  );
  return { observedAt: Date.now(), source: await image.getAttribute('src') };
}

async function webObserve() {
  const { browser, page } = await openWeb();
  const observations = [];
  const request = await api();
  try {
    save('web-ready.json', { at: Date.now() });
    for (let index = 1; index <= 3; index++) {
      const number = String(index).padStart(3, '0');
      const { type, startedAt } = await waitForFile(`native-step-${number}.json`);
      const accepted = await mediaReceipt(startedAt, type);
      const objectId = accepted.operation.objectId;
      const rendered = await renderedInWeb(page, objectId, type);
      const elapsedMs = Math.max(0, rendered.observedAt - accepted.responseFinishedAt);
      assert(elapsedMs <= 3000, `iOS to Web ${type} took ${elapsedMs} ms`);
      const assets = await describeAssets(request, accepted.operation.patch.content);
      if (type === 'gallery') assert(assets.length >= 2);
      const row = {
        type,
        objectId,
        ...rendered,
        elapsedMs,
        responseFinishedAt: accepted.responseFinishedAt,
        operation: accepted.operation,
        assets,
      };
      observations.push(row);
      save(`native-ack-${number}.json`, row);
      log(`iOS → Web ${type}: ${elapsedMs} ms, ${objectId}`);
    }
    save('native-to-web.json', { observations });
  } finally {
    await browser.close();
  }
}

async function webEdit() {
  const { browser, page } = await openWeb();
  const observations = [];
  const request = await api();
  try {
    await waitForFile('native-receiver-ready.json');
    for (const [step, type, kinds] of [
      [1, 'image', ['transparent']],
      [2, 'gallery', ['horizontal', 'vertical']],
      [3, 'image', ['gif']],
    ]) {
      const number = String(step).padStart(3, '0');
      let startedAt;
      if (type === 'gallery') {
        await page.locator('#toolbar button[data-tool="sticker"]').click();
        const panel = page.locator('#panel');
        await panel.getByRole('tab', { name: '小组件' }).click();
        const pick = page.waitForEvent('filechooser');
        await panel.getByRole('button', { name: '添加图库' }).click();
        const chooser = await pick;
        startedAt = Date.now();
        await chooser.setFiles(kinds.map(formFile));
      } else {
        startedAt = Date.now();
        await page
          .locator('input[type=file][aria-label="上传图片"]')
          .setInputFiles(formFile(kinds[0]));
      }
      const accepted = await mediaReceipt(startedAt, type);
      const objectId = accepted.operation.objectId;
      const content = accepted.operation.patch.content;
      if (step === 3) assert(content.animated && content.mime === 'image/gif');
      const assetId = type === 'gallery' ? content.images[0].assetId : content.assetId;
      save(`web-step-${number}.json`, {
        type,
        objectId,
        assetId,
        responseFinishedAt: accepted.responseFinishedAt,
      });
      const native = await waitForFile(`web-observed-${number}.json`, 15000);
      assert.equal(native.objectId, objectId);
      const elapsedMs = Math.max(0, native.observedAt - accepted.responseFinishedAt);
      assert(elapsedMs <= 3000, `Web to iOS ${type} took ${elapsedMs} ms`);
      const assets = await describeAssets(request, content);
      observations.push({
        ...native,
        type,
        elapsedMs,
        operation: accepted.operation,
        assets,
        responseFinishedAt: accepted.responseFinishedAt,
      });
      log(`Web → iOS ${type}: ${elapsedMs} ms, ${objectId}`);
    }
    save('web-to-native.json', { observations });
  } finally {
    await browser.close();
  }
}

async function describeAssets(request, content) {
  const photos = content.type === 'gallery' ? content.images : [content];
  return Promise.all(
    photos.map(async ({ assetId, mime, animated }) => {
      const path = assetsPath + '/' + assetId;
      const full = await request(path + '?variant=full', 'GET', undefined, undefined, true);
      const thumb = await request(path + '?variant=thumb', 'GET', undefined, undefined, true);
      assert.equal(full.mime, mime);
      assert(full.bytes <= (animated ? 5 * 1024 * 1024 : 1.5 * 1024 * 1024));
      assert(thumb.bytes <= 300 * 1024 && thumb.mime !== 'image/gif');
      return { assetId, animated, full, thumb };
    }),
  );
}

async function verifyActions() {
  const request = await api();
  const native = read('native-actions.json');
  const manifest = read('manifest.json');
  const receipt = await waitFor(
    () =>
      receipts().find(
        (row) =>
          row.status === 200 &&
          row.receipt?.changed &&
          row.responseFinishedAt >= native.startedAt &&
          row.operation?.kind === 'create' &&
          row.operation?.patch?.style?.frameStyle === 'sticker',
      ),
    20000,
  );
  const items = await activeObjects(request);
  const image = items.find((row) => row.id === manifest.ids.picture);
  const gallery = items.find((row) => row.id === manifest.ids.gallery);
  assert.equal(image.payload.style.frameStyle, 'polaroid');
  assert(gallery.payload.content.images[0].crop.zoom > 1);
  assert.notEqual(gallery.payload.style.ratio, '4:3');
  const placed = items.find((row) => row.id === receipt.operation.objectId);
  assert(placed?.payload.content.assetId);
  assert.equal(Math.max(placed.payload.frame.w, placed.payload.frame.h), 140);
  save('media-actions-objects.json', {
    native,
    image,
    gallery,
    placed,
    pastedAssets: await describeAssets(request, placed.payload.content),
    accountStickers: (await request('/api/session')).user.preferences.stickers,
  });
  log('Verified image frame, gallery crop and ratio, and account sticker copied to trip assets');
}

async function verifyAccountActions() {
  const request = await api();
  const native = read('native-account-actions.json');
  const items = (await request('/api/session')).user.preferences.stickers;
  assert(items.some((item) => item.id === native.seededStickerId));
  assert(!items.some((item) => item.id === native.uploadedStickerId));
  save('account-sticker-objects.json', { native, accountStickers: items });
  log('Verified that native account upload and removal preserved the seeded sticker');
}

async function openWeb({ deviceScaleFactor = 1 } = {}) {
  const { assertBrowserLaunchAllowed, launchChrome } = await import(
    pathToFileURL(resolve(root, 'app/scripts/browser-runtime.mjs'))
  );
  assertBrowserLaunchAllowed();
  const browser = await launchChrome();
  const context = await browser.newContext({
    viewport: { width: 1440, height: 1000 },
    locale: 'zh-CN',
    deviceScaleFactor,
    timezoneId: 'Asia/Shanghai',
    colorScheme: 'light',
  });
  const page = await context.newPage();
  const request = await api();
  const { trip } = await request(`/api/trips/${fixture.tripId}`);
  await page.goto(origin);
  await page.getByLabel('手机号或邮箱').fill(fixture.identifier);
  await page.getByLabel('密码', { exact: true }).fill(fixture.password);
  await page.getByRole('button', { name: '登录并继续' }).click();
  const tripCard = page.locator('.trip-card, .continue-card').filter({
    has: page.getByRole('heading', { name: trip.name, exact: true }),
  });
  await tripCard.click({ timeout: 30000 });
  const loaded = page.waitForResponse(
    (response) => new URL(response.url()).pathname === itemsPath && response.ok(),
  );
  await page.locator('nav button[aria-label="白板"]:visible').first().click();
  await loaded;
  await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 30000 });
  await page.evaluate(() => document.fonts.ready);
  await page.keyboard.press('Escape');
  const close = page.locator('#panel button[aria-label="关闭"]').first();
  if (await close.isVisible().catch(() => false)) await close.click();
  await page.getByRole('button', { name: '适应全板', exact: true }).click();
  return { browser, page };
}
const receipts = () =>
  existsSync(receiptPath)
    ? readFileSync(receiptPath, 'utf8').split('\n').filter(Boolean).map(JSON.parse)
    : [];
async function waitFor(predicate, timeout = 180000) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const value = predicate();
    if (value) return value;
    await sleep(30);
  }
  throw Error('Timed out waiting for B5 UI acceptance event');
}
function simulatorViewport() {
  const udid = process.env.B5_SIMULATOR_UDID;
  assert(udid, 'B5_SIMULATOR_UDID is required for the matching Web screenshot');
  const bundleID = 'wang.jscloud.journey.ios';
  const data = execFileSync('xcrun', ['simctl', 'get_app_container', udid, bundleID, 'data'], {
    encoding: 'utf8',
    env: { ...process.env, DEVELOPER_DIR: '/Applications/Xcode.app/Contents/Developer' },
  }).trim();
  const preferences = resolve(data, 'Library/Preferences', bundleID + '.plist');
  const keySuffix = `/${fixture.tripId}/default-board`;
  const value = execFileSync(
    'python3',
    [
      '-c',
      `
import plistlib
import sys

with open(sys.argv[1], 'rb') as source:
    preferences = plistlib.load(source)
matches = [value for key, value in preferences.items()
           if key.startswith('journey.boardViewport/') and key.endswith(sys.argv[2])]
if len(matches) != 1:
    raise SystemExit('Expected one saved viewport for the B5 fixture trip')
sys.stdout.buffer.write(matches[0])
`,
      preferences,
      keySuffix,
    ],
    { encoding: 'utf8' },
  );
  const view = JSON.parse(value);
  assert(Number.isFinite(view.x) && Number.isFinite(view.y) && view.k > 0);
  return view;
}
async function captureWeb() {
  const { browser, page } = await openWeb({ deviceScaleFactor: 3 });
  try {
    const { stage, screen } = read('native-ready.json');
    const view = simulatorViewport();
    const items = (await (await api())(itemsPath)).items.filter((item) => item.state === 'active');
    assert.equal(items.length, 4, 'Prepare the same four comparison media objects on both clients');
    await Promise.all(items.map((item) => renderedInWeb(page, item.id, item.payload.content.type)));
    save('comparison-viewport.json', { stage, view, screen });
    await page.setViewportSize({
      width: Math.round(stage.width),
      height: Math.round(stage.height),
    });
    await page.addStyleTag({
      content: `
      html,body,#root { width:100%; height:100%; overflow:hidden!important; }
      #stage { position:fixed!important; inset:0!important; width:${stage.width}px!important; height:${stage.height}px!important; border-radius:0!important; z-index:2147483647!important; }
      .board-container > :not(#stage), .app-shell aside, .app-shell header, .map-trip-title, .mobile-nav, .bottom-nav { display:none!important; }
    `,
    });
    const canvas = page.locator('#stage'),
      world = page.locator('#world');
    const transform = () =>
      world.evaluate((node) => {
        const matrix = new DOMMatrix(getComputedStyle(node).transform);
        return { x: matrix.e, y: matrix.f, k: matrix.a };
      });
    let current = await transform();
    await canvas.dispatchEvent('wheel', {
      deltaY: -Math.log(view.k / current.k) / 0.005,
      clientX: 0,
      clientY: 0,
      ctrlKey: true,
    });
    current = await transform();
    await canvas.dispatchEvent('wheel', {
      deltaX: current.x - view.x,
      deltaY: current.y - view.y,
    });
    for (const scheme of ['light', 'dark']) {
      await page.emulateMedia({ colorScheme: scheme });
      await page.evaluate(
        ({ scheme, view }) => {
          document.documentElement.dataset.theme = scheme;
          document.documentElement.dataset.palette = 'forest';
          const stage = document.querySelector('#stage');
          stage.style.setProperty('--grid-x', `${view.x}px`);
          stage.style.setProperty('--grid-y', `${view.y}px`);
          stage.style.setProperty('--grid-size', `${(view.k < 0.4 ? 48 : 24) * view.k}px`);
          document.querySelector('#world').style.transform =
            `translate(${view.x}px, ${view.y}px) scale(${view.k})`;
          document
            .querySelectorAll('.box,.group-box,.section-hint')
            .forEach((element) => (element.style.display = 'none'));
        },
        { scheme, view },
      );
      await page.evaluate(
        () => new Promise((accept) => requestAnimationFrame(() => requestAnimationFrame(accept))),
      );
      await canvas.screenshot({
        path: resolve(evidence, `web-board-${scheme}.png`),
      });
    }
    save('comparison-objects.json', {
      capturedAt: Date.now(),
      objects: items,
    });
    log('Captured web light/dark at the native stage viewport');
  } finally {
    await browser.close();
  }
}
function compare() {
  const ready = read('native-ready.json');
  for (const scheme of ['light', 'dark']) {
    execFileSync('swift', [
      resolve(root, 'mobile/tools/b2-ios-crop-stage.swift'),
      resolve(evidence, `ios-board-${scheme}-full.png`),
      resolve(evidence, `ios-board-${scheme}.png`),
      ...[
        ready.stage.x,
        ready.stage.y,
        ready.stage.width,
        ready.stage.height,
        ready.screen.width,
      ].map(String),
    ]);
    execFileSync('swift', [
      resolve(root, 'mobile/tools/b2-ios-side-by-side.swift'),
      resolve(evidence, `web-board-${scheme}.png`),
      'Web',
      resolve(evidence, `ios-board-${scheme}.png`),
      'iOS',
      resolve(evidence, `side-by-side-${scheme}.png`),
    ]);
  }
  log('Created light and dark web/iOS comparison pairs');
}
function runTests(testSelector, extraEnvironment = {}) {
  const udid = process.env.B5_SIMULATOR_UDID;
  assert(udid, 'B5_SIMULATOR_UDID is required for UI test modes');
  const result = resolve(evidence, `${mode}-${Date.now()}.xcresult`);
  execFileSync(
    '/Applications/Xcode.app/Contents/Developer/usr/bin/xcodebuild',
    [
      'test',
      '-project',
      resolve(root, 'mobile/ios/Journey.xcodeproj'),
      '-scheme',
      'Journey',
      '-destination',
      `platform=iOS Simulator,id=${udid}`,
      '-derivedDataPath',
      resolve(process.env.B5_DERIVED_DATA_PATH || resolve(root, '.local/ios')),
      '-parallel-testing-enabled',
      'NO',
      '-resultBundlePath',
      result,
      `-only-testing:${testSelector}`,
      'CODE_SIGNING_ALLOWED=NO',
    ],
    {
      cwd: root,
      env: {
        ...process.env,
        DEVELOPER_DIR: '/Applications/Xcode.app/Contents/Developer',
        TEST_RUNNER_B5_EVIDENCE_DIR: evidence,
        TEST_RUNNER_JOURNEY_FIXTURE_JSON: JSON.stringify(fixture),
        ...extraEnvironment,
      },
      stdio: 'inherit',
    },
  );
  log(`${testSelector} passed, result ${result}`);
}
async function runUnit() {
  const request = await api();
  // The real-server test creates board objects, so keep it off the comparison board.
  const { trip } = await request('/api/trips', 'POST', {
    id: randomUUID(),
    name: 'B5 原生单测',
    destination: '南京',
    teamMode: 'equal',
    timezone: 'Asia/Shanghai',
    currency: 'CNY',
    startDate: '2026-11-07',
    dayCount: 2,
  });
  runTests('JourneyTests', {
    TEST_RUNNER_JOURNEY_TEST_BASE_URL: origin,
    TEST_RUNNER_JOURNEY_TEST_IDENTIFIER: fixture.identifier,
    TEST_RUNNER_JOURNEY_TEST_PASSWORD: fixture.password,
    TEST_RUNNER_JOURNEY_TEST_TRIP_ID: trip.id,
  });
}
const uiModes = {
  'ui-native': 'testNativeMediaAppearsOnWeb',
  'ui-receive': 'testWebMediaAppearsOnNative',
  'ui-actions': 'testFrameCropAndAccountSticker',
  'ui-account': 'testAccountUploadAndDeleteFromPhotos',
  'ui-camera': 'testCameraEntryPresentsTheSystemPicker',
  'ui-capture': 'testCaptureMediaComparison',
  'ui-voiceover': 'testVoiceOverCanOpenPhotos',
};
const modes = {
  seed,
  'prepare-files': prepareFiles,
  'prepare-capture': prepareCapture,
  'prepare-actions': prepareActions,
  'web-observe': webObserve,
  'web-edit': webEdit,
  'capture-web': captureWeb,
  compare,
  'verify-actions': verifyActions,
  'verify-account': verifyAccountActions,
  unit: runUnit,
  ...Object.fromEntries(
    Object.entries(uiModes).map(([name, test]) => [
      name,
      () => runTests(`JourneyUITests/BoardB5AcceptanceUITests/${test}`),
    ]),
  ),
};
assert(
  modes[mode],
  `Usage: node mobile/tools/board-b5-ios-acceptance.mjs <${Object.keys(modes).join('|')}>`,
);
await modes[mode]();
