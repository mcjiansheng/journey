#!/usr/bin/env node
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { routeSignature } from '../../app/src/domain.js';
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
  process.env.B7_EVIDENCE_DIR || resolve(root, '.local/evidence/1204-native-B7-ios'),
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
  const request = async (path, method = 'GET', body) => {
    const response = await fetch(origin + path, {
      method,
      headers: {
        Origin: origin,
        ...(cookie ? { Cookie: cookie } : {}),
        ...(csrf ? { 'X-CSRF-Token': csrf } : {}),
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    cookie = response.headers.get('set-cookie')?.split(';')[0] || cookie;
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
async function seed() {
  const request = await api();
  assert.equal(
    (await request(itemsPath)).items.filter((row) => row.state === 'active').length,
    0,
    'Seed B7 on its dedicated fresh board',
  );
  const { objects } = await request(`/api/trips/${fixture.tripId}`);
  const dayID = objects.find((row) => row.kind === 'day' && row.payload.ordinal === 1).id;
  const first = objects.find((row) => row.kind === 'activity' && row.payload.dayId === dayID);
  const mark = { icon: 'flag', color: 'graphite' };
  const place = {
    name: 'B7 玄武湖',
    address: '玄武巷 1 号',
    lng: 118.8127,
    lat: 32.0805,
    coordSystem: 'GCJ-02',
  };
  const change = await writer(request);
  if (!objects.some((row) => row.kind === 'markPreset' && row.payload.name === '湖畔'))
    await change('markPreset', { ...mark, name: '湖畔', order: 0 });
  const favoriteID =
    objects.find((row) => row.kind === 'favorite' && row.payload.name === place.name)?.id ||
    (await change('favorite', { ...place, mark }));
  const title = 'B7 玄武湖散步';
  const previous = objects.find((row) => row.kind === 'activity' && row.payload.title === title);
  const secondActivityID =
    previous?.id ||
    (await change('activity', {
      title,
      dayId: dayID,
      order: 1,
      place,
      time: { mode: 'precise', start: '14:00', end: '15:30' },
    }));
  const second = previous || { id: secondActivityID, payload: { place } };
  await change('route', {
    fromId: first.id,
    toId: secondActivityID,
    mode: 'walking',
    minutes: 27,
    manual: true,
    inputSignature: routeSignature(first, second, 'walking'),
    distance: 2100,
    path: [
      [first.payload.place.lng, first.payload.place.lat],
      [118.818, 32.064],
      [place.lng, place.lat],
    ],
  });
  const specs = [
    ['countdown', 0, 0, 'S', {}, 'flip'],
    ['clock', 192, 0, 'S', {}, 'sky'],
    ['expense', 384, 0, 'S', {}, 'receipt'],
    ['place', 0, 192, 'S', { favoriteId: favoriteID }, 'polaroid'],
    ['places', 384, 192, 'M', { mark }],
    ['activity', 0, 384, 'M', { activityId: first.id }],
    ['day', 384, 384, 'M', { dayId: dayID }],
    ['route', 0, 576, 'M', { dayId: dayID }],
  ];
  const ids = {};
  for (const [kind, x, y, size, source, variant] of specs) {
    const style = { size, ...(variant ? { variant } : {}) };
    if (['place', 'places', 'route'].includes(kind)) style.mapStyle = 'sketch';
    ids[kind] = await change('boardItem', {
      boardId: 'default-board',
      z: Object.keys(ids).length + 1,
      frame: {
        x,
        y,
        w: size === 'S' ? 168 : 352,
        h: 168,
        rotation: 0,
        scale: 1,
      },
      content: { type: 'widget', kind, ...source },
      style,
    });
  }
  save('manifest.json', {
    ids,
    referenceID: ids.activity,
    favoriteID,
    dayID,
    firstActivityID: first.id,
    secondActivityID,
    fixture: { serverURL: origin, tripId: fixture.tripId },
    items: (await request(itemsPath)).items,
  });
  log('Seeded eight widget kinds, two activities with locations, a favorite, a mark, and a route');
}
async function writer(request) {
  const lease = await request('/api/clock', 'POST', { deviceId: randomUUID() });
  const started = performance.now();
  return async (objectType, patch, item) => {
    const objectId = item?.id || randomUUID();
    const result = await request(`/api/trips/${fixture.tripId}/operations`, 'POST', {
      id: randomUUID(),
      objectId,
      objectType,
      kind: item ? 'delete' : 'create',
      patch,
      ...(item ? { generation: item.generation } : {}),
      clock: {
        leaseId: lease.leaseId,
        elapsedMs: performance.now() - started,
        uncertaintyMs: 0,
      },
    });
    assert.equal(result.receipt?.changed, true, `${objectType} ${objectId} was not persisted`);
    return objectId;
  };
}
async function prepareCapture() {
  const request = await api();
  const change = await writer(request);
  const ids = Object.values(read('manifest.json').ids);
  for (const item of (await request(itemsPath)).items) {
    if (item.state === 'active' && !ids.includes(item.id))
      await change('boardItem', undefined, item);
  }
  const objects = (await request(itemsPath)).items.filter((row) => row.state === 'active');
  assert.equal(objects.length, 8);
  save('comparison-content.json', { objects });
  log('Prepared eight widget types for the light/dark comparison');
}
function waitForFile(name, timeout) {
  return waitFor(() => (existsSync(resolve(evidence, name)) ? read(name) : null), timeout);
}
function receiptAfter(kind, startedAt, objectID) {
  return waitFor(() =>
    receipts().find(
      (row) =>
        row.status === 200 &&
        row.receipt?.changed &&
        row.responseFinishedAt >= startedAt &&
        row.operation?.kind === 'create' &&
        row.operation?.objectType === 'boardItem' &&
        row.operation?.patch?.content?.kind === kind &&
        (!objectID || row.operation.objectId === objectID),
    ),
  );
}
function webWidget(page, id, kind) {
  const className = { countdown: 'count', clock: 'clock', expense: 'exp' }[kind];
  return page.locator(`#items > [data-item-id="${id}"] .widget-frame.w-${className}`);
}
async function webObserve() {
  const { browser, page } = await openWeb();
  const observations = [];
  try {
    save('web-ready.json', { at: Date.now() });
    for (let index = 1; index <= 3; index++) {
      const number = String(index).padStart(3, '0');
      const { kind, startedAt } = await waitForFile(`native-step-${number}.json`);
      const accepted = await receiptAfter(kind, startedAt);
      const objectId = accepted.operation.objectId;
      const target = webWidget(page, objectId, kind);
      await target.waitFor({ state: 'visible', timeout: 4000 });
      const observedAt = Date.now();
      const row = {
        kind,
        objectId,
        operation: accepted.operation,
        observedAt,
        responseFinishedAt: accepted.responseFinishedAt,
        elapsedMs: Math.max(0, observedAt - accepted.responseFinishedAt),
        renderedText: await target.innerText(),
      };
      save(`native-ack-${number}.json`, row);
      assert(row.elapsedMs <= 3000, `iOS to Web ${kind} took ${row.elapsedMs} ms`);
      observations.push(row);
      log(`iOS → Web ${kind}: ${row.elapsedMs} ms, ${objectId}`);
    }
    save('native-to-web.json', { observations });
  } finally {
    await browser.close();
  }
}
async function webEdit() {
  const { browser, page } = await openWeb();
  try {
    await waitForFile('native-receiver-ready.json');
    await page.locator('#toolbar button[data-tool="sticker"]').click();
    await page.locator('#panel [role="tab"]').filter({ hasText: '小组件' }).click();
    const observations = [];
    for (const [index, [kind, label]] of [
      ['countdown', '倒计时'],
      ['clock', '当地时间'],
      ['expense', '费用'],
    ].entries()) {
      const number = String(index + 1).padStart(3, '0');
      const startedAt = Date.now();
      await page
        .locator('#panel')
        .getByRole('button', { name: '添加' + label, exact: true })
        .click();
      const accepted = await receiptAfter(kind, startedAt);
      const objectId = accepted.operation.objectId;
      await webWidget(page, objectId, kind).waitFor({ timeout: 4000 });
      save(`web-step-${number}.json`, {
        objectId,
        kind,
        responseFinishedAt: accepted.responseFinishedAt,
      });
      const native = await waitForFile(`web-observed-${number}.json`, 15000);
      assert.equal(native.objectId, objectId);
      const elapsedMs = Math.max(0, native.observedAt - accepted.responseFinishedAt);
      assert(elapsedMs <= 3000, `Web to iOS ${kind} took ${elapsedMs} ms`);
      observations.push({
        ...native,
        kind,
        elapsedMs,
        responseFinishedAt: accepted.responseFinishedAt,
        operation: accepted.operation,
      });
      log(`Web → iOS ${kind}: ${elapsedMs} ms, ${objectId}`);
    }
    save('web-to-native.json', { observations });
  } finally {
    await browser.close();
  }
}
async function verifyActions() {
  const native = read('native-actions.json');
  const patch = (condition) =>
    waitFor(() =>
      receipts().find(
        (row) =>
          row.status === 200 &&
          row.receipt?.changed &&
          row.responseFinishedAt >= native.startedAt &&
          row.operation?.objectId === native.objectId &&
          condition(row.operation.patch),
      ),
    );
  const resize = await patch((value) => value?.style?.size === 'M' && value?.frame?.w > 168);
  const linked = await patch((value) => value?.linkedActivityId);
  const request = await api();
  const { objects } = await request(`/api/trips/${fixture.tripId}`);
  const board = (await request(itemsPath)).items.find((row) => row.id === native.objectId);
  const activity = objects.find((row) => row.id === linked.operation.patch.linkedActivityId);
  const day = objects.find((row) => row.id === activity?.payload.dayId);
  const creation = receipts().find(
    (row) =>
      row.status === 200 &&
      row.receipt?.changed &&
      row.operation?.kind === 'create' &&
      row.operation?.objectId === activity?.id,
  );
  assert(
    resize.responseFinishedAt >= native.startedAt &&
      creation?.responseFinishedAt <= linked.responseFinishedAt,
  );
  assert.equal(board.payload.style.size, 'M');
  assert.equal(board.payload.linkedActivityId, activity.id);
  assert.equal(day.payload.date, null);
  assert.equal(activity.payload.place.name, 'B7 玄武湖');
  save('widget-actions-objects.json', {
    native,
    board,
    activity,
    day,
    resize,
    creation,
    linked,
  });
  log('Opened map in iOS, persisted S→M, and linked an activity on a day without a date');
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
  throw Error('Timed out waiting for B7 UI acceptance event');
}
function simulatorViewport() {
  const udid = process.env.B7_SIMULATOR_UDID;
  assert(udid, 'B7_SIMULATOR_UDID is required for the matching Web screenshot');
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
    raise SystemExit('Expected one saved viewport for the B7 fixture trip')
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
    assert.equal(items.length, 8, 'Prepare the same eight comparison widgets on both clients');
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
  const udid = process.env.B7_SIMULATOR_UDID;
  assert(udid, 'B7_SIMULATOR_UDID is required for UI test modes');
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
      resolve(process.env.B7_DERIVED_DATA_PATH || resolve(root, '.local/ios')),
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
        TEST_RUNNER_B7_EVIDENCE_DIR: evidence,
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
    name: 'B7 原生单测',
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
  'ui-native': 'testNativeWidgetsAppearOnWeb',
  'ui-receive': 'testWebWidgetsAppearOnNative',
  'ui-actions': 'testWidgetOpenResizeAndSchedule',
  'ui-map-return': 'testMapOpensCleanlyFromTheTabAfterFollowingAWidget',
  'ui-capture': 'testCaptureWidgetComparison',
  'ui-voiceover': 'testVoiceOverCanAddWidget',
};
const modes = {
  seed,
  'prepare-capture': prepareCapture,
  'web-observe': webObserve,
  'web-edit': webEdit,
  'capture-web': captureWeb,
  compare,
  'verify-actions': verifyActions,
  unit: runUnit,
  ...Object.fromEntries(
    Object.entries(uiModes).map(([name, test]) => [
      name,
      () => runTests(`JourneyUITests/BoardB7AcceptanceUITests/${test}`),
    ]),
  ),
};
assert(
  modes[mode],
  `Usage: node mobile/tools/board-b7-ios-acceptance.mjs <${Object.keys(modes).join('|')}>`,
);
await modes[mode]();
