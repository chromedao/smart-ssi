#!/usr/bin/env node
/**
 * The Ring for the app -> ios/SmartSSI/Ring/Ring.usdz, RingLogo.png, RingLogoNormal.png and RingWake.m4a.
 *
 *   node mobile/scripts/build-ring-usdz.mjs <checkout of the Hub>
 *
 * The shape is the Hub's (lib/ring/shape.ts), stood upright with its empty slot, where the logo is sunk, in front.
 * Outer radius 1. Materials are made in the app (Chrome/RingStage.swift).
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const hub = resolve(process.argv[2]);
const { RING_PART, RING_SHAPE, ringArrays, ringRadius } = await import(join(hub, 'lib/ring/shape.ts'));
const sharp = createRequire(join(hub, 'package.json'))('sharp');
const out = join(dirname(fileURLToPath(import.meta.url)), '../ios/SmartSSI/Ring');
mkdirSync(out, { recursive: true });

const front = -Math.PI / 2 - ((RING_SHAPE.clips.empty + 0.5) / RING_SHAPE.clips.slots) * Math.PI * 2;
/** Turned so the empty slot is in front, then the axis goes from z to y. */
const stand = (x, y, z) => {
  const c = Math.cos(front), s = Math.sin(front);
  return [x * c - y * s, z, -(x * s + y * c)];
};

const ring = ringArrays({ around: 256, outside: 72, lip: 10, strap: 18 });
const parts = Object.entries(RING_PART).map(([name, part]) => {
  const mesh = { name: { glass: 'Body', wall: 'Wall', metal: 'Clips' }[name], points: [], normals: [], uvs: [], index: [] };
  const at = new Map();
  const use = (i) => {
    if (!at.has(i)) {
      at.set(i, mesh.points.length);
      mesh.points.push(stand(...ring.position.subarray(i * 3, i * 3 + 3)));
      mesh.normals.push(stand(...ring.normal.subarray(i * 3, i * 3 + 3)));
      mesh.uvs.push([0, 0]);
    }
    return at.get(i);
  };
  for (let t = 0; t < ring.index.length; t += 3) {
    const corners = [...ring.index.subarray(t, t + 3)];
    // Where the wall meets the outside, the triangle goes with the outside.
    if (Math.min(...corners.map((i) => ring.data[i * 3])) === part) mesh.index.push(...corners.map(use));
  }
  return mesh;
});

/** A piece of the outside, lifted a hair: `wide` and `tall` are half sizes. */
function patch(name, wide, tall, across, up, lift) {
  const mesh = { name, points: [], normals: [], uvs: [], index: [] };
  for (let j = 0; j <= up; j += 1) {
    for (let i = 0; i <= across; i += 1) {
      const z = ((2 * j) / up - 1) * tall, a = ((2 * i) / across - 1) * wide - Math.PI / 2;
      const r = ringRadius(z) + lift, slope = (ringRadius(z + 1e-3) - ringRadius(z - 1e-3)) / 2e-3, l = Math.hypot(1, slope);
      mesh.points.push([r * Math.cos(a), z, -r * Math.sin(a)]);
      mesh.normals.push([Math.cos(a) / l, -slope / l, -Math.sin(a) / l]);
      mesh.uvs.push([i / across, j / up]);
    }
  }
  const row = across + 1;
  for (let j = 0; j < up; j += 1) for (let i = 0; i < across; i += 1) {
    const k = j * row + i;
    mesh.index.push(k, k + 1, k + row, k + 1, k + row + 1, k + row);
  }
  return mesh;
}
const LOGO = 0.165;
parts.push(patch('Logo', LOGO, LOGO, 24, 24, 0.0032), patch('Light', Math.PI, 0.0075, 256, 4, 0.0016));

/** Where the code is engraved on the wall inside: it reads from within, twelve times round (lib/ring/code.ts). */
{
  const mesh = { name: 'Code', points: [], normals: [], uvs: [], index: [] }, around = 192, half = RING_SHAPE.half;
  for (let j = 0; j <= 1; j += 1) for (let i = 0; i <= around; i += 1) {
    const a = (-i / around) * Math.PI * 2, r = RING_SHAPE.hole - 0.0012;
    mesh.points.push([r * Math.cos(a), (j * 1.48 - 0.76) * half, -r * Math.sin(a)]);
    mesh.normals.push([-Math.cos(a), 0, Math.sin(a)]);
    mesh.uvs.push([(i / around) * 12, j]);
  }
  for (let i = 0; i < around; i += 1) mesh.index.push(i, i + 1, i + around + 1, i + 1, i + around + 2, i + around + 1);
  parts.push(mesh);
}

const n = (v) => +v.toFixed(5);
const tuples = (list) => list.map((p) => `(${p.map(n).join(',')})`).join(',');
const usda = `#usda 1.0
(
    defaultPrim = "Ring"
    metersPerUnit = 1
    upAxis = "Y"
)
def Xform "Ring"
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
const work = mkdtempSync(join(tmpdir(), 'ring-'));
writeFileSync(join(work, 'Ring.usda'), usda);
execFileSync('usdcat', [join(work, 'Ring.usda'), '-o', join(work, 'Ring.usdc')]);
execFileSync('rm', ['-f', join(out, 'Ring.usdz')]);
execFileSync('usdzip', [join(out, 'Ring.usdz'), 'Ring.usdc'], { cwd: work });

// The logo: where it is, and the slope of its edge.
const SIZE = 768, MARGIN = 40;
const svg = readFileSync(join(hub, 'assets/brand/chrome-logo.svg'));
const mask = await sharp(svg, { density: 600 }).resize(SIZE - 2 * MARGIN, SIZE - 2 * MARGIN, { fit: 'contain', background: { r: 0, g: 0, b: 0, alpha: 0 } })
  .extend({ top: MARGIN, bottom: MARGIN, left: MARGIN, right: MARGIN, background: { r: 0, g: 0, b: 0, alpha: 0 } }).ensureAlpha().extractChannel(3).raw().toBuffer();
const soft = await sharp(mask, { raw: { width: SIZE, height: SIZE, channels: 1 } }).blur(4).extractChannel(0).raw().toBuffer();
const color = Buffer.alloc(SIZE * SIZE * 4), normal = Buffer.alloc(SIZE * SIZE * 3);
const h = (x, y) => -soft[Math.min(SIZE - 1, Math.max(0, y)) * SIZE + Math.min(SIZE - 1, Math.max(0, x))] / 255;
for (let y = 0; y < SIZE; y += 1) for (let x = 0; x < SIZE; x += 1) {
  const i = y * SIZE + x;
  color.set([255, 255, 255, mask[i]], i * 4);
  const dx = (h(x + 2, y) - h(x - 2, y)) * -3.2, dy = (h(x, y + 2) - h(x, y - 2)) * 3.2, l = Math.hypot(dx, dy, 1);
  normal.set([dx / l, dy / l, 1 / l].map((v) => Math.round((v * 0.5 + 0.5) * 255)), i * 3);
}
await sharp(color, { raw: { width: SIZE, height: SIZE, channels: 4 } }).png().toFile(join(out, 'RingLogo.png'));
await sharp(normal, { raw: { width: SIZE, height: SIZE, channels: 3 } }).png().toFile(join(out, 'RingLogoNormal.png'));

// Waking: glass struck softly, three notes that open one after the other.
const note = (f, at, gain) => [[1, 1, 2.2], [2.01, 0.32, 3.6], [3.98, 0.12, 6]]
  .map(([k, g, fall]) => `${gain * g}*gte(t,${at})*sin(2*PI*${f * k}*(t-${at}))*exp(-${fall}*(t-${at}))*(1-exp(-90*(t-${at})))`).join('+');
execFileSync('ffmpeg', ['-loglevel', 'error', '-y', '-f', 'lavfi', '-i', `aevalsrc='${[note(440, 0, 0.2), note(659.26, 0.11, 0.18), note(987.77, 0.24, 0.16)].join('+')}':s=48000:d=2.4`,
  '-af', 'aecho=0.8:0.6:43|71|113:0.28|0.2|0.13,afade=t=out:st=1.7:d=0.7', '-c:a', 'aac', '-b:a', '128k', join(out, 'RingWake.m4a')]);
console.log(parts.map((m) => `${m.name} ${m.index.length / 3}`).join(', '), 'triangles');
