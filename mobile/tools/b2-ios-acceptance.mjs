import { execFileSync } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import {
  appendFileSync,
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { deflateSync } from "node:zlib";

const toolsDirectory = dirname(fileURLToPath(import.meta.url));
const worktree = resolve(toolsDirectory, "../..");
if (!process.env.B2_EVIDENCE_DIR)
  throw new Error("B2_EVIDENCE_DIR is required");
const evidence = resolve(process.env.B2_EVIDENCE_DIR);
const fixturePath = resolve(worktree, ".local/mobile-acceptance/fixture.json");
const fixture = JSON.parse(readFileSync(fixturePath, "utf8"));
const base = fixture.serverURL;
const [mode = "prepare", udid] = process.argv.slice(2);
const { assertBrowserLaunchAllowed, launchChrome } = await import(
  pathToFileURL(resolve(worktree, "app/scripts/browser-runtime.mjs"))
);
assertBrowserLaunchAllowed();
mkdirSync(evidence, { recursive: true });

const sleep = (ms) => new Promise((accept) => setTimeout(accept, ms));
const log = (message) => {
  const line = `${new Date().toISOString()} WEB ${message}`;
  console.log(line);
  appendFileSync(resolve(evidence, "timeline.log"), line + "\n");
};
const json = (name, value) =>
  writeFileSync(resolve(evidence, name), JSON.stringify(value, null, 2));
async function waitFile(name, timeout = 240_000) {
  const deadline = Date.now() + timeout;
  const path = resolve(evidence, name);
  while (Date.now() < deadline) {
    if (existsSync(path)) return JSON.parse(readFileSync(path, "utf8"));
    await sleep(250);
  }
  throw new Error(`Timed out waiting for ${path}`);
}
const simctl = (...args) =>
  execFileSync("xcrun", ["simctl", ...args], {
    env: {
      ...process.env,
      DEVELOPER_DIR: "/Applications/Xcode.app/Contents/Developer",
    },
  });

async function signIn(page, openBoard = true) {
  await page.goto(base);
  await page.getByLabel("手机号或邮箱").fill(fixture.identifier);
  await page.getByLabel("密码", { exact: true }).fill(fixture.password);
  await page.getByRole("button", { name: "登录并继续" }).click();
  const board = page.getByRole("button", { name: "白板", exact: true }).first();
  const trip = page.getByRole("button", { name: /南京周末/ }).first();
  await Promise.race([
    board.waitFor({ timeout: 30_000 }),
    trip.waitFor({ timeout: 30_000 }),
  ]);
  if (!(await board.isVisible())) await trip.click();
  if (!openBoard) return;
  await board.click();
  await page.locator("#stage").waitFor();
  await page.waitForTimeout(1500);
}

async function request(page, path, method = "GET", body, mime) {
  return page.evaluate(
    async ({ path, method, body, mime }) => {
      const session = await fetch("/api/session").then((r) => r.json());
      const raw = mime
        ? Uint8Array.from(atob(body), (c) => c.charCodeAt(0))
        : undefined;
      const response = await fetch(path, {
        method,
        headers: {
          "X-CSRF-Token": session.csrfToken,
          ...(body === undefined
            ? {}
            : { "Content-Type": mime || "application/json" }),
        },
        ...(body === undefined ? {} : { body: raw || JSON.stringify(body) }),
      });
      const data = await response.json();
      if (!response.ok) throw new Error(`${path}: ${JSON.stringify(data)}`);
      return data;
    },
    { path, method, body, mime },
  );
}

// Two 32×32 solid frames alternate every second. Clear codes keep the tiny GIF's
// LZW stream at three bits, so no image-generation dependency is needed.
function gif() {
  const bytes = [
    ...Buffer.from("GIF89a"),
    32,
    0,
    32,
    0,
    0x80,
    0,
    0,
    42,
    150,
    110,
    235,
    82,
    74,
    0x21,
    0xff,
    11,
    ...Buffer.from("NETSCAPE2.0"),
    3,
    1,
    0,
    0,
    0,
  ];
  for (const pixel of [0, 1]) {
    bytes.push(
      0x21,
      0xf9,
      4,
      0,
      100,
      0,
      0,
      0,
      0x2c,
      0,
      0,
      0,
      0,
      32,
      0,
      32,
      0,
      0,
      2,
    );
    const codes = [];
    for (let i = 0; i < 1024; i++) codes.push(4, pixel);
    codes.push(5);
    let bits = 0,
      count = 0;
    const data = [];
    for (const code of codes) {
      bits |= code << count;
      count += 3;
      while (count >= 8) {
        data.push(bits & 255);
        bits >>= 8;
        count -= 8;
      }
    }
    if (count) data.push(bits & 255);
    for (let i = 0; i < data.length; i += 255)
      bytes.push(Math.min(255, data.length - i), ...data.slice(i, i + 255));
    bytes.push(0);
  }
  bytes.push(0x3b);
  return Buffer.from(bytes);
}

function png(edge = 96, noisy = false) {
  function chunk(name, data) {
    const bytes = Buffer.concat([Buffer.from(name), data]);
    let crc = 0xffffffff;
    for (const byte of bytes) {
      crc ^= byte;
      for (let bit = 0; bit < 8; bit++)
        crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
    }
    const length = Buffer.alloc(4),
      checksum = Buffer.alloc(4);
    length.writeUInt32BE(data.length);
    checksum.writeUInt32BE((crc ^ 0xffffffff) >>> 0);
    return Buffer.concat([length, bytes, checksum]);
  }
  const header = Buffer.alloc(13);
  header.writeUInt32BE(edge, 0);
  header.writeUInt32BE(edge, 4);
  header[8] = 8;
  header[9] = 2;
  const pixels = Buffer.alloc(edge * (edge * 3 + 1));
  let noise = 1457;
  for (let y = 0; y < edge; y++) {
    for (let x = 0; x < edge; x++) {
      const at = y * (edge * 3 + 1) + 1 + x * 3;
      const base = [
        50 + Math.round((x / edge) * 154),
        100 + Math.round((y / edge) * 96),
        180 - Math.round((y / edge) * 96),
      ];
      for (let channel = 0; channel < 3; channel++) {
        noise = (Math.imul(noise, 1664525) + 1013904223) >>> 0;
        pixels[at + channel] =
          base[channel] + (noisy ? ((noise >>> 24) % 65) - 32 : 0);
      }
    }
  }
  return Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    chunk("IHDR", header),
    chunk("IDAT", deflateSync(pixels)),
    chunk("IEND", Buffer.alloc(0)),
  ]);
}

async function prepare(page) {
  for (const name of [
    "native-ready.json",
    "native-updated.json",
    "complete.json",
  ]) {
    const path = resolve(evidence, name);
    if (existsSync(path)) unlinkSync(path);
  }
  await waitFile("native-board-created.json");
  await signIn(page, false);
  const snapshot = await request(page, `/api/trips/${fixture.tripId}`);
  const nativeBoard = snapshot.objects.find(
    (item) => item.id === "default-board" && item.kind === "board",
  );
  if (!nativeBoard)
    throw new Error("The board created in iOS did not reach the web snapshot");
  json("native-to-web.json", {
    at: new Date().toISOString(),
    board: nativeBoard,
  });
  log("web observed default-board created by the native client");
  await page.getByRole("button", { name: "白板", exact: true }).first().click();
  await page.locator("#stage").waitFor();
  await page.waitForTimeout(500);
  const path = `/api/trips/${fixture.tripId}/boards/default-board/items`;
  const activeItems = async () =>
    (await request(page, path)).items
      .map((item) => ({ ...item, ...item.payload }))
      .filter((item) => item.state === "active");
  const before = "网页便签 · 等待实时修改";
  let items = await activeItems();
  if (
    items.length &&
    !(items.length === 1 && items[0].content?.text === before)
  ) {
    throw new Error(
      "Acceptance board already has items. Start the dedicated service with a fresh fixture.",
    );
  }
  if (!items.length) {
    await page
      .getByRole("button", { name: "贴纸与小组件", exact: true })
      .click();
    await page.getByRole("tab", { name: "便签", exact: true }).click();
    await page
      .getByRole("button", { name: "添加暖黄便签", exact: true })
      .click();
    const noteText = page.locator(".board-item.item-note.editing .note-text");
    await noteText.fill(before);
    const saved = page.waitForResponse(
      (r) =>
        r.url().endsWith("/operations") &&
        r.request().method() === "POST" &&
        r.ok(),
    );
    await noteText.press("Escape");
    await saved;
    items = await activeItems();
  }
  const note = items.find((item) => item.content?.text === before);
  if (!note)
    throw new Error(
      "Web UI note was not saved: " +
        JSON.stringify(items.map((item) => item.content)),
    );
  log(`UI created note ${note.id}`);
  const lease = await request(page, "/api/clock", "POST", {
    deviceId: randomUUID(),
  });
  const began = performance.now();
  async function operation(objectId, kind, patch, generation) {
    return request(page, `/api/trips/${fixture.tripId}/operations`, "POST", {
      id: randomUUID(),
      objectId,
      kind,
      objectType: "boardItem",
      patch,
      ...(generation === undefined ? {} : { generation }),
      clock: {
        leaseId: lease.leaseId,
        elapsedMs: performance.now() - began,
        uncertaintyMs: 0,
      },
    });
  }
  const frame = (x, y, w, h, rotation = 0) => ({
    x,
    y,
    w,
    h,
    rotation,
    scale: 1,
  });
  await operation(
    note.id,
    "patch",
    {
      frame: frame(20, 40, 180, 140),
      z: 1,
      style: { color: "yellow", variant: "lined" },
    },
    note.generation,
  );
  const staticAsset = randomUUID(),
    animatedAsset = randomUUID();
  const still = png();
  const full = png(640, true);
  if (full.length <= 512 * 1024)
    throw new Error("The cache test full image must exceed 512 KiB");
  const fullPath = resolve(evidence, "large-photo-full.png");
  const thumbPath = resolve(evidence, "large-photo-thumb.jpg");
  writeFileSync(fullPath, full);
  execFileSync("sips", [
    "-Z",
    "400",
    "-s",
    "format",
    "jpeg",
    "-s",
    "formatOptions",
    "80",
    fullPath,
    "--out",
    thumbPath,
  ]);
  const thumbnail = readFileSync(thumbPath);
  json("media-assets.json", {
    staticAsset,
    animatedAsset,
    fullBytes: full.length,
    thumbBytes: thumbnail.length,
  });
  const animated = gif();
  writeFileSync(resolve(evidence, "two-colors.gif"), animated);
  for (const [id, data, mime] of [
    [staticAsset, full, "image/png"],
    [animatedAsset, animated, "image/gif"],
  ]) {
    await request(
      page,
      `/api/trips/${fixture.tripId}/assets/${id}?variant=full`,
      "PUT",
      data.toString("base64"),
      mime,
    );
    await request(
      page,
      `/api/trips/${fixture.tripId}/assets/${id}?variant=thumb`,
      "PUT",
      (id === staticAsset ? thumbnail : still).toString("base64"),
      id === staticAsset ? "image/jpeg" : "image/png",
    );
  }
  const scene = [
    [
      "link",
      frame(600, 40, 40, 40),
      0,
      { type: "link", url: "https://example.com", title: "布局范围" },
      {},
    ],
    [
      "shape",
      frame(600, 680, 40, 40),
      0,
      { type: "shape", kind: "rect", filled: false },
      {},
    ],
    [
      "section",
      frame(0, 0, 560, 700),
      -10,
      { type: "section", title: "南京周末 · 白板" },
      { color: "blue", variant: "dashed" },
    ],
    [
      "under",
      frame(15, 70, 380, 100),
      -2,
      {
        type: "stroke",
        tool: "pen",
        points: [
          [0, 0],
          [150, 80],
          [260, 20],
          [380, 100],
        ],
      },
      { color: "red", size: 8 },
    ],
    [
      "locked",
      frame(240, 45, 160, 140, -7),
      2,
      { type: "note", text: "锁定便签\n周末出发" },
      { color: "purple", variant: "tape", locked: true },
    ],
    [
      "text",
      frame(20, 205, 300, 50),
      3,
      { type: "text", text: "带上好心情" },
      { size: "title", variant: "marker", autoWidth: false },
    ],
    [
      "emoji",
      frame(415, 175, 100, 100, 8),
      4,
      { type: "emoji", char: "🧳" },
      { variant: "sticker" },
    ],
    [
      "image",
      frame(20, 290, 150, 145, -5),
      5,
      {
        type: "image",
        assetId: staticAsset,
        mime: "image/png",
        width: 640,
        height: 640,
        animated: false,
        caption: "旅途照片",
      },
      { frameStyle: "polaroid" },
    ],
    [
      "gif",
      frame(200, 295, 120, 120),
      6,
      {
        type: "image",
        assetId: animatedAsset,
        mime: "image/gif",
        width: 32,
        height: 32,
        animated: true,
        caption: "",
      },
      { frameStyle: "none" },
    ],
    [
      "gallery",
      frame(350, 295, 160, 160),
      7,
      {
        type: "gallery",
        images: [
          {
            assetId: staticAsset,
            mime: "image/png",
            width: 640,
            height: 640,
            animated: false,
            crop: { x: 0.5, y: -0.25, zoom: 1.3 },
          },
          {
            assetId: animatedAsset,
            mime: "image/gif",
            width: 32,
            height: 32,
            animated: true,
            crop: { x: 0, y: 0, zoom: 1 },
          },
        ],
      },
      { frameStyle: "card", ratio: "1:1" },
    ],
    ...["red", "orange", "blue", "purple"].map((color, index) => [
      color,
      frame(20 + index * 135, 455, 115, 1),
      6,
      {
        type: "stroke",
        tool: "pen",
        points: [
          [0, 0],
          [115, 0],
        ],
      },
      { color, size: 8 },
    ]),
    [
      "meta",
      frame(330, 210, 200, 35),
      4,
      { type: "text", text: "周六出发 · 2 天" },
      { size: "small", autoWidth: false },
    ],
    [
      "empty",
      frame(445, 510, 95, 145),
      9,
      { type: "note", text: "" },
      { color: "pink" },
    ],
    [
      "todo",
      frame(20, 480, 220, 180),
      8,
      {
        type: "todo",
        title: "行前清单",
        items: [
          { id: "ticket", text: "买车票", done: true },
          { id: "charger", text: "带充电器", done: false },
        ],
      },
      { color: "green", variant: "paper" },
    ],
    [
      "widget",
      frame(260, 510, 168, 168),
      9,
      { type: "widget", kind: "countdown" },
      { size: "S", variant: "calendar" },
    ],
    [
      "over",
      frame(30, 105, 380, 40, 3),
      12,
      {
        type: "stroke",
        tool: "highlighter",
        points: [
          [0, 20],
          [130, 5],
          [250, 30],
          [380, 15],
        ],
      },
      { color: "pink", size: 16 },
    ],
  ];
  const ids = { note: note.id };
  for (const [name, f, z, content, style] of scene) {
    const id = randomUUID();
    ids[name] = id;
    await operation(id, "create", {
      boardId: "default-board",
      frame: f,
      z,
      content,
      style,
    });
    log(`API created ${name} ${id}`);
  }
  const final = await activeItems();
  json("manifest.json", {
    tripID: fixture.tripId,
    boardID: "default-board",
    ids,
    items: final,
    before: "网页便签 · 等待实时修改",
    after: "网页已实时修改 · 无需刷新",
    preparedAt: new Date().toISOString(),
  });
  await page.waitForTimeout(1500);
  await page.getByRole("button", { name: "适应全板", exact: true }).click();
  for (const width of [1440, 390]) {
    await page.setViewportSize({ width, height: 1000 });
    await page.getByRole("button", { name: "适应全板", exact: true }).click();
    await page.screenshot({
      path: resolve(evidence, `web-prepared-${width}.png`),
      fullPage: true,
    });
  }
  log("prepared all web-supported board content");
}

async function comparisonViewport(page, ready) {
  const { stage, view } = ready;
  await page.setViewportSize({
    width: Math.round(stage.width),
    height: Math.round(stage.height),
  });
  await page.addStyleTag({
    content: `
    html,body,#root { width:100%; height:100%; overflow:hidden!important; }
    #stage { position:fixed!important; inset:0!important; width:${stage.width}px!important; height:${stage.height}px!important; border-radius:0!important; z-index:2147483647!important; }
  `,
  });
  await page
    .locator('#zoom button[aria-label="适应全板"]')
    .evaluate((button) => button.click());
  await page.waitForTimeout(300);
  await page.addStyleTag({
    content:
      ".board-container > :not(#stage), .app-shell aside, .app-shell header, .map-trip-title, .mobile-nav, .bottom-nav { display:none!important; }",
  });
  async function sameViewport() {
    await page.evaluate(
      ({ view }) => {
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
          .forEach((el) => {
            el.style.display = "none";
          });
      },
      { view },
    );
  }
  return sameViewport;
}

async function captureWebScene(page, ready, scheme, sameViewport) {
  await page.emulateMedia({ colorScheme: scheme });
  await sleep(1800);
  await sameViewport();
  const manifest = JSON.parse(
    readFileSync(resolve(evidence, "manifest.json"), "utf8"),
  );
  await page.evaluate(
    ({ scheme, ids }) => {
      document.documentElement.dataset.theme = scheme;
      document.documentElement.dataset.palette = "forest";
      // Keep the original comparison scene if a later native test has added objects.
      document.querySelectorAll("[data-item-id]").forEach((element) => {
        if (!ids.includes(element.dataset.itemId))
          element.style.display = "none";
      });
    },
    { scheme, ids: Object.values(manifest.ids) },
  );
  await page.evaluate(
    () =>
      new Promise((accept) =>
        requestAnimationFrame(() => requestAnimationFrame(accept)),
      ),
  );
  await page
    .locator("#stage")
    .screenshot({ path: resolve(evidence, `web-board-${scheme}.png`) });
  const computed = await page.evaluate(() => {
    const style = getComputedStyle(document.querySelector("#stage"));
    return {
      theme: document.documentElement.dataset.theme,
      colors: Object.fromEntries(
        ["red", "orange", "blue", "purple"].map((name) => [
          name,
          style.getPropertyValue(`--ink-${name}`).trim(),
        ]),
      ),
    };
  });
  json(`web-${scheme}-computed-colors.json`, computed);
  if (computed.theme !== scheme)
    throw new Error(`Web theme changed during the ${scheme} screenshot`);
}

async function observe(page) {
  if (!udid) throw new Error("observe requires the B2 simulator UDID");
  const manifest = JSON.parse(
    readFileSync(resolve(evidence, "manifest.json"), "utf8"),
  );
  await signIn(page);
  await page.getByRole("button", { name: "适应全板", exact: true }).click();
  const ready = await waitFile("native-ready.json", 600_000);
  log(`native opened board at ${JSON.stringify(ready.stage)}`);
  const note = page.locator(`[data-item-id="${manifest.ids.note}"]`);
  const editor = note.locator(".note-text");
  await note.scrollIntoViewIfNeeded();
  const box = await note.boundingBox();
  if (!box) throw new Error("The comparison note is not rendered on the web");
  // The upper stroke crosses the note's center. Edit near its top-left.
  await page.mouse.dblclick(box.x + 22, box.y + 15);
  await page
    .locator(`[data-item-id="${manifest.ids.note}"].editing`)
    .waitFor({ timeout: 8000 });
  await editor.fill(manifest.after);
  const saved = page.waitForResponse(
    (r) =>
      r.url().endsWith("/operations") &&
      r.request().method() === "POST" &&
      r.ok(),
  );
  await editor.press("Escape");
  await saved;
  log(`UI edited note ${manifest.ids.note} to "${manifest.after}"`);
  await waitFile("native-updated.json");
  log("native confirmed new text without reopening or refreshing");
  const { stage, view } = ready;
  const sameViewport = await comparisonViewport(page, ready);
  for (const scheme of ["light", "dark"]) {
    await captureWebScene(page, ready, scheme, sameViewport);
    if (scheme === "light") {
      simctl(
        "io",
        udid,
        "screenshot",
        resolve(evidence, "ios-board-light-full.png"),
      );
      execFileSync("swift", [
        resolve(toolsDirectory, "b2-ios-crop-stage.swift"),
        resolve(evidence, "ios-board-light-full.png"),
        resolve(evidence, "ios-board-light.png"),
        String(stage.x),
        String(stage.y),
        String(stage.width),
        String(stage.height),
        String(ready.screen.width),
      ]);
    }
    log(`captured ${scheme} at ${JSON.stringify(view)}`);
    if (scheme === "light") {
      const frames = [resolve(evidence, "ios-board-light-full.png")];
      for (const pause of [52, 131, 311, 187, 91, 243]) {
        await sleep(pause);
        const full = resolve(
          evidence,
          `ios-gif-sample-${frames.length}-full.png`,
        );
        simctl("io", udid, "screenshot", full);
        frames.push(full);
      }
      const hashes = frames.map((full, i) => {
        const crop = resolve(evidence, `ios-gif-sample-${i}.png`);
        execFileSync("swift", [
          resolve(toolsDirectory, "b2-ios-crop-stage.swift"),
          full,
          crop,
          String(stage.x + view.x + 220 * view.k),
          String(stage.y + view.y + 315 * view.k),
          String(80 * view.k),
          String(80 * view.k),
          String(ready.screen.width),
        ]);
        return createHash("sha256").update(readFileSync(crop)).digest("hex");
      });
      const unique = new Set(hashes).size;
      json("gif-playback.json", {
        hashes,
        unique,
        at: new Date().toISOString(),
      });
      if (unique < 2)
        throw new Error("Native GIF samples all show the same image");
      log(`native GIF produced ${unique} different sampled frames`);
    }
  }
  json("complete.json", { completedAt: new Date().toISOString(), view });
}

async function captureWebComparison(page) {
  await signIn(page);
  const ready = JSON.parse(
    readFileSync(resolve(evidence, "native-ready.json"), "utf8"),
  );
  const sameViewport = await comparisonViewport(page, ready);
  for (const scheme of ["light", "dark"])
    await captureWebScene(page, ready, scheme, sameViewport);
  log(
    "captured web light and dark themes for the original comparison object set",
  );
}

async function verifyNativeNote(page) {
  await signIn(page);
  const rows = await request(
    page,
    `/api/trips/${fixture.tripId}/boards/default-board/items`,
  );
  const normalized = rows.items.map((row) => ({ ...row, ...row.payload }));
  json("native-roundtrip-objects.json", {
    at: new Date().toISOString(),
    activeCount: normalized.filter((row) => row.state === "active").length,
    items: normalized,
  });
  const item = normalized.findLast(
    (row) => row.state === "active" && row.content?.text === "原生写的便签",
  );
  if (!item)
    throw new Error("The native BoardStore note did not reach the web");
  if (
    !normalized.some(
      (row) => row.content?.text === "原生临时文字" && row.state === "deleted",
    )
  )
    throw new Error("Native temporary text was not deleted");
  if (
    item.frame.x !== 320 ||
    item.frame.y !== 60 ||
    item.frame.w !== 220 ||
    item.frame.h !== 170 ||
    item.style.color !== "green" ||
    item.style.locked !== true
  ) {
    throw new Error(
      "Native note move, color or lock values differ: " + JSON.stringify(item),
    );
  }
  await page.getByRole("button", { name: "适应全板", exact: true }).click();
  const note = page.locator(`[data-item-id="${item.id}"]`);
  await note
    .getByText("原生写的便签", { exact: true })
    .waitFor({ state: "visible", timeout: 15_000 });
  await page.screenshot({ path: resolve(evidence, "web-native-note.png") });
  json("native-note-observed-on-web.json", {
    at: new Date().toISOString(),
    item,
    renderedText: await note.innerText(),
  });
  log(
    "web rendered the note written, moved, recolored and locked by native BoardStore",
  );
}

if (mode === "verify-media-cache") {
  if (!udid) throw new Error("verify-media-cache requires a simulator UDID");
  const container = simctl(
    "get_app_container",
    udid,
    "wang.jscloud.journey.ios",
    "data",
  )
    .toString()
    .trim();
  const cacheRoot = resolve(container, "Library/Caches/BoardMedia");
  const candidates = [];
  for (const account of readdirSync(cacheRoot, { withFileTypes: true }).filter(
    (entry) => entry.isDirectory(),
  )) {
    const directory = resolve(cacheRoot, account.name, "fsCachedData");
    if (!existsSync(directory)) continue;
    for (const file of readdirSync(directory, { withFileTypes: true }).filter(
      (entry) => entry.isFile(),
    )) {
      const data = readFileSync(resolve(directory, file.name));
      candidates.push({
        diskFile: file.name,
        bytes: data.length,
        sha256: createHash("sha256").update(data).digest("hex"),
      });
    }
  }
  const matches = ["large-photo-full.png", "large-photo-thumb.jpg"].map(
    (source) => {
      const data = readFileSync(resolve(evidence, source));
      const sha256 = createHash("sha256").update(data).digest("hex");
      const found = candidates.filter(
        (candidate) => candidate.sha256 === sha256,
      );
      if (found.length !== 1)
        throw new Error(
          `${source}: expected one disk cache file, found ${found.length}`,
        );
      return { source, ...found[0] };
    },
  );
  json("ios-media-disk-cache.json", {
    verifiedAt: new Date().toISOString(),
    cache: "Library/Caches/BoardMedia/<account>/fsCachedData",
    matches,
  });
  log("verified original and thumbnail bytes in the iOS image disk cache");
  process.exit(0);
}
const uiTests = {
  "ui-bootstrap": "testCreateDefaultBoardFromNative",
  "ui-main": "testBoardWebChangesAndViewport",
  "ui-dark": "testDarkBoardAfterSelectingDarkAppearance",
  "ui-motion": "testReducedMotionPlaysOneGIFCycle",
};
if (Object.hasOwn(uiTests, mode)) {
  if (!udid) throw new Error(`${mode} requires a simulator UDID`);
  execFileSync(
    "/Applications/Xcode.app/Contents/Developer/usr/bin/xcodebuild",
    [
      "test",
      "-project",
      resolve(worktree, "mobile/ios/Journey.xcodeproj"),
      "-scheme",
      "Journey",
      "-destination",
      `platform=iOS Simulator,id=${udid}`,
      "-derivedDataPath",
      resolve(worktree, ".local/ios-ui"),
      "-parallel-testing-enabled",
      "NO",
      "-resultBundlePath",
      resolve(evidence, `${mode}.xcresult`),
      "-only-testing:JourneyUITests/BoardB2AcceptanceUITests/" + uiTests[mode],
      "CODE_SIGNING_ALLOWED=NO",
    ],
    {
      cwd: worktree,
      env: {
        ...process.env,
        DEVELOPER_DIR: "/Applications/Xcode.app/Contents/Developer",
        TEST_RUNNER_B2_EVIDENCE_DIR: evidence,
        TEST_RUNNER_JOURNEY_FIXTURE_JSON: JSON.stringify(fixture),
      },
      stdio: "inherit",
    },
  );
  log(`${uiTests[mode]} passed`);
  process.exit(0);
}
if (mode === "compare") {
  const ready = JSON.parse(
    readFileSync(resolve(evidence, "native-ready.json"), "utf8"),
  );
  const { stage } = ready;
  execFileSync("swift", [
    resolve(toolsDirectory, "b2-ios-crop-stage.swift"),
    resolve(evidence, "ios-board-dark-full.png"),
    resolve(evidence, "ios-board-dark.png"),
    String(stage.x),
    String(stage.y),
    String(stage.width),
    String(stage.height),
    String(ready.screen.width),
  ]);
  for (const scheme of ["light", "dark"]) {
    execFileSync("swift", [
      resolve(toolsDirectory, "b2-ios-side-by-side.swift"),
      resolve(evidence, `web-board-${scheme}.png`),
      "Web",
      resolve(evidence, `ios-board-${scheme}.png`),
      "iOS",
      resolve(evidence, `side-by-side-${scheme}.png`),
    ]);
  }
  const penNames = ["red", "orange", "blue", "purple"];
  const colors = {
    light: ["#b93a2e", "#b75f0c", "#2a5fb8", "#7346b0"],
    dark: ["#ffa89c", "#ffb871", "#9fc4ff", "#d2b2ff"],
  };
  const samples = [];
  for (const scheme of ["light", "dark"]) {
    for (const platform of ["web", "ios"]) {
      const points = penNames.map((name, index) => ({
        name,
        x: ready.view.x + [70, 205, 310, 530][index] * ready.view.k,
        y: ready.view.y + 455 * ready.view.k,
        expected: colors[scheme][index],
      }));
      const output = execFileSync(
        "swift",
        [
          resolve(toolsDirectory, "b2-ios-sample-colors.swift"),
          resolve(evidence, `${platform}-board-${scheme}.png`),
          String(stage.width),
        ],
        { input: JSON.stringify(points) },
      );
      samples.push({ scheme, platform, points: JSON.parse(output.toString()) });
    }
  }
  json("pen-pixel-samples.json", samples);
  if (samples.some((sample) => sample.points.some((point) => !point.matches)))
    throw new Error(
      "Pen screenshot samples differ from the design token values",
    );
  if (existsSync(resolve(evidence, "native-reduced-motion-passed.json"))) {
    const hashes = [];
    for (const state of ["still", "playing", "returned"]) {
      const cropped = resolve(evidence, `ios-gif-reduced-${state}.png`);
      execFileSync("swift", [
        resolve(toolsDirectory, "b2-ios-crop-stage.swift"),
        resolve(evidence, `ios-gif-reduced-${state}-full.png`),
        cropped,
        String(stage.x + ready.view.x + 220 * ready.view.k),
        String(stage.y + ready.view.y + 315 * ready.view.k),
        String(80 * ready.view.k),
        String(80 * ready.view.k),
        String(ready.screen.width),
      ]);
      hashes.push(
        createHash("sha256").update(readFileSync(cropped)).digest("hex"),
      );
    }
    if (hashes[0] !== hashes[2])
      throw new Error("GIF did not return to its thumbnail after one cycle");
    if (hashes[0] === hashes[1])
      throw new Error("GIF playback screenshot still shows the thumbnail");
    json("gif-reduced-motion.json", {
      hashes,
      returnedToThumb: true,
      playbackChangedImage: true,
    });
  }
  log("created light and dark side-by-side screenshots");
  process.exit(0);
}
if (mode === "observe") await waitFile("native-ready.json", 600_000);
const browser = await launchChrome();
try {
  const context = await browser.newContext({
    viewport: { width: 1440, height: 1000 },
    deviceScaleFactor: 3,
    colorScheme: "light",
    locale: "zh-CN",
    timezoneId: "Asia/Shanghai",
  });
  const page = await context.newPage();
  page.on("pageerror", (error) => log(`PAGE ERROR ${error.message}`));
  if (mode === "prepare") await prepare(page);
  else if (mode === "observe") await observe(page);
  else if (mode === "capture-web") await captureWebComparison(page);
  else if (mode === "verify-native-note") await verifyNativeNote(page);
  else throw new Error(`Unknown mode ${mode}`);
} finally {
  await browser.close();
}
