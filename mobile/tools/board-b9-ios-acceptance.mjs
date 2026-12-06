#!/usr/bin/env node
// B9 iOS acceptance: board switching and management, 贴到白板 from the itinerary, map and
// ledger, and the whole-board PNG export, against the web client on a dedicated server.
// Usage: node mobile/tools/board-b9-ios-acceptance.mjs <mode>; see `modes` at the end.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import {
  appendFileSync,
  copyFileSync,
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  renameSync,
  statSync,
  writeFileSync,
} from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const evidence = resolve(process.env.B9_EVIDENCE_DIR || resolve(root, '.local/evidence/board-b9-ios'));
const fixture = JSON.parse(
  readFileSync(
    resolve(process.env.JOURNEY_FIXTURE_PATH || resolve(root, '.local/mobile-acceptance/fixture.json')),
    'utf8',
  ),
);
const origin = fixture.serverURL.replace(/\/+$/, '');
const receiptPath = resolve(process.env.JOURNEY_ACCEPTANCE_RECEIPTS || resolve(evidence, 'receipts.jsonl'));
const bundleID = 'wang.jscloud.journey.ios';
const developerDir = '/Applications/Xcode.app/Contents/Developer';
const mode = process.argv[2];
mkdirSync(evidence, { recursive: true });

const sleep = (ms) => new Promise((done) => setTimeout(done, ms));
function save(name, value) {
  const target = resolve(evidence, name);
  const temporary = `${target}.${process.pid}.tmp`;
  writeFileSync(temporary, JSON.stringify(value, null, 2) + '\n');
  renameSync(temporary, target);
}
const read = (name) => JSON.parse(readFileSync(resolve(evidence, name), 'utf8'));
const manifest = () => read('manifest.json');
const log = (line) => {
  appendFileSync(resolve(evidence, 'timeline.log'), `${new Date().toISOString()} ${line}\n`);
  console.log(line);
};
const tripPath = `/api/trips/${fixture.tripId}`;
const itemsPath = (board) => `${tripPath}/boards/${board}/items`;
const number = (step) => String(step).padStart(2, '0');
const exact = (text) => new RegExp(`^${text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`);

async function api() {
  let cookie = '';
  let csrf = '';
  const request = async (path, method = 'GET', body) => {
    const response = await fetch(origin + path, {
      method,
      headers: {
        Origin: origin,
        ...(cookie ? { Cookie: cookie } : {}),
        ...(csrf ? { 'X-CSRF-Token': csrf } : {}),
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    cookie = response.headers.get('set-cookie')?.split(';')[0] || cookie;
    if (response.status === 204) return null;
    const data = await response.json();
    assert(response.ok, `${method} ${path}: ${JSON.stringify(data)}`);
    csrf = data.csrfToken || csrf;
    return data;
  };
  await request('/api/auth/login', 'POST', { identifier: fixture.identifier, password: fixture.password });
  request.upload = async (path, bytes, type) => {
    const response = await fetch(origin + path, {
      method: 'PUT',
      headers: { Origin: origin, Cookie: cookie, 'X-CSRF-Token': csrf, 'Content-Type': type },
      body: bytes,
    });
    const data = await response.json();
    assert(response.ok, `PUT ${path}: ${JSON.stringify(data)}`);
    return data;
  };
  return request;
}

/** Operations with one lease: (objectType, kind, patch, existing) → objectId. */
async function operations(request) {
  const lease = await request('/api/clock', 'POST', { deviceId: randomUUID() });
  const started = performance.now();
  return async (objectType, kind, patch, existing) => {
    const objectId = existing?.id || randomUUID();
    const result = await request(`${tripPath}/operations`, 'POST', {
      id: randomUUID(),
      objectId,
      objectType,
      kind,
      ...(patch === undefined ? {} : { patch }),
      ...(existing ? { generation: existing.generation } : {}),
      clock: { leaseId: lease.leaseId, elapsedMs: performance.now() - started, uncertaintyMs: 0 },
    });
    assert.equal(result.receipt?.changed, true, `${objectType} ${kind} ${objectId}`);
    return objectId;
  };
}

const activeItems = async (request, board) =>
  (await request(itemsPath(board))).items.filter((row) => row.state === 'active');

/** pinWidgetToBoard's target: the first active board in snapshot order (days, then by id). */
async function pinTarget(name) {
  const snapshot = await (await api())(tripPath);
  const board = snapshot.objects.find((row) => row.kind === 'board' && row.state === 'active');
  const target = { boardId: board?.id ?? 'default-board', title: board?.payload?.title ?? '主白板', at: Date.now() };
  if (name) save(name, target);
  return target;
}

async function seed() {
  const request = await api();
  assert.equal((await activeItems(request, 'default-board')).length, 0, 'Use a fresh B9 fixture trip');
  const change = await operations(request);
  const add = (boardId, content, style, x, y, w, h, z) =>
    change('boardItem', 'create', { boardId, content, style, frame: { x, y, w, h, scale: 1 }, z });
  const comparisonIDs = [
    await add('default-board', { type: 'note', text: '白板切换与贴板' }, { color: 'yellow' }, 0, 0, 170, 120, 1),
    await add(
      'default-board',
      { type: 'stroke', tool: 'pen', points: [[0, 0], [75, 30], [140, 0]] },
      { color: 'blue', size: 8 },
      206, 85, 140, 42, 2,
    ),
  ];
  const snapshot = await request(tripPath);
  const first = (kind) => snapshot.objects.find((row) => row.kind === kind && row.state === 'active');
  const activity = first('activity');
  const favorite = first('favorite');
  assert(activity && favorite && first('expense'), 'The dev server seeds an activity, a favorite and an expense');

  // Pins go to the first active board in snapshot order, which the server sorts by id: this
  // id sorts after default-board, so the comparison board receives the pins.
  const exportBoardID = await change('board', 'create', { title: '导出验收', order: 1 }, {
    id: `f${randomUUID().slice(1)}`,
  });
  // A 1×1 red (#ff0400) RGB PNG far from the other objects: the export must cover every object.
  const png = Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR42mP4z8IAAAMJAQRp4sXLAAAAAElFTkSuQmCC',
    'base64',
  );
  const assetId = randomUUID();
  for (const variant of ['full', 'thumb']) {
    const upload = await request.upload(`${tripPath}/assets/${assetId}?variant=${variant}`, png, 'image/png');
    assert.equal(upload.assetId ?? upload.id, assetId, JSON.stringify(upload));
  }
  const exportIDs = [
    await add(exportBoardID, { type: 'note', text: '导出保留便签字' }, { color: 'green' }, -40, -20, 180, 120, 1),
    await add(
      exportBoardID,
      { type: 'stroke', tool: 'pen', points: [[0, 20], [200, 0], [230, 30]] },
      { color: 'purple', size: 8 },
      160, 150, 230, 50, 2,
    ),
    await add(
      exportBoardID,
      { type: 'image', assetId, mime: 'image/png', width: 1, height: 1, animated: false, caption: '' },
      { frameStyle: 'none' },
      2600, 900, 170, 150, 3,
    ),
  ];
  const after = await request(tripPath);
  const boards = after.objects.filter((row) => row.kind === 'board' && row.state === 'active');
  assert.equal(boards[0].id, 'default-board', 'Pins go to the first active board, the default one');
  save('manifest.json', {
    fixture: { tripId: fixture.tripId, serverURL: origin },
    tripName: after.trip.name,
    activity: activity.id,
    activityTitle: activity.payload.title,
    day: activity.payload.dayId,
    favorite: favorite.id,
    favoriteTitle: favorite.payload.name,
    comparisonIDs,
    exportBoardID,
    exportBoardTitle: '导出验收',
    exportIDs,
    exportAssetID: assetId,
    boards: boards.map((row) => ({ id: row.id, title: row.payload.title, order: row.payload.order })),
  });
  log(`Seeded the default board and 「导出验收」 with an image at x 2600 (${exportBoardID})`);
}

// MARK: - Receipts and files

const receipts = () =>
  existsSync(receiptPath)
    ? readFileSync(receiptPath, 'utf8').split('\n').filter(Boolean).map(JSON.parse)
    : [];
async function waitFor(predicate, timeout = 180000) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const value = await predicate();
    if (value) return value;
    await sleep(30);
  }
  throw Error('Timed out waiting for a B9 acceptance event');
}
const waitForFile = (name, timeout) =>
  waitFor(() => (existsSync(resolve(evidence, name)) ? read(name) : null), timeout);
const accepted = (startedAt, match) =>
  waitFor(() =>
    receipts().find(
      (row) => row.status === 200 && row.receipt?.changed && row.responseFinishedAt >= startedAt && match(row.operation),
    ),
  );
const pinReceipt = (startedAt, kind) =>
  accepted(
    startedAt,
    (op) => op?.kind === 'create' && op.objectType === 'boardItem' && op.patch?.content?.kind === kind,
  );
const boardReceipt = (startedAt, kind) =>
  accepted(startedAt, (op) => op?.kind === kind && op.objectType === 'board');

function validatePin(row, kind, target) {
  const { patch } = row.operation;
  const data = manifest();
  const reference = {
    activity: { activityId: data.activity },
    day: { dayId: data.day },
    place: { favoriteId: data.favorite },
    expense: {},
  };
  assert.equal(patch.boardId, target);
  assert.equal(patch.z, 1);
  assert.deepEqual(patch.content, { type: 'widget', kind, ...reference[kind] });
  assert.equal(patch.style.size, kind === 'place' ? 'S' : 'M');
  assert.deepEqual(
    { x: patch.frame.x, y: patch.frame.y, w: patch.frame.w, h: patch.frame.h },
    { x: 200, y: 150, w: kind === 'place' ? 168 : 352, h: 168 },
  );
}

// MARK: - Web

async function openWeb({ deviceScaleFactor = 1, colorScheme = 'light' } = {}) {
  const { assertBrowserLaunchAllowed, launchChrome } = await import(
    pathToFileURL(resolve(root, 'app/scripts/browser-runtime.mjs'))
  );
  assertBrowserLaunchAllowed();
  const browser = await launchChrome();
  try {
    const context = await browser.newContext({
      viewport: { width: 1440, height: 1000 },
      locale: 'zh-CN',
      deviceScaleFactor,
      timezoneId: 'Asia/Shanghai',
      colorScheme,
      acceptDownloads: true,
    });
    const page = await context.newPage();
    await page.goto(origin);
    await page.getByLabel('手机号或邮箱').fill(fixture.identifier);
    await page.getByLabel('密码', { exact: true }).fill(fixture.password);
    await page.getByRole('button', { name: '登录并继续' }).click();
    const tripCard = page.locator('.trip-card, .continue-card').filter({
      has: page.getByRole('heading', { name: manifest().tripName, exact: true }),
    });
    await tripCard.click({ timeout: 30000 });
    await openWebBoard(page);
    return { browser, page };
  } catch (error) {
    await browser.close();
    throw error;
  }
}

async function openWebBoard(page) {
  await page.locator('nav button[aria-label="白板"]:visible').first().click();
  await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 30000 });
  await page.evaluate(() => document.fonts.ready);
  await page.keyboard.press('Escape');
  const close = page.locator('#panel button[aria-label="关闭"]').first();
  if (await close.isVisible().catch(() => false)) await close.click();
}

async function switchWebBoard(page, title) {
  const switcher = page.locator('#top-left .switcher-button');
  if ((await switcher.innerText()).includes(title)) return;
  await switcher.click();
  await page.getByRole('menuitemradio', { name: title }).click();
  await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 30000 });
  assert((await switcher.innerText()).includes(title));
}

async function webObserve() {
  const { browser, page } = await openWeb();
  try {
    const data = manifest();
    const target = await pinTarget('pin-target-native.json');
    assert.equal(target.boardId, 'default-board');
    await switchWebBoard(page, '主白板');
    await page.locator(`#items > [data-item-id="${data.comparisonIDs[0]}"]`).waitFor({ state: 'visible' });
    await waitForFile('native-ready.json');
    save('web-ready.json', { at: Date.now() });
    const observations = [];
    for (let step = 1; step <= 4; step++) {
      const source = await waitForFile(`native-step-${number(step)}.json`);
      const row = await pinReceipt(source.startedAt, source.kind);
      validatePin(row, source.kind, target.boardId);
      const objectId = row.operation.objectId;
      const card = page.locator(`#items > [data-item-id="${objectId}"] .widget-frame`);
      await card.waitFor({ state: 'visible' });
      const observedAt = Date.now();
      const elapsedMs = Math.max(0, observedAt - row.responseFinishedAt);
      const result = { step, kind: source.kind, objectId, observedAt, elapsedMs, text: await card.innerText(), accepted: row };
      observations.push(result);
      save(`native-ack-${number(step)}.json`, result);
      assert(elapsedMs <= 3000, `iOS → web ${source.kind} took ${elapsedMs} ms`);
      log(`iOS → web 贴到白板 ${source.kind} ${elapsedMs} ms, ${objectId}`);
    }
    await page.locator('#stage').screenshot({ path: resolve(evidence, 'web-native-pins.png') });

    // Board management is watched in the open switcher menu.
    await page.locator('#top-left .switcher-button').click();
    const titles = page.locator('.switcher-menu .board-row .ellipsis');
    await titles.first().waitFor({ state: 'visible' });
    let title = '';
    for (const [index, kind] of ['create', 'patch', 'delete', 'restore'].entries()) {
      const step = index + 5;
      const source = await waitForFile(`native-step-${number(step)}.json`);
      const row = await boardReceipt(source.startedAt, kind);
      const previous = title;
      if (kind === 'create' || kind === 'patch') title = row.operation.patch.title;
      const shown = titles.filter({ hasText: exact(title) });
      await shown.waitFor({ state: kind === 'delete' ? 'detached' : 'visible' });
      if (kind === 'patch') await titles.filter({ hasText: exact(previous) }).waitFor({ state: 'detached' });
      const observedAt = Date.now();
      const elapsedMs = Math.max(0, observedAt - row.responseFinishedAt);
      const listed = await titles.allInnerTexts();
      const result = { step, kind, objectId: row.operation.objectId, title, listed, observedAt, elapsedMs, accepted: row };
      observations.push(result);
      if (kind === 'patch') {
        await page.locator('.switcher-menu').screenshot({ path: resolve(evidence, 'web-switcher-native-board.png') });
      }
      save(`native-ack-${number(step)}.json`, result);
      assert(elapsedMs <= 3000, `iOS → web board ${kind} took ${elapsedMs} ms`);
      log(`iOS → web board ${kind} 「${title}」 ${elapsedMs} ms, listed ${listed.join(' / ')}`);
    }
    await waitForFile('native-complete.json');
    save('native-to-web.json', { observations });
  } finally {
    await browser.close();
  }
}

async function webEdit() {
  const { browser, page } = await openWeb();
  try {
    const data = manifest();
    await waitForFile('native-receiver-ready.json');
    const target = read('pin-target-receive.json');
    assert.deepEqual((await pinTarget()).boardId, target.boardId);
    const observations = [];
    const observe = async (step, row, extra = {}) => {
      save(`web-step-${number(step)}.json`, {
        objectId: row.operation.objectId,
        kind: row.operation.kind,
        responseFinishedAt: row.responseFinishedAt,
        ...extra,
      });
      const result = await waitForFile(`web-observed-${number(step)}.json`, 30000);
      const elapsedMs = Math.max(0, result.observedAt - row.responseFinishedAt);
      assert.equal(result.objectId, row.operation.objectId);
      observations.push({ step, ...extra, ...result, elapsedMs, accepted: row });
      assert(elapsedMs <= 3000, `web → iOS step ${step} took ${elapsedMs} ms`);
      return elapsedMs;
    };
    for (const [index, kind] of ['activity', 'day', 'expense'].entries()) {
      await page.locator(`nav button[aria-label="${kind === 'expense' ? '费用' : '行程'}"]:visible`).first().click();
      let control;
      if (kind === 'activity') {
        const card = page.locator('article.activity-card').filter({ hasText: data.activityTitle });
        await card.locator('summary[aria-label^="活动更多操作"]').click();
        control = card.locator('button.pin-to-board-button');
      } else if (kind === 'day') {
        await page.getByRole('button', { name: '当天操作', exact: true }).click();
        control = page.locator('.pin-day-to-board-button:visible');
      } else {
        control = page.locator('.pin-to-board-button:visible');
      }
      await control.waitFor({ state: 'visible' });
      const startedAt = Date.now();
      await control.click();
      const row = await pinReceipt(startedAt, kind);
      validatePin(row, kind, target.boardId);
      await page.getByText('已贴到白板').first().waitFor({ state: 'visible' });
      const elapsedMs = await observe(index + 1, row, { pin: kind });
      log(`web → iOS 贴到白板 ${kind} ${Math.round(elapsedMs)} ms, ${row.operation.objectId}`);
    }

    await openWebBoard(page);
    await switchWebBoard(page, '主白板');
    const switcher = page.locator('#top-left .switcher-button');
    await switcher.click();
    await waitForFile('native-menu-open.json');
    let startedAt = Date.now();
    await page.getByRole('menuitem', { name: /新建白板/ }).click();
    const created = await boardReceipt(startedAt, 'create');
    let elapsedMs = await observe(4, created, { title: created.operation.patch.title });
    log(`web → iOS board create 「${created.operation.patch.title}」 ${Math.round(elapsedMs)} ms`);

    const title = 'B9 网页白板';
    await waitForFile('native-opened-web-board.json');
    const input = page.locator('.rename-form input');
    await input.fill(title);
    startedAt = Date.now();
    await page.locator('.rename-form button[type="submit"]').click();
    const renamed = await boardReceipt(startedAt, 'patch');
    elapsedMs = await observe(5, renamed, { title });
    log(`web → iOS board rename 「${title}」 ${Math.round(elapsedMs)} ms`);

    await switcher.click();
    await page.getByRole('menuitem', { name: /删除当前白板/ }).click();
    startedAt = Date.now();
    await page.locator('.confirm-delete button.danger-fill').click();
    const deleted = await boardReceipt(startedAt, 'delete');
    elapsedMs = await observe(6, deleted, { title });
    log(`web → iOS board delete 「${title}」 ${Math.round(elapsedMs)} ms`);
    save('web-to-native.json', { observations });
  } finally {
    await browser.close();
  }
}

// MARK: - Export

async function webExport() {
  const data = manifest();
  const files = {};
  for (const scheme of ['light', 'dark']) {
    const { browser, page } = await openWeb({ colorScheme: scheme });
    try {
      await page.evaluate((value) => {
        document.documentElement.dataset.theme = value;
        document.documentElement.dataset.palette = 'forest';
      }, scheme);
      await switchWebBoard(page, data.exportBoardTitle);
      for (const id of data.exportIDs) {
        await page.locator(`#items > [data-item-id="${id}"]`).waitFor({ state: 'attached' });
      }
      await page.locator('#top-left .switcher-button').click();
      const download = page.waitForEvent('download');
      await page.getByRole('menuitem', { name: /导出为图片/ }).click();
      const file = await download;
      const target = resolve(evidence, `web-export-${scheme}.png`);
      await file.saveAs(target);
      files[scheme] = { name: file.suggestedFilename(), ...pngInfo(target) };
      log(`Web exported ${files[scheme].width} × ${files[scheme].height} in ${scheme}, ${files[scheme].name}`);
    } finally {
      await browser.close();
    }
  }
  save('web-export.json', files);
}

function simulator() {
  const udid = process.env.B9_SIMULATOR_UDID;
  assert(udid, 'B9_SIMULATOR_UDID is required');
  return udid;
}
function simctl(...args) {
  return execFileSync('xcrun', ['simctl', ...args], {
    encoding: 'utf8',
    env: { ...process.env, DEVELOPER_DIR: developerDir },
  }).trim();
}
const dataContainer = () => simctl('get_app_container', simulator(), bundleID, 'data');

function pngInfo(file) {
  const png = readFileSync(file);
  assert.equal(png.subarray(0, 8).toString('hex'), '89504e470d0a1a0a');
  return { width: png.readUInt32BE(16), height: png.readUInt32BE(20), bytes: png.length };
}

async function pullExport() {
  const pulled = {};
  for (const scheme of ['light', 'dark']) {
    const source = await waitForFile(`native-export-${scheme}.json`, 600000);
    const directory = resolve(dataContainer(), 'tmp/BoardExports');
    const files = readdirSync(directory, { recursive: true })
      .filter((path) => String(path).endsWith('.png'))
      .map((path) => resolve(directory, String(path)));
    assert.equal(files.length, 1, `Only the latest export is kept: ${files.join(', ')}`);
    const [file] = files;
    assert(statSync(file).mtimeMs >= source.startedAt - 1000, 'Found only an older iOS export');
    const target = resolve(evidence, `ios-export-${scheme}.png`);
    copyFileSync(file, target);
    pulled[scheme] = { container: file, name: file.split('/').pop(), ...pngInfo(target), shown: source };
    save(`export-pulled-${scheme}.json`, pulled[scheme]);
    log(`Pulled the iOS ${scheme} export ${pulled[scheme].width} × ${pulled[scheme].height}, ${pulled[scheme].name}`);
  }
  save('ios-export.json', pulled);
}

async function verifyExport() {
  const data = manifest();
  const { exportScale, exportFileName } = await import(pathToFileURL(resolve(root, 'app/src/board-export.js')));
  const objects = await activeItems(await api(), data.exportBoardID);
  assert.deepEqual(objects.map((row) => row.id).sort(), [...data.exportIDs].sort());
  const frames = objects.map((row) => row.payload.frame);
  const left = Math.min(...frames.map((f) => f.x));
  const top = Math.min(...frames.map((f) => f.y));
  const W = Math.ceil(Math.max(...frames.map((f) => f.x + f.w)) - left + 128);
  const H = Math.ceil(Math.max(...frames.map((f) => f.y + f.h)) - top + 128);
  const scale = exportScale(W, H);
  const expected = { width: Math.round(W * scale), height: Math.round(H * scale) };
  const ios = read('ios-export.json');
  const web = read('web-export.json');
  const offset = { x: 64 - left, y: 64 - top };
  const at = (x, y) => ({ x: (x + offset.x) * scale, y: (y + offset.y) * scale });
  const [note, stroke, image] = data.exportIDs.map((id) => objects.find((row) => row.id === id).payload.frame);
  const probes = {
    samples: [
      { name: 'corner', ...at(left - 60, top - 60) },
      { name: 'image', ...at(image.x + image.w / 2, image.y + image.h / 2) },
      { name: 'paper', ...at(note.x + note.w / 2, note.y + note.h - 12) },
      { name: 'stroke', ...at(stroke.x + 100, stroke.y + 10) },
    ],
    regions: [
      {
        name: 'noteText',
        ...at(note.x + 12, note.y + 10),
        w: (note.w - 24) * scale,
        h: 40 * scale,
        reference: 'paper',
        threshold: 120,
      },
    ],
  };
  const results = {};
  for (const scheme of ['light', 'dark']) {
    assert.deepEqual({ width: ios[scheme].width, height: ios[scheme].height }, expected, `iOS ${scheme}`);
    assert.deepEqual({ width: web[scheme].width, height: web[scheme].height }, expected, `web ${scheme}`);
    // The device names the file by its own local day, which can differ from this Mac's; Node
    // follows a runtime TZ assignment (deleting it does not reset), so put the old zone back.
    const { startedAt, timeZone } = ios[scheme].shown;
    assert(timeZone, 'The UI test records the device time zone');
    const zone = process.env.TZ ?? Intl.DateTimeFormat().resolvedOptions().timeZone;
    process.env.TZ = timeZone;
    const fileName = exportFileName(data.tripName, data.exportBoardTitle, new Date(startedAt));
    process.env.TZ = zone;
    assert.equal(ios[scheme].name, fileName);
    const probe = (file) =>
      JSON.parse(
        execFileSync('swift', [resolve(root, 'mobile/tools/b9-ios-export-probe.swift'), file], {
          input: JSON.stringify(probes),
          encoding: 'utf8',
        }),
      );
    const native = probe(resolve(evidence, `ios-export-${scheme}.png`));
    const browser = probe(resolve(evidence, `web-export-${scheme}.png`));
    const difference = JSON.parse(
      execFileSync(
        'swift',
        [
          resolve(root, 'mobile/tools/b9-ios-export-probe.swift'),
          '--compare',
          resolve(evidence, `ios-export-${scheme}.png`),
          resolve(evidence, `web-export-${scheme}.png`),
        ],
        { encoding: 'utf8' },
      ),
    );
    for (const [name, result] of [['iOS', native], ['web', browser]]) {
      const [r, g, b] = result.samples.image.rgb;
      assert(r > 200 && g < 70 && b < 70, `${name} ${scheme} draws the far image red: ${result.samples.image.hex}`);
      assert(result.regions.noteText.count > 150, `${name} ${scheme} draws the note text`);
      assert(result.samples.stroke.distanceFrom.corner > 60, `${name} ${scheme} draws the stroke`);
    }
    const corner = (result) => result.samples.corner.rgb;
    const gap = Math.hypot(...corner(native).map((value, index) => value - corner(browser)[index]));
    assert(gap < 8, `${scheme} backgrounds match: ${native.samples.corner.hex} / ${browser.samples.corner.hex}`);
    execFileSync('swift', [
      resolve(root, 'mobile/tools/b2-ios-side-by-side.swift'),
      resolve(evidence, `web-export-${scheme}.png`),
      'Web',
      resolve(evidence, `ios-export-${scheme}.png`),
      'iOS',
      resolve(evidence, `export-side-by-side-${scheme}.png`),
    ]);
    results[scheme] = {
      expected,
      ios: native,
      web: browser,
      backgroundGap: gap,
      difference,
      fileName: ios[scheme].name,
      webFileName: web[scheme].name,
      timeZone,
    };
    log(
      `${scheme}: both ${expected.width} × ${expected.height}, image ${native.samples.image.hex} / ${browser.samples.image.hex}, ` +
        `text pixels ${native.regions.noteText.count} / ${browser.regions.noteText.count}, mean gap ${difference.mean.toFixed(2)}`,
    );
  }
  save('export-result.json', { W, H, scale, offset, probes, results, photos: read('native-photos.json') });
}

// MARK: - Light and dark capture

async function prepareCapture() {
  const request = await api();
  const change = await operations(request);
  const pins = read('native-complete.json').pins;
  const keep = [...manifest().comparisonIDs, ...pins.map((pin) => pin.objectId)];
  const layout = { activity: [0, 190], day: [380, 190], place: [0, 390], expense: [200, 390] };
  for (const row of await activeItems(request, 'default-board')) {
    const pin = pins.find((entry) => entry.objectId === row.id);
    if (!keep.includes(row.id)) {
      await change('boardItem', 'delete', undefined, row);
    } else if (pin) {
      const [x, y] = layout[pin.kind];
      await change('boardItem', 'patch', { frame: { ...row.payload.frame, x, y } }, row);
    }
  }
  const active = await activeItems(request, 'default-board');
  assert.deepEqual(active.map((row) => row.id).sort(), [...keep].sort());
  save('capture-manifest.json', { ids: keep, objects: active });
  log('Laid out the four iOS pins beside the note and stroke on 主白板');
}

function simulatorViewport() {
  const preferences = resolve(dataContainer(), 'Library/Preferences', `${bundleID}.plist`);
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
    raise SystemExit('Expected one saved viewport for the B9 comparison board')
sys.stdout.buffer.write(matches[0])
`,
      preferences,
      `/${fixture.tripId}/default-board`,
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
    await switchWebBoard(page, '主白板');
    const { stage } = read('native-ready.json');
    const view = simulatorViewport();
    const { ids } = read('capture-manifest.json');
    save('comparison-viewport.json', { stage, view });
    await page.setViewportSize({ width: Math.round(stage.width), height: Math.round(stage.height) });
    await page.addStyleTag({
      content: `
      html,body,#root {width:100%;height:100%;overflow:hidden!important;}
      #stage {position:fixed!important;inset:0!important;width:${stage.width}px!important;height:${stage.height}px!important;border-radius:0!important;z-index:2147483647!important;}
      .board-container > :not(#stage), .app-shell aside, .app-shell header, .map-trip-title, .mobile-nav, .bottom-nav {display:none!important;}
    `,
    });
    // The web draws only the items inside its own viewport, so move that viewport to the iOS one
    // first, as the B6 capture does, rather than only overriding the transform below.
    const canvas = page.locator('#stage');
    const transform = () =>
      page.locator('#world').evaluate((node) => {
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
    await canvas.dispatchEvent('wheel', { deltaX: current.x - view.x, deltaY: current.y - view.y });
    for (const id of ids) await page.locator(`#items > [data-item-id="${id}"]`).waitFor({ state: 'visible' });
    for (const row of read('capture-manifest.json').objects.filter((row) => row.payload.content.type === 'stroke')) {
      await page.waitForFunction(
        (id) => document.querySelector(`#items > [data-item-id="${id}"] path.stroke-paint`)?.getAttribute('d')?.length > 3,
        row.id,
      );
    }
    const frames = () =>
      page.evaluate(() => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))));
    for (const scheme of ['light', 'dark']) {
      // The account theme (iOS left it on light) is applied again when the media query changes:
      // let that run before the override, then check the override held.
      await page.emulateMedia({ colorScheme: scheme });
      await frames();
      await page.evaluate(
        ({ scheme, view }) => {
          document.documentElement.dataset.theme = scheme;
          document.documentElement.dataset.palette = 'forest';
          const stage = document.querySelector('#stage');
          stage.style.setProperty('--grid-x', `${view.x}px`);
          stage.style.setProperty('--grid-y', `${view.y}px`);
          stage.style.setProperty('--grid-size', `${(view.k < 0.4 ? 48 : 24) * view.k}px`);
          document.querySelector('#world').style.transform = `translate(${view.x}px, ${view.y}px) scale(${view.k})`;
          document.querySelectorAll('.box,.group-box,.section-hint').forEach((node) => (node.style.display = 'none'));
        },
        { scheme, view },
      );
      await frames();
      assert.equal(await page.evaluate(() => document.documentElement.dataset.theme), scheme);
      await page.locator('#stage').screenshot({ path: resolve(evidence, `web-board-${scheme}.png`) });
    }
    save('comparison-objects.json', { capturedAt: Date.now(), objects: read('capture-manifest.json').objects });
    log('Captured the web at the saved iOS viewport in both themes');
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
      ...[ready.stage.x, ready.stage.y, ready.stage.width, ready.stage.height, ready.screen.width].map(String),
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

// MARK: - VoiceOver receipts

async function verifyVoiceOver() {
  const flow = read('voiceover-flow.json');
  const speech = read('voiceover-speech.json');
  const since = read('voiceover-start.json').at;
  const rows = receipts().filter((row) => row.status === 200 && row.receipt?.changed && row.responseFinishedAt >= since);
  const board = (kind) =>
    rows.find((row) => row.operation.objectType === 'board' && row.operation.kind === kind && row.operation.objectId === flow.createdBoard);
  const created = board('create');
  const renamed = board('patch');
  const deleted = board('delete');
  const restored = board('restore');
  assert(created && renamed && deleted && restored, 'VoiceOver created, renamed, deleted and restored one board');
  assert.equal(renamed.operation.patch.title, '读屏白板');
  const pinned = rows.find(
    (row) => row.operation.objectType === 'boardItem' && row.operation.kind === 'create' && row.operation.patch?.content?.kind === 'expense' &&
      `board.item.${row.operation.objectId}` === flow.pinned,
  );
  assert(pinned, 'VoiceOver pinned the ledger');
  const target = await pinTarget('pin-target-voiceover.json');
  validatePin(pinned, 'expense', target.boardId);
  save('voiceover-receipts.json', { created, renamed, deleted, restored, pinned, completed: speech.completed });
  log(`VoiceOver flow: board ${flow.createdBoard} created, renamed, deleted and restored; ledger pinned`);
}

// MARK: - Test runs

function runTests(testSelector, extraEnvironment = {}) {
  const result = resolve(evidence, `${mode}-${Date.now()}.xcresult`);
  execFileSync(
    `${developerDir}/usr/bin/xcodebuild`,
    [
      'test',
      '-project',
      resolve(root, 'mobile/ios/Journey.xcodeproj'),
      '-scheme',
      'Journey',
      '-destination',
      `platform=iOS Simulator,id=${simulator()}`,
      '-derivedDataPath',
      resolve(process.env.B9_DERIVED_DATA_PATH || resolve(root, '.local/ios')),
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
        DEVELOPER_DIR: developerDir,
        TEST_RUNNER_B9_EVIDENCE_DIR: evidence,
        TEST_RUNNER_B9_RECEIPTS: receiptPath,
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
  // The real-server round trip creates board objects, so it gets its own trip.
  const { trip } = await request('/api/trips', 'POST', {
    id: randomUUID(),
    name: 'B9 原生单测',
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

const uiTest = (name) => () => runTests(`JourneyUITests/BoardB9AcceptanceUITests/${name}`);
const modes = {
  seed,
  unit: runUnit,
  'ui-native': uiTest('testNativeChangesAppearOnWeb'),
  'web-observe': webObserve,
  'ui-receive': async () => {
    const target = await pinTarget('pin-target-receive.json');
    log(`Web pins will go to 「${target.title}」 (${target.boardId}), the first active board by id`);
    uiTest('testWebChangesAppearOnNative')();
  },
  'web-edit': webEdit,
  'web-export': webExport,
  'ui-export': () => {
    simctl('privacy', simulator(), 'grant', 'photos-add', bundleID);
    uiTest('testExportTheBoardAndSaveToPhotos')();
  },
  'pull-export': pullExport,
  'verify-export': verifyExport,
  'prepare-capture': prepareCapture,
  'ui-capture': uiTest('testCapturePinnedWidgets'),
  'capture-web': captureWeb,
  compare,
  'ui-voiceover': uiTest('testVoiceOverManagesBoardsAndPins'),
  'verify-voiceover': verifyVoiceOver,
};
assert(modes[mode], `Usage: node mobile/tools/board-b9-ios-acceptance.mjs <${Object.keys(modes).join('|')}>`);
await modes[mode]();
