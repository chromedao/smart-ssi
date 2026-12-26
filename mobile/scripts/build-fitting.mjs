// The fitting room of My Chrome: what can be tried on (Traits/fitting.json, from the Hub's lib/head-traits.ts) and a
// small picture of each accessory in each of its colours (Traits/Pictures/<id>-<rrggbb>.webp), rendered by a headless Chrome from the Hub's own models.
//
//   node build-fitting.mjs <hub checkout, with node_modules>
import { spawn } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { dirname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';

const hub = process.argv[2];
const out = join(dirname(fileURLToPath(import.meta.url)), '../ios/SmartSSI/Chrome/Traits');
const source = readFileSync(join(hub, 'lib/head-traits.ts'), 'utf8');
const literal = (from, to) => source.slice(source.indexOf(from) + from.length, source.indexOf(to, source.indexOf(from)));
const traits = new Function(`return ${literal('HEAD_TRAITS: Record<string, Family> = ', ';\n')}`)();
const under = Object.fromEntries([['HATS', 'under-hat'], ['HORNS', 'under-horns']]
  .flatMap(([set, hair]) => new Function(`return ${literal(`const ${set} = new Set(`, ');')}`)().map((model) => [model, hair])));

// The metadata has slips, and the art decides: the names a player reads say what they see.
const spelled = {
  'Football Hemlet': 'Football Helmet', 'Pearl Zip Mouth': 'Pearl Straw', 'Farmer': 'Farmer Hat', 'Farmer Aqua': 'Farmer Hat Aqua',
  'Bohemian Waves Pearl': 'Messed Hair Pearl',
};
/** Same cap as the Chrome Cap: every cap wears the Chrome mark. */
const left = new Set(['Ternoa Cap']);
const list = Object.entries(traits).map(([model, { slot, variants }]) => ({
  model, slot: slot === 'face' ? 'face' : 'head', under: under[model],
  colors: Object.entries(variants).filter(([name]) => !left.has(name)).map(([name, tint]) => ({ name: spelled[name] ?? name, tint })),
}));
// Hair first, then what is worn over it.
const hair = ['afro', 'curls', 'dreadlocks', 'messed-hair', 'hair-up', 'hair-band', 'bun', 'mohawk', 'floral-crown'];
const rank = ({ model }) => (hair.includes(model) ? hair.indexOf(model) : hair.length);
list.sort((a, b) => rank(a) - rank(b));
writeFileSync(join(out, 'fitting.json'), `${JSON.stringify(list, null, 1)}\n`);

const page = `<!doctype html><script type="importmap">{"imports":{"three":"/node_modules/three/build/three.module.js"}}</script><script type="module">
import * as THREE from 'three';
import { GLTFLoader } from '/node_modules/three/examples/jsm/loaders/GLTFLoader.js';
import { DRACOLoader } from '/node_modules/three/examples/jsm/loaders/DRACOLoader.js';
import { RoomEnvironment } from '/node_modules/three/examples/jsm/environments/RoomEnvironment.js';
const side = 192, renderer = new THREE.WebGLRenderer({ alpha: true, antialias: true, preserveDrawingBuffer: true });
renderer.setSize(side * 2, side * 2); renderer.toneMapping = THREE.NeutralToneMapping; renderer.setClearColor(0, 0);
const small = Object.assign(document.createElement('canvas'), { width: side, height: side }), pen = small.getContext('2d');
pen.imageSmoothingQuality = 'high';
const scene = new THREE.Scene(); scene.environment = new THREE.PMREMGenerator(renderer).fromScene(new RoomEnvironment(), 0.03).texture; scene.environmentIntensity = 0.75;
for (const [c, i, at] of [['#fff', 2.4, [1.6, 2.2, 3]], ['#7dffa0', 1.6, [-3, 1, -2]], ['#9ed8ff', 1.4, [3, 1.5, -2]]]) { const l = new THREE.DirectionalLight(c, i); l.position.set(...at); scene.add(l); }
const loader = new GLTFLoader().setDRACOLoader(new DRACOLoader().setDecoderPath('/node_modules/three/examples/jsm/libs/draco/gltf/'));
try {
  for (const { model, colors } of ${JSON.stringify(list)}) {
    const { scene: worn } = await loader.loadAsync('/public/hub/traits/' + model + '.glb');
    const paint = (tint) => worn.traverse((o) => { if (!o.isMesh) return; for (const m of [o.material].flat()) { m.side = THREE.DoubleSide; if (!m.name.startsWith('Tint')) continue; m.color.set(tint); if (m.emissive.getHex()) m.emissive.set(tint); } });
    worn.rotation.set(0.1, 0.42, 0); scene.add(worn);
    const box = new THREE.Box3().setFromObject(worn, true), size = box.getSize(new THREE.Vector3()), mid = box.getCenter(new THREE.Vector3());
    const half = Math.max(size.x, size.y) / 2 * 1.06, camera = new THREE.OrthographicCamera(-half, half, half, -half, 0.1, 20);
    camera.position.set(mid.x, mid.y, mid.z + 10);
    for (const { tint } of colors) {
      paint(tint); renderer.render(scene, camera);
      pen.clearRect(0, 0, side, side); pen.drawImage(renderer.domElement, 0, 0, side, side);
      await fetch('/made/' + model + '-' + tint.slice(1), { method: 'POST', body: await new Promise((done) => small.toBlob(done, 'image/webp', 0.88)) });
    }
    scene.remove(worn);
  }
  await fetch('/done', { method: 'POST' });
} catch (error) { await fetch('/done', { method: 'POST', body: String(error.stack ?? error) }); }
</script>`;

const pictures = join(out, 'Pictures'), profile = mkdtempSync(join(tmpdir(), 'fitting-'));
rmSync(pictures, { recursive: true, force: true });
mkdirSync(pictures, { recursive: true });
const types = { js: 'text/javascript', wasm: 'application/wasm' };
let browser;
const server = createServer(async (ask, reply) => {
  const { pathname } = new URL(ask.url, 'http://x');
  if (ask.method === 'POST') {
    const body = Buffer.concat(await Array.fromAsync(ask));
    reply.end();
    if (pathname !== '/done') return writeFileSync(join(pictures, `${pathname.split('/').pop()}.webp`), body);
    console.log(body.length ? `failed: ${body}` : `${list.length} accessories, ${list.reduce((n, { colors }) => n + colors.length, 0)} colours`);
    browser.once('exit', () => { rmSync(profile, { recursive: true, force: true, maxRetries: 5 }); process.exit(body.length ? 1 : 0); });
    return browser.kill();
  }
  if (pathname === '/') return reply.setHeader('Content-Type', 'text/html').end(page);
  try { reply.setHeader('Content-Type', types[pathname.split('.').pop()] ?? 'application/octet-stream').end(readFileSync(join(hub, normalize(pathname)))); } catch { reply.writeHead(404).end(); }
}).listen(0, '127.0.0.1', () => {
  browser = spawn('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', ['--headless=new', '--use-angle=metal', '--enable-gpu', '--no-first-run', `--user-data-dir=${profile}`, `http://127.0.0.1:${server.address().port}/`], { stdio: 'ignore' });
});
setTimeout(() => { console.error('too slow'); browser?.kill(); process.exit(1); }, 90_000).unref();
