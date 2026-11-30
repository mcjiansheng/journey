#!/usr/bin/env node
// 白板笔色取证（B2 修正 0，见 docs/设计文档/11-原生端功能对齐.md 第 5 节「B2 修正」）。
//
// capture：用 app/dist 起一个内存数据库的服务，在白板上摆好六色笔、四色荧光笔和
// 带颜色文字的便签，按 390 / 1280 宽、浅色 / 深色截图；再记下两套色板、四种主题
// 写法（data-theme 浅、深，跟随系统时的浅、深）下每个颜色变量与对象的计算颜色。
// compare：逐像素比较两次 capture 的截图，在每条笔迹中点与每段文字色块中心取样，
// 并比较计算颜色；有任何不同时退出码为 1。
//
// 在 app/ 下运行（capture 会启动 Chrome，按 AGENTS.md 申请授权执行）：
//   npm run build
//   npm run test:browser -- ../scripts/board-ink-evidence.mjs capture <输出目录>
//   node ../scripts/board-ink-evidence.mjs compare <改前目录> <改后目录>
import { mkdirSync, readFileSync, writeFileSync, existsSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { inflateSync } from 'node:zlib';
import { execFileSync } from 'node:child_process';

const root = fileURLToPath(new URL('../', import.meta.url));
const PENS = ['default', 'accent', 'red', 'orange', 'blue', 'purple'];
const HIGHLIGHTERS = ['yellow', 'green', 'blue', 'pink'];
// NOTE_TEXT_COLORS ids (app/src/rich-text.js); 'ink' is the default text color.
const TEXT_COLORS = ['ink', 'red', 'orange', 'blue', 'purple', 'accent'];
const VARIABLES = [
  'text',
  'ink-default',
  'ink-accent',
  'ink-red',
  'ink-orange',
  'ink-blue',
  'ink-purple',
  'hl-yellow',
  'hl-green',
  'hl-blue',
  'hl-pink',
  'note-yellow',
  'note-green',
  'note-blue',
  'note-pink',
  'note-purple',
  'note-gray',
];
const SHOTS = [
  { theme: 'light', width: 390, height: 844 },
  { theme: 'light', width: 1280, height: 800 },
  { theme: 'dark', width: 390, height: 844 },
  { theme: 'dark', width: 1280, height: 800 },
];
// data-theme values plus the emulated system scheme used with data-theme="system".
const THEME_MODES = [
  { name: 'light', theme: 'light', scheme: 'light' },
  { name: 'dark', theme: 'dark', scheme: 'light' },
  { name: 'system-light', theme: 'system', scheme: 'light' },
  { name: 'system-dark', theme: 'system', scheme: 'dark' },
];
const SCALE = 2;

// World layout: pens in a column, highlighters under them, notes on the right.
function boardObjects() {
  const items = [];
  PENS.forEach((color, i) =>
    items.push({
      id: `pen-${color}`,
      frame: { x: 40, y: 40 + i * 44, w: 320, h: 24, rotation: 0, scale: 1 },
      z: i + 1,
      content: {
        type: 'stroke',
        tool: 'pen',
        points: [
          [0, 12],
          [160, 12],
          [320, 12],
        ],
      },
      // The server accepts pen sizes 2, 4 and 8; the widest gives the most solid pixels.
      style: { color, size: 8 },
    }),
  );
  HIGHLIGHTERS.forEach((color, i) =>
    items.push({
      id: `hl-${color}`,
      frame: { x: 40, y: 330 + i * 36, w: 320, h: 24, rotation: 0, scale: 1 },
      z: 10 + i,
      content: {
        type: 'stroke',
        tool: 'highlighter',
        points: [
          [0, 12],
          [320, 12],
        ],
      },
      style: { color, size: 16 },
    }),
  );
  const names = {
    ink: '默认',
    red: '红',
    orange: '橙',
    blue: '蓝',
    purple: '紫',
    accent: '主题色',
  };
  items.push({
    id: 'note-colors',
    frame: { x: 420, y: 40, w: 300, h: 300, rotation: 0, scale: 1 },
    z: 20,
    content: {
      type: 'note',
      text: TEXT_COLORS.map((c) => `${names[c]} ■■■■`).join('\n'),
      html: TEXT_COLORS.map(
        (c) => `<div>${names[c]} <span data-color="${c}">■■■■</span></div>`,
      ).join(''),
    },
    style: { color: 'gray', fontSize: 'l' },
  });
  items.push({
    id: 'note-lined',
    frame: { x: 420, y: 370, w: 300, h: 160, rotation: 0, scale: 1 },
    z: 21,
    content: { type: 'note', text: '横线便签', html: '横线便签' },
    style: { color: 'yellow', variant: 'lined' },
  });
  return items;
}

async function capture(outDir) {
  const { createApp, shutdownServer } = await import('../app/server/index.mjs');
  const { launchChrome } = await import('../app/scripts/browser-runtime.mjs');
  const dist = fileURLToPath(new URL('../app/dist/', import.meta.url));
  if (!existsSync(join(dist, 'index.html')))
    throw new Error('缺少 app/dist，请先在 app/ 运行 npm run build');
  mkdirSync(outDir, { recursive: true });

  const app = createApp({
    distPath: dist,
    databasePath: ':memory:',
    securityPath: ':memory:',
    config: { amapKey: '', amapWebKey: '' },
  });
  const server = await new Promise((done) => {
    const listener = app.listen(0, '127.0.0.1', () => done(listener));
  });
  const base = `http://127.0.0.1:${server.address().port}`;
  app.locals.config.appOrigin = base;
  const browser = await launchChrome();
  try {
    const context = await browser.newContext({
      viewport: { width: 1280, height: 800 },
      deviceScaleFactor: SCALE,
      colorScheme: 'light',
      reducedMotion: 'reduce',
      locale: 'zh-CN',
      timezoneId: 'Asia/Shanghai',
    });
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.message));

    // Account and trip through the real UI (same steps as tests/e2e/board.spec.mjs).
    const password = 'JourneyInk2026!';
    await page.goto(base);
    await page.getByRole('button', { name: '创建账号', exact: true }).click();
    await page.getByLabel('手机号或邮箱').fill(`ink-${Date.now().toString(36)}@example.test`);
    await page.getByLabel('你的称呼').fill('笔色取证');
    await page.getByLabel('密码', { exact: true }).fill(password);
    await page.getByLabel('确认密码', { exact: true }).fill(password);
    await page.getByRole('button', { name: '创建账号并继续' }).click();
    await page.getByRole('button', { name: '创建旅程', exact: true }).waitFor();
    await page.getByRole('button', { name: '创建旅程', exact: true }).click();
    await page.getByLabel('旅程名称').fill('笔色取证旅程');
    await page.getByLabel('目的地', { exact: true }).fill('杭州');
    await page.getByLabel('出发日期', { exact: true }).fill('2026-12-01');
    await page.getByText('更多设置', { exact: true }).click();
    await page.getByLabel('旅程时区', { exact: true }).selectOption('Asia/Shanghai');
    await page.getByLabel('结束日期', { exact: true }).fill('2026-12-03');
    await page.getByRole('radio', { name: '平等团队', exact: true }).check();
    await page.getByRole('dialog').getByRole('button', { name: '创建旅程' }).click();
    await page.locator('.itinerary-page').waitFor();
    await page.locator('nav button[aria-label="白板"]:visible').first().click();
    await page.locator('.board-container[data-loading="false"]').waitFor();

    // Exact layout through the existing operations API (no new server endpoint).
    const objects = boardObjects();
    const ids = await page.evaluate(async (objects) => {
      const list = await fetch('/api/trips').then((r) => r.json());
      const tripId = list.trips[0].id;
      const session = await fetch('/api/session').then((r) => r.json());
      const headers = { 'Content-Type': 'application/json', 'X-CSRF-Token': session.csrfToken };
      const snapshot = await fetch(`/api/trips/${tripId}`).then((r) => r.json());
      const board = snapshot.objects.find((o) => o.kind === 'board' && o.state === 'active');
      const lease = await fetch('/api/clock', {
        method: 'POST',
        headers,
        body: JSON.stringify({ deviceId: crypto.randomUUID() }),
      }).then((r) => r.json());
      const ids = {};
      for (const o of objects) {
        const objectId = crypto.randomUUID();
        const res = await fetch(`/api/trips/${tripId}/operations`, {
          method: 'POST',
          headers,
          body: JSON.stringify({
            id: crypto.randomUUID(),
            objectId,
            kind: 'create',
            objectType: 'boardItem',
            patch: {
              boardId: board.id,
              frame: o.frame,
              z: o.z,
              content: o.content,
              style: o.style,
            },
            clock: { leaseId: lease.leaseId, elapsedMs: 0, uncertaintyMs: 0 },
          }),
        });
        if (!res.ok) throw new Error(await res.text());
        ids[o.id] = objectId;
      }
      return { tripId, boardId: board.id, ids };
    }, objects);
    await page.waitForFunction(
      (n) => document.querySelectorAll('.board-item').length >= n,
      objects.length,
    );
    await page.evaluate(() => document.fonts.ready);

    // A system scheme change makes the app re-apply the stored preferences
    // (palette forest, theme system), so set the look only after that has run.
    const setLook = async ({ palette = 'forest', theme, scheme }) => {
      await page.emulateMedia({ colorScheme: scheme });
      await page.waitForTimeout(200);
      const applied = await page.evaluate(
        async ([palette, theme]) => {
          const root = document.documentElement;
          root.dataset.palette = palette;
          root.dataset.theme = theme;
          await new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done)));
          return {
            palette: root.dataset.palette,
            theme: root.dataset.theme,
            systemDark: matchMedia('(prefers-color-scheme: dark)').matches,
          };
        },
        [palette, theme],
      );
      if (
        applied.palette !== palette ||
        applied.theme !== theme ||
        applied.systemDark !== (scheme === 'dark')
      )
        throw new Error(`主题没有按预期生效：${JSON.stringify(applied)}`);
      return applied;
    };
    const fit = async () => {
      await page.mouse.move(1, 1);
      await page.keyboard.press('Shift+Digit1');
      await page.waitForTimeout(400);
    };

    const samples = {};
    for (const shot of SHOTS) {
      await page.setViewportSize({ width: shot.width, height: shot.height });
      await setLook({ theme: shot.theme, scheme: 'light' });
      await fit();
      const name = `board-${shot.theme}-${shot.width}`;
      await page.screenshot({
        path: join(outDir, `${name}.png`),
        animations: 'disabled',
        caret: 'hide',
      });
      // Device-pixel sample points: each stroke's midpoint, each text swatch's second square.
      samples[name] = await page.evaluate(
        ({ ids, scale, pens, highlighters, textColors }) => {
          const out = {};
          const at = (x, y) => ({ x: Math.round(x * scale), y: Math.round(y * scale) });
          for (const [kind, colors] of [
            ['pen', pens],
            ['hl', highlighters],
          ])
            for (const color of colors) {
              // Straight horizontal strokes: the middle of the path's box is on the line.
              const r = document
                .querySelector(
                  `.board-item[data-item-id="${ids[`${kind}-${color}`]}"] path.stroke-paint`,
                )
                .getBoundingClientRect();
              out[`${kind}-${color}`] = at(r.left + r.width / 2, r.top + r.height / 2);
            }
          const note = document.querySelector(`.board-item[data-item-id="${ids['note-colors']}"]`);
          for (const color of textColors) {
            const span = note.querySelector(`span[data-color="${color}"]`);
            const r = span.getBoundingClientRect();
            out[`text-${color}`] = at(r.left + (r.width * 1.5) / 4, r.top + r.height / 2);
          }
          return out;
        },
        {
          ids: ids.ids,
          scale: SCALE,
          pens: PENS,
          highlighters: HIGHLIGHTERS,
          textColors: TEXT_COLORS,
        },
      );
    }

    // Computed colors for both palettes and every way a theme can be chosen.
    const computed = {};
    for (const palette of ['forest', 'atlas'])
      for (const mode of THEME_MODES) {
        const applied = await setLook({ palette, theme: mode.theme, scheme: mode.scheme });
        computed[`${palette}/${mode.name}`] = { applied };
        Object.assign(
          computed[`${palette}/${mode.name}`],
          await page.evaluate(
            ({ ids, variables, pens, highlighters, textColors }) => {
              const container = document.querySelector('.board-container');
              const cs = getComputedStyle(container);
              const vars = Object.fromEntries(
                variables.map((v) => [v, cs.getPropertyValue(`--${v}`).trim().toLowerCase()]),
              );
              const stroke = (id) => {
                const s = getComputedStyle(
                  document.querySelector(`.board-item[data-item-id="${id}"] path.stroke-paint`),
                );
                return {
                  stroke: s.stroke,
                  opacity: s.strokeOpacity,
                  blend: getComputedStyle(
                    document.querySelector(`.board-item[data-item-id="${id}"] svg`),
                  ).mixBlendMode,
                };
              };
              const note = document.querySelector(
                `.board-item[data-item-id="${ids['note-colors']}"]`,
              );
              const lined = document.querySelector(
                `.board-item[data-item-id="${ids['note-lined']}"] .note-card`,
              );
              return {
                vars,
                pens: Object.fromEntries(pens.map((c) => [c, stroke(ids[`pen-${c}`])])),
                highlighters: Object.fromEntries(
                  highlighters.map((c) => [c, stroke(ids[`hl-${c}`])]),
                ),
                text: Object.fromEntries(
                  textColors.map((c) => [
                    c,
                    getComputedStyle(note.querySelector(`span[data-color="${c}"]`)).color,
                  ]),
                ),
                linedMargin: getComputedStyle(lined, '::after').backgroundColor,
                notePaper: {
                  gray: getComputedStyle(note.querySelector('.note-card')).backgroundColor,
                  yellow: getComputedStyle(lined).backgroundColor,
                },
              };
            },
            {
              ids: ids.ids,
              variables: VARIABLES,
              pens: PENS,
              highlighters: HIGHLIGHTERS,
              textColors: TEXT_COLORS,
            },
          ),
        );
      }

    let commit = '';
    try {
      commit = execFileSync('git', ['rev-parse', '--short', 'HEAD'], { cwd: root })
        .toString()
        .trim();
      const dirty = execFileSync('git', ['status', '--porcelain'], { cwd: root }).toString().trim();
      if (dirty) commit += '+未提交改动';
    } catch {
      /* not a git checkout */
    }
    writeFileSync(join(outDir, 'samples.json'), JSON.stringify(samples, null, 2) + '\n');
    writeFileSync(join(outDir, 'computed.json'), JSON.stringify(computed, null, 2) + '\n');
    writeFileSync(
      join(outDir, 'manifest.json'),
      JSON.stringify(
        {
          capturedAt: new Date().toISOString(),
          commit,
          chrome: browser.version(),
          deviceScaleFactor: SCALE,
          shots: SHOTS,
          themeModes: THEME_MODES,
          trip: { tripId: ids.tripId, boardId: ids.boardId },
          objects: objects.map((o) => ({ ...o, objectId: ids.ids[o.id] })),
          pageErrors: errors,
        },
        null,
        2,
      ) + '\n',
    );
    console.log(
      `已写入 ${outDir}：${SHOTS.length} 张截图、samples.json、computed.json、manifest.json`,
    );
    if (errors.length) console.log(`页面错误：${errors.join(' | ')}`);
  } finally {
    await browser.close();
    await shutdownServer(server, app);
  }
}

// Minimal PNG reader for 8-bit RGB / RGBA screenshots.
function readPng(file) {
  const data = readFileSync(file);
  let pos = 8;
  let width, height, depth, type, interlace;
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
  if (depth !== 8 || (type !== 2 && type !== 6) || interlace !== 0)
    throw new Error(`${file}: 不支持的 PNG 格式`);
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
  return { width, height, bpp, px };
}

const hex = (img, { x, y }) => {
  const o = (y * img.width + x) * img.bpp;
  return '#' + [0, 1, 2].map((k) => img.px[o + k].toString(16).padStart(2, '0')).join('');
};

function compare(beforeDir, afterDir) {
  const report = { images: {}, samples: {}, computed: { differences: [] } };
  let failures = 0;
  const beforeSamples = JSON.parse(readFileSync(join(beforeDir, 'samples.json'), 'utf8'));
  const afterSamples = JSON.parse(readFileSync(join(afterDir, 'samples.json'), 'utf8'));
  for (const name of Object.keys(beforeSamples)) {
    const a = readPng(join(beforeDir, `${name}.png`));
    const b = readPng(join(afterDir, `${name}.png`));
    if (a.width !== b.width || a.height !== b.height) {
      report.images[name] = { error: `尺寸不同 ${a.width}x${a.height} / ${b.width}x${b.height}` };
      failures++;
      continue;
    }
    let differing = 0;
    let maxDelta = 0;
    const pixels = a.width * a.height;
    for (let p = 0; p < pixels; p++) {
      let delta = 0;
      for (let k = 0; k < 3; k++)
        delta = Math.max(delta, Math.abs(a.px[p * a.bpp + k] - b.px[p * b.bpp + k]));
      if (delta) {
        differing++;
        maxDelta = Math.max(maxDelta, delta);
      }
    }
    report.images[name] = { size: `${a.width}x${a.height}`, pixels, differing, maxDelta };
    if (differing) failures++;
    report.samples[name] = {};
    for (const [key, point] of Object.entries(beforeSamples[name])) {
      const moved = JSON.stringify(point) !== JSON.stringify(afterSamples[name]?.[key]);
      const before = hex(a, point);
      const after = hex(b, afterSamples[name]?.[key] ?? point);
      report.samples[name][key] = { point, before, after, same: before === after && !moved };
      if (before !== after || moved) failures++;
    }
  }
  const beforeComputed = JSON.parse(readFileSync(join(beforeDir, 'computed.json'), 'utf8'));
  const afterComputed = JSON.parse(readFileSync(join(afterDir, 'computed.json'), 'utf8'));
  const walk = (x, y, path) => {
    if (x && typeof x === 'object') {
      for (const key of new Set([...Object.keys(x), ...Object.keys(y || {})]))
        walk(x[key], y?.[key], `${path}.${key}`);
    } else if (x !== y) report.computed.differences.push({ path, before: x, after: y });
  };
  walk(beforeComputed, afterComputed, '');
  report.computed.compared = Object.keys(beforeComputed).length;
  failures += report.computed.differences.length;
  report.failures = failures;
  writeFileSync(join(afterDir, 'compare.json'), JSON.stringify(report, null, 2) + '\n');
  for (const [name, r] of Object.entries(report.images))
    console.log(
      `${name}: ${r.error || `${r.differing}/${r.pixels} 像素不同，最大通道差 ${r.maxDelta}`}`,
    );
  for (const [name, points] of Object.entries(report.samples))
    console.log(
      `${name} 取样：` +
        Object.entries(points)
          .map(([k, v]) => `${k} ${v.before}${v.same ? '' : ` → ${v.after}`}`)
          .join('，'),
    );
  console.log(
    `计算颜色：${report.computed.compared} 组主题，${report.computed.differences.length} 处不同`,
  );
  console.log(failures ? `共 ${failures} 处不同` : '改前改后一致');
  process.exitCode = failures ? 1 : 0;
}

const [mode, ...args] = process.argv.slice(2);
if (mode === 'capture' && args[0]) await capture(resolve(args[0]));
else if (mode === 'compare' && args[1]) compare(resolve(args[0]), resolve(args[1]));
else {
  console.error(
    '用法：npm run test:browser -- ../scripts/board-ink-evidence.mjs capture <输出目录>\n' +
      '      node ../scripts/board-ink-evidence.mjs compare <改前目录> <改后目录>',
  );
  process.exitCode = 1;
}
