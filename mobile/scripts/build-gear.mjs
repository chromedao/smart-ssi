// The Hub's equipment for the fitting room -> ios/SmartSSI/Chrome/Gear: Wingsuit.usdz, Bicycle.usdz, the cloth's paint,
// a picture of each, and Gear.json: how the game holds a Chrome that flies or rides.
//
//   node build-gear.mjs <hub checkout, with node_modules>
//
// A headless Chrome runs the Hub's own modules (wings.ts, way/bike.ts, way/rider.ts, hub.ts) and hands the shapes back.
import { execFileSync, spawn } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { dirname, extname, join, normalize, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const hub = resolve(process.argv[2]);
const here = dirname(fileURLToPath(import.meta.url));
const out = join(here, '../ios/SmartSSI/Chrome/Gear');
mkdirSync(out, { recursive: true });
const ts = createRequire(join(hub, 'package.json'))('typescript');
const { MeshoptSimplifier } = await import(pathToFileURL(join(hub, 'node_modules/meshoptimizer/meshopt_simplifier.js')).href);
await MeshoptSimplifier.ready;

const page = `<!doctype html><script>globalThis.process = { env: {} };</script><script type="importmap">{"imports":{"three":"/node_modules/three/build/three.module.js","three/examples/":"/node_modules/three/examples/","@/":"/","react":"/react-stub"}}</script>
<script type="module" src="/gear-page.mjs"></script>`;

/** Fewer triangles where the eye cannot tell; metres of error allowed. */
function thin(m) {
  if (!m.thin) return m;
  const points = new Float32Array(m.points), index = new Uint32Array(m.index);
  // The normals count: a smooth tube must stay one.
  const [kept] = MeshoptSimplifier.simplifyWithAttributes(index, points, 3, new Float32Array(m.normals), 3, [0.12, 0.12, 0.12], null, 0, m.thin / MeshoptSimplifier.getScale(points, 3));
  const at = new Map(), next = { ...m, points: [], normals: [], uvs: [], index: [] };
  for (const i of kept) {
    if (!at.has(i)) {
      at.set(i, at.size);
      next.points.push(...m.points.slice(i * 3, i * 3 + 3));
      next.normals.push(...m.normals.slice(i * 3, i * 3 + 3));
      next.uvs.push(...m.uvs.slice(i * 2, i * 2 + 2));
    }
    next.index.push(at.get(i));
  }
  return next;
}

const num = (v) => { if (!Number.isFinite(v)) throw new Error('a number is missing'); return +v.toFixed(5); };
const tuples = (flat, size) => Array.from({ length: flat.length / size }, (_, i) => `(${flat.slice(i * size, i * size + size).map(num).join(',')})`).join(',');

function usdz(name, { nodes, materials }) {
  const work = mkdtempSync(join(tmpdir(), 'gear-')), files = [];
  const shaders = Object.entries(materials).map(([id, m]) => {
    let map = '';
    if (m.picture) {
      const file = `${name}_${id}.jpg`;
      writeFileSync(join(work, file), Buffer.from(m.picture.split(',')[1], 'base64'));
      files.push(file);
      map = `
            def Shader "St" { uniform token info:id = "UsdPrimvarReader_float2"
                string inputs:varname = "st"
                float2 outputs:result }
            def Shader "Map" { uniform token info:id = "UsdUVTexture"
                asset inputs:file = @${file}@
                float2 inputs:st.connect = </${name}/Paint/${id}/St.outputs:result>
                token inputs:wrapS = "repeat"
                token inputs:wrapT = "repeat"
                float4 inputs:scale = (${[...m.color, 1].map(num).join(',')})
                float3 outputs:rgb }`;
    }
    return `        def Material "${id}"
        {
            token outputs:surface.connect = </${name}/Paint/${id}/S.outputs:surface>${map}
            def Shader "S" { uniform token info:id = "UsdPreviewSurface"
                color3f inputs:diffuseColor${m.picture ? `.connect = </${name}/Paint/${id}/Map.outputs:rgb>` : ` = (${m.color.map(num).join(',')})`}
                color3f inputs:emissiveColor = (${m.glow.map(num).join(',')})
                float inputs:metallic = ${num(m.metal)}
                float inputs:roughness = ${num(m.rough)}
                float inputs:opacity = ${num(m.alpha)}
                token outputs:surface }
        }`;
  });
  let triangles = 0;
  const shapes = nodes.map(({ name: node, at, meshes }) => `    def Xform "${node}"
    {
        double3 xformOp:translate = (${at.map(num).join(',')})
        uniform token[] xformOpOrder = ["xformOp:translate"]
${meshes.map(thin).map((m, i) => {
    triangles += m.index.length / 3;
    if (process.argv[3] === '-v') console.log(node, m.material, m.index.length / 3);
    return `        def Mesh "${[node, i, materials[m.material].name].filter((v) => v !== '').join('_')}" (prepend apiSchemas = ["MaterialBindingAPI"])
        {
            uniform token subdivisionScheme = "none"
            uniform bool doubleSided = ${m.both ? 1 : 0}
            rel material:binding = </${name}/Paint/${m.material}>
            int[] faceVertexCounts = [${Array(m.index.length / 3).fill(3).join(',')}]
            int[] faceVertexIndices = [${m.index.join(',')}]
            point3f[] points = [${tuples(m.points, 3)}]
            normal3f[] normals = [${tuples(m.normals, 3)}] (interpolation = "vertex")
            texCoord2f[] primvars:st = [${tuples(m.uvs, 2)}] (interpolation = "vertex")
        }`;
  }).join('\n')}
    }`);
  writeFileSync(join(work, `${name}.usda`), `#usda 1.0\n(\n    defaultPrim = "${name}"\n    metersPerUnit = 1\n    upAxis = "Y"\n)\ndef Xform "${name}"\n{\n    def Scope "Paint"\n    {\n${shaders.join('\n')}\n    }\n${shapes.join('\n')}\n}\n`.replaceAll(/ \{ uniform/g, '\n            {\n                uniform').replaceAll(/(outputs:(?:result|rgb|surface)) \}/g, '$1\n            }'));
  execFileSync('usdcat', [`${name}.usda`, '-o', `${name}.usdc`], { cwd: work });
  rmSync(join(out, `${name}.usdz`), { force: true });
  execFileSync('usdzip', [join(out, `${name}.usdz`), `${name}.usdc`, ...files], { cwd: work });
  rmSync(work, { recursive: true });
  console.log(name, nodes.length, 'nodes,', nodes.reduce((n, { meshes }) => n + meshes.length, 0), 'meshes,', triangles, 'triangles');
}

const profile = mkdtempSync(join(tmpdir(), 'gear-chrome-'));
const types = { '.wasm': 'application/wasm', '.js': 'text/javascript', '.mjs': 'text/javascript' };
let browser, failed = false;
const server = createServer(async (ask, reply) => {
  const pathname = normalize(decodeURIComponent(new URL(ask.url, 'http://x').pathname));
  if (ask.method === 'POST') {
    const body = Buffer.concat(await Array.fromAsync(ask));
    reply.end();
    try {
      if (pathname.startsWith('/model/')) usdz(pathname.slice(7), JSON.parse(body));
      else if (pathname.startsWith('/file/')) writeFileSync(join(out, pathname.slice(6)), body);
      else if (pathname === '/log') console.log(String(body));
      else if (pathname === '/done') {
        if (body.length) { failed = true; console.error(`failed: ${body}`); }
        browser.once('exit', () => { rmSync(profile, { recursive: true, force: true, maxRetries: 5 }); process.exit(failed ? 1 : 0); });
        browser.kill();
      }
    } catch (error) { failed = true; console.error(error); }
    return;
  }
  const send = (type, body) => reply.setHeader('Content-Type', type).end(body);
  if (pathname === '/') return send('text/html', page);
  // The texts' hooks, never called here.
  if (pathname === '/react-stub') return send('text/javascript', ['useSyncExternalStore', 'useEffect', 'useState', 'useCallback', 'useMemo', 'useRef', 'useContext', 'createContext', 'Fragment', 'createElement', 'cloneElement', 'isValidElement', 'Children'].map((n) => `export const ${n} = () => {};`).join('\n') + '\nexport default {};');
  if (pathname === '/gear-page.mjs') return send('text/javascript', readFileSync(join(here, 'gear-page.mjs')));
  const file = pathname.startsWith('/draco/') ? join(hub, 'node_modules/three/examples/jsm/libs/draco/gltf', pathname.slice(7)) : join(hub, pathname.startsWith('/hub/') ? 'public' : '', pathname);
  const module = [`${file}.ts`, `${file}.tsx`, join(file, 'index.ts')].find((f) => !extname(file) && existsSync(f));
  if (module) return send('text/javascript', ts.transpileModule(readFileSync(module, 'utf8'), { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ESNext, jsx: ts.JsxEmit.ReactJSX } }).outputText);
  if (!existsSync(file)) { if (!/favicon/.test(file)) console.error('missing', pathname); return reply.writeHead(404).end(); }
  if (extname(file) === '.json') return send('text/javascript', `export default ${readFileSync(file, 'utf8')}`);
  return send(types[extname(file)] ?? 'application/octet-stream', readFileSync(file));
}).listen(0, '127.0.0.1', () => {
  browser = spawn('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', ['--headless=new', '--use-angle=metal', '--enable-gpu', '--no-first-run', `--user-data-dir=${profile}`, `http://127.0.0.1:${server.address().port}/`], { stdio: 'ignore' });
});
setTimeout(() => { console.error('too slow'); browser?.kill(); process.exit(1); }, 110_000).unref();
