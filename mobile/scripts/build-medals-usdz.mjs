#!/usr/bin/env node
/**
 * The medals of My Skills -> ios/SmartSSI/Skills/Medals.usdz.
 *
 *   node mobile/scripts/build-medals-usdz.mjs <checkout of the Hub, with node_modules>
 *
 * One rim, bent like the Ring's body and held by the same clips, and a symbol for each skill. The face looks at +z;
 * the outer radius is 1. Materials are made in the app (Skills/MedalStage.swift).
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const hub = resolve(process.argv[2]);
const three = (file) => import(pathToFileURL(join(hub, 'node_modules/three', file)).href);
const THREE = await three('build/three.module.js');
const { toCreasedNormals, mergeVertices } = await three('examples/jsm/utils/BufferGeometryUtils.js');
const out = join(dirname(fileURLToPath(import.meta.url)), '../ios/SmartSSI/Skills');
mkdirSync(out, { recursive: true });

const mesh = (name) => ({ name, points: [], normals: [], uvs: [], index: [] });

// ---- the body
/** A closed superellipse turned round z, from one angle over a sweep; its ends are shut unless it goes all the way. */
function rim(m, { mid, wide, deep, power, around, across, from = 0, sweep = Math.PI * 2 }) {
  const section = (t, k = 1) => {
    const c = Math.cos(t), s = Math.sin(t), p = 2 / power;
    return [mid + wide * Math.sign(c) * Math.abs(c) ** p * k, deep * Math.sign(s) * Math.abs(s) ** p * k];
  };
  // Points evenly spread along the outline: by angle alone they would crowd in the corners.
  const fine = Array.from({ length: 2001 }, (_, i) => section((i / 2000) * Math.PI * 2)), run = [0];
  for (let i = 1; i <= 2000; i += 1) run.push(run[i - 1] + Math.hypot(fine[i][0] - fine[i - 1][0], fine[i][1] - fine[i - 1][1]));
  const spread = Array.from({ length: across + 1 }, (_, j) => fine[Math.min(2000, run.findIndex((v) => v >= (j / across) * run[2000] - 1e-9))]);
  const slope = spread.map(([r, z]) => {
    const x = (r - mid) / wide, y = z / deep, n = [Math.sign(x) * Math.abs(x) ** (power - 1) / wide, Math.sign(y) * Math.abs(y) ** (power - 1) / deep], l = Math.hypot(...n);
    return n.map((v) => v / l);
  });
  const first = m.points.length, row = across + 1;
  for (let i = 0; i <= around; i += 1) {
    const a = from + (i / around) * sweep, c = Math.cos(a), s = Math.sin(a);
    spread.forEach(([r, z], j) => {
      m.points.push([r * c, r * s, z]);
      m.normals.push([slope[j][0] * c, slope[j][0] * s, slope[j][1]]);
      m.uvs.push([i / around, j / across]);
    });
  }
  for (let i = 0; i < around; i += 1) for (let j = 0; j < across; j += 1) {
    const k = first + i * row + j;
    m.index.push(k, k + row, k + 1, k + 1, k + row, k + row + 1);
  }
  if (sweep >= Math.PI * 2) return;
  for (const end of [0, 1]) {
    const a = from + end * sweep, c = Math.cos(a), s = Math.sin(a), way = end ? 1 : -1, start = m.points.length;
    for (const [r, z] of [[mid, 0], ...spread]) {
      m.points.push([r * c, r * s, z]);
      m.normals.push([-s * way, c * way, 0]);
      m.uvs.push([0, 0]);
    }
    for (let j = 1; j <= across; j += 1) m.index.push(start, start + (end ? j + 1 : j), start + (end ? j : j + 1));
  }
}

/** A flat round plate that looks at the viewer; `span` is how many times its picture goes across, [u, v]. */
function plate(name, radius, z, span = [1, 1]) {
  const m = mesh(name), around = 96;
  for (let i = -1; i < around; i += 1) {
    const a = (i / around) * Math.PI * 2, x = i < 0 ? 0 : Math.cos(a), y = i < 0 ? 0 : Math.sin(a);
    m.points.push([x * radius, y * radius, z]);
    m.normals.push([0, 0, 1]);
    m.uvs.push([(x / 2 + 0.5) * span[0], (y / 2 + 0.5) * span[1]]);
  }
  for (let i = 0; i < around; i += 1) m.index.push(0, i + 1, ((i + 1) % around) + 1);
  return m;
}

const body = mesh('Rim'), clips = mesh('Clips'), line = mesh('Line'), dish = mesh('Dish');
rim(body, { mid: 0.875, wide: 0.125, deep: 0.15, power: 2.5, around: 128, across: 44 });
for (let i = 0; i < 6; i += 1) rim(clips, { mid: 0.875, wide: 0.142, deep: 0.167, power: 3, around: 3, across: 40, from: (i / 6) * Math.PI * 2 - 0.045, sweep: 0.09 });
rim(line, { mid: 0.757, wide: 0.0085, deep: 0.0085, power: 2, around: 128, across: 8 });
line.points.forEach((p) => { p[2] += 0.05; });
rim(dish, { mid: 0.4, wide: 0.4, deep: 0.022, power: 14, around: 96, across: 16 });
dish.points.forEach((p) => { p[2] -= 0.07; });
// The code is the Ring's own sheet (Chrome/RingCode.swift), ten glyphs by fourteen: fourteen across, fourteen down.
const parts = [body, clips, line, dish, plate('Glow', 0.765, -0.0465), plate('Code', 0.76, -0.044, [1.4, 1])];

// ---- the symbols: strokes and shapes in a box from -0.5 to 0.5
const shape = (draw) => { const s = new THREE.Shape(); draw(s); return s; };
const bar = (x1, y1, x2, y2, w) => shape((s) => {
  const a = Math.atan2(y2 - y1, x2 - x1), r = w / 2;
  s.absarc(x2, y2, r, a - Math.PI / 2, a + Math.PI / 2, false);
  s.absarc(x1, y1, r, a + Math.PI / 2, a + Math.PI * 1.5, false);
});
const disc = (x, y, r) => shape((s) => s.absarc(x, y, r, 0, Math.PI * 2, false));
const hoop = (x, y, r, inside) => { const s = disc(x, y, r), h = new THREE.Path(); h.absarc(x, y, inside, 0, Math.PI * 2, true); s.holes.push(h); return s; };
const poly = (...p) => new THREE.Shape(p.map(([x, y]) => new THREE.Vector2(x, y)));
/** One outline for a bent stroke, mitred. */
const bent = (points, w) => {
  const left = [], right = [], v = points.map(([x, y]) => new THREE.Vector2(x, y));
  v.forEach((p, i) => {
    const side = (a, b) => { const d = b.clone().sub(a).normalize(); return new THREE.Vector2(-d.y, d.x); };
    const n1 = i ? side(v[i - 1], p) : null, n2 = i < v.length - 1 ? side(p, v[i + 1]) : null;
    const n = n1 && n2 ? n1.clone().add(n2).normalize() : n1 ?? n2, k = n1 && n2 ? 1 / n.dot(n1) : 1;
    left.push(p.clone().addScaledVector(n, (w / 2) * k));
    right.push(p.clone().addScaledVector(n, (-w / 2) * k));
  });
  return new THREE.Shape([...right, ...left.reverse()]);
};
/** The Chrome logo, from the brand's own file. */
function logo() {
  const d = readFileSync(join(hub, 'assets/brand/chrome-logo.svg'), 'utf8').match(/<path[^>]*\sd="([^"]+)"/)[1];
  const tokens = d.match(/[a-z]|-?(?:\d*\.\d+|\d+)(?:e-?\d+)?/gi), rings = [];
  let at = [0, 0], start = [0, 0], bend = null, way = '', i = 0;
  const num = () => Number(tokens[i++]);
  while (i < tokens.length) {
    if (/[a-z]/i.test(tokens[i])) way = tokens[i++];
    const small = way === way.toLowerCase(), pair = () => { const x = num(), y = num(); return small ? [at[0] + x, at[1] + y] : [x, y]; };
    const to = (p) => { rings.at(-1).push(p); at = p; };
    const curve = (a, b, c) => {
      const o = at;
      for (let k = 1; k <= 20; k += 1) { const t = k / 20, q = 1 - t; to([0, 1].map((e) => q ** 3 * o[e] + 3 * q * q * t * a[e] + 3 * q * t * t * b[e] + t ** 3 * c[e])); }
      bend = b;
    };
    switch (way.toLowerCase()) {
      case 'm': at = pair(); start = at; rings.push([at]); way = small ? 'l' : 'L'; bend = null; break;
      case 'l': to(pair()); bend = null; break;
      case 'h': { const x = num(); to([small ? at[0] + x : x, at[1]]); bend = null; break; }
      case 'v': { const y = num(); to([at[0], small ? at[1] + y : y]); bend = null; break; }
      case 'c': { const a = pair(), b = pair(), c = pair(); curve(a, b, c); break; }
      case 's': { const a = bend ? [2 * at[0] - bend[0], 2 * at[1] - bend[1]] : at, b = pair(), c = pair(); curve(a, b, c); break; }
      case 'z': at = start; bend = null; break;
      default: throw new Error(`logo: ${way} is not read`);
    }
  }
  const all = rings.flat(), low = [0, 1].map((e) => Math.min(...all.map((p) => p[e]))), high = [0, 1].map((e) => Math.max(...all.map((p) => p[e])));
  const k = 0.98 / Math.max(high[0] - low[0], high[1] - low[1]);
  const loops = rings.map((r) => r.map(([x, y]) => new THREE.Vector2((x - (low[0] + high[0]) / 2) * k, -(y - (low[1] + high[1]) / 2) * k)))
    .map((r) => r.filter((p, j) => p.distanceTo(r[(j + 1) % r.length]) > 1e-5)).sort((a, b) => Math.abs(THREE.ShapeUtils.area(b)) - Math.abs(THREE.ShapeUtils.area(a)));
  const s = new THREE.Shape(loops[0]);
  s.holes = loops.slice(1).map((r) => new THREE.Path(r));
  return [s];
}
const pawn = () => {
  const half = [[0, 0.46], [0.09, 0.44], [0.15, 0.38], [0.172, 0.3], [0.15, 0.23], [0.11, 0.18], [0.2, 0.15], [0.2, 0.09], [0.1, 0.07], [0.115, -0.08], [0.16, -0.2], [0.24, -0.28], [0.3, -0.32], [0.3, -0.44], [0, -0.44]];
  return poly(...half.map(([x, y]) => [-x, y]), ...half.slice(1, -1).reverse());
};
const symbols = {
  developer: [bent([[-0.24, 0.24], [-0.48, 0], [-0.24, -0.24]], 0.105), bar(-0.075, -0.3, 0.075, 0.3, 0.1), bent([[0.24, -0.24], [0.48, 0], [0.24, 0.24]], 0.105)],
  listener: [[-0.4, 0.13], [-0.2, 0.31], [0, 0.2], [0.2, 0.4], [0.4, 0.16]].map(([x, h]) => bar(x, -h, x, h, 0.105)),
  passport: [disc(0, 0.21, 0.19), shape((s) => s.absarc(0, -0.42, 0.37, 0, Math.PI, false))],
  dao: logo(),
  athlete: [poly([0.12, 0.5], [-0.3, -0.06], [-0.03, -0.06], [-0.12, -0.5], [0.3, 0.1], [0.03, 0.1])],
  gamer: [poly([-0.42, 0.1], [-0.42, -0.1], [-0.28, -0.1], [-0.28, -0.24], [-0.08, -0.24], [-0.08, -0.1], [0.06, -0.1], [0.06, 0.1], [-0.08, 0.1], [-0.08, 0.24], [-0.28, 0.24], [-0.28, 0.1]), disc(0.24, -0.12, 0.1), disc(0.42, 0.1, 0.1)],
  chess: [pawn()],
  // From above, arms and legs open, the cloth stretched between them.
  wingsuit: [disc(0, 0.37, 0.1), poly([0, 0.245], [0.13, 0.235], [0.5, 0.06], [0.47, -0.02], [0.17, -0.1], [0.24, -0.44], [0.14, -0.46], [0, -0.3], [-0.14, -0.46], [-0.24, -0.44], [-0.17, -0.1], [-0.47, -0.02], [-0.5, 0.06], [-0.13, 0.235])],
  bicycle: [hoop(-0.29, -0.14, 0.205, 0.145), hoop(0.29, -0.14, 0.205, 0.145), bent([[-0.29, -0.14], [-0.02, -0.14], [0.2, 0.12], [-0.12, 0.12], [-0.29, -0.14]], 0.05),
    bar(-0.02, -0.14, -0.15, 0.22, 0.05), bar(-0.23, 0.23, -0.07, 0.23, 0.055), bent([[0.29, -0.14], [0.18, 0.27], [0.32, 0.29]], 0.05)],
  freefall: [hoop(0, 0, 0.46, 0.37), bent([[-0.19, 0.03], [0, -0.17], [0.19, 0.03]], 0.09), bar(0, -0.08, 0, 0.21, 0.09)],
};

/** A symbol cut in thick metal, its edges rounded. */
function cut(name, shapes, size, depth, turn) {
  const g = new THREE.ExtrudeGeometry(shapes, { depth: depth / size, bevelEnabled: true, bevelThickness: 0.035 / size, bevelSize: 0.02 / size, bevelOffset: -0.012 / size, bevelSegments: 4, curveSegments: 20 });
  g.scale(size, size, size);
  turn(g);
  g.deleteAttribute('uv');
  const smooth = mergeVertices(toCreasedNormals(g, 0.6), 1e-5), m = mesh(name), p = smooth.attributes.position, n = smooth.attributes.normal;
  for (let i = 0; i < p.count; i += 1) {
    m.points.push([p.getX(i), p.getY(i), p.getZ(i)]);
    m.normals.push([n.getX(i), n.getY(i), n.getZ(i)]);
    m.uvs.push([0, 0]);
  }
  m.index = [...smooth.index.array];
  return m;
}
for (const [name, shapes] of Object.entries(symbols)) parts.push(cut(`Skill_${name}`, shapes, 1.04, 0.06, (g) => g.translate(0, 0, 0.02)));
parts.push(cut('Back', symbols.dao, 0.62, 0.012, (g) => g.rotateY(Math.PI).translate(0, 0, -0.1)));

// Every face must look the way its normals do: the app draws only that side.
for (const m of parts) {
  let wrong = 0;
  for (let t = 0; t < m.index.length; t += 3) {
    const [a, b, c] = m.index.slice(t, t + 3).map((i) => new THREE.Vector3(...m.points[i])), face = b.sub(a).cross(c.sub(a));
    if (face.length() > 1e-9 && face.dot(new THREE.Vector3(...m.normals[m.index[t]])) < 0) wrong += 1;
  }
  if (wrong) throw new Error(`${m.name}: ${wrong} of ${m.index.length / 3} triangles face the wrong way`);
  if (m.points.flat().concat(m.normals.flat()).some((v) => !Number.isFinite(v))) throw new Error(`${m.name}: a number is missing`);
}

const n = (v) => +v.toFixed(5);
const tuples = (list) => list.map((p) => `(${p.map(n).join(',')})`).join(',');
const usda = `#usda 1.0
(
    defaultPrim = "Medals"
    metersPerUnit = 1
    upAxis = "Y"
)
def Xform "Medals"
{
${parts.map((m) => `    def Mesh "${m.name}"
    {
        uniform token subdivisionScheme = "none"
        int[] faceVertexCounts = [${Array(m.index.length / 3).fill(3).join(',')}]
        int[] faceVertexIndices = [${m.index.join(',')}]
        point3f[] points = [${tuples(m.points)}]
        normal3f[] normals = [${tuples(m.normals)}] (interpolation = "vertex")
        texCoord2f[] primvars:st = [${tuples(m.uvs)}] (interpolation = "vertex")
    }`).join('\n')}
}
`;
const work = mkdtempSync(join(tmpdir(), 'medals-'));
writeFileSync(join(work, 'Medals.usda'), usda);
execFileSync('usdcat', [join(work, 'Medals.usda'), '-o', join(work, 'Medals.usdc')]);
execFileSync('rm', ['-f', join(out, 'Medals.usdz')]);
execFileSync('usdzip', [join(out, 'Medals.usdz'), 'Medals.usdc'], { cwd: work });
console.log(parts.map((m) => `${m.name} ${m.index.length / 3}`).join(', '), 'triangles');
