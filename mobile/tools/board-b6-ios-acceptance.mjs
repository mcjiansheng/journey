#!/usr/bin/env node
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import {
  appendFileSync,
  existsSync,
  mkdirSync,
  readFileSync,
  renameSync,
  writeFileSync,
} from "node:fs";
import { resolve, dirname } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const evidence = resolve(
  process.env.B6_EVIDENCE_DIR || resolve(root, ".local/evidence/board-b6-ios"),
);
const fixture = JSON.parse(
  readFileSync(
    resolve(
      process.env.JOURNEY_FIXTURE_PATH ||
        resolve(root, ".local/mobile-acceptance/fixture.json"),
    ),
    "utf8",
  ),
);
const origin = fixture.serverURL.replace(/\/+$/, "");
const receiptPath = resolve(
  process.env.JOURNEY_ACCEPTANCE_RECEIPTS ||
    resolve(evidence, "receipts.jsonl"),
);
const mode = process.argv[2];
mkdirSync(evidence, { recursive: true });
const sleep = (ms) =>
  new Promise((resolveSleep) => setTimeout(resolveSleep, ms));
function save(name, value) {
  const target = resolve(evidence, name);
  const temporary = target + "." + process.pid + ".tmp";
  writeFileSync(temporary, JSON.stringify(value, null, 2) + "\n");
  renameSync(temporary, target);
}
const read = (name) =>
  JSON.parse(readFileSync(resolve(evidence, name), "utf8"));
const log = (line) => {
  appendFileSync(
    resolve(evidence, "timeline.log"),
    new Date().toISOString() + " " + line + "\n",
  );
  console.log(line);
};
async function api() {
  let cookie = "",
    csrf = "";
  const request = async (path, method = "GET", body) => {
    const response = await fetch(origin + path, {
      method,
      headers: {
        Origin: origin,
        ...(cookie ? { Cookie: cookie } : {}),
        ...(csrf ? { "X-CSRF-Token": csrf } : {}),
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    cookie = response.headers.get("set-cookie")?.split(";")[0] || cookie;
    if (response.status === 204) return null;
    const data = await response.json();
    assert(response.ok, `${method} ${path}: ${JSON.stringify(data)}`);
    csrf = data.csrfToken || csrf;
    return data;
  };
  await request("/api/auth/login", "POST", {
    identifier: fixture.identifier,
    password: fixture.password,
  });
  return request;
}
const itemsPath = `/api/trips/${fixture.tripId}/boards/default-board/items`;

const tripPath = `/api/trips/${fixture.tripId}`;
async function operations(request) {
  const lease = await request("/api/clock", "POST", { deviceId: randomUUID() });
  const started = performance.now();
  return async (kind, patch, existing) => {
    const objectId = existing?.id || randomUUID();
    const result = await request(tripPath + "/operations", "POST", {
      id: randomUUID(),
      objectId,
      objectType: "boardItem",
      kind,
      patch,
      ...(existing ? { generation: existing.generation } : {}),
      clock: {
        leaseId: lease.leaseId,
        elapsedMs: performance.now() - started,
        uncertaintyMs: 0,
      },
    });
    assert.equal(result.receipt?.changed, true, `${kind} ${objectId}`);
    return objectId;
  };
}
async function activeObjects(request) {
  return (await request(itemsPath)).items.filter(
    (row) => row.state === "active",
  );
}
function stroke(tool, color, size, x, y, points, extraStyle = {}) {
  return {
    boardId: "default-board",
    frame: { x, y, w: 380, h: 25, scale: 1, rotation: 0 },
    content: { type: "stroke", tool, points },
    style: { color, size, ...extraStyle },
  };
}
async function seed() {
  const request = await api();
  assert.equal(
    (await activeObjects(request)).length,
    0,
    "Seed a fresh dedicated B6 board",
  );
  const create = await operations(request);
  const seeds = [];
  const wave = [
    [0, 10],
    [55, 0],
    [95, 22],
    [150, 4],
    [220, 18],
    [290, 0],
    [380, 12],
  ];
  for (const [index, color] of [
    "default",
    "accent",
    "red",
    "orange",
    "blue",
    "purple",
  ].entries())
    seeds.push([
      `pen-${color}`,
      stroke("pen", color, [2, 4, 8][index % 3], 0, index * 38, wave),
    ]);
  for (const [index, color] of ["yellow", "green", "blue", "pink"].entries())
    seeds.push([
      `hl-${color}`,
      stroke("highlighter", color, 16, 0, 235 + index * 30, wave),
    ]);
  seeds.push([
    "locked",
    stroke(
      "pen",
      "blue",
      8,
      30,
      385,
      [
        [0, 0],
        [300, 0],
      ],
      { locked: true },
    ),
  ]);
  seeds.push([
    "rotated",
    {
      ...stroke("pen", "purple", 4, 390, 50, [
        [0, 0],
        [0, 160],
        [30, 190],
      ]),
      frame: { x: 390, y: 50, w: 35, h: 190, scale: 1, rotation: 12 },
    },
  ]);
  seeds.push([
    "covered",
    stroke("pen", "red", 4, 0, 410, [
      [0, 10],
      [380, 10],
    ]),
  ]);
  seeds.push([
    "note",
    {
      boardId: "default-board",
      frame: { x: 210, y: 355, w: 170, h: 100, scale: 1, rotation: 0 },
      content: { type: "note", text: "旅行路线\n沿湖走一圈" },
      style: { color: "green", variant: "lined" },
    },
  ]);
  const ids = {};
  for (const [name, payload] of seeds)
    ids[name] = await create("create", {
      ...payload,
      z: Object.keys(ids).length + 1,
    });
  save("manifest.json", {
    ids,
    objects: await activeObjects(request),
    fixture: { tripId: fixture.tripId, serverURL: origin },
  });
  log(
    "Seeded six pen colors, four highlighters, a rotated stroke, locked stroke, and covered stroke",
  );
}
async function prepareCapture() {
  const request = await api();
  const change = await operations(request);
  const manifest = read("manifest.json");
  const objects = (await request(itemsPath)).items;
  const ids = Object.values(manifest.ids);
  for (const row of objects) {
    if (row.state === "active" && !ids.includes(row.id))
      await change("delete", undefined, row);
    if (row.state === "deleted" && ids.includes(row.id))
      await change("restore", undefined, row);
  }
  const active = await activeObjects(request);
  assert.equal(active.length, ids.length);
  save("comparison-content.json", { objects: active });
  log("Prepared the original B6 comparison objects");
}
function waitForFile(name, timeout) {
  return waitFor(
    () => (existsSync(resolve(evidence, name)) ? read(name) : null),
    timeout,
  );
}
function acceptedAfter(startedAt, kind, tool, id) {
  return waitFor(() =>
    receipts().find(
      (row) =>
        row.status === 200 &&
        row.receipt?.changed &&
        row.responseFinishedAt >= startedAt &&
        row.operation?.kind === kind &&
        row.operation?.objectType === "boardItem" &&
        (!tool || row.operation?.patch?.content?.tool === tool) &&
        (!id || row.operation.objectId === id),
    ),
  );
}
async function renderedStroke(page, id, kind) {
  const item = page.locator(`#items > [data-item-id="${id}"].item-stroke`);
  if (kind === "delete") {
    await item.waitFor({ state: "detached", timeout: 10000 });
    return { observedAt: Date.now(), absent: true };
  }
  const path = item.locator("path.stroke-paint");
  // Horizontal or vertical paths can have a zero-area SVG rectangle despite a painted line.
  await item
    .locator("svg.stroke-container")
    .waitFor({ state: "visible", timeout: 10000 });
  await path.waitFor({ state: "attached", timeout: 10000 });
  await page.waitForFunction(
    (id) =>
      document
        .querySelector(`#items > [data-item-id="${id}"] path.stroke-paint`)
        ?.getAttribute("d")?.length > 3,
    id,
  );
  return {
    observedAt: Date.now(),
    path: await path.getAttribute("d"),
    stroke: await path.getAttribute("stroke"),
    width: await path.getAttribute("stroke-width"),
  };
}
async function webObserve() {
  const { browser, page } = await openWeb();
  const observations = [];
  try {
    save("web-ready.json", { at: Date.now() });
    for (let step = 1; step <= 3; step++) {
      const number = String(step).padStart(3, "0");
      const action = await waitForFile(`native-step-${number}.json`);
      const accepted = await acceptedAfter(
        action.startedAt,
        action.kind,
        action.tool,
        action.objectId,
      );
      const objectId = accepted.operation.objectId;
      const rendered = await renderedStroke(page, objectId, action.kind);
      const elapsedMs = Math.max(
        0,
        rendered.observedAt - accepted.responseFinishedAt,
      );
      const result = {
        objectId,
        kind: action.kind,
        tool: action.tool,
        ...rendered,
        elapsedMs,
        responseFinishedAt: accepted.responseFinishedAt,
        operation: accepted.operation,
      };
      observations.push(result);
      save(`native-ack-${number}.json`, result);
      assert(
        elapsedMs <= 3000,
        `iOS to Web ${action.kind} took ${elapsedMs} ms`,
      );
      log(
        `iOS → Web ${action.kind} ${action.tool || ""}: ${elapsedMs} ms, ${objectId}`,
      );
    }
    save("native-to-web.json", { observations });
  } finally {
    await browser.close();
  }
}
async function worldPoint(page, x, y) {
  return page.locator("#stage").evaluate(
    (stage, { x, y }) => {
      const bounds = stage.getBoundingClientRect();
      const matrix = new DOMMatrix(
        getComputedStyle(document.querySelector("#world")).transform,
      );
      return {
        x: bounds.x + matrix.e + x * matrix.a,
        y: bounds.y + matrix.f + y * matrix.a,
      };
    },
    { x, y },
  );
}
async function webDraw(page, tool, from, to) {
  await page.locator(`#toolbar [data-tool="${tool}"]`).click();
  if (tool === "pen") {
    await page
      .getByRole("button", { name: "画笔颜色：红", exact: true })
      .click();
    await page
      .getByRole("button", { name: "粗细 4 像素", exact: true })
      .click();
  } else
    await page
      .getByRole("button", { name: "荧光笔颜色：蓝", exact: true })
      .click();
  const start = await worldPoint(page, ...from);
  const end = await worldPoint(page, ...to);
  const startedAt = Date.now();
  await page.mouse.move(start.x, start.y);
  await page.mouse.down();
  await page.mouse.move(end.x, end.y, { steps: 12 });
  await page.mouse.up();
  return startedAt;
}
async function webEdit() {
  const { browser, page } = await openWeb();
  const observations = [];
  try {
    await waitForFile("native-receiver-ready.json");
    let penId;
    for (let step = 1; step <= 3; step++) {
      const kind = step === 3 ? "delete" : "create";
      const tool = step === 1 ? "pen" : step === 2 ? "highlighter" : undefined;
      let startedAt;
      if (kind === "create")
        startedAt = await webDraw(
          page,
          tool,
          [20, step === 1 ? 330 : 365],
          [170, step === 1 ? 335 : 370],
        );
      else {
        await page.locator('#toolbar [data-tool="eraser"]').click();
        const point = await worldPoint(page, 90, 332);
        startedAt = Date.now();
        await page.mouse.click(point.x, point.y);
      }
      const accepted = await acceptedAfter(
        startedAt,
        kind,
        tool,
        kind === "delete" ? penId : undefined,
      );
      const objectId = accepted.operation.objectId;
      if (step === 1) penId = objectId;
      const number = String(step).padStart(3, "0");
      save(`web-step-${number}.json`, {
        kind,
        tool,
        objectId,
        responseFinishedAt: accepted.responseFinishedAt,
        operation: accepted.operation,
      });
      const native = await waitForFile(`web-observed-${number}.json`, 15000);
      assert.equal(native.objectId, objectId);
      const elapsedMs = Math.max(
        0,
        native.observedAt - accepted.responseFinishedAt,
      );
      observations.push({
        ...native,
        kind,
        tool,
        elapsedMs,
        responseFinishedAt: accepted.responseFinishedAt,
        operation: accepted.operation,
      });
      assert(elapsedMs <= 3000, `Web to iOS ${kind} took ${elapsedMs} ms`);
      log(`Web → iOS ${kind} ${tool || ""}: ${elapsedMs} ms, ${objectId}`);
    }
    save("web-to-native.json", { observations });
  } finally {
    await browser.close();
  }
}
async function verifyActions() {
  const action = read("native-actions.json");
  const request = await api();
  const all = (await request(itemsPath)).items;
  for (const id of action.erasedIDs)
    assert.equal(all.find((row) => row.id === id)?.state, "deleted");
  const locked = all.find((row) => row.id === read("manifest.json").ids.locked);
  assert.equal(locked.state, "active");
  assert.equal(locked.payload.style.locked, true);
  const completed = receipts().filter(
    (row) =>
      row.status === 200 &&
      row.receipt?.changed &&
      row.responseFinishedAt >= action.startedAt,
  );
  for (const id of action.erasedIDs) {
    assert(
      completed.some(
        (row) =>
          row.operation.objectId === id && row.operation.kind === "restore",
      ),
    );
    assert(
      completed.filter(
        (row) =>
          row.operation.objectId === id && row.operation.kind === "delete",
      ).length >= 2,
    );
  }
  assert.equal(all.find((row) => row.id === action.coveredID)?.state, "active");
  assert.equal(all.find((row) => row.id === action.noteID)?.state, "active");
  for (const kind of ["delete", "restore"]) {
    assert(
      completed.some(
        (row) =>
          row.operation.objectId === action.coveredID &&
          row.operation.kind === kind,
      ),
    );
  }
  save("drawing-actions-objects.json", {
    native: action,
    objects: all,
    operations: completed,
  });
  log("Verified eraser group undo/redo and the locked stroke");
}
async function captureWeb() {
  const { browser, page } = await openWeb({ deviceScaleFactor: 3 });
  try {
    const { stage, screen } = read("native-ready.json");
    const view = simulatorViewport();
    const items = await activeObjects(await api());
    assert.equal(items.length, Object.keys(read("manifest.json").ids).length);
    for (const item of items.filter(
      (row) => row.payload.content.type === "stroke",
    ))
      await renderedStroke(page, item.id, "create");
    save("comparison-viewport.json", { stage, view, screen });
    await page.setViewportSize({
      width: Math.round(stage.width),
      height: Math.round(stage.height),
    });
    await page.addStyleTag({
      content: `
      html,body,#root {width:100%;height:100%;overflow:hidden!important;}
      #stage {position:fixed!important;inset:0!important;width:${stage.width}px!important;height:${stage.height}px!important;border-radius:0!important;z-index:2147483647!important;}
      .board-container > :not(#stage), .app-shell aside, .app-shell header, .map-trip-title, .mobile-nav, .bottom-nav {display:none!important;}
    `,
    });
    const canvas = page.locator("#stage");
    const world = page.locator("#world");
    const transform = () =>
      world.evaluate((node) => {
        const matrix = new DOMMatrix(getComputedStyle(node).transform);
        return { x: matrix.e, y: matrix.f, k: matrix.a };
      });
    let current = await transform();
    await canvas.dispatchEvent("wheel", {
      deltaY: -Math.log(view.k / current.k) / 0.005,
      clientX: 0,
      clientY: 0,
      ctrlKey: true,
    });
    current = await transform();
    await canvas.dispatchEvent("wheel", {
      deltaX: current.x - view.x,
      deltaY: current.y - view.y,
    });
    for (const item of items) {
      await page
        .locator(`#items > [data-item-id="${item.id}"]`)
        .waitFor({ state: "visible" });
    }
    for (const scheme of ["light", "dark"]) {
      await page.emulateMedia({ colorScheme: scheme });
      await page.evaluate(
        ({ scheme, view }) => {
          document.documentElement.dataset.theme = scheme;
          document.documentElement.dataset.palette = "forest";
          const stage = document.querySelector("#stage");
          stage.style.setProperty("--grid-x", `${view.x}px`);
          stage.style.setProperty("--grid-y", `${view.y}px`);
          stage.style.setProperty(
            "--grid-size",
            `${(view.k < 0.4 ? 48 : 24) * view.k}px`,
          );
          document.querySelector("#world").style.transform =
            `translate(${view.x}px, ${view.y}px) scale(${view.k})`;
          document
            .querySelectorAll(".box,.group-box,.section-hint")
            .forEach((node) => (node.style.display = "none"));
        },
        { scheme, view },
      );
      await page.evaluate(
        () =>
          new Promise((resolve) =>
            requestAnimationFrame(() => requestAnimationFrame(resolve)),
          ),
      );
      await page
        .locator("#stage")
        .screenshot({ path: resolve(evidence, `web-board-${scheme}.png`) });
    }
    save("comparison-objects.json", { capturedAt: Date.now(), objects: items });
    log("Captured the web at the persisted iOS viewport in both themes");
  } finally {
    await browser.close();
  }
}
async function openWeb({ deviceScaleFactor = 1 } = {}) {
  const { assertBrowserLaunchAllowed, launchChrome } = await import(
    pathToFileURL(resolve(root, "app/scripts/browser-runtime.mjs"))
  );
  assertBrowserLaunchAllowed();
  const browser = await launchChrome();
  try {
    const context = await browser.newContext({
      viewport: { width: 1440, height: 1000 },
      locale: "zh-CN",
      deviceScaleFactor,
      timezoneId: "Asia/Shanghai",
      colorScheme: "light",
    });
    const page = await context.newPage();
    const request = await api();
    const { trip } = await request(`/api/trips/${fixture.tripId}`);
    await page.goto(origin);
    await page.getByLabel("手机号或邮箱").fill(fixture.identifier);
    await page.getByLabel("密码", { exact: true }).fill(fixture.password);
    await page.getByRole("button", { name: "登录并继续" }).click();
    const tripCard = page.locator(".trip-card, .continue-card").filter({
      has: page.getByRole("heading", { name: trip.name, exact: true }),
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
    await page.keyboard.press("Escape");
    const close = page.locator('#panel button[aria-label="关闭"]').first();
    if (await close.isVisible().catch(() => false)) await close.click();
    await page.getByRole("button", { name: "适应全板", exact: true }).click();
    return { browser, page };
  } catch (error) {
    await browser.close();
    throw error;
  }
}
const receipts = () =>
  existsSync(receiptPath)
    ? readFileSync(receiptPath, "utf8")
        .split("\n")
        .filter(Boolean)
        .map(JSON.parse)
    : [];
async function waitFor(predicate, timeout = 180000) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const value = predicate();
    if (value) return value;
    await sleep(30);
  }
  throw Error("Timed out waiting for B6 UI acceptance event");
}
function simulatorViewport() {
  const udid = process.env.B6_SIMULATOR_UDID;
  assert(udid, "B6_SIMULATOR_UDID is required for the matching Web screenshot");
  const bundleID = "wang.jscloud.journey.ios";
  const data = execFileSync(
    "xcrun",
    ["simctl", "get_app_container", udid, bundleID, "data"],
    {
      encoding: "utf8",
      env: {
        ...process.env,
        DEVELOPER_DIR: "/Applications/Xcode.app/Contents/Developer",
      },
    },
  ).trim();
  const preferences = resolve(data, "Library/Preferences", bundleID + ".plist");
  const keySuffix = `/${fixture.tripId}/default-board`;
  const value = execFileSync(
    "python3",
    [
      "-c",
      `
import plistlib
import sys

with open(sys.argv[1], 'rb') as source:
    preferences = plistlib.load(source)
matches = [value for key, value in preferences.items()
           if key.startswith('journey.boardViewport/') and key.endswith(sys.argv[2])]
if len(matches) != 1:
    raise SystemExit('Expected one saved viewport for the B6 fixture trip')
sys.stdout.buffer.write(matches[0])
`,
      preferences,
      keySuffix,
    ],
    { encoding: "utf8" },
  );
  const view = JSON.parse(value);
  assert(Number.isFinite(view.x) && Number.isFinite(view.y) && view.k > 0);
  return view;
}
function compare() {
  const ready = read("native-ready.json");
  for (const scheme of ["light", "dark"]) {
    execFileSync("swift", [
      resolve(root, "mobile/tools/b2-ios-crop-stage.swift"),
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
    execFileSync("swift", [
      resolve(root, "mobile/tools/b2-ios-side-by-side.swift"),
      resolve(evidence, `web-board-${scheme}.png`),
      "Web",
      resolve(evidence, `ios-board-${scheme}.png`),
      "iOS",
      resolve(evidence, `side-by-side-${scheme}.png`),
    ]);
  }
  log("Created light and dark web/iOS comparison pairs");
}
function runTests(testSelector, extraEnvironment = {}) {
  const udid = process.env.B6_SIMULATOR_UDID;
  assert(udid, "B6_SIMULATOR_UDID is required for UI test modes");
  const result = resolve(evidence, `${mode}-${Date.now()}.xcresult`);
  execFileSync(
    "/Applications/Xcode.app/Contents/Developer/usr/bin/xcodebuild",
    [
      "test",
      "-project",
      resolve(root, "mobile/ios/Journey.xcodeproj"),
      "-scheme",
      "Journey",
      "-destination",
      `platform=iOS Simulator,id=${udid}`,
      "-derivedDataPath",
      resolve(process.env.B6_DERIVED_DATA_PATH || resolve(root, ".local/ios")),
      "-parallel-testing-enabled",
      "NO",
      "-resultBundlePath",
      result,
      `-only-testing:${testSelector}`,
      "CODE_SIGNING_ALLOWED=NO",
    ],
    {
      cwd: root,
      env: {
        ...process.env,
        DEVELOPER_DIR: "/Applications/Xcode.app/Contents/Developer",
        TEST_RUNNER_B6_EVIDENCE_DIR: evidence,
        TEST_RUNNER_JOURNEY_FIXTURE_JSON: JSON.stringify(fixture),
        ...extraEnvironment,
      },
      stdio: "inherit",
    },
  );
  log(`${testSelector} passed, result ${result}`);
}
async function runUnit() {
  const request = await api();
  // The real-server test creates board objects, so keep it off the comparison board.
  const { trip } = await request("/api/trips", "POST", {
    id: randomUUID(),
    name: "B6 原生单测",
    destination: "南京",
    teamMode: "equal",
    timezone: "Asia/Shanghai",
    currency: "CNY",
    startDate: "2026-11-07",
    dayCount: 2,
  });
  runTests("JourneyTests", {
    TEST_RUNNER_JOURNEY_TEST_BASE_URL: origin,
    TEST_RUNNER_JOURNEY_TEST_IDENTIFIER: fixture.identifier,
    TEST_RUNNER_JOURNEY_TEST_PASSWORD: fixture.password,
    TEST_RUNNER_JOURNEY_TEST_TRIP_ID: trip.id,
  });
}

const uiModes = {
  "ui-native": "testNativeDrawingAppearsOnWeb",
  "ui-receive": "testWebDrawingAppearsOnNative",
  "ui-actions": "testDrawingToolsAndUndo",
  "ui-capture": "testCaptureDrawingComparison",
  "ui-voiceover": "testVoiceOverCanDrawWithPoints",
};
const modes = {
  seed,
  "prepare-capture": prepareCapture,
  "web-observe": webObserve,
  "web-edit": webEdit,
  "verify-actions": verifyActions,
  "capture-web": captureWeb,
  compare,
  unit: runUnit,
  ...Object.fromEntries(
    Object.entries(uiModes).map(([name, test]) => [
      name,
      () => runTests(`JourneyUITests/BoardB6AcceptanceUITests/${test}`),
    ]),
  ),
};
assert(
  modes[mode],
  `Usage: node mobile/tools/board-b6-ios-acceptance.mjs <${Object.keys(modes).join("|")}>`,
);
await modes[mode]();
