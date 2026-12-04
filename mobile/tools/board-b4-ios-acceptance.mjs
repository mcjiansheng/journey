#!/usr/bin/env node
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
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
  process.env.B4_EVIDENCE_DIR ||
    resolve(root, '.local/evidence/1204-native-B4-ios'),
);
const fixture = JSON.parse(
  readFileSync(
    resolve(
      process.env.JOURNEY_FIXTURE_PATH ||
        resolve(root, '.local/mobile-acceptance/fixture.json'),
    ),
    'utf8',
  ),
);
const origin = fixture.serverURL.replace(/\/+$/, '');
const receiptPath = resolve(
  process.env.JOURNEY_ACCEPTANCE_RECEIPTS ||
    resolve(evidence, 'operation-receipts.jsonl'),
);
const mode = process.argv[2];
mkdirSync(evidence, { recursive: true });
const sleep = (ms) =>
  new Promise((resolveSleep) => setTimeout(resolveSleep, ms));
function save(name, value) {
  const target = resolve(evidence, name);
  const temporary = target + '.' + process.pid + '.tmp';
  writeFileSync(temporary, JSON.stringify(value, null, 2) + '\n');
  renameSync(temporary, target);
}
const read = (name) =>
  JSON.parse(readFileSync(resolve(evidence, name), 'utf8'));
const log = (line) => {
  appendFileSync(
    resolve(evidence, 'b4-timeline.log'),
    new Date().toISOString() + ' ' + line + '\n',
  );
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
  const existing = (await request(itemsPath)).items;
  assert.equal(
    existing.filter((row) => row.state === 'active').length,
    0,
    'Use a fresh dedicated B4 fixture',
  );
  const lease = await request('/api/clock', 'POST', { deviceId: randomUUID() });
  const started = performance.now(),
    ids = {};
  const specs = [
    ['reference', 0, 0, '<div>共同便签</div>', '共同便签'],
    ['second', 270, 0, '<div>第二张便签</div>', '第二张便签'],
    ['third', 0, 205, '<div>第三张便签</div>', '第三张便签'],
  ];
  for (const [name, x, y, html, text] of specs) {
    const id = randomUUID();
    ids[name] = id;
    const result = await request(
      `/api/trips/${fixture.tripId}/operations`,
      'POST',
      {
        id: randomUUID(),
        objectId: id,
        objectType: 'boardItem',
        kind: 'create',
        patch: {
          boardId: 'default-board',
          frame: { x, y, w: 240, h: 180, rotation: 0, scale: 1 },
          z: Object.keys(ids).length,
          content: { type: 'note', html, text },
          style: { color: 'yellow', variant: 'plain', fontSize: 'm' },
        },
        clock: {
          leaseId: lease.leaseId,
          elapsedMs: performance.now() - started,
          uncertaintyMs: 0,
        },
      },
    );
    assert.equal(result.receipt?.changed, true, `Seed ${name}`);
  }
  save('manifest.json', {
    ids,
    fixture: { serverURL: origin, tripId: fixture.tripId },
    items: (await request(itemsPath)).items,
  });
  log(`Seeded ${Object.keys(ids).length} notes`);
}
async function openWeb() {
  const { assertBrowserLaunchAllowed, launchChrome } = await import(
    pathToFileURL(resolve(root, 'app/scripts/browser-runtime.mjs'))
  );
  assertBrowserLaunchAllowed();
  const browser = await launchChrome();
  const context = await browser.newContext({
    viewport: { width: 1440, height: 1000 },
    locale: 'zh-CN',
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
    (response) =>
      new URL(response.url()).pathname === itemsPath && response.ok(),
  );
  await page.locator('nav button[aria-label="白板"]:visible').first().click();
  await loaded;
  await page
    .locator('.board-container[data-loading="false"]')
    .waitFor({ timeout: 30000 });
  await page.evaluate(() => document.fonts.ready);
  await page.keyboard.press('Escape');
  const close = page.locator('#panel button[aria-label="关闭"]').first();
  if (await close.isVisible().catch(() => false)) await close.click();
  await page.getByRole('button', { name: '适应全板', exact: true }).click();
  return { browser, page };
}
const receipts = () =>
  existsSync(receiptPath)
    ? readFileSync(receiptPath, 'utf8')
        .split('\n')
        .filter(Boolean)
        .map(JSON.parse)
    : [];
async function prepareCapture() {
  const request = await api();
  const lease = await request('/api/clock', 'POST', { deviceId: randomUUID() });
  const started = performance.now();
  const items = (await request(itemsPath)).items;
  const byName = read('manifest.json').ids;
  const cases = [
    [
      byName.second,
      '<div><span data-color="red"><i><u>斜体下划线</u></i></span></div><div data-align="right">右对齐</div>',
      '斜体下划线\n右对齐',
    ],
    [
      byName.third,
      '<ul><li>项目符号</li></ul><ol><li>编号</li></ol><ul data-list="check"><li data-checked="false">待勾选</li></ul>',
      '项目符号\n编号\n待勾选',
    ],
  ];
  for (const [id, html, text] of cases) {
    const item = items.find((row) => row.id === id);
    assert(item?.payload, `Missing seeded capture object ${id}`);
    const result = await request(
      `/api/trips/${fixture.tripId}/operations`,
      'POST',
      {
        id: randomUUID(),
        objectId: id,
        objectType: 'boardItem',
        kind: 'patch',
        generation: item.generation,
        patch: { content: { type: 'note', html, text } },
        clock: {
          leaseId: lease.leaseId,
          elapsedMs: performance.now() - started,
          uncertaintyMs: 0,
        },
      },
    );
    assert.equal(
      result.receipt?.changed,
      true,
      `Capture formatting patch for ${id} failed`,
    );
  }
  save('b4-comparison-content.json', {
    ids: byName,
    objects: (await request(itemsPath)).items,
  });
  log(
    'Prepared red italic/underline, alignment, bulleted and numbered list, and checklist notes',
  );
}
async function waitFor(predicate, timeout = 180000) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const value = predicate();
    if (value) return value;
    await sleep(30);
  }
  throw Error('Timed out waiting for B4 UI acceptance event');
}
async function webObserve() {
  const { browser, page } = await openWeb();
  try {
    save('web-ready.json', { at: Date.now() });
    for (let index = 1; index <= 4; index++) {
      const number = String(index).padStart(3, '0');
      const command = await waitFor(
        () =>
          existsSync(resolve(evidence, `native-step-${number}.json`))
            ? read(`native-step-${number}.json`)
            : null,
        180000,
      );
      const accepted = await waitFor(() =>
        receipts().find(
          (row) =>
            row.status === 200 &&
            row.responseFinishedAt >= command.startedAt &&
            row.operation?.objectId === command.objectId &&
            row.operation?.kind === 'patch' &&
            row.operation?.patch?.content?.text?.includes(command.text),
        ),
      );
      const target = page.locator(
        `#items > [data-item-id="${command.objectId}"]`,
      );
      const note = target.locator('.note-text');
      if (index === 1)
        await note
          .locator('b')
          .filter({ hasText: command.text })
          .waitFor({ timeout: 15000 });
      if (index === 2) {
        await target.locator('.note-card.fs-l').waitFor({ timeout: 15000 });
        await note
          .locator('span[data-color="red"]')
          .filter({ hasText: command.text })
          .waitFor({ timeout: 15000 });
      }
      if (index === 3)
        await note
          .locator('ul[data-list="check"] li')
          .filter({ hasText: command.text })
          .waitFor({ timeout: 15000 });
      if (index === 4)
        await note
          .locator('ul[data-list="check"] li[data-checked="true"]')
          .filter({ hasText: command.text })
          .waitFor({ timeout: 15000 });
      const observedAt = Date.now();
      const item = (await (await api())(itemsPath)).items.find(
        (row) => row.id === command.objectId,
      );
      const patch = accepted.operation.patch;
      const content = patch.content || {};
      if (index === 1)
        assert.match(
          content.html || '',
          /<b>/,
          'Native bold formatting must round-trip to HTML',
        );
      if (index === 2) {
        assert.match(
          content.html || '',
          /data-color="red"/,
          'Native red text color must round-trip',
        );
        assert.equal(
          patch.style?.fontSize || item?.payload?.style?.fontSize,
          'l',
          'Native large note size must round-trip',
        );
      }
      if (index === 3)
        assert.match(
          content.html || '',
          /data-list="check"/,
          'Native checklist formatting must round-trip',
        );
      if (index === 4)
        assert.match(
          content.html || '',
          /data-checked="true"/,
          'Canvas checklist toggle must persist',
        );
      const result = {
        passed: true,
        objectId: command.objectId,
        text: command.text,
        html: content.html,
        style: patch.style || item?.payload?.style,
        operation: accepted.operation,
        responseFinishedAt: accepted.responseFinishedAt,
        observedAt,
        elapsedMs: Math.max(0, observedAt - accepted.responseFinishedAt),
      };
      assert(
        result.elapsedMs <= 3000,
        `iOS-to-web sample ${index} took ${result.elapsedMs}ms`,
      );
      save(`native-ack-${number}.json`, result);
      log(`iOS → web ${index}: ${result.elapsedMs} ms; ${result.html}`);
    }
  } finally {
    await browser.close();
  }
}
async function webEdit() {
  const { browser, page } = await openWeb();
  try {
    const id = read('manifest.json').ids.reference;
    const target = page.locator(`#items > [data-item-id="${id}"]`);
    await waitFor(
      () => existsSync(resolve(evidence, 'native-receiver-ready.json')),
      180000,
    );
    const observations = [];
    const token = randomUUID().slice(0, 6);
    const formatActions = [
      { label: /^粗体/, html: /<b>/ },
      { label: '小字', color: '红', html: /data-color="red"/, size: 's' },
      { label: '勾选清单', html: /data-list="check"/ },
    ];
    for (let index = 1; index <= 3; index++) {
      const number = String(index).padStart(3, '0');
      const text = `网页富文本 ${token} ${index}`;
      const startedAt = Date.now();
      save(`web-step-${number}.json`, { objectId: id, text, startedAt });
      await target.dblclick();
      const editor = target.locator('.note-text[contenteditable="true"]');
      await editor.waitFor({ timeout: 10000 });
      await editor.fill(text);
      await editor.press('ControlOrMeta+a');
      const format = formatActions[index - 1];
      const formatButton =
        format.label instanceof RegExp
          ? page.locator('#note-format button[aria-label^="粗体"]')
          : page.locator(`#note-format button[aria-label="${format.label}"]`);
      const existingFormat =
        format.label instanceof RegExp
          ? editor.locator('b')
          : format.label === '勾选清单'
            ? editor.locator('ul[data-list="check"] > li')
            : null;
      if (
        !existingFormat ||
        (await existingFormat.filter({ hasText: text }).count()) === 0
      ) {
        await formatButton.click();
      }
      if (format.color) {
        await page
          .locator('#note-format button[aria-label="文字颜色"]')
          .click();
        await page
          .locator('#note-format [role="menu"] button[aria-label="红"]')
          .click();
      }
      let styleReceipt = null;
      if (format.size) {
        styleReceipt = await waitFor(() =>
          receipts().find(
            (row) =>
              row.status === 200 &&
              row.responseFinishedAt >= startedAt &&
              row.operation?.objectId === id &&
              row.operation?.patch?.style?.fontSize === format.size,
          ),
        );
        await target
          .locator(`.note-card.fs-${format.size}`)
          .waitFor({ timeout: 3000 });
      }
      const saveResponse = page.waitForResponse(
        (response) =>
          response.url().endsWith('/operations') &&
          response.request().method() === 'POST' &&
          response.ok() &&
          response.request().postDataJSON()?.patch?.content?.text === text,
      );
      await editor.press('Escape');
      await saveResponse;
      const accepted = await waitFor(() =>
        receipts().find(
          (row) =>
            row.status === 200 &&
            row.responseFinishedAt >= startedAt &&
            row.operation?.objectId === id &&
            row.operation?.patch?.content?.text === text,
        ),
      );
      const html = accepted.operation.patch.content.html || '';
      assert.match(
        html,
        format.html,
        `Web ${format.label} action did not serialize its rich markup`,
      );
      const renderedMarkup = await target
        .locator('.note-text')
        .evaluate((node) => node.innerHTML);
      if (format.label instanceof RegExp) assert.match(renderedMarkup, /<b>/i);
      if (format.color) assert.match(renderedMarkup, /data-color="red"/);
      if (format.html.source.includes('data-list'))
        assert.match(renderedMarkup, /data-list="check"/);
      if (format.size)
        assert.equal(styleReceipt.operation.patch.style.fontSize, format.size);
      const persisted = (await (await api())(itemsPath)).items.find(
        (row) => row.id === id,
      );
      assert.equal(
        persisted?.payload?.content?.html,
        html,
        'Persisted note HTML differs from the accepted change',
      );
      if (format.size)
        assert.equal(persisted?.payload?.style?.fontSize, format.size);
      const command = {
        objectId: id,
        text,
        startedAt,
        responseFinishedAt: accepted.responseFinishedAt,
      };
      save(`web-step-${number}.json`, command);
      const native = await waitFor(
        () =>
          existsSync(resolve(evidence, `web-observed-${number}.json`))
            ? read(`web-observed-${number}.json`)
            : null,
        20000,
      );
      const row = {
        index,
        objectId: id,
        text,
        html,
        style: accepted.operation.patch.style,
        styleOperation: styleReceipt?.operation || null,
        persistedObject: persisted,
        renderedMarkup,
        operation: accepted.operation,
        responseFinishedAt: accepted.responseFinishedAt,
        nativeObservedAt: native.observedAt,
        elapsedMs: Math.max(
          0,
          native.observedAt -
            Math.max(
              accepted.responseFinishedAt,
              styleReceipt?.responseFinishedAt ?? 0,
            ),
        ),
      };
      assert(
        row.elapsedMs >= 0 && row.elapsedMs <= 3000,
        `web-to-iOS ${index} took ${row.elapsedMs}ms`,
      );
      observations.push(row);
      log(`web → iOS ${index}: ${row.elapsedMs} ms; ${html}`);
    }
    save('web-to-native.json', { observations });
  } finally {
    await browser.close();
  }
}
async function captureWeb() {
  const { browser, page } = await openWeb();
  try {
    const ready = read('b4-native-ready.json');
    const items = (await (await api())(itemsPath)).items;
    const reference = items.find(
      (row) => row.id === ready.referenceID,
    )?.payload;
    assert(
      reference && !reference.frame.rotation,
      'The comparison note must have zero rotation',
    );
    const { stage, referenceFrame } = ready;
    const scale = referenceFrame.width / reference.frame.w;
    const view = {
      x: referenceFrame.x - stage.x - reference.frame.x * scale,
      y: referenceFrame.y - stage.y - reference.frame.y * scale,
      k: scale,
    };
    save('comparison-viewport.json', {
      stage,
      view,
      referenceFrame,
      screen: ready.screen,
    });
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
          stage.style.setProperty(
            '--grid-size',
            `${(view.k < 0.4 ? 48 : 24) * view.k}px`,
          );
          document.querySelector('#world').style.transform =
            `translate(${view.x}px, ${view.y}px) scale(${view.k})`;
          document
            .querySelectorAll('.box,.group-box,.section-hint')
            .forEach((element) => (element.style.display = 'none'));
        },
        { scheme, view },
      );
      await page.evaluate(
        () =>
          new Promise((accept) =>
            requestAnimationFrame(() => requestAnimationFrame(accept)),
          ),
      );
      await canvas.screenshot({
        path: resolve(evidence, `b4-web-board-${scheme}.png`),
      });
    }
    save('b4-comparison-objects.json', {
      capturedAt: Date.now(),
      objects: items,
    });
    log('Captured web light/dark at the native stage viewport');
  } finally {
    await browser.close();
  }
}
function compare() {
  const ready = read('b4-native-ready.json');
  for (const scheme of ['light', 'dark']) {
    execFileSync('swift', [
      resolve(root, 'mobile/tools/b2-ios-crop-stage.swift'),
      resolve(evidence, `b4-ios-board-${scheme}-full.png`),
      resolve(evidence, `b4-ios-board-${scheme}.png`),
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
      resolve(evidence, `b4-web-board-${scheme}.png`),
      'Web',
      resolve(evidence, `b4-ios-board-${scheme}.png`),
      'iOS',
      resolve(evidence, `b4-side-by-side-${scheme}.png`),
    ]);
  }
  log('Created light and dark web/iOS comparison pairs');
}
function runTests(testSelector, extraEnvironment = {}) {
  const udid = process.env.B4_SIMULATOR_UDID;
  assert(udid, 'B4_SIMULATOR_UDID is required for UI test modes');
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
      resolve(process.env.B4_DERIVED_DATA_PATH || resolve(root, '.local/ios')),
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
        TEST_RUNNER_B4_EVIDENCE_DIR: evidence,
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
    name: 'B4 原生单测',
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
  'ui-native': 'testNativeRichTextEditsReachTheOpenWebBoard',
  'ui-receive': 'testWebRichTextEditsReachTheOpenNativeBoard',
  'ui-capture': 'testCaptureLightAndDarkBoard',
  'ui-voiceover': 'testVoiceOverCanEditAndToggleANoteChecklist',
};
const modes = {
  seed,
  'prepare-capture': prepareCapture,
  'web-observe': webObserve,
  'web-edit': webEdit,
  'capture-web': captureWeb,
  compare,
  unit: runUnit,
  ...Object.fromEntries(
    Object.entries(uiModes).map(([name, test]) => [
      name,
      () => runTests(`JourneyUITests/BoardB4AcceptanceUITests/${test}`),
    ]),
  ),
};
assert(
  modes[mode],
  `Usage: node mobile/tools/board-b4-ios-acceptance.mjs <${Object.keys(modes).join('|')}>`,
);
await modes[mode]();
