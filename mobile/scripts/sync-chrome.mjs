#!/usr/bin/env node
/**
 * Pull the Chrome and what it wears from chromedao/chrome-avatar, the single source the game and the
 * site share, and convert them for RealityKit and for Android (which takes the avatar as it is). Only what changed is converted: mobile/chrome-avatar.json
 * pins the version and remembers the checksum each file was made from.
 *
 *   node mobile/scripts/sync-chrome.mjs                      # the pinned version
 *   node mobile/scripts/sync-chrome.mjs 5.1.0                # a newer one
 *   node mobile/scripts/sync-chrome.mjs 5.1.0 --from <dist>  # a local build, to try it before its release
 *
 * Needs Blender (BLENDER=<path>) and the GitHub CLI signed in with access to the repo. The colours of a
 * Chrome's accessories come from the game (/api/companion/me), which reads the same catalogue.
 */
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

const mobile = resolve(import.meta.dirname, '..');
const pinPath = join(mobile, 'chrome-avatar.json');
const pin = JSON.parse(readFileSync(pinPath, 'utf8'));
const chrome = join(mobile, 'ios/SmartSSI/Chrome');
const blender = process.env.BLENDER || '/Applications/Blender.app/Contents/MacOS/Blender';
const AVATAR = 'chrome-avatar.glb';
const TRAITS = 'chrome-traits.tar.gz';

const args = process.argv.slice(2);
const at = args.indexOf('--from');
const local = at >= 0 ? resolve(args.splice(at, 2)[1]) : null;
if (args[0]) pin.version = args[0].replace(/^v/, '');

const sha = (path) => createHash('sha256').update(readFileSync(path)).digest('hex');
const convert = (script, ...rest) => {
  // Blender ends well even when the script fails.
  const said = execFileSync(blender, ['-b', '--factory-startup', '--python-exit-code', '1', '-P', join(mobile, 'scripts', script), '--', ...rest], { encoding: 'utf8', maxBuffer: 1 << 26 });
  for (const line of said.split('\n')) if (/^(TRAIT|PALETTE|SEAMS)/.test(line)) console.log(line);
};

const tmp = mkdtempSync(join(tmpdir(), 'chrome-avatar-'));
try {
  const names = ['manifest.json', AVATAR, TRAITS];
  if (local) for (const name of names) copyFileSync(join(local, name), join(tmp, name));
  else execFileSync('gh', ['release', 'download', `v${pin.version}`, '-R', 'chromedao/chrome-avatar', '-D', tmp, ...names.flatMap((name) => ['-p', name])], { stdio: 'inherit' });
  const manifest = JSON.parse(readFileSync(join(tmp, 'manifest.json'), 'utf8'));
  if (manifest.version !== pin.version) throw new Error(`the build is v${manifest.version}, not v${pin.version}`);
  for (const name of [AVATAR, TRAITS]) if (sha(join(tmp, name)) !== manifest.files[name]?.sha256) throw new Error(`${name}: checksum mismatch`);

  const traits = join(tmp, 'traits');
  mkdirSync(traits);
  execFileSync('tar', ['-xzf', join(tmp, TRAITS), '-C', traits]);
  const sources = { [AVATAR]: sha(join(tmp, AVATAR)) };
  const ids = readdirSync(traits).filter((name) => name.endsWith('.glb')).map((name) => name.slice(0, -4)).sort();
  for (const id of ids) sources[id] = sha(join(traits, `${id}.glb`));

  // Android's Filament reads the game's own file.
  copyFileSync(join(tmp, AVATAR), join(mobile, 'android/app/src/main/assets/Chrome.glb'));
  if (pin.sources[AVATAR] !== sources[AVATAR]) {
    convert('build-chrome-usdz.py', join(tmp, AVATAR), join(chrome, 'Chrome.usdz'));
    convert('build-android-skin.py', join(tmp, AVATAR), join(mobile, 'android/app/src/main/assets/Bare.png'));
  }
  const changed = ids.filter((id) => pin.sources[id] !== sources[id] || !existsSync(join(chrome, 'Traits', `${id}.usdz`)));
  if (changed.length) convert('build-traits-usdz.py', traits, join(chrome, 'Traits'), ...changed);
  for (const file of readdirSync(join(chrome, 'Traits'))) {
    if (file.endsWith('.usdz') && !ids.includes(file.slice(0, -5))) rmSync(join(chrome, 'Traits', file));
  }
  // The same accessories for Android: a model keeps its pictures beside it.
  const android = join(mobile, 'android/app/src/main/assets/traits');
  const stale = ids.filter((id) => pin.sources[id] !== sources[id] || !existsSync(join(android, `${id}.shape`)));
  if (stale.length) convert('build-android-shapes.py', 'traits', traits, android, ...stale);
  for (const file of readdirSync(android)) {
    const id = file.match(/^(.+?)(\.shape|-\d+\.webp)$/)?.[1];
    if (id && !ids.includes(id)) rmSync(join(android, file));
  }
  pin.sources = sources;
  writeFileSync(pinPath, `${JSON.stringify(pin, null, 2)}\n`);
  console.log(`chrome-avatar v${pin.version}: ${changed.length} accessories converted, ${ids.length - changed.length} unchanged`);
} finally {
  rmSync(tmp, { recursive: true, force: true });
}
