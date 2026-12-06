#!/usr/bin/env node
// B8 iOS acceptance: 在线提示 between iOS and the web on a dedicated 4382 server. The browser
// signs in as 林小满 and this runner can post presence for 林小满 or 陈一舟 from extra devices;
// the app is the trip owner. Each side selects, edits, drags and leaves while the other side
// times what it shows; then the 15 s silent expiry, light and dark captures at one phone
// viewport, and VoiceOver.
// Usage: node mobile/tools/board-b8-ios-acceptance.mjs <mode>; see `modes` at the end.
import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { appendFileSync, existsSync, mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const evidence = resolve(process.env.B8_EVIDENCE_DIR || resolve(root, '.local/evidence/board-b8-ios'));
const fixture = JSON.parse(
  readFileSync(
    resolve(process.env.JOURNEY_FIXTURE_PATH || resolve(root, '.local/mobile-acceptance/fixture.json')),
    'utf8',
  ),
);
const origin = fixture.serverURL.replace(/\/+$/, '');
const presencePath = resolve(process.env.JOURNEY_ACCEPTANCE_PRESENCE || resolve(evidence, 'presence.jsonl'));
const bundleID = 'wang.jscloud.journey.ios';
const developerDir = '/Applications/Xcode.app/Contents/Developer';
const mode = process.argv[2];
// Files the runner and the UI test exchange, fresh for every run of a mode.
const handshake = resolve(evidence, 'handshake', mode || 'usage');
mkdirSync(evidence, { recursive: true });

const tripPath = `/api/trips/${fixture.tripId}`;
const boardPath = `${tripPath}/boards/default-board`;
const NOTES = {
  A: { text: '同伴选中 A', color: 'yellow', x: 0, y: 0 },
  B: { text: '同伴拖动 B', color: 'blue', x: 260, y: 0 },
  C: { text: '本机选中 C', color: 'green', x: 0, y: 170 },
  D: { text: '本机拖动 D', color: 'pink', x: 260, y: 170 },
};
const SIZE = { w: 200, h: 120 };
const LIMIT = 3000;

const sleep = (ms) => new Promise((done) => setTimeout(done, ms));
function save(name, value, directory = evidence) {
  const target = resolve(directory, name);
  const temporary = `${target}.${process.pid}.tmp`;
  writeFileSync(temporary, JSON.stringify(value, null, 2) + '\n');
  renameSync(temporary, target);
}
const read = (name, directory = evidence) => JSON.parse(readFileSync(resolve(directory, name), 'utf8'));
const manifest = () => read('manifest.json');
const log = (line) => {
  appendFileSync(resolve(evidence, 'timeline.log'), `${new Date().toISOString()} ${line}\n`);
  console.log(line);
};
const number = (step) => String(step).padStart(2, '0');
/** How far a live frame is from the note's seeded place, in world units. */
const shift = (frame, note) => (frame ? Math.max(Math.abs(frame.x - note.x), Math.abs(frame.y - note.y)) : 0);

// MARK: - Server

function client() {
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
  return request;
}

async function login(account = fixture) {
  const request = client();
  const { user } = await request('/api/auth/login', 'POST', {
    identifier: account.identifier,
    password: account.password,
  });
  request.user = user;
  return request;
}

/** A new member who joins the fixture trip with its invite. */
async function join(displayName, prefix) {
  const identifier = `${prefix}-${randomUUID().slice(0, 8)}@example.com`;
  const password = `journey-${prefix}-${randomUUID()}`;
  const request = client();
  const { user } = await request('/api/auth/register', 'POST', { identifier, password, displayName });
  await request('/api/invites/accept', 'POST', { code: fixture.inviteCode });
  return { identifier, password, userId: user.id, displayName: user.displayName };
}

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
      patch,
      ...(existing ? { generation: existing.generation } : {}),
      clock: { leaseId: lease.leaseId, elapsedMs: performance.now() - started, uncertaintyMs: 0 },
    });
    assert.equal(result.receipt?.changed, true, `${objectType} ${kind} ${objectId}`);
    return objectId;
  };
}

const activeItems = async (request) =>
  (await request(`${boardPath}/items`)).items.filter((row) => row.state === 'active');

async function seed() {
  const owner = await login();
  assert.equal((await activeItems(owner)).length, 0, 'Use a fresh B8 fixture trip');
  const change = await operations(owner);
  const notes = {};
  let z = 0;
  for (const [key, note] of Object.entries(NOTES)) {
    notes[key] = await change('boardItem', 'create', {
      boardId: 'default-board',
      content: { type: 'note', text: note.text },
      style: { color: note.color },
      frame: { x: note.x, y: note.y, ...SIZE, scale: 1 },
      z: ++z,
    });
  }
  const peer = await join('林小满', 'b8-ios-peer');
  const third = await join('陈一舟', 'b8-ios-third');
  const snapshot = await owner(tripPath);
  save('manifest.json', {
    fixture: { tripId: fixture.tripId, serverURL: origin },
    tripName: snapshot.trip.name,
    owner: { userId: owner.user.id, displayName: owner.user.displayName },
    peer,
    third,
    notes,
    layout: NOTES,
    size: SIZE,
    members: snapshot.members.map((member) => ({ userId: member.userId, displayName: member.displayName })),
  });
  log(`Seeded notes A–D on 主白板 and members 林小满 (${peer.userId}) and 陈一舟 (${third.userId})`);
}

/** Presence for an extra device every 4 s until stopped, when it says it left. */
async function heartbeat(request, body) {
  const send = (extra = {}) => request(`${boardPath}/presence`, 'POST', { ...body, ...extra });
  await send();
  const timer = setInterval(() => send().catch((error) => log(`Presence heartbeat failed: ${error.message}`)), 4000);
  return async () => {
    clearInterval(timer);
    await send({ leave: true });
  };
}

// MARK: - Presence log and handshake files

const presences = () =>
  existsSync(presencePath)
    ? readFileSync(presencePath, 'utf8').split('\n').filter(Boolean).map(JSON.parse)
    : [];

let testRun = null;
async function waitFor(predicate, timeout, what) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const value = await predicate();
    if (value) return value;
    await sleep(25);
  }
  throw Error(`Timed out waiting for ${what}`);
}
/** The first presence the server accepted from this member after `since` that matches. */
const posted = (since, userId, match, what) =>
  waitFor(
    () =>
      presences().find(
        (row) => row.status === 204 && row.userId === userId && row.responseFinishedAt >= since && match(row.body ?? {}),
      ),
    20000,
    what,
  );
const waitForFile = (name, timeout = 300000) =>
  waitFor(
    () => {
      if (existsSync(resolve(handshake, name))) return read(name, handshake);
      if (testRun?.finished) throw Error(`The UI test ended (${testRun.finished}) before ${name}`);
      return null;
    },
    timeout,
    name,
  );
function freshHandshake() {
  rmSync(handshake, { recursive: true, force: true });
  mkdirSync(handshake, { recursive: true });
}

// MARK: - Web

async function openWeb(account, { width = 402, height = 874, deviceScaleFactor = 1 } = {}) {
  const { assertBrowserLaunchAllowed, launchChrome } = await import(
    pathToFileURL(resolve(root, 'app/scripts/browser-runtime.mjs'))
  );
  assertBrowserLaunchAllowed();
  const browser = await launchChrome();
  try {
    const context = await browser.newContext({
      viewport: { width, height },
      deviceScaleFactor,
      locale: 'zh-CN',
      timezoneId: 'Asia/Shanghai',
      colorScheme: 'light',
    });
    const page = await context.newPage();
    await page.goto(origin);
    await page.getByLabel('手机号或邮箱').fill(account.identifier);
    await page.getByLabel('密码', { exact: true }).fill(account.password);
    await page.getByRole('button', { name: '登录并继续' }).click();
    const card = page.locator('.trip-card, .continue-card').filter({
      has: page.getByRole('heading', { name: manifest().tripName, exact: true }),
    });
    await card.first().click({ timeout: 30000 });
    await page.locator('nav button[aria-label="白板"]:visible').first().waitFor({ timeout: 30000 });
    // The web reopens the page in the account's navigation context, the board after an earlier
    // run: start outside it, so the browser's member is not on the board before a step says so.
    await page.locator('nav button[aria-label="行程"]:visible').first().click();
    await page.locator('.board-container').waitFor({ state: 'detached', timeout: 30000 });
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

/** Every note can be clicked at its centre. */
const notesShown = (page) =>
  page.evaluate((ids) => {
    return ids.every((id) => {
      const rect = document.querySelector(`#items > [data-item-id="${id}"]`)?.getBoundingClientRect();
      if (!rect) return false;
      const hit = document.elementFromPoint(rect.left + rect.width / 2, rect.top + rect.height / 2);
      return hit?.closest('[data-item-id]')?.dataset.itemId === id;
    });
  }, Object.values(manifest().notes));

/** 适应全板 where the zoom bar shows it, else the zoom button that switches 80% and fit. */
async function fitWeb(page) {
  const fit = page.locator('button[aria-label="适应全板"]:visible').first();
  if (await fit.isVisible().catch(() => false)) await fit.click();
  for (let attempt = 0; attempt < 3 && !(await notesShown(page)); attempt++) {
    const toggle = page.locator('button[aria-label^="当前缩放"]:visible').first();
    if (!(await toggle.isVisible().catch(() => false))) break;
    await toggle.click();
    await sleep(300);
  }
  await waitFor(() => notesShown(page), 10000, 'all four notes on the web stage');
}

/** A point on the web stage clear of every item and control. */
async function emptyPoint(page) {
  const point = await page.evaluate(() => {
    const stage = document.querySelector('#stage').getBoundingClientRect();
    for (const fy of [0.9, 0.82, 0.74, 0.16, 0.66])
      for (const fx of [0.5, 0.3, 0.7, 0.15, 0.85]) {
        const x = stage.left + stage.width * fx;
        const y = stage.top + stage.height * fy;
        const hit = document.elementFromPoint(x, y);
        if (hit?.closest('#stage') && !hit.closest('[data-item-id], button, input, [role="menu"], .handle, .box'))
          return { x, y };
      }
    return null;
  });
  assert(point, 'No empty point on the web stage');
  return point;
}

const rectOf = (page, id) =>
  page.locator(`#items > [data-item-id="${id}"]`).evaluate((node) => {
    const rect = node.getBoundingClientRect();
    return { left: rect.left, top: rect.top, width: rect.width, height: rect.height };
  });
const webZoom = (page) =>
  page.locator('#world').evaluate((node) => new DOMMatrix(getComputedStyle(node).transform).a);

// MARK: - Interop

async function interop() {
  freshHandshake();
  const data = manifest();
  const { notes, peer, owner } = data;
  const peerAPI = await login(peer);
  const { browser, page } = await openWeb(peer);
  const run = runTests('JourneyUITests/BoardB8AcceptanceUITests/testPresenceInterop');
  const timings = [];
  try {
    // Web → iOS: the browser acts; the app times what it shows from the accepted presence.
    const webAct = async (step, name, act, match) => {
      const watch = await waitForFile(`native-watch-${number(step)}.json`);
      const since = Date.now();
      await act(watch);
      const row = await posted(since, peer.userId, (body) => match(body, watch), `${name} presence`);
      save(`web-step-${number(step)}.json`, { name, responseFinishedAt: row.responseFinishedAt, body: row.body }, handshake);
      const seen = await waitForFile(`native-observed-${number(step)}.json`, 90000);
      const elapsedMs = seen.observedAt - row.responseFinishedAt;
      const result = { direction: 'web→iOS', step, name, elapsedMs, ...seen, presence: row };
      timings.push(result);
      log(`web → iOS ${name}: ${Math.round(elapsedMs)} ms (${seen.shown})`);
      return result;
    };
    const item = (key) => page.locator(`#items > [data-item-id="${notes[key]}"]`);
    await webAct(1, '进入白板', async () => {
      await openWebBoard(page);
      await fitWeb(page);
    }, (body) => !body.leave);
    await webAct(2, '选中 A', () => item('A').click(), (body) => body.selected?.includes(notes.A) && !body.editing);
    await webAct(3, '编辑 A', () => item('A').dblclick(), (body) => body.editing === notes.A);
    await webAct(4, '取消选中', async () => {
      const { x, y } = await emptyPoint(page);
      await page.mouse.click(x, y);
    }, (body) => !body.editing && body.selected?.length === 0);
    await webAct(5, '拖动 B 未松手', async () => {
      const rect = await rectOf(page, notes.B);
      await page.mouse.move(rect.left + rect.width / 2, rect.top + rect.height / 2);
      await page.mouse.down();
      await page.mouse.move(rect.left + rect.width / 2 + 110, rect.top + rect.height / 2 + 80, { steps: 2 });
    }, (body, watch) => shift(body.live?.[notes.B], NOTES.B) * watch.scale >= 19.5);
    const released = Date.now();
    await page.mouse.up();
    await posted(released, peer.userId, (body) => body.live === null, 'the drag end presence');
    await webAct(6, '离开白板', () => page.locator('nav button[aria-label="行程"]:visible').first().click(), (body) => body.leave === true);

    // 林小满 on a device that never sends again: shown, then dropped after 15 s.
    const silent = `b8-ios-silent-${randomUUID().slice(0, 8)}`;
    const appeared = await webAct(
      7,
      '另一台设备出现',
      () => peerAPI(`${boardPath}/presence`, 'POST', { deviceId: silent, selected: [notes.A], editing: null, live: null }),
      (body) => body.deviceId === silent,
    );
    await waitForFile('native-watch-08.json');
    save('web-step-08.json', { name: '静默过期', responseFinishedAt: appeared.presence.responseFinishedAt }, handshake);
    const gone = await waitForFile('native-observed-08.json', 90000);
    const expiry = { ...gone, expiredAfterMs: gone.observedAt - appeared.presence.responseFinishedAt, presence: appeared.presence };
    log(`Silent expiry on iOS after ${Math.round(expiry.expiredAfterMs)} ms`);

    // iOS → web: the app acts; the browser times what it shows from the accepted presence.
    await openWebBoard(page);
    await fitWeb(page);
    const nativeAct = async (step, name, condition, argument, match, extra = {}) => {
      const observed = page
        .waitForFunction(condition, argument, { polling: 'raf', timeout: 120000 })
        .then((handle) => handle.jsonValue());
      save(`web-watch-${number(step)}.json`, { name, at: Date.now(), ...extra }, handshake);
      const source = await waitForFile(`native-step-${number(step)}.json`);
      const row = await posted(source.startedAt, owner.userId, match, `${name} presence`);
      const observedAt = await observed;
      const elapsedMs = observedAt - row.responseFinishedAt;
      const shown = await page.evaluate(() =>
        [...document.querySelectorAll('.box.peer')].map((box) => ({
          item: box.closest('[data-item-id]')?.dataset.itemId,
          who: box.querySelector('.who')?.textContent,
          editing: box.classList.contains('editing'),
        })),
      );
      save(`web-observed-${number(step)}.json`, { name, observedAt, elapsedMs }, handshake);
      const result = { direction: 'iOS→web', step, name, elapsedMs, observedAt, startedAt: source.startedAt, shown, presence: row };
      timings.push(result);
      log(`iOS → web ${name}: ${Math.round(elapsedMs)} ms`);
      await page.screenshot({ path: resolve(evidence, `web-native-${number(step)}.png`) });
      return result;
    };
    const peerBox = ({ id, name, editing }) => {
      const box = document.querySelector(`#items > [data-item-id="${id}"] .box.peer`);
      return box && box.classList.contains('editing') === editing && box.querySelector('.who')?.textContent === name
        ? Date.now()
        : false;
    };
    await nativeAct(1, '选中 C', peerBox, { id: notes.C, name: owner.displayName, editing: false },
      (body) => body.selected?.includes(notes.C) && !body.editing);
    await nativeAct(2, '编辑 C', peerBox, { id: notes.C, name: owner.displayName, editing: true },
      (body) => body.editing === notes.C);
    await nativeAct(3, '取消选中', () => (document.querySelector('.box.peer') ? false : Date.now()), undefined,
      (body) => !body.editing && body.selected?.length === 0);
    const before = await waitFor(async () => {
      const shown = await page.evaluate((id) => Boolean(document.querySelector(`#items > [data-item-id="${id}"] .box.peer`)), notes.D);
      return shown && rectOf(page, notes.D);
    }, 60000, 'D selected on iOS');
    const zoom = await webZoom(page);
    await nativeAct(
      4,
      '拖动 D 未松手',
      ({ id, left, top }) => {
        const rect = document.querySelector(`#items > [data-item-id="${id}"]`)?.getBoundingClientRect();
        return rect && Math.max(Math.abs(rect.left - left), Math.abs(rect.top - top)) >= 20 ? Date.now() : false;
      },
      { id: notes.D, left: before.left, top: before.top },
      (body) => shift(body.live?.[notes.D], NOTES.D) * zoom >= 19.5,
      { scale: zoom },
    );
    await nativeAct(
      5,
      '离开白板',
      () => (document.querySelector('.box.peer') || document.querySelector('.members-button .avatar.on-board') ? false : Date.now()),
      undefined,
      (body) => body.leave === true,
    );
    await waitForFile('native-complete.json');
    await run.promise;

    const sides = (direction) => timings.filter((row) => row.direction === direction);
    const report = {
      thresholdMs: LIMIT,
      timingOrigin: 'dev-server presence response finish (JOURNEY_ACCEPTANCE_PRESENCE)',
      webToIOS: sides('web→iOS'),
      iOSToWeb: sides('iOS→web'),
      expiry,
      summary: {
        webToIOS: sides('web→iOS').map((row) => [row.name, Math.round(row.elapsedMs)]),
        iOSToWeb: sides('iOS→web').map((row) => [row.name, Math.round(row.elapsedMs)]),
        maxMs: Math.round(Math.max(...timings.map((row) => row.elapsedMs))),
        silentExpiryMs: Math.round(expiry.expiredAfterMs),
      },
    };
    save('interop-timing.json', report);
    for (const row of timings) assert(row.elapsedMs <= LIMIT, `${row.direction} ${row.name} took ${row.elapsedMs} ms`);
    assert(sides('web→iOS').length >= 3 && sides('iOS→web').length >= 3);
    assert(
      expiry.expiredAfterMs > 15000 && expiry.expiredAfterMs <= 21000,
      `The silent device expired after ${expiry.expiredAfterMs} ms`,
    );
    log(`Interop: ${timings.length} timed steps, at most ${report.summary.maxMs} ms; silent expiry ${report.summary.silentExpiryMs} ms`);
  } finally {
    run.stop();
    await browser.close();
  }
}

// MARK: - Light and dark capture

function simctl(...args) {
  return execFileSync('xcrun', ['simctl', ...args], {
    encoding: 'utf8',
    env: { ...process.env, DEVELOPER_DIR: developerDir },
  }).trim();
}
function simulator() {
  const udid = process.env.B8_SIMULATOR_UDID;
  assert(udid, 'B8_SIMULATOR_UDID is required');
  return udid;
}

/** The viewport the app saved for 主白板, from its preferences in the simulator. */
function simulatorViewport() {
  const preferences = resolve(
    simctl('get_app_container', simulator(), bundleID, 'data'),
    'Library/Preferences',
    `${bundleID}.plist`,
  );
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
    raise SystemExit('Expected one saved viewport for the B8 board')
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

async function capture() {
  freshHandshake();
  const data = manifest();
  const { notes, third } = data;
  // The interop drags moved B and D: put the four notes back in their grid first.
  const owner = await login();
  const change = await operations(owner);
  for (const [key, note] of Object.entries(NOTES)) {
    const row = (await activeItems(owner)).find((entry) => entry.id === notes[key]);
    const { frame } = row.payload;
    if (frame.x !== note.x || frame.y !== note.y)
      await change('boardItem', 'patch', { frame: { ...frame, x: note.x, y: note.y } }, row);
  }
  // 陈一舟 selects A and edits B from a device of the runner, seen alike on both sides.
  const stop = await heartbeat(await login(third), {
    deviceId: `b8-ios-capture-${randomUUID().slice(0, 8)}`,
    selected: [notes.A, notes.B],
    editing: notes.B,
    live: null,
  });
  const { browser, page } = await openWeb(data.peer, { deviceScaleFactor: 3 });
  const run = runTests('JourneyUITests/BoardB8AcceptanceUITests/testCapturePresence');
  try {
    await openWebBoard(page);
    await fitWeb(page);
    const ready = await waitForFile('native-captured.json', 600000);
    // The app saved its fitted viewport; once that reaches the plist it puts every note
    // centre where the app reported it.
    const zoom = Number(ready.zoom.replace(/[^\d.]/g, '')) / 100;
    const misplaced = (view) =>
      Object.entries(NOTES).map(([key, note]) => {
        const shown = ready.items[key];
        const x = ready.stage.x + view.x + (note.x + SIZE.w / 2) * view.k;
        const y = ready.stage.y + view.y + (note.y + SIZE.h / 2) * view.k;
        return Math.max(Math.abs(x - shown.midX), Math.abs(y - shown.midY));
      });
    const view = await waitFor(
      () => {
        const saved = simulatorViewport();
        return Math.abs(saved.k - zoom) < 0.011 && Math.max(...misplaced(saved)) < 3 && saved;
      },
      15000,
      'the fitted viewport in the app preferences',
    );
    save('comparison-viewport.json', { ...ready, view });
    await page.setViewportSize({ width: Math.round(ready.screen.width), height: Math.round(ready.screen.height) });
    await fitWeb(page);
    // Move the web's own view to the app's, then pin the transform as the B9 capture does.
    const stage = page.locator('#stage');
    const transform = () =>
      page.locator('#world').evaluate((node) => {
        const matrix = new DOMMatrix(getComputedStyle(node).transform);
        return { x: matrix.e, y: matrix.f, k: matrix.a };
      });
    let current = await transform();
    await stage.dispatchEvent('wheel', { deltaY: -Math.log(view.k / current.k) / 0.005, clientX: 0, clientY: 0, ctrlKey: true });
    current = await transform();
    await stage.dispatchEvent('wheel', { deltaX: current.x - view.x, deltaY: current.y - view.y });
    for (const id of Object.values(notes)) await page.locator(`#items > [data-item-id="${id}"]`).waitFor({ state: 'visible' });
    const frames = () => page.evaluate(() => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))));
    for (const scheme of ['light', 'dark']) {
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
          const world = document.querySelector('#world');
          world.style.transform = `translate(${view.x}px, ${view.y}px) scale(${view.k})`;
          world.style.setProperty('--ik', String(1 / view.k));
        },
        { scheme, view },
      );
      await page.waitForFunction(
        ({ a, b }) =>
          document.querySelector(`#items > [data-item-id="${a}"] .box.peer:not(.editing)`) &&
          document.querySelector(`#items > [data-item-id="${b}"] .box.peer.editing`) &&
          document.querySelector('.members-button .avatar.on-board'),
        { a: notes.A, b: notes.B },
        { timeout: 20000 },
      );
      await frames();
      assert.equal(await page.evaluate(() => document.documentElement.dataset.theme), scheme);
      await page.screenshot({ path: resolve(evidence, `web-board-${scheme}.png`) });
      await page.locator('#stage').screenshot({ path: resolve(evidence, `web-stage-${scheme}.png`) });
      log(`Captured the web as 林小满 in ${scheme} at the app's ${ready.screen.width} × ${ready.screen.height} viewport`);
    }
    save('web-captured.json', { at: Date.now() }, handshake);
    await run.promise;
  } finally {
    run.stop();
    await browser.close();
    await stop();
  }
  compare();
}

function compare() {
  const ready = read('comparison-viewport.json');
  const swift = (script, ...args) => execFileSync('swift', [resolve(root, 'mobile/tools', script), ...args.map(String)]);
  for (const scheme of ['light', 'dark']) {
    const file = (name) => resolve(evidence, name);
    swift('b2-ios-side-by-side.swift', file(`web-board-${scheme}.png`), 'Web', file(`ios-board-${scheme}-full.png`), 'iOS',
      file(`side-by-side-${scheme}.png`));
    swift('b2-ios-crop-stage.swift', file(`ios-board-${scheme}-full.png`), file(`ios-stage-${scheme}.png`),
      ready.stage.x, ready.stage.y, ready.stage.width, ready.stage.height, ready.screen.width);
    // The web stage fills the page, the app's sits below its navigation bar; both carry the same
    // viewport, so the same stage-relative area shows the same part of the board.
    swift('b2-ios-crop-stage.swift', file(`web-stage-${scheme}.png`), file(`web-stage-crop-${scheme}.png`),
      0, 0, ready.stage.width, ready.stage.height, ready.stage.width);
    swift('b2-ios-side-by-side.swift', file(`web-stage-crop-${scheme}.png`), 'Web', file(`ios-stage-${scheme}.png`), 'iOS',
      file(`side-by-side-stage-${scheme}.png`));
  }
  log('Created light and dark web/iOS pairs of the whole screen and of the board stage');
}

// MARK: - VoiceOver

async function voiceover() {
  freshHandshake();
  const data = manifest();
  const { notes, peer, owner } = data;
  const stop = await heartbeat(await login(peer), {
    deviceId: `b8-ios-voiceover-${randomUUID().slice(0, 8)}`,
    selected: [notes.A, notes.B],
    editing: notes.B,
    live: null,
  });
  const run = runTests('JourneyUITests/BoardB8AcceptanceUITests/testVoiceOverReadsPresence');
  try {
    await run.promise;
  } finally {
    run.stop();
    await stop();
  }
  const flow = read('voiceover-flow.json', handshake);
  const speech = read('voiceover-speech.json', handshake);
  const chosen = presences().find(
    (row) =>
      row.status === 204 &&
      row.userId === owner.userId &&
      row.responseFinishedAt >= flow.activatedAt &&
      row.body?.selected?.includes(notes.C),
  );
  assert(chosen, 'Choosing C with VoiceOver sent the selection');
  save('voiceover-result.json', { flow, speech, presence: chosen });
  log(`VoiceOver read ${Object.keys(speech.heard).length} presence phrases; choosing C sent its selection`);
}

// MARK: - Test runs

function runTests(selector, extraEnvironment = {}) {
  const result = resolve(evidence, `${mode}-${Date.now()}.xcresult`);
  const child = spawn(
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
      resolve(process.env.B8_DERIVED_DATA_PATH || resolve(root, '.local/ios')),
      '-parallel-testing-enabled',
      'NO',
      '-resultBundlePath',
      result,
      `-only-testing:${selector}`,
      'CODE_SIGNING_ALLOWED=NO',
    ],
    {
      cwd: root,
      env: {
        ...process.env,
        DEVELOPER_DIR: developerDir,
        TEST_RUNNER_B8_EVIDENCE_DIR: evidence,
        TEST_RUNNER_B8_HANDSHAKE_DIR: handshake,
        TEST_RUNNER_JOURNEY_FIXTURE_JSON: JSON.stringify(fixture),
        ...extraEnvironment,
      },
      stdio: 'inherit',
    },
  );
  const run = { finished: null, stop: () => run.finished || child.kill('SIGTERM') };
  run.promise = new Promise((done, fail) => {
    child.once('error', fail);
    child.once('exit', (code, signal) => {
      run.finished = signal || `exit ${code}`;
      if (code === 0) {
        log(`${selector} passed, result ${result}`);
        done(result);
      } else {
        fail(Error(`${selector} failed (${run.finished}), result ${result}`));
      }
    });
  });
  // A failure surfaces where the runner awaits it, or through the handshake waits.
  run.promise.catch(() => {});
  testRun = run;
  return run;
}

async function runUnit() {
  const request = await login();
  // The real-server presence test creates a note, so it gets its own trip.
  const { trip } = await request('/api/trips', 'POST', {
    id: randomUUID(),
    name: 'B8 原生单测',
    destination: '南京',
    teamMode: 'equal',
    timezone: 'Asia/Shanghai',
    currency: 'CNY',
    startDate: '2026-11-07',
    dayCount: 2,
  });
  await runTests('JourneyTests', {
    TEST_RUNNER_JOURNEY_TEST_BASE_URL: origin,
    TEST_RUNNER_JOURNEY_TEST_IDENTIFIER: fixture.identifier,
    TEST_RUNNER_JOURNEY_TEST_PASSWORD: fixture.password,
    TEST_RUNNER_JOURNEY_TEST_TRIP_ID: trip.id,
  }).promise;
}

const modes = { seed, unit: runUnit, interop, capture, compare, voiceover };
assert(modes[mode], `Usage: node mobile/tools/board-b8-ios-acceptance.mjs <${Object.keys(modes).join('|')}>`);
await modes[mode]();
