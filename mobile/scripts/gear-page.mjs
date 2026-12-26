// Runs in the headless Chrome of build-gear.mjs, on the Hub's own modules.
import * as THREE from 'three';
import { mergeVertices } from 'three/examples/jsm/utils/BufferGeometryUtils.js';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';

const post = (path, body) => fetch(path, { method: 'POST', body });
const TAU = Math.PI * 2;

// ---- shapes
/** A paint's picture, its tint in it. */
function tinted({ map, color }) {
  const { width, height } = map.image, sheet = Object.assign(document.createElement('canvas'), { width, height }), pen = sheet.getContext('2d');
  pen.drawImage(map.image, 0, 0);
  pen.globalCompositeOperation = 'multiply';
  pen.fillStyle = `#${color.getHexString()}`;
  pen.fillRect(0, 0, width, height);
  return sheet.toDataURL('image/jpeg', 0.9);
}
/** Groups of meshes, each in its own node; `to` brings the world to the Chrome's axes. */
function collect(groups, to, thin = 0) {
  const materials = {}, ids = new Map();
  const paint = (m) => {
    if (ids.has(m)) return ids.get(m);
    const id = `P${ids.size}`;
    ids.set(m, id);
    const glow = m.emissive ? m.emissive.clone().multiplyScalar(m.emissiveIntensity) : new THREE.Color(0);
    materials[id] = { color: m.color.toArray(), glow: glow.toArray(), metal: m.metalness ?? 0, rough: m.roughness ?? 1, alpha: m.transparent ? m.opacity : 1,
      name: m.name.replace(/\W/g, ''), picture: m.map?.image?.toDataURL ? tinted(m) : undefined };
    if (materials[id].picture) materials[id].color = [1, 1, 1];
    return id;
  };
  const nodes = groups.map(({ name, pivot, roots, skip = [] }) => {
    const at = pivot ? pivot.getWorldPosition(new THREE.Vector3()).applyMatrix4(to) : new THREE.Vector3();
    const place = new THREE.Matrix4().makeTranslation(-at.x, -at.y, -at.z).multiply(to);
    const byPaint = new Map();
    const visit = (o) => {
      if (skip.includes(o) || !o.visible) return;
      if (o.isMesh && o.material.isMeshStandardMaterial) {
        const key = paint(o.material), moves = [];
        if (o.isInstancedMesh) for (let i = 0; i < o.count; i += 1) { const m = new THREE.Matrix4(); o.getMatrixAt(i, m); moves.push(o.matrixWorld.clone().multiply(m)); }
        else moves.push(o.matrixWorld);
        if (!byPaint.has(key)) byPaint.set(key, { material: key, both: false, thin, points: [], normals: [], uvs: [], index: [] });
        const into = byPaint.get(key);
        into.both ||= o.material.side === THREE.DoubleSide;
        let g = o.geometry;
        if (!g.index) g = mergeVertices(g, 1e-6);
        const { position, normal, uv } = g.attributes, repeat = o.material.map?.repeat ?? { x: 1, y: 1 }, v = new THREE.Vector3();
        for (const move of moves) {
          const m = place.clone().multiply(move), turn = new THREE.Matrix3().getNormalMatrix(m), first = into.points.length / 3;
          for (let i = 0; i < position.count; i += 1) {
            into.points.push(...v.fromBufferAttribute(position, i).applyMatrix4(m).toArray());
            into.normals.push(...v.fromBufferAttribute(normal, i).applyMatrix3(turn).normalize().toArray());
            into.uvs.push(uv ? uv.getX(i) * repeat.x : 0, uv ? uv.getY(i) * repeat.y : 0);
          }
          for (let i = 0; i < g.index.count; i += 1) into.index.push(first + g.index.getX(i));
        }
      }
      o.children.forEach(visit);
    };
    roots.forEach((o) => { o.updateWorldMatrix(true, true); visit(o); });
    return { name, at: at.toArray(), meshes: [...byPaint.values()] };
  });
  return { nodes, materials };
}

// ---- poses
const PARTS = { 'Haut du corps': 'Torso', Pelvis: 'Pelvis', Cou: 'Neck', 'Tête': 'Head', Clavicule: 'Clavicle', Epaule: 'ShoulderHelp', Bras: 'Arm', Coude: 'ElbowHelp', 'Avant-bras haut': 'ForearmUpper', 'Avant-bras milieu': 'ForearmMid',
  'Avant-bras': 'Forearm', Main: 'Hand', Cuisse: 'Thigh', Genou: 'KneeHelp', Tibia: 'Shin', Pied: 'Foot' };
const plain = (name) => {
  const flat = name.replace(/_/g, ' ').normalize('NFC'), side = /^(Droite |Gauche)(.+)$/.exec(flat);
  const digit = /^(Thumb|Index|Middle|Ring|Little)([LR])(0\d)$/.exec(flat);
  if (digit) return digit.slice(1).join('_');
  if (side) return PARTS[side[2].trim()] && PARTS[side[2].trim()] + (side[1] === 'Gauche' ? '_L' : '_R');
  return PARTS[flat.trim()];
};
/** Each joint's turn from the rest pose, seen from its parent, in the Chrome's axes; and where the hips are. */
function poseOf(space, skeleton) {
  space.updateWorldMatrix(true, true);
  const inside = space.matrixWorld.clone().invert(), turns = new Map(), pose = {};
  skeleton.bones.forEach((bone, i) => {
    const move = inside.clone().multiply(bone.matrixWorld).multiply(skeleton.boneInverses[i]);
    turns.set(bone, new THREE.Quaternion().setFromRotationMatrix(move));
  });
  let hips;
  for (const bone of skeleton.bones) {
    const name = plain(bone.name);
    if (!name) continue;
    if (name === 'Pelvis') hips = bone.getWorldPosition(new THREE.Vector3()).applyMatrix4(inside).toArray();
    const q = (turns.get(bone.parent) ?? new THREE.Quaternion()).clone().invert().multiply(turns.get(bone));
    if (q.w < 0) q.set(-q.x, -q.y, -q.z, -q.w);
    pose[name] = q.toArray().map((v) => +v.toFixed(4));
  }
  return { hips: hips.map((v) => +v.toFixed(4)), turns: pose };
}
const skeletonOf = (o) => { let found; o.traverse((x) => { if (!found && x.isSkinnedMesh && x.skeleton.bones.some((b) => plain(b.name) === 'Pelvis')) found = x.skeleton; }); return found; };

// ---- the cloth's paint, as clothMaterial draws it (lib/world/wings.ts)
async function cloth(name, legs, w, h) {
  const step = (a, b, x) => { const t = Math.min(1, Math.max(0, (x - a) / (b - a))); return t * t * (3 - 2 * t); };
  const sheet = () => Object.assign(document.createElement('canvas'), { width: w, height: h });
  const color = sheet(), glow = sheet(), a = color.getContext('2d'), b = glow.getContext('2d'), ia = a.createImageData(w, h), ib = b.createImageData(w, h);
  const srgb = (v) => Math.round(255 * (v <= 0.0031308 ? v * 12.92 : 1.055 * v ** (1 / 2.4) - 0.055));
  const base = new THREE.Color('#d3d7e4').toArray(), dark = [0.012, 0.015, 0.022], thread = [0.28, 0.3, 0.36], film = [0.1, 0.5, 0.3], clear = 0.935;
  for (let y = 0; y < h; y += 1) for (let x = 0; x < w; x += 1) {
    const u = (x + 0.5) / w, v = (y + 0.5) / h, cells = legs ? 6 : 8, pu = cells / w, pv = 1 / h;
    const line = (d, half, px) => { const wide = Math.max(half, px * 0.6); return (1 - step(wide - px * 0.5, wide + px * 0.5, d)) * Math.min(1, half / wide); };
    const cut = legs ? 0.1667 - Math.abs(u - 0.5) : v - (u < 0.5 ? 0.34 + 1.1 * u : 0.89 - 1.75 * (u - 0.5));
    const mix = (c, to, k) => c.map((q, i) => q + (to[i] - q) * k);
    let c = mix(base, dark, step(-0.003, 0.003, cut));
    const at = u * cells, rib = Math.floor(at + 0.5), on = rib > 0.5 && rib < cells - 0.5 && v <= clear ? 1 : 0;
    const lit = legs ? rib === 2 || rib === 4 : rib % 2 < 0.5, seam = line(Math.abs(at - rib), lit ? 0.034 : 0.02, pu) * on;
    c = mix(c, thread, lit ? 0 : seam * 0.8);
    const thin = v > clear ? 1 : 0;
    c = mix(c, film, thin);
    const shine = Math.max(lit ? seam : 0, line(Math.abs(v - clear), 0.0045, pv), line(1 - v, 0.011, pv)) + thin * 0.16;
    const k = (y * w + x) * 4;
    ia.data.set([...c.map(srgb), 255], k);
    const g = Math.min(1, shine);
    ib.data.set([0, srgb(g), srgb(g * 0.055), 255], k);
  }
  a.putImageData(ia, 0, 0);
  b.putImageData(ib, 0, 0);
  for (const [canvas, end] of [[color, ''], [glow, 'Glow']]) await post(`/file/${name}${end}.png`, await new Promise((done) => canvas.toBlob(done, 'image/png')));
}

// ---- the pictures of the rail
const side = 192, renderer = new THREE.WebGLRenderer({ alpha: true, antialias: true, preserveDrawingBuffer: true });
renderer.setSize(side * 3, side * 3);
renderer.toneMapping = THREE.ACESFilmicToneMapping;
renderer.toneMappingExposure = 0.8;
renderer.setClearColor(0, 0);
async function picture(name, thing, turn) {
  const scene = new THREE.Scene(), small = Object.assign(document.createElement('canvas'), { width: side, height: side }), pen = small.getContext('2d');
  pen.imageSmoothingQuality = 'high';
  scene.environment = new THREE.PMREMGenerator(renderer).fromScene(new RoomEnvironment(), 0.03).texture;
  for (const [c, i, at] of [['#fff', 2.4, [1.6, 2.2, 3]], ['#7dffa0', 1.6, [-3, 1, -2]], ['#9ed8ff', 1.4, [3, 1.5, -2]]]) { const l = new THREE.DirectionalLight(c, i); l.position.set(...at); scene.add(l); }
  const holder = new THREE.Group();
  holder.rotation.set(...turn);
  holder.add(thing);
  scene.add(holder);
  scene.updateMatrixWorld(true);
  // Only what is solid: no beam of light, no glow.
  thing.traverse((o) => { if (o.isMesh && !o.material.isMeshStandardMaterial) o.visible = false; });
  const box = new THREE.Box3();
  thing.traverseVisible((o) => { if (o.isMesh && o.material.isMeshStandardMaterial) box.expandByObject(o, true); });
  const size = box.getSize(new THREE.Vector3()), mid = box.getCenter(new THREE.Vector3()), half = Math.max(size.x, size.y) / 2 * 1.06;
  const camera = new THREE.OrthographicCamera(-half, half, half, -half, 0.1, 20);
  camera.position.set(mid.x, mid.y, mid.z + 10);
  renderer.render(scene, camera);
  pen.drawImage(renderer.domElement, 0, 0, side, side);
  await post(`/file/${name}.webp`, await new Promise((done) => small.toBlob(done, 'image/webp', 0.88)));
}

try {
  const hub = await import('@/lib/world/hub');
  const wings = await import('@/lib/world/wings');
  const { buildBike, chainPath, layChain, mesh, GEARS, GEAR_Z, RING, PITCH, SCALE } = await import('@/lib/world/way/bike');
  const { riderOf } = await import('@/lib/world/way/rider');
  await hub.loadPlayerAvatar();

  // The wingsuit: its hard parts in the rest pose, the way the game flies in it.
  const template = await wings.loadWings();
  const parts = ['Pack', 'ArmL', 'ForeL', 'ShinL', 'ArmR', 'ForeR', 'ShinR'];
  template.traverse((o) => { if (o.isMesh) o.material.map = null; });
  await post('/model/Wingsuit', JSON.stringify(collect(parts.map((name) => ({ name, roots: [template.getObjectByName(name)] })), new THREE.Matrix4())));
  await cloth('WingArm', false, 1024, 512);
  await cloth('WingLegs', true, 512, 512);
  const stand = await wings.makeWings();
  for (let i = 0; i < 90; i += 1) wings.stepWings(stand, 0.02, { open: 1 });
  await picture('gear-wingsuit', stand.root, [0.1, Math.PI - 0.35, 0]);

  const glide = [-1, 0, 1].map((bank) => {
    const flyer = hub.createPlayerAvatar();
    hub.poseSkydiver(flyer, 0, bank, 0);
    hub.poseGlider(flyer, 0, bank, 1);
    flyer.updateMatrixWorld(true);
    return poseOf(flyer, skeletonOf(flyer));
  });
  const rest = poseOf(hub.createPlayerAvatar(), skeletonOf(hub.createPlayerAvatar()));

  // The bicycle, in its middle gear, and its rider through a turn of the cranks.
  const g = await buildBike(async () => {});
  // Seen from two metres, the wood of the wheels does with rounder corners.
  g.bike.traverse((o) => {
    if (o.geometry?.type !== 'ExtrudeGeometry' || !(o.geometry.parameters.shapes.holes?.length > 40)) return;
    o.geometry = new THREE.ExtrudeGeometry(o.geometry.parameters.shapes, { ...o.geometry.parameters.options, bevelSegments: 1, curveSegments: 2 }).translate(0, 0, -0.0105);
  });
  const teeth = GEARS[1], path = chainPath(teeth, GEAR_Z[1]);
  const crank0 = mesh(path, 0, 0, RING, 0), free0 = mesh(path, 0, 2, teeth, 0);
  g.stand.rotation.z = -1.4;
  g.bulb.emissiveIntensity = 2.4;
  const foot = (turned, i) => -0.24 - 0.17 * Math.sin(turned) * (i ? -1 : 1);
  const pedal = (turned) => {
    g.turn.rotation.z = turned;
    g.pedals.forEach((p, i) => { p.rotation.z = -turned - foot(turned, i); });
    g.bike.updateMatrixWorld(true);
  };
  g.free.rotation.z = free0;
  layChain(g, path, 0, 0);
  pedal(crank0);
  const front = g.front.userData.spin, rear = g.rear.userData.spin;
  const to = new THREE.Matrix4().makeRotationY(-Math.PI / 2);
  // Flat pedals: the app turns them itself.
  g.pedals.forEach((p) => { p.rotation.z = -crank0; });
  const model = collect([
    { name: 'Frame', roots: [g.bike], skip: [front, rear, g.turn, g.free, g.chain] },
    { name: 'Front', pivot: g.front, roots: [front] },
    { name: 'Rear', pivot: g.rear, roots: [rear, g.free] },
    { name: 'Crank', pivot: g.crank, roots: [g.turn], skip: g.pedals },
    ...g.pedals.map((p, i) => ({ name: `Pedal${i}`, pivot: p, roots: [p] })),
  ], to, 0.0011);
  // The chain comes round to itself every other link: a few steps of that, shown one after the other. Seen from two
  // metres a link is a plain little plate.
  const plate = new THREE.BoxGeometry(PITCH * 1.5, PITCH * 0.58, 0.0011), flat = (z) => [plate.clone().translate(0, 0, z), plate.clone().translate(0, 0, -z)];
  const { mergeGeometries } = await import('three/examples/jsm/utils/BufferGeometryUtils.js');
  g.links[0].geometry = mergeGeometries(flat(0.0029));
  g.links[1].geometry = mergeGeometries(flat(0.0043));
  g.links[2].geometry = new THREE.CylinderGeometry(PITCH * 0.25, PITCH * 0.25, 0.0054, 6, 1, true).rotateX(Math.PI / 2);
  const STEPS = 6;
  for (let k = 0; k < STEPS; k += 1) {
    layChain(g, path, (2 * PITCH * k) / STEPS, 0);
    const [node] = Object.values(collect([{ name: `Chain${k}`, roots: [g.chain] }], to).nodes);
    const own = collect([{ name: `Chain${k}`, roots: [g.chain] }], to).materials;
    for (const m of node.meshes) {
      const like = JSON.stringify(own[m.material]);
      m.material = Object.keys(model.materials).find((id) => JSON.stringify(model.materials[id]) === like);
      if (!m.material) throw new Error('the chain has a paint of its own');
    }
    model.nodes.push(node);
  }
  await post('/model/Bicycle', JSON.stringify(model));

  const rider = riderOf(hub.createPlayerAvatar());
  const quarter = new THREE.Quaternion().setFromAxisAngle(new THREE.Vector3(0, 1, 0), Math.PI / 2), basis = new THREE.Matrix4(), v3 = (x, y, z) => new THREE.Vector3(x, y, z);
  const FRAMES = 48, ride = [], short = [];
  for (let k = 0; k < FRAMES; k += 1) {
    pedal(crank0 - (k / FRAMES) * TAU);
    rider.root.position.set(0, 0, 0);
    rider.root.quaternion.copy(quarter);
    rider.root.updateMatrixWorld(true);
    const local = (o, dy = 0) => { const at = rider.root.worldToLocal(o.getWorldPosition(v3(0, 0, 0))); at.y += dy; return at; };
    const grips = g.grips.map(([o, inner], i) => {
      const s = i ? 1 : -1, at = local(o), z = local(inner).sub(at).normalize(), d = v3(s * 0.3, -0.42, 1), x = d.addScaledVector(z, -d.dot(z)).normalize().multiplyScalar(s);
      return { p: at, q: new THREE.Quaternion().setFromRotationMatrix(basis.makeBasis(x, z.clone().cross(x), z)) };
    });
    rider.ride({ pedals: g.pedals.map((o) => local(o, 0.0085 * SCALE)), foot: [0, 1].map((i) => foot(g.turn.rotation.z, i)), grips, lean: 0.24, t: 0, brake: 0, down: 0 });
    short.push(...Object.entries(rider.info).filter(([n]) => /Short/.test(n)).map(([, n]) => n));
    ride.push(poseOf(rider.root.children[0], skeletonOf(rider.root)));
  }
  await post('/log', `reach left at the worst: ${(-Math.max(...short) * 1000).toFixed(1)} mm`);
  // Fingers hold still: once is enough.
  const digits = Object.fromEntries(Object.entries(ride[0].turns).filter(([n]) => /_0\d$/.test(n)));
  for (const pose of ride) for (const n of Object.keys(digits)) delete pose.turns[n];
  const seen = new THREE.Group();
  pedal(crank0 - 0.9);
  layChain(g, path, 0, 0);
  seen.add(g.bike);
  await picture('gear-bicycle', seen, [0.1, -0.35, 0]);
  await post('/file/Gear.json', JSON.stringify({ rest: rest.hips, glide, ride, digits, crank: +crank0.toFixed(4), links: RING, teeth, steps: STEPS }));
  await post('/done');
} catch (error) { await post('/done', String(error?.stack ?? error)); }
