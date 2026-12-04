import { execFileSync } from 'node:child_process';
import { mkdir, writeFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const source = execFileSync('git', ['show', '3d5a2e4:app/src/emoji-data.js'], { cwd: root, encoding: 'utf8' });
const { EMOJI_GROUPS, EMOJI_ZH } = await import(`data:text/javascript;base64,${Buffer.from(source).toString('base64')}`);
const destination = resolve(root, 'mobile/ios/Journey/Assets.xcassets/BoardEmoji.dataset');
await mkdir(destination, { recursive: true });
await writeFile(resolve(destination, 'emoji.json'), `${JSON.stringify({ groups: EMOJI_GROUPS, keywords: EMOJI_ZH, keywordOrder: Object.keys(EMOJI_ZH) }, null, 2)}\n`);
await writeFile(resolve(destination, 'Contents.json'), `${JSON.stringify({ data: [{ idiom: 'universal', filename: 'emoji.json' }], info: { author: 'xcode', version: 1 } }, null, 2)}\n`);
console.log(`Converted ${EMOJI_GROUPS.length} emoji groups from web 3d5a2e4`);
