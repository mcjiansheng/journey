#!/usr/bin/env node
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { appendFileSync, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { deflateSync } from 'node:zlib';

// Start the dedicated mobile/tools/dev-server.mjs with JOURNEY_ACCEPTANCE_RECEIPTS
// pointing at <B3_EVIDENCE_DIR>/operation-receipts.jsonl before running these modes.
// seed prepares the test objects. native-observe runs beside ui-native.
// web-edit runs beside ui-receive. ui-capture, capture-web, compare create the pairs.
const toolsDirectory = dirname(fileURLToPath(import.meta.url));
const worktree = resolve(toolsDirectory, '../..');
const [mode, udid] = process.argv.slice(2);
assert(process.env.B3_EVIDENCE_DIR, 'B3_EVIDENCE_DIR is required');
const evidence = resolve(process.env.B3_EVIDENCE_DIR);
const fixturePath = resolve(process.env.JOURNEY_FIXTURE_PATH || resolve(worktree, '.local/mobile-acceptance/fixture.json'));
const fixture = JSON.parse(readFileSync(fixturePath, 'utf8'));
const origin = fixture.serverURL.replace(/\/+$/, '');
const receiptPath = resolve(process.env.JOURNEY_ACCEPTANCE_RECEIPTS || resolve(evidence, 'operation-receipts.jsonl'));
mkdirSync(evidence, { recursive: true });
const sleep = (milliseconds) => new Promise((accept) => setTimeout(accept, milliseconds));
const read = (name) => JSON.parse(readFileSync(resolve(evidence, name), 'utf8'));
const json = (name, value) => writeFileSync(resolve(evidence, name), JSON.stringify(value, null, 2) + '\n');
const log = (message) => {
  const line = `${new Date().toISOString()} ${message}`;
  console.log(line);
  appendFileSync(resolve(evidence, 'b3-timeline.log'), line + '\n');
};
async function waitFile(name, timeout = 120_000) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    if (existsSync(resolve(evidence, name))) return read(name);
    await sleep(40);
  }
  throw new Error(`Timed out waiting for ${name}`);
}
const normalized = (row) => ({ ...row, ...row.payload });
function readReceipts() {
  if (!existsSync(receiptPath)) return [];
  return readFileSync(receiptPath, 'utf8').split('\n').filter(Boolean).map((line) => JSON.parse(line));
}
function receiptMatches(entry, command) {
  const operation = entry.operation;
  const patch = operation?.patch || {};
  const content = patch.content || {};
  return entry.status === 200 && entry.responseFinishedAt >= command.startedAt &&
    operation.kind === command.kind &&
    (!command.objectId || operation.objectId === command.objectId) &&
    (!command.contentType || content.type === command.contentType) &&
    (command.text === undefined || content.text === command.text) &&
    (command.title === undefined || content.title === command.title) &&
    (command.char === undefined || content.char === command.char) &&
    (!command.patchKey || Object.hasOwn(patch, command.patchKey)) &&
    Object.entries(command.style || {}).every(([key, value]) => patch.style?.[key] === value);
}
async function waitReceipt(command, timeout = 30_000) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const entry = readReceipts().find((row) => receiptMatches(row, command));
    if (entry) return entry;
    await sleep(20);
  }
  throw new Error(`No operation receipt matched ${JSON.stringify(command)}`);
}

async function client() {
  let cookie = '', csrf = '';
  const request = async (path, method = 'GET', body, mime) => {
    const response = await fetch(origin + path, {
      method,
      headers: { Origin: origin, ...(cookie ? { Cookie: cookie } : {}),
        ...(csrf ? { 'X-CSRF-Token': csrf } : {}), ...(body === undefined ? {} : { 'Content-Type': mime || 'application/json' }) },
      ...(body === undefined ? {} : { body: mime ? body : JSON.stringify(body) }),
    });
    cookie = response.headers.get('set-cookie')?.split(';')[0] || cookie;
    const data = await response.json();
    assert(response.ok, `${method} ${path}: ${JSON.stringify(data)}`);
    csrf = data.csrfToken || csrf;
    return data;
  };
  await request('/api/auth/login', 'POST', { identifier: fixture.identifier, password: fixture.password });
  return request;
}
const itemsPath = `/api/trips/${fixture.tripId}/boards/default-board/items`;

function testPhoto() {
  function chunk(kind, body) {
    const data = Buffer.concat([Buffer.from(kind), body]);
    let crc = 0xffffffff;
    for (const byte of data) {
      crc ^= byte;
      for (let bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
    }
    const size = Buffer.alloc(4), checksum = Buffer.alloc(4);
    size.writeUInt32BE(body.length);
    checksum.writeUInt32BE((crc ^ 0xffffffff) >>> 0);
    return Buffer.concat([size, data, checksum]);
  }
  const width = 96, height = 72;
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header[8] = 8;
  header[9] = 2;
  const pixels = Buffer.alloc(height * (1 + width * 3));
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const i = y * (1 + width * 3) + 1 + x * 3;
      pixels[i] = Math.round(45 + 120 * x / width);
      pixels[i + 1] = Math.round(100 + 100 * y / height);
      pixels[i + 2] = 170;
    }
  }
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', header), chunk('IDAT', deflateSync(pixels)), chunk('IEND', Buffer.alloc(0))]);
}

async function seed() {
  const request = await client();
  const lease = await request('/api/clock', 'POST', { deviceId: randomUUID() });
  const started = performance.now();
  const operation = (objectId, kind, patch, generation) => request(`/api/trips/${fixture.tripId}/operations`, 'POST', {
    id: randomUUID(), objectId, objectType: 'boardItem', kind, patch,
    ...(generation === undefined ? {} : { generation }),
    clock: { leaseId: lease.leaseId, elapsedMs: performance.now() - started, uncertaintyMs: 0 },
  });
  const existing = (await request(itemsPath)).items.map(normalized);
  assert.equal(existing.filter((row) => row.state === 'active').length, 0, 'Use a fresh dedicated acceptance fixture');
  const assetID = randomUUID();
  const photo = testPhoto();
  for (const variant of ['full', 'thumb']) await request(`/api/trips/${fixture.tripId}/assets/${assetID}?variant=${variant}`, 'PUT', photo, 'image/png');
  writeFileSync(resolve(evidence, 'fixture-photo.png'), photo);
  const image = { assetId: assetID, mime: 'image/png', width: 96, height: 72, animated: false };
  const scene = [
    ['reference', { type: 'note', text: 'B3 对照便签', html: '<div>B3 对照便签</div>' }, { color: 'yellow', variant: 'plain' }, [0, 0, 200, 150]],
    ['text', { type: 'text', text: '南京周末' }, { size: 'body', autoWidth: false }, [225, 10, 210, 40]],
    ['todo', { type: 'todo', title: '行前清单', items: [{ id: 'b3-ticket', text: '买车票', done: false }] }, { color: 'green', variant: 'plain' }, [0, 180, 260, 180]],
    ['emoji', { type: 'emoji', char: '🧭' }, { variant: 'sticker' }, [320, 95, 80, 80]],
    ['section', { type: 'section', title: '南京周末' }, { color: 'blue', variant: 'dashed' }, [-20, -30, 500, 420]],
    ['stroke', { type: 'stroke', tool: 'pen', points: [[0, 12], [90, 0], [160, 24]] }, { color: 'blue', size: 4 }, [280, 240, 160, 24]],
    ['widget', { type: 'widget', kind: 'countdown' }, { size: 'S' }, [280, 290, 168, 168]],
    ['image', { type: 'image', ...image, caption: '旅途照片' }, { frameStyle: 'polaroid' }, [500, 0, 144, 130]],
    ['gallery', { type: 'gallery', images: [{ ...image, crop: { x: 0, y: 0, zoom: 1 } }] }, { frameStyle: 'card', ratio: '4:3' }, [500, 180, 144, 111]],
    ['formatted', { type: 'note', text: '带格式的便签', html: '<div><b>带格式的便签</b></div>' }, { color: 'purple' }, [0, 405, 240, 130]],
  ];
  const ids = {};
  for (const [name, content, style, [x, y, w, h]] of scene) {
    const id = randomUUID();
    ids[name] = id;
    await operation(id, 'create', { boardId: 'default-board', content, style,
      frame: { x, y, w, h, rotation: 0, scale: 1 }, z: name === 'section' ? -10 : Object.keys(ids).length });
  }
  json('manifest.json', { createdAt: Date.now(), fixture: { serverURL: origin, tripId: fixture.tripId },
    referenceID: ids.reference, ids, items: (await request(itemsPath)).items.map(normalized) });
  log(`seeded ${scene.length} comparison objects`);
}

async function signIn(page) {
  const request = await client();
  const { trip: targetTrip } = await request(`/api/trips/${fixture.tripId}`);
  await page.goto(origin);
  await page.getByLabel('手机号或邮箱').fill(fixture.identifier);
  await page.getByLabel('密码', { exact: true }).fill(fixture.password);
  await page.getByRole('button', { name: '登录并继续' }).click();
  const board = page.locator('nav button[aria-label="白板"]:visible').first();
  const trip = page.locator('.trip-card, .continue-card').filter({
    has: page.getByRole('heading', { name: targetTrip.name, exact: true }),
  });
  await trip.click({ timeout: 30_000 });
  const loaded = page.waitForResponse((response) => new URL(response.url()).pathname === itemsPath && response.ok());
  await board.click();
  await loaded;
  await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 30_000 });
  await page.evaluate(() => document.fonts.ready);
  await closePanels(page);
  await page.getByRole('button', { name: '适应全板', exact: true }).click();
}
async function closePanels(page) {
  await page.keyboard.press('Escape');
  const close = page.locator('#panel button[aria-label="关闭"]').first();
  if (await close.isVisible().catch(() => false)) await close.click();
}
async function painted(page) {
  await page.evaluate(() => new Promise((accept) => requestAnimationFrame(() => requestAnimationFrame(accept))));
}

async function observeNative(page) {
  await signIn(page);
  log('web observer opened the board and is waiting for the native test');
  await waitFile('native-observer-ready.json', 600_000);
  json('web-observer-ready.json', { at: Date.now() });
  const request = await client();
  const observations = [];
  for (let index = 1; ; index++) {
    const number = String(index).padStart(3, '0');
    const stepName = `native-step-${number}.json`;
    const deadline = Date.now() + 180_000;
    while (!existsSync(resolve(evidence, stepName))) {
      if (existsSync(resolve(evidence, 'native-complete.json'))) {
        assert(observations.length >= 3, 'At least three native-to-web timings are required');
        json('native-to-web.json', { observations, maxElapsedMs: Math.max(...observations.map((row) => row.elapsedMs)) });
        json('native-final-objects.json', { at: Date.now(), items: (await request(itemsPath)).items.map(normalized) });
        log(`native-to-web passed ${observations.length} operations`);
        return;
      }
      assert(Date.now() < deadline, `Timed out waiting for ${stepName}`);
      await sleep(40);
    }
    const command = read(stepName);
    const ackName = 'native-ack-' + number + '.json';
    if (existsSync(resolve(evidence, ackName))) {
      const previous = read(ackName);
      assert(previous.passed && previous.name === command.name, 'Archive the failed step before resuming');
      if (previous.elapsedMs !== undefined) observations.push(previous);
      continue;
    }
    const groupIDs = command.group ? (await request(itemsPath)).items.map(normalized)
      .filter((item) => item.state === 'active' && !item.style?.locked).map((item) => item.id) : [];
    try {
      if (command.screenshot) {
        assert(udid, 'Transient screenshots require the dedicated simulator UDID after native-observe');
        await sleep(Math.max(0, command.startedAt + command.captureDelayMs - Date.now()));
        execFileSync('xcrun', ['simctl', 'io', udid, 'screenshot', resolve(evidence, command.screenshot)], {
          env: { ...process.env, DEVELOPER_DIR: '/Applications/Xcode.app/Contents/Developer' },
        });
      }
      if (command.local === 'isolate-note') {
        const item = (await request(itemsPath)).items.map(normalized).find((row) => row.id === command.objectId);
        assert(item, 'Missing native test note');
        const lease = await request('/api/clock', 'POST', { deviceId: randomUUID() });
        const operation = { id: randomUUID(), objectId: item.id, objectType: 'boardItem', kind: 'patch',
          patch: { frame: { ...item.frame, x: 80, y: -340 } },
          clock: { leaseId: lease.leaseId, elapsedMs: 0, uncertaintyMs: 0 } };
        const response = await request('/api/trips/' + fixture.tripId + '/operations', 'POST', operation);
        json('native-single-setup.json', { operation, response });
        json(ackName, { passed: true, name: command.name });
        continue;
      }
      if (command.local) {
        json(`native-ack-${number}.json`, { passed: true, name: command.name, screenshot: command.screenshot });
        log(`native local ${command.name} captured ${command.screenshot}`);
        continue;
      }
      const accepted = await waitReceipt(command);
      const groupReceipts = await Promise.all(groupIDs.map((objectId) => waitReceipt({ ...command, objectId })));
      const objectId = accepted.operation.objectId;
      const rows = (await request(itemsPath)).items.map(normalized);
      const item = rows.find((row) => row.id === objectId);
      assert(item, `Missing server item ${objectId}`);
      const target = page.locator(`#items > [data-item-id="${objectId}"]`);
      if (item.state === 'deleted') {
        await target.waitFor({ state: 'detached', timeout: 10_000 });
      } else {
        // Fit uses the board state already received through change/SSE and makes
        // a newly added object visible even if it landed beyond the previous view.
        await page.getByRole('button', { name: '适应全板', exact: true }).click();
        await target.waitFor({ state: 'visible', timeout: 10_000 });
        await page.waitForFunction(({ id, item, command }) => {
          const node = document.querySelector(`#items > [data-item-id="${id}"]`);
          if (!node) return false;
          const content = node.textContent || '';
          if (command.text !== undefined && !content.includes(command.text)) return false;
          if (command.title !== undefined && !content.includes(command.title)) return false;
          if (command.char !== undefined && !content.includes(command.char)) return false;
          if (command.patchKey === 'frame') {
            const translated = node.style.transform.match(/translate\(([-\d.]+)px,\s*([-\d.]+)px\)/);
            if (!translated || Math.abs(Number(translated[1]) - item.frame.x) > 1 || Math.abs(Number(translated[2]) - item.frame.y) > 1) return false;
            if (Math.abs(parseFloat(node.style.width) - item.frame.w) > 1 && item.content.type !== 'text') return false;
            const rotation = item.frame.rotation || item.style?.tilt || 0;
            if (rotation && !node.style.transform.includes(`rotate(${rotation}deg)`)) return false;
          }
          if (command.style?.locked !== undefined && node.classList.contains('locked') !== command.style.locked) return false;
          if (command.style?.variant && !node.querySelector(`.v-${command.style.variant}`)) return false;
          return true;
        }, { id: objectId, item, command }, { timeout: 10_000 });
      }
      for (const id of groupIDs) {
        const groupItem = rows.find((row) => row.id === id);
        assert(groupItem, `Missing group item ${id}`);
        await page.waitForFunction(({ id, frame }) => {
          const node = document.querySelector(`#items > [data-item-id="${id}"]`);
          const translated = node?.style.transform.match(/translate\(([-\d.]+)px,\s*([-\d.]+)px\)/);
          if (!translated || Math.abs(Number(translated[1]) - frame.x) > 1 || Math.abs(Number(translated[2]) - frame.y) > 1) return false;
          return !frame.rotation || node.style.transform.includes(`rotate(${frame.rotation}deg)`);
        }, { id, frame: groupItem.frame }, { timeout: 10_000 });
      }
      await painted(page);
      const observedAt = Date.now();
      const elapsedMs = Math.max(0, observedAt - accepted.responseFinishedAt);
      const rendered = item.state === 'deleted' ? null : await target.evaluate((node) => ({
        text: node.innerText, transform: node.style.transform, width: node.style.width,
        height: node.style.height, zIndex: node.style.zIndex, className: node.className,
      }));
      assert(elapsedMs <= 3000, `${command.name} took ${elapsedMs}ms after HTTP response completion`);
      const group = groupReceipts.map((entry) => ({ objectId: entry.operation.objectId,
        responseFinishedAt: entry.responseFinishedAt, elapsedMs: Math.max(0, observedAt - entry.responseFinishedAt),
        receipt: entry.receipt, operation: entry.operation, item: rows.find((row) => row.id === entry.operation.objectId) }));
      assert(group.every((row) => row.elapsedMs <= 3000), `${command.name} group operation exceeded 3 seconds`);
      const result = { name: command.name, objectId, group, responseFinishedAt: accepted.responseFinishedAt,
        observedAt, elapsedMs, receipt: accepted.receipt, operation: accepted.operation, item, rendered, passed: true };
      observations.push(result);
      json(`native-ack-${number}.json`, result);
      json('native-to-web-progress.json', { observations });
      log(`native→web ${command.name} ${elapsedMs}ms`);
    } catch (error) {
      json(`native-ack-${number}.json`, { passed: false, error: error.stack });
      throw error;
    }
  }
}

async function webEdit(page) {
  await signIn(page);
  await waitFile('native-receiver-ready.json');
  const manifest = read('manifest.json');
  const noteID = manifest.ids.reference;
  const target = page.locator(`[data-item-id="${noteID}"]`);
  const request = await client();
  const observations = [];
  for (let index = 1; index <= 3; index++) {
    const number = String(index).padStart(3, '0');
    const text = `B3 网页实时修改 ${index}`;
    const startedAt = Date.now();
    json(`web-step-${number}.json`, { text, startedAt, objectId: noteID });
    const note = await target.boundingBox();
    assert(note, 'The timing note must be on the board');
    await target.dblclick({ position: { x: Math.min(22, note.width / 4), y: note.height * 0.6 } });
    const editor = target.locator('.note-text[contenteditable="true"]');
    await editor.fill(text);
    const saved = page.waitForResponse((response) => response.url().endsWith('/operations') && response.request().method() === 'POST' && response.ok() && response.request().postDataJSON()?.patch?.content?.text === text);
    await editor.press('Escape');
    const response = await saved;
    const payload = await response.json();
    const accepted = await waitReceipt({ startedAt, kind: 'patch', objectId: noteID, text });
    const native = await waitFile(`web-observed-${number}.json`, 20_000);
    const elapsedMs = Math.max(0, native.observedAt - accepted.responseFinishedAt);
    assert(elapsedMs <= 3000, `web-to-native sample ${index} took ${elapsedMs}ms`);
    const item = (await request(itemsPath)).items.map(normalized).find((row) => row.id === noteID);
    observations.push({ objectId: noteID, text, operationResponse: payload, responseFinishedAt: accepted.responseFinishedAt,
      nativeObservedAt: native.observedAt, elapsedMs, nativeLabel: native.label, item });
    log(`web→native ${index} ${elapsedMs}ms`);
  }
  await waitFile('native-receiver-complete.json');
  json('web-to-native.json', { observations, maxElapsedMs: Math.max(...observations.map((row) => row.elapsedMs)) });
}

async function captureWeb(page) {
  await signIn(page);
  const ready = read('native-ready.json');
  const request = await client();
  const items = (await request(itemsPath)).items.map(normalized);
  const reference = items.find((row) => row.id === ready.referenceID);
  assert(reference && !reference.frame.rotation, 'Comparison reference must have zero rotation');
  const { stage, referenceFrame } = ready;
  const k = referenceFrame.width / reference.frame.w;
  const view = { x: referenceFrame.x - stage.x - reference.frame.x * k,
    y: referenceFrame.y - stage.y - reference.frame.y * k, k };
  json('comparison-viewport.json', { stage, view, reference, referenceFrame, screen: ready.screen });
  await page.setViewportSize({ width: Math.round(stage.width), height: Math.round(stage.height) });
  await closePanels(page);
  await page.addStyleTag({ content: `
    html,body,#root { width:100%; height:100%; overflow:hidden!important; }
    #stage { position:fixed!important; inset:0!important; width:${stage.width}px!important; height:${stage.height}px!important; border-radius:0!important; z-index:2147483647!important; }
    .board-container > :not(#stage), .app-shell aside, .app-shell header, .map-trip-title, .mobile-nav, .bottom-nav { display:none!important; }
  ` });
  await painted(page);
  const canvas = page.locator('#stage');
  const world = page.locator('#world');
  const readTransform = () => world.evaluate((node) => {
    const matrix = new DOMMatrix(getComputedStyle(node).transform);
    return { x: matrix.e, y: matrix.f, k: matrix.a };
  });
  let current = await readTransform();
  await canvas.dispatchEvent('wheel', { deltaY: -Math.log(view.k / current.k) / 0.005, clientX: 0, clientY: 0, ctrlKey: true });
  await painted(page);
  current = await readTransform();
  await canvas.dispatchEvent('wheel', { deltaX: current.x - view.x, deltaY: current.y - view.y });
  await painted(page);
  for (const scheme of ['light', 'dark']) {
    await page.emulateMedia({ colorScheme: scheme });
    await page.evaluate(({ scheme, view }) => {
      document.documentElement.dataset.theme = scheme;
      document.documentElement.dataset.palette = 'forest';
      const stage = document.querySelector('#stage');
      stage.style.setProperty('--grid-x', `${view.x}px`);
      stage.style.setProperty('--grid-y', `${view.y}px`);
      stage.style.setProperty('--grid-size', `${(view.k < 0.4 ? 48 : 24) * view.k}px`);
      document.querySelector('#world').style.transform = `translate(${view.x}px, ${view.y}px) scale(${view.k})`;
      document.querySelectorAll('.box,.group-box,.section-hint').forEach((element) => element.style.display = 'none');
    }, { scheme, view });
    await painted(page);
    const renderedIDs = await page.locator('#items > [data-item-id]').evaluateAll((nodes) => nodes.map((node) => node.dataset.itemId));
    assert(items.filter((item) => item.state === 'active').every((item) => renderedIDs.includes(item.id)),
      `Some comparison objects are absent from the ${scheme} scene`);
    await page.locator('#stage').screenshot({ path: resolve(evidence, `web-board-${scheme}.png`) });
  }
  json('comparison-objects.json', { capturedAt: Date.now(), items });
  log('captured web light and dark at the native viewport');
}

async function webFunctional(page) {
  await signIn(page);
  await waitFile('native-functional-ready.json', 600_000);
  const request = await client();
  const resuming = process.env.B3_FUNCTIONAL_RESUME === '1';
  const cases = resuming ? read('web-functional-progress.json').cases : [];
  let sequence = cases.length;
  const target = (id) => page.locator(`#items > [data-item-id="${id}"]`);
  async function itemMenu(id, name) {
    await page.keyboard.press('Escape');
    // Dispatch to the object's normal context-menu handler, so overlapping
    // stickers do not make the test operate on a different object.
    await target(id).dispatchEvent('contextmenu', { button: 2, clientX: 500, clientY: 220 });
    await page.getByRole('menuitem', { name, exact: true }).dispatchEvent('click');
  }
  async function arrangeAction(id, name) {
    await itemMenu(id, '外观与样式…');
    await page.locator('#arrange').getByRole('button', { name, exact: true }).dispatchEvent('click');
  }
  async function action(name, perform, matches, { group = false } = {}) {
    const verified = resuming ? cases.find((entry) => entry.name === name) : undefined;
    if (verified) return verified.item;
    const groupIDs = group ? (await request(itemsPath)).items.map(normalized)
      .filter((row) => row.state === 'active' && !row.style?.locked).map((row) => row.id) : [];
    const startedAt = Date.now();
    const saved = page.waitForResponse((response) => {
      if (!response.url().endsWith('/operations') || response.request().method() !== 'POST' || !response.ok()) return false;
      return matches(response.request().postDataJSON());
    }, { timeout: 30_000 });
    const [response] = await Promise.all([saved, perform()]);
    const operation = response.request().postDataJSON();
    const operationResponse = await response.json();
    const accepted = await waitReceipt({ startedAt, kind: operation.kind, objectId: operation.objectId });
    const groupReceipts = await Promise.all(groupIDs.map((objectId) => waitReceipt({ startedAt, kind: 'patch', objectId, patchKey: 'frame' })));
    await painted(page);
    const items = (await request(itemsPath)).items.map(normalized);
    const item = items.find((row) => row.id === operation.objectId);
    assert(item, `${name} did not save its object`);
    const number = String(++sequence).padStart(3, '0');
    const text = item.content.text || item.content.title || item.content.char || '';
    json(`web-functional-step-${number}.json`, { name, objectId: item.id, text,
      deleted: item.state === 'deleted', ...(item.style.locked === undefined ? {} : { locked: item.style.locked }), items });
    const native = await waitFile(`web-functional-observed-${number}.json`, 60_000);
    await page.screenshot({ path: resolve(evidence, `web-functional-${number}.png`) });
    cases.push({ name, operation, operationResponse, responseFinishedAt: accepted.responseFinishedAt, groupReceipts, item, native });
    json('web-functional-progress.json', { cases });
    log(`web→native functional ${name}`);
    return item;
  }
  async function addPanel(type) {
    await closePanels(page);
    await page.getByRole('button', { name: '贴纸与小组件', exact: true }).click();
    await page.getByRole('tab', { name: type === '添加暖黄便签' ? '便签' : '小组件', exact: true }).click();
    await page.getByRole('button', { name: type, exact: true }).click();
  }
  let note, text, todo, section, emoji;
  if (resuming) {
    const ids = read('web-created.json');
    [note, text, todo, section, emoji] = ['note', 'text', 'todo', 'section', 'emoji'].map((name) => ({ id: ids[name] }));
  } else {
  note = await action('网页新建并编辑便签', async () => {
    await addPanel('添加暖黄便签');
    const editor = page.locator('.board-item.item-note.editing .note-text');
    await editor.fill('B3 网页便签');
    await editor.press('Escape');
    await closePanels(page);
  }, (operation) => operation.patch?.content?.text === 'B3 网页便签');
  text = await action('网页新建并编辑文字', async () => {
    await page.getByRole('button', { name: '文字', exact: true }).click();
    const box = await page.locator('#stage').boundingBox();
    await page.mouse.click(box.x + box.width * 0.75, box.y + box.height * 0.3);
    const editor = page.locator('.board-item.item-text.editing .text-inner');
    await editor.fill('B3 网页文字');
    await editor.press('Escape');
  }, (operation) => operation.patch?.content?.text === 'B3 网页文字');
  todo = await action('网页新建并编辑待办', async () => {
    await addPanel('添加待办');
    const editor = page.locator('.board-item.item-todo.editing');
    await editor.locator('.todo-title-input').fill('B3 网页待办');
    await editor.getByPlaceholder('添加一项，回车确认').fill('带身份证');
    await editor.getByPlaceholder('添加一项，回车确认').press('Enter');
    await editor.getByRole('button', { name: '完成', exact: true }).click();
    await closePanels(page);
  }, (operation) => operation.patch?.content?.title === 'B3 网页待办' && operation.patch.content.items.length === 1);
  section = await action('网页新建并重命名分区', async () => {
    await addPanel('添加分区');
    const editor = page.locator('.board-item.item-section.editing input');
    await editor.fill('B3 网页分区');
    await editor.press('Enter');
    await closePanels(page);
  }, (operation) => operation.patch?.content?.title === 'B3 网页分区');
  emoji = await action('网页新建表情', async () => {
    await page.getByRole('button', { name: '贴纸与小组件', exact: true }).click();
    await page.getByRole('tab', { name: '表情', exact: true }).click();
    await page.getByRole('button', { name: '添加表情 😀', exact: true }).first().click();
    await closePanels(page);
  }, (operation) => operation.kind === 'create' && operation.patch?.content?.type === 'emoji' && operation.patch.content.char === '😀');
  json('web-created.json', { note: note.id, text: text.id, todo: todo.id, section: section.id, emoji: emoji.id });
  await action('网页勾选未选中的待办', async () => {
    await target(todo.id).getByRole('checkbox', { name: '带身份证', exact: true }).click();
  }, (operation) => operation.objectId === todo.id && operation.patch?.content?.items?.[0]?.done === true);
  await action('网页移动', async () => {
    await page.getByRole('button', { name: '适应全板', exact: true }).click();
    await target(note.id).dispatchEvent('pointerdown', { pointerId: 101, pointerType: 'mouse', button: 0, buttons: 1, clientX: 600, clientY: 300 });
    await page.locator('#stage').dispatchEvent('pointermove', { pointerId: 101, pointerType: 'mouse', buttons: 1, clientX: 640, clientY: 330 });
    await page.locator('#stage').dispatchEvent('pointerup', { pointerId: 101, pointerType: 'mouse', button: 0, buttons: 0, clientX: 640, clientY: 330 });
  }, (operation) => operation.objectId === note.id && operation.patch?.frame);
  async function dragHandle(id, selector, dx, dy) {
    await page.keyboard.press('Escape');
    await target(id).dispatchEvent('pointerdown', { pointerId: 102, pointerType: 'mouse', button: 0, buttons: 1, clientX: 550, clientY: 320 });
    await page.locator('#stage').dispatchEvent('pointerup', { pointerId: 102, pointerType: 'mouse', button: 0, buttons: 0, clientX: 550, clientY: 320 });
    const handle = target(id).locator(selector);
    const box = await handle.boundingBox();
    assert(box, `Missing ${selector}`);
    const x = box.x + box.width / 2, y = box.y + box.height / 2;
    await page.mouse.move(x, y);
    await page.mouse.down();
    await page.mouse.move(x + dx, y + dy, { steps: 8 });
    await page.mouse.up();
  }
  await action('网页四角缩放', () => dragHandle(note.id, '.handle.corner.h-se', 25, 20),
    (operation) => operation.objectId === note.id && operation.patch?.frame);
  await action('网页旋转', () => dragHandle(note.id, '.handle.rotate', 24, 10),
    (operation) => operation.objectId === note.id && operation.patch?.frame?.rotation);
  await action('网页文字换行宽度', () => dragHandle(text.id, '.handle.side.h-e', 30, 0),
    (operation) => operation.objectId === text.id && operation.patch?.style?.autoWidth === false);
  async function selectAll() {
    await closePanels(page);
    await page.getByRole('button', { name: '适应全板', exact: true }).click();
    await page.keyboard.press('Meta+a');
    await page.locator('.group-box').waitFor();
  }
  async function groupHandle(selector, dx, dy) {
    const box = await page.locator('.group-box ' + selector).boundingBox();
    assert(box, `Missing group ${selector}`);
    const x = box.x + box.width / 2, y = box.y + box.height / 2;
    await page.mouse.move(x, y);
    await page.mouse.down();
    await page.mouse.move(x + dx, y + dy, { steps: 8 });
    await page.mouse.up();
  }
  await action('网页整组缩放', async () => {
    await selectAll();
    await groupHandle('.handle.corner.h-se', -24, -20);
  }, (operation) => operation.objectType === 'boardItem' && operation.kind === 'patch' && operation.patch?.frame, { group: true });
  await action('网页整组旋转', () => groupHandle('.handle.rotate', 22, 8),
    (operation) => operation.objectType === 'boardItem' && operation.kind === 'patch' && operation.patch?.frame, { group: true });
  await action('网页撤销整组旋转', () => page.locator('#toolbar').getByRole('button', { name: '撤销', exact: true }).click(),
    (operation) => operation.objectType === 'boardItem' && operation.kind === 'patch' && operation.patch?.frame, { group: true });
  await action('网页颜色', async () => {
    await itemMenu(note.id, '外观与样式…');
    await page.getByRole('button', { name: /^颜色：/ }).first().click();
    await page.getByRole('button', { name: '颜色：薄荷', exact: true }).click();
    await page.keyboard.press('Escape');
  }, (operation) => operation.objectId === note.id && operation.patch?.style?.color === 'green');
  await action('网页样式', async () => {
    await itemMenu(note.id, '外观与样式…');
    await page.getByRole('button', { name: '横线', exact: true }).click();
    await page.keyboard.press('Escape');
  }, (operation) => operation.objectId === note.id && operation.patch?.style?.variant === 'lined');
  }
  for (const name of ['置于顶层', '置于底层']) {
    await action('网页' + name, () => arrangeAction(note.id, name), (operation) => operation.objectId === note.id && operation.patch?.z !== undefined);
  }
  await action('网页锁定', () => itemMenu(note.id, '锁定'), (operation) => operation.objectId === note.id && operation.patch?.style?.locked === true);
  await action('网页解锁', () => itemMenu(note.id, '解锁'), (operation) => operation.objectId === note.id && operation.patch?.style?.locked === false);
  const copy = await action('网页复制', () => arrangeAction(note.id, '复制一份'),
    (operation) => operation.kind === 'create' && operation.patch?.content?.text === 'B3 网页便签');
  await action('网页删除', () => arrangeAction(copy.id, '删除'), (operation) => operation.kind === 'delete' && operation.objectId === copy.id);
  await action('网页撤销', () => page.locator('#toolbar').getByRole('button', { name: '撤销', exact: true }).click(),
    (operation) => operation.kind === 'restore' && operation.objectId === copy.id);
  await action('网页重做', () => page.locator('#toolbar').getByRole('button', { name: '重做', exact: true }).click(),
    (operation) => operation.kind === 'delete' && operation.objectId === copy.id);
  await action('网页最近删除恢复', async () => {
    await page.getByRole('button', { name: /^当前白板：/ }).click();
    await page.getByRole('menuitem', { name: /最近删除/ }).click();
    const deleted = (await request(itemsPath)).items.map(normalized)
      .filter((row) => row.state === 'deleted' && row.content.type === 'note' && row.content.text === copy.content.text)
      .sort((left, right) => (right.updatedAt || 0) - (left.updatedAt || 0));
    const index = deleted.findIndex((row) => row.id === copy.id);
    assert(index >= 0, 'The deleted copy is absent from recent deletions');
    const rows = page.locator('.recent-row').filter({ has: page.getByText(copy.content.text, { exact: true }) });
    assert.equal(await rows.count(), deleted.length, 'The UI deletion rows differ from the current board data');
    json('restore-selection.json', { target: copy.id, index, matchingIDs: deleted.map((row) => row.id) });
    await rows.nth(index).getByRole('button', { name: '恢复', exact: true }).dispatchEvent('click');
    await page.locator('#drawer button[aria-label="关闭"]').click();
  }, (operation) => operation.kind === 'restore' && operation.objectId === copy.id);
  json('web-functional-complete.json', { at: Date.now(), steps: sequence });
  await waitFile('native-functional-complete.json');
  json('web-to-native-functional.json', { cases, items: (await request(itemsPath)).items.map(normalized) });
}

const uiModes = { 'ui-native': 'testNativeEditingRoundtrip', 'ui-native-single': 'testNativeSingleEditingRoundtrip', 'ui-functional': 'testReceiveWebFunctionalChangesWhileBoardStaysOpen', 'ui-receive': 'testReceiveWebChangesWhileBoardStaysOpen', 'ui-capture': 'testCaptureComparisonScene' };
if (Object.hasOwn(uiModes, mode)) {
  assert(udid, `${mode} requires a dedicated simulator UDID`);
  const result = resolve(evidence, `${mode}-${Date.now()}.xcresult`);
  execFileSync('/Applications/Xcode.app/Contents/Developer/usr/bin/xcodebuild', [
    'test', '-project', resolve(worktree, 'mobile/ios/Journey.xcodeproj'), '-scheme', 'Journey',
    '-destination', `platform=iOS Simulator,id=${udid}`, '-derivedDataPath', resolve(process.env.B3_DERIVED_DATA_PATH || resolve(worktree, '.local/ios-ui')),
    '-parallel-testing-enabled', 'NO', '-resultBundlePath', result,
    '-only-testing:JourneyUITests/BoardB3AcceptanceUITests/' + uiModes[mode], 'CODE_SIGNING_ALLOWED=NO',
  ], { cwd: worktree, env: { ...process.env, DEVELOPER_DIR: '/Applications/Xcode.app/Contents/Developer',
    TEST_RUNNER_B3_EVIDENCE_DIR: evidence, TEST_RUNNER_B3_FUNCTIONAL_START_INDEX: process.env.B3_FUNCTIONAL_START_INDEX || '1', TEST_RUNNER_B3_NATIVE_AFTER: process.env.B3_NATIVE_AFTER || '',
    TEST_RUNNER_JOURNEY_FIXTURE_JSON: JSON.stringify(fixture) }, stdio: 'inherit' });
  log(`${uiModes[mode]} passed, result ${result}`);
} else if (mode === 'seed') {
  await seed();
} else if (mode === 'reset-native') {
  const request = await client();
  const manifest = read('manifest.json');
  const keep = new Set(Object.values(manifest.ids));
  const before = (await request(itemsPath)).items.map(normalized);
  const lease = await request('/api/clock', 'POST', { deviceId: randomUUID() });
  const started = performance.now();
  for (const item of before.filter((row) => row.state === 'active' && !keep.has(row.id))) {
    await request(`/api/trips/${fixture.tripId}/operations`, 'POST', {
      id: randomUUID(), objectId: item.id, objectType: 'boardItem', kind: 'delete', generation: item.generation,
      clock: { leaseId: lease.leaseId, elapsedMs: performance.now() - started, uncertaintyMs: 0 },
    });
  }
  const archive = resolve(evidence, `native-attempt-${Date.now()}`);
  mkdirSync(archive);
  for (const name of readdirSync(evidence)) {
    if (/^native-(step-|ack-|observer-ready|complete|created|to-web-progress)/.test(name) || name === 'web-observer-ready.json' || name === 'native-observe.log' || name === 'ui-native.log') renameSync(resolve(evidence, name), resolve(archive, name));
  }
  writeFileSync(resolve(archive, 'objects-before-reset.json'), JSON.stringify(before, null, 2) + '\n');
  log(`archived the previous native attempt at ${archive}`);
} else if (mode === 'compare') {
  const ready = read('native-ready.json');
  for (const scheme of ['light', 'dark']) {
    execFileSync('swift', [resolve(toolsDirectory, 'b2-ios-crop-stage.swift'),
      resolve(evidence, `ios-board-${scheme}-full.png`), resolve(evidence, `ios-board-${scheme}.png`),
      ...[ready.stage.x, ready.stage.y, ready.stage.width, ready.stage.height, ready.screen.width].map(String)]);
    execFileSync('swift', [resolve(toolsDirectory, 'b2-ios-side-by-side.swift'),
      resolve(evidence, `web-board-${scheme}.png`), 'Web', resolve(evidence, `ios-board-${scheme}.png`), 'iOS',
      resolve(evidence, `side-by-side-${scheme}.png`)]);
  }
  log('created light and dark comparison pairs');
} else if (['native-observe', 'web-edit', 'web-functional', 'capture-web'].includes(mode)) {
  const { assertBrowserLaunchAllowed, launchChrome } = await import(pathToFileURL(resolve(worktree, 'app/scripts/browser-runtime.mjs')));
  assertBrowserLaunchAllowed();
  const browser = await launchChrome();
  try {
    const context = await browser.newContext({ viewport: { width: 1440, height: 1000 }, deviceScaleFactor: 3,
      locale: 'zh-CN', timezoneId: 'Asia/Shanghai', colorScheme: 'light' });
    const page = await context.newPage();
    page.on('pageerror', (error) => log(`PAGE ERROR ${error.stack}`));
    page.on('response', (response) => {
      if (response.url().endsWith('/operations') && !response.ok()) {
        void response.text().then((body) => log(`OPERATION HTTP ${response.status()} ${body}`),
          (error) => log(`OPERATION RESPONSE ERROR ${error.message}`));
      }
    });
    if (mode === 'native-observe') await observeNative(page);
    else if (mode === 'web-edit') await webEdit(page);
    else if (mode === 'web-functional') await webFunctional(page);
    else await captureWeb(page);
  } finally { await browser.close(); }
} else {
  throw new Error('Modes: seed, native-observe, ui-native <UDID>, web-edit, ui-receive <UDID>, web-functional, ui-functional <UDID>, ui-capture <UDID>, capture-web, compare');
}
