#!/usr/bin/env node
// B2-Android 修正验收脚本（入库可复跑）。
// 子命令：
//   seed <fixture.json> <evidenceDir>         登录并上传静态图/4帧GIF，写入覆盖全部修正项的白板对象与 manifest.json
//   capture-web <fixture.json> <evidenceDir>  用 Chrome 411x844 截取浅/深色「适应全板」网页截图（需授权执行）
//   trigger-live <fixture.json> <liveText>    向同一白板追加一条便签，验证 Android SSE 实时同步
//   report <evidenceDir>                      生成浅/深色并排图、GIF 帧差报告 gif-playback.json 与四色笔取样 color-samples.json

import { randomUUID, createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { deflateSync, inflateSync } from 'node:zlib';

const EXPECTED_INK_COLORS = {
  light: {
    red: '#b93a2e',
    orange: '#b75f0c',
    blue: '#2a5fb8',
    purple: '#7346b0',
  },
  dark: {
    red: '#ffa89c',
    orange: '#ffb871',
    blue: '#9fc4ff',
    purple: '#d2b2ff',
  },
};

const WRONG_DANGER_COLORS = {
  light: '#b0443a',
  dark: '#f09684',
};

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
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;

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

function makeTestPhotoPng(width, height, label = 'photo') {
  const rgba = Buffer.alloc(width * height * 4);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const o = (y * width + x) * 4;
      const border = x < 6 || y < 6 || x >= width - 6 || y >= height - 6;
      const stripe = ((x + y) >> 4) % 2 === 0;
      if (border) {
        rgba[o] = 255;
        rgba[o + 1] = 255;
        rgba[o + 2] = 255;
      } else if (label === 'small') {
        rgba[o] = 48 + Math.round((x / width) * 140);
        rgba[o + 1] = 130 + Math.round((y / height) * 90);
        rgba[o + 2] = 170;
      } else {
        rgba[o] = stripe ? 45 : 65;
        rgba[o + 1] = 120 + Math.round((y / height) * 95);
        rgba[o + 2] = 180 + Math.round((x / width) * 60);
      }
      rgba[o + 3] = 255;
    }
  }
  return encodePngRgba(width, height, rgba);
}

function lzwEncode4Bit(indices) {
  const bytes = [];
  let bitBuf = 0;
  let bitCount = 0;
  const emit = (code, bits = 5) => {
    bitBuf |= code << bitCount;
    bitCount += bits;
    while (bitCount >= 8) {
      bytes.push(bitBuf & 0xff);
      bitBuf >>>= 8;
      bitCount -= 8;
    }
  };
  emit(16, 5); // clear code for minCodeSize=4
  let sinceClear = 0;
  for (let i = 0; i < indices.length; i++) {
    emit(indices[i] & 0x0f, 5);
    sinceClear++;
    if (sinceClear >= 12) {
      emit(16, 5);
      sinceClear = 0;
    }
  }
  emit(17, 5); // EOI
  if (bitCount > 0) bytes.push(bitBuf & 0xff);

  const subBlocks = [4]; // LZW minimum code size
  for (let i = 0; i < bytes.length; i += 255) {
    const chunk = bytes.slice(i, i + 255);
    subBlocks.push(chunk.length, ...chunk);
  }
  subBlocks.push(0); // block terminator
  return Buffer.from(subBlocks);
}

function makeAnimatedGif4Frames(width = 120, height = 120) {
  // 16-entry global color table
  const palette = [
    [245, 240, 225], // 0 bg
    [185, 58, 46],   // 1 red
    [183, 95, 12],   // 2 orange
    [42, 95, 184],   // 3 blue
    [115, 70, 176],  // 4 purple
    [47, 107, 87],   // 5 green
    [255, 255, 255], // 6 white
    [34, 48, 42],    // 7 ink
  ];
  const gct = Buffer.alloc(16 * 3);
  for (let i = 0; i < palette.length; i++) {
    gct[i * 3] = palette[i][0];
    gct[i * 3 + 1] = palette[i][1];
    gct[i * 3 + 2] = palette[i][2];
  }
  const header = Buffer.from('GIF89a', 'ascii');
  const lsd = Buffer.alloc(7);
  lsd.writeUInt16LE(width, 0);
  lsd.writeUInt16LE(height, 2);
  lsd[4] = 0x80 | 0x70 | 0x03; // GCT flag + 8-bit color res + size=2^(3+1)=16
  lsd[5] = 0;
  lsd[6] = 0;

  // NETSCAPE2.0 infinite loop application extension
  const netscape = Buffer.from([
    0x21, 0xff, 0x0b,
    0x4e, 0x45, 0x54, 0x53, 0x43, 0x41, 0x50, 0x45, 0x32, 0x2e, 0x30,
    0x03, 0x01, 0x00, 0x00, 0x00,
  ]);

  const chunks = [header, lsd, gct, netscape];
  const frameColors = [1, 2, 3, 4];
  for (let f = 0; f < 4; f++) {
    // Graphics control extension: delay 30 * 10ms = 300ms
    const gce = Buffer.from([0x21, 0xf9, 0x04, 0x04, 30, 0x00, 0x00, 0x00]);
    const imgDesc = Buffer.alloc(10);
    imgDesc[0] = 0x2c;
    imgDesc.writeUInt16LE(0, 1);
    imgDesc.writeUInt16LE(0, 3);
    imgDesc.writeUInt16LE(width, 5);
    imgDesc.writeUInt16LE(height, 7);
    imgDesc[9] = 0;

    const px = new Uint8Array(width * height);
    const boxSize = 48;
    const bx = f % 2 === 0 ? 12 : width - 12 - boxSize;
    const by = f < 2 ? 12 : height - 12 - boxSize;
    const fg = frameColors[f];
    for (let y = 0; y < height; y++) {
      for (let x = 0; x < width; x++) {
        const inBorder = x < 4 || y < 4 || x >= width - 4 || y >= height - 4;
        const inBox = x >= bx && x < bx + boxSize && y >= by && y < by + boxSize;
        px[y * width + x] = inBorder ? 5 : inBox ? fg : 0;
      }
    }
    chunks.push(gce, imgDesc, lzwEncode4Bit(px));
  }
  chunks.push(Buffer.from([0x3b]));
  return Buffer.concat(chunks);
}

async function createClient(fixture) {
  const origin = fixture.serverURL.replace(/\/+$/, '');
  let cookie = '';
  let csrf = '';
  const req = async (path, method = 'GET', body = undefined, rawHeaders = {}) => {
    const headers = {
      Origin: origin,
      ...(cookie ? { Cookie: cookie } : {}),
      ...(csrf ? { 'X-CSRF-Token': csrf } : {}),
      ...rawHeaders,
    };
    let payload = body;
    if (body && !(body instanceof Uint8Array) && typeof body === 'object') {
      headers['Content-Type'] = 'application/json';
      payload = JSON.stringify(body);
    }
    const res = await fetch(origin + path, { method, headers, body: payload });
    const setCookie = res.headers.get('set-cookie');
    if (setCookie) cookie = setCookie.split(';')[0];
    const text = await res.text();
    const json = text ? JSON.parse(text) : {};
    if (!res.ok) throw new Error(`${method} ${path} -> ${res.status}: ${text}`);
    if (json.csrfToken) csrf = json.csrfToken;
    return json;
  };
  await req('/api/auth/login', 'POST', {
    identifier: fixture.identifier,
    password: fixture.password,
  });
  return { origin, req };
}

async function seed(fixturePath, evidenceDir) {
  const fixture = JSON.parse(readFileSync(fixturePath, 'utf8'));
  mkdirSync(evidenceDir, { recursive: true });
  const { req } = await createClient(fixture);
  const tripId = fixture.tripId;
  const snapshot = await req(`/api/trips/${tripId}`);
  const boards = (snapshot.objects || []).filter(
    (o) => o.kind === 'board' && o.state === 'active',
  );
  const firstActivityId = (snapshot.objects || []).find(
    (o) => o.kind === 'activity' && o.state === 'active',
  )?.id;
  const lease = await req('/api/clock', 'POST', { deviceId: `b2-fix-${randomUUID()}` });
  const t0 = performance.now();
  const clock = () => ({
    leaseId: lease.leaseId,
    elapsedMs: Math.max(0, Math.round(performance.now() - t0)),
    uncertaintyMs: 0,
  });
  const op = (kind, objectId, objectType, patch) =>
    req(`/api/trips/${tripId}/operations`, 'POST', {
      id: randomUUID(),
      objectId,
      kind,
      objectType,
      patch,
      clock: clock(),
    });

  let boardId = boards[0]?.id;
  if (!boardId) {
    boardId = 'default-board';
    await op('create', boardId, 'board', { title: '主白板', order: 0, background: 'grid' });
  } else {
    // Deliberately set background='grid' to prove both Web & Android ignore background and draw dots (#10).
    await op('patch', boardId, 'board', { background: 'grid' });
  }

  // Upload photo assets and 4-frame animated GIF asset
  const photoFullId = randomUUID();
  const photoFullBuf = makeTestPhotoPng(320, 240, 'photo');
  const photoThumbBuf = makeTestPhotoPng(160, 120, 'photo');
  await req(`/api/trips/${tripId}/assets/${photoFullId}?variant=full`, 'PUT', photoFullBuf, {
    'Content-Type': 'image/png',
  });
  await req(`/api/trips/${tripId}/assets/${photoFullId}?variant=thumb`, 'PUT', photoThumbBuf, {
    'Content-Type': 'image/png',
  });

  const smallPhotoId = randomUUID();
  const smallFullBuf = makeTestPhotoPng(160, 120, 'small');
  const smallThumbBuf = makeTestPhotoPng(100, 75, 'small');
  await req(`/api/trips/${tripId}/assets/${smallPhotoId}?variant=full`, 'PUT', smallFullBuf, {
    'Content-Type': 'image/png',
  });
  await req(`/api/trips/${tripId}/assets/${smallPhotoId}?variant=thumb`, 'PUT', smallThumbBuf, {
    'Content-Type': 'image/png',
  });

  const gifAssetId = randomUUID();
  const gifFullBuf = makeAnimatedGif4Frames(120, 120);
  const gifThumbBuf = makeTestPhotoPng(120, 120, 'small');
  await req(`/api/trips/${tripId}/assets/${gifAssetId}?variant=full`, 'PUT', gifFullBuf, {
    'Content-Type': 'image/gif',
  });
  await req(`/api/trips/${tripId}/assets/${gifAssetId}?variant=thumb`, 'PUT', gifThumbBuf, {
    'Content-Type': 'image/png',
  });

  const objectsSpec = [
    // Section with dashed border & long title (#9)
    {
      label: 'section-dashed',
      frame: { x: 20, y: 20, w: 580, h: 420, rotation: 0, scale: 1 },
      z: -2,
      content: { type: 'section', title: 'B2修正验收分区：长标题缩略补偿与虚线边框' },
      style: { color: 'blue', variant: 'dashed' },
    },
    // Under-stroke behind lined note (unified z-order)
    {
      label: 'stroke-under-red',
      frame: { x: 40, y: 60, w: 220, h: 36, rotation: 0, scale: 1 },
      z: 1,
      content: { type: 'stroke', tool: 'pen', points: [[0, 18], [110, 18], [220, 18]] },
      style: { color: 'red', size: 8 },
    },
    // Lined note with red margin line (#1) & locked (#11)
    {
      label: 'note-lined-locked',
      frame: { x: 40, y: 80, w: 230, h: 150, rotation: 0, scale: 1 },
      z: 2,
      content: { type: 'note', text: '横线锁定便签B2修正', html: '横线锁定便签B2修正' },
      style: { color: 'yellow', variant: 'lined', fontSize: 'm', locked: true },
    },
    // Four-color thick pen strokes (#1) above notes
    {
      label: 'pen-red',
      frame: { x: 40, y: 250, w: 220, h: 24, rotation: 0, scale: 1 },
      z: 10,
      content: { type: 'stroke', tool: 'pen', points: [[0, 12], [110, 12], [220, 12]] },
      style: { color: 'red', size: 8 },
    },
    {
      label: 'pen-orange',
      frame: { x: 40, y: 282, w: 220, h: 24, rotation: 0, scale: 1 },
      z: 11,
      content: { type: 'stroke', tool: 'pen', points: [[0, 12], [110, 12], [220, 12]] },
      style: { color: 'orange', size: 8 },
    },
    {
      label: 'pen-blue',
      frame: { x: 40, y: 314, w: 220, h: 24, rotation: 0, scale: 1 },
      z: 12,
      content: { type: 'stroke', tool: 'pen', points: [[0, 12], [110, 12], [220, 12]] },
      style: { color: 'blue', size: 8 },
    },
    {
      label: 'pen-purple',
      frame: { x: 40, y: 346, w: 220, h: 24, rotation: 0, scale: 1 },
      z: 13,
      content: { type: 'stroke', tool: 'pen', points: [[0, 12], [110, 12], [220, 12]] },
      style: { color: 'purple', size: 8 },
    },
    // Highlighter strokes (yellow + pink)
    {
      label: 'hl-yellow',
      frame: { x: 40, y: 382, w: 105, h: 24, rotation: 0, scale: 1 },
      z: 14,
      content: { type: 'stroke', tool: 'highlighter', points: [[0, 12], [105, 12]] },
      style: { color: 'yellow', size: 16 },
    },
    {
      label: 'hl-pink',
      frame: { x: 155, y: 382, w: 105, h: 24, rotation: 0, scale: 1 },
      z: 15,
      content: { type: 'stroke', tool: 'highlighter', points: [[0, 12], [105, 12]] },
      style: { color: 'pink', size: 16 },
    },
    // Scaled + rotated auto-width text (#5) + locked
    {
      label: 'text-scaled-rotated',
      frame: { x: 300, y: 70, w: 180, h: 52, rotation: 15, scale: 1.8 },
      z: 4,
      content: { type: 'text', text: '放大旋转文字' },
      style: { size: 'body', variant: 'label', autoWidth: true },
    },
    // Outline text (Detail 3: stroke width scaled by density)
    {
      label: 'text-outline',
      frame: { x: 300, y: 150, w: 180, h: 46, rotation: 0, scale: 1 },
      z: 5,
      content: { type: 'text', text: '描边大字' },
      style: { size: 'title', variant: 'outline', autoWidth: true },
    },
    // Emoji
    {
      label: 'emoji-sticker',
      frame: { x: 500, y: 65, w: 72, h: 72, rotation: -8, scale: 1 },
      z: 6,
      content: { type: 'emoji', char: '🧭' },
      style: { variant: 'sticker' },
    },
    // Medium photo (high-DPI must fetch full, #2)
    {
      label: 'image-photo-full',
      frame: { x: 300, y: 215, w: 160, h: 120, rotation: 0, scale: 1 },
      z: 7,
      content: { type: 'image', assetId: photoFullId, width: 320, height: 240, mime: 'image/png', caption: '高清原图' },
      style: { frameStyle: 'polaroid' },
    },
    // Animated 4-frame GIF (width >= 48dp, #6 & Detail 2)
    {
      label: 'image-gif-animated',
      frame: { x: 478, y: 215, w: 100, h: 100, rotation: 0, scale: 1 },
      z: 8,
      content: { type: 'image', assetId: gifAssetId, width: 120, height: 120, mime: 'image/gif', animated: true },
      style: { frameStyle: 'card' },
    },
    // Gallery
    {
      label: 'gallery-card',
      frame: { x: 300, y: 350, w: 150, h: 112, rotation: 0, scale: 1 },
      z: 9,
      content: {
        type: 'gallery',
        images: [
          { assetId: photoFullId, width: 320, height: 240, mime: 'image/png' },
          { assetId: smallPhotoId, width: 160, height: 120, mime: 'image/png' },
        ],
      },
      style: { frameStyle: 'card', ratio: '4:3' },
    },
    // Todo card
    {
      label: 'todo-list',
      frame: { x: 465, y: 330, w: 125, h: 100, rotation: 0, scale: 1 },
      z: 9,
      content: {
        type: 'todo',
        title: '核对清单',
        items: [
          { id: 't1', text: '四色笔', done: true },
          { id: 't2', text: '点阵中心', done: false },
        ],
      },
      style: { color: 'green', variant: 'plain' },
    },
    // Places widget (Detail 1: label must be 「地点分类」)
    {
      label: 'widget-places',
      frame: { x: 20, y: 460, w: 352, h: 168, rotation: 0, scale: 1 },
      z: 3,
      content: { type: 'widget', kind: 'places', mark: { icon: 'circle', color: 'coral' } },
      style: { size: 'M', mapStyle: 'standard' },
    },
    // Activity widget (or countdown widget if no activity)
    firstActivityId
      ? {
          label: 'widget-activity',
          frame: { x: 392, y: 460, w: 168, h: 168, rotation: 0, scale: 1 },
          z: 3,
          content: { type: 'widget', kind: 'activity', activityId: firstActivityId },
          style: { size: 'S' },
        }
      : {
          label: 'widget-countdown',
          frame: { x: 392, y: 460, w: 168, h: 168, rotation: 0, scale: 1 },
          z: 3,
          content: { type: 'widget', kind: 'countdown' },
          style: { size: 'S' },
        },
  ];

  const created = [];
  for (const item of objectsSpec) {
    const objectId = randomUUID();
    await op('create', objectId, 'boardItem', {
      boardId,
      frame: item.frame,
      z: item.z,
      content: item.content,
      style: item.style,
    });
    created.push({ id: objectId, ...item });
  }

  const manifest = {
    generatedAt: new Date().toISOString(),
    tripId,
    boardId,
    boardBackgroundSetTo: 'grid',
    assets: [
      { id: photoFullId, kind: 'png', fullBytes: photoFullBuf.length, thumbBytes: photoThumbBuf.length, sha256Full: createHash('sha256').update(photoFullBuf).digest('hex') },
      { id: smallPhotoId, kind: 'png', fullBytes: smallFullBuf.length, thumbBytes: smallThumbBuf.length, sha256Full: createHash('sha256').update(smallFullBuf).digest('hex') },
      { id: gifAssetId, kind: 'gif-4frame-loop0', fullBytes: gifFullBuf.length, thumbBytes: gifThumbBuf.length, sha256Full: createHash('sha256').update(gifFullBuf).digest('hex') },
    ],
    objectCount: created.length,
    objects: created,
  };
  writeFileSync(join(evidenceDir, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
  console.log(`Seeded ${created.length} board items on board ${boardId}, saved manifest.json`);
}

async function captureWeb(fixturePath, evidenceDir) {
  const { launchChrome } = await import('../../app/scripts/browser-runtime.mjs');
  const fixture = JSON.parse(readFileSync(fixturePath, 'utf8'));
  mkdirSync(evidenceDir, { recursive: true });
  const origin = fixture.serverURL.replace(/\/+$/, '');
  const browser = await launchChrome();
  try {
    const context = await browser.newContext({
      viewport: { width: 411, height: 844 },
      deviceScaleFactor: 2,
      colorScheme: 'light',
      locale: 'zh-CN',
      timezoneId: 'Asia/Shanghai',
    });
    const page = await context.newPage();
    await page.goto(origin);
    await page.getByLabel('手机号或邮箱').fill(fixture.identifier);
    await page.getByLabel('密码', { exact: true }).fill(fixture.password);
    await page.getByRole('button', { name: '登录并继续' }).click();
    await page.getByText('南京周末').first().waitFor({ timeout: 20000 });
    await page.getByText('南京周末').first().click();
    await page.locator('nav button[aria-label="白板"]:visible').first().waitFor({ timeout: 20000 });
    await page.locator('nav button[aria-label="白板"]:visible').first().click();
    await page.locator('.board-container[data-loading="false"]').waitFor({ timeout: 20000 });
    await page.evaluate(() => document.fonts.ready);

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
  } finally {
    await browser.close();
  }
}

async function triggerLive(fixturePath, liveText) {
  const fixture = JSON.parse(readFileSync(fixturePath, 'utf8'));
  const { req } = await createClient(fixture);
  const tripId = fixture.tripId;
  const snapshot = await req(`/api/trips/${tripId}`);
  const boardId =
    (snapshot.objects || []).find((o) => o.kind === 'board' && o.state === 'active')?.id ||
    'default-board';
  const lease = await req('/api/clock', 'POST', { deviceId: `b2-live-${randomUUID()}` });
  const objectId = randomUUID();
  await req(`/api/trips/${tripId}/operations`, 'POST', {
    id: randomUUID(),
    objectId,
    kind: 'create',
    objectType: 'boardItem',
    patch: {
      boardId,
      frame: { x: 20, y: 645, w: 280, h: 110, rotation: 0, scale: 1 },
      z: 30,
      content: { type: 'note', text: liveText, html: liveText },
      style: { color: 'purple', variant: 'plain', fontSize: 'm' },
    },
    clock: { leaseId: lease.leaseId, elapsedMs: 10, uncertaintyMs: 0 },
  });
  console.log(`Triggered live note "${liveText}" (${objectId}) on board ${boardId}`);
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
  // Normalize to RGBA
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
  const right =
    rightRaw.height === targetH ? rightRaw : scaleNearest(rightRaw, rightW, targetH);
  const gap = 16;
  const totalW = left.width + gap + right.width;
  const out = Buffer.alloc(totalW * targetH * 4);
  // Neutral divider fill
  for (let i = 0; i < totalW * targetH; i++) {
    out[i * 4] = 128;
    out[i * 4 + 1] = 132;
    out[i * 4 + 2] = 128;
    out[i * 4 + 3] = 255;
  }
  for (let y = 0; y < targetH; y++) {
    left.rgba.copy(out, y * totalW * 4, y * left.width * 4, (y + 1) * left.width * 4);
    right.rgba.copy(
      out,
      (y * totalW + left.width + gap) * 4,
      y * right.width * 4,
      (y + 1) * right.width * 4,
    );
  }
  writeFileSync(outPath, encodePngRgba(totalW, targetH, out));
}

function parseHex(hex) {
  const s = hex.replace('#', '');
  return [
    parseInt(s.slice(0, 2), 16),
    parseInt(s.slice(2, 4), 16),
    parseInt(s.slice(4, 6), 16),
  ];
}

function scanColors(img, targets, wrongRed) {
  const result = {};
  const pixels = img.width * img.height;
  for (const [name, hex] of Object.entries(targets)) {
    const [tr, tg, tb] = parseHex(hex);
    let exactCount = 0;
    let nearCount = 0;
    let bestDelta = 999;
    let bestHex = null;
    let bestPoint = null;
    for (let p = 0; p < pixels; p++) {
      const r = img.rgba[p * 4];
      const g = img.rgba[p * 4 + 1];
      const b = img.rgba[p * 4 + 2];
      const delta = Math.max(Math.abs(r - tr), Math.abs(g - tg), Math.abs(b - tb));
      if (delta === 0) exactCount++;
      if (delta <= 3) nearCount++;
      if (delta < bestDelta) {
        bestDelta = delta;
        bestHex = '#' + [r, g, b].map((v) => v.toString(16).padStart(2, '0')).join('');
        bestPoint = { x: p % img.width, y: Math.floor(p / img.width) };
      }
    }
    result[name] = { expected: hex, exactCount, nearCount, bestDelta, bestHex, bestPoint };
  }
  const [wr, wg, wb] = parseHex(wrongRed);
  let wrongDangerExact = 0;
  for (let p = 0; p < pixels; p++) {
    if (
      img.rgba[p * 4] === wr &&
      img.rgba[p * 4 + 1] === wg &&
      img.rgba[p * 4 + 2] === wb
    ) {
      wrongDangerExact++;
    }
  }
  result._wrongDangerExactCount = wrongDangerExact;
  return result;
}

function report(evidenceDir) {
  const webLight = join(evidenceDir, 'web-board-light.png');
  const webDark = join(evidenceDir, 'web-board-dark.png');
  const andLight = join(evidenceDir, 'android-board-light.png');
  const andDark = join(evidenceDir, 'android-board-dark.png');

  composeSideBySide(webLight, andLight, join(evidenceDir, 'side-by-side-board-light.png'));
  composeSideBySide(webDark, andDark, join(evidenceDir, 'side-by-side-board-dark.png'));

  const gifFiles = [1, 2, 3].map((i) => join(evidenceDir, `android-board-gif-frame${i}.png`));
  const gifFrames = gifFiles.filter(existsSync).map(readPng);
  const gifPairs = [];
  for (let i = 0; i < gifFrames.length - 1; i++) {
    const a = gifFrames[i];
    const b = gifFrames[i + 1];
    const pixels = Math.min(a.width * a.height, b.width * b.height);
    let diff = 0;
    for (let p = 0; p < pixels; p++) {
      if (
        a.rgba[p * 4] !== b.rgba[p * 4] ||
        a.rgba[p * 4 + 1] !== b.rgba[p * 4 + 1] ||
        a.rgba[p * 4 + 2] !== b.rgba[p * 4 + 2]
      ) {
        diff++;
      }
    }
    gifPairs.push({ pair: `frame${i + 1}-vs-frame${i + 2}`, differingPixels: diff, totalPixels: pixels });
  }
  writeFileSync(
    join(evidenceDir, 'gif-playback.json'),
    JSON.stringify({ frames: gifFrames.length, pairs: gifPairs }, null, 2) + '\n',
  );

  const colorSamples = {
    light: {
      web: scanColors(readPng(webLight), EXPECTED_INK_COLORS.light, WRONG_DANGER_COLORS.light),
      android: scanColors(readPng(andLight), EXPECTED_INK_COLORS.light, WRONG_DANGER_COLORS.light),
    },
    dark: {
      web: scanColors(readPng(webDark), EXPECTED_INK_COLORS.dark, WRONG_DANGER_COLORS.dark),
      android: scanColors(readPng(andDark), EXPECTED_INK_COLORS.dark, WRONG_DANGER_COLORS.dark),
    },
  };
  writeFileSync(
    join(evidenceDir, 'color-samples.json'),
    JSON.stringify(colorSamples, null, 2) + '\n',
  );
  console.log('Generated side-by-side PNGs, gif-playback.json, and color-samples.json');
}

const [cmd, ...rest] = process.argv.slice(2);
if (cmd === 'seed' && rest[0] && rest[1]) await seed(resolve(rest[0]), resolve(rest[1]));
else if (cmd === 'capture-web' && rest[0] && rest[1])
  await captureWeb(resolve(rest[0]), resolve(rest[1]));
else if (cmd === 'trigger-live' && rest[0] && rest[1]) await triggerLive(resolve(rest[0]), rest[1]);
else if (cmd === 'report' && rest[0]) report(resolve(rest[0]));
else {
  console.error(
    '用法：\n' +
      '  node mobile/tools/board-b2-android-acceptance.mjs seed <fixture.json> <evidenceDir>\n' +
      '  npm run test:browser -- --script ../mobile/tools/board-b2-android-acceptance.mjs capture-web <fixture.json> <evidenceDir>\n' +
      '  node mobile/tools/board-b2-android-acceptance.mjs trigger-live <fixture.json> <liveText>\n' +
      '  node mobile/tools/board-b2-android-acceptance.mjs report <evidenceDir>',
  );
  process.exitCode = 1;
}
