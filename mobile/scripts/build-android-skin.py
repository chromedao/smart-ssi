"""Where the Chrome's own skin shows, in the body's texture space, for Android -> Bare.png.

blender -b --factory-startup --python-exit-code 1 -P build-android-skin.py -- <chrome-avatar.glb> <Bare.png>

White above the neck and past the wrists, black under the outfit, the soft edge of the Hub's lib/world/skins.ts.
iOS computes it on the phone from a second set of UVs (build-chrome-usdz.py); Filament's ready-made materials cannot.
"""
import sys

import bpy
import numpy as np

source, out = sys.argv[sys.argv.index("--") + 1:]
SIZE = 512
# The same seams as build-chrome-usdz.py.
NECK_SHARE, HAND_SHARE = 0.79, 0.74
bpy.ops.wm.read_factory_settings(use_empty=True)
bpy.ops.import_scene.gltf(filepath=source)
# The importer brings a ball of its own, to draw the bones.
meshes = [o for o in bpy.data.objects if o.type == "MESH" and o.name.startswith("Chrome")]


def places(obj):
    at = np.empty(len(obj.data.vertices) * 3, np.float32)
    obj.data.vertices.foreach_get("co", at)
    world = np.array(obj.matrix_world, np.float32)
    return at.reshape(-1, 3) @ world[:3, :3].T + world[:3, 3]


print("MESHES", [o.name for o in meshes])
everything = np.concatenate([places(o) for o in meshes])
low, high = everything[:, 2].min(), everything[:, 2].max()
neck = low + (high - low) * NECK_SHARE
hand = np.abs(everything[:, 0]).max() * HAND_SHARE
print("SEAMS", neck, hand)
body = next(o for o in meshes if o.name.startswith("Chrome - Body"))
body.data.calc_loop_triangles()
at, uvs = places(body), np.empty(len(body.data.loops) * 2, np.float32)
body.data.uv_layers[0].data.foreach_get("uv", uvs)
uvs = uvs.reshape(-1, 2)
step = lambda d: (lambda t: t * t * (3 - 2 * t))(np.clip((d + 0.025) / 0.05, 0, 1))
image, seen = np.zeros((SIZE, SIZE), np.float32), np.zeros((SIZE, SIZE), bool)
clash = 0
for triangle in body.data.loop_triangles:
    p = uvs[list(triangle.loops)] * SIZE - 0.5
    d = at[list(triangle.vertices)]
    d = np.stack([np.abs(d[:, 0]) - hand, d[:, 2] - neck], 1)
    x0, y0 = np.floor(p.min(0)).astype(int) - 1
    x1, y1 = np.ceil(p.max(0)).astype(int) + 1
    gx, gy = np.meshgrid(np.arange(x0, x1 + 1), np.arange(y0, y1 + 1))
    area = (p[1, 0] - p[0, 0]) * (p[2, 1] - p[0, 1]) - (p[2, 0] - p[0, 0]) * (p[1, 1] - p[0, 1])
    if abs(area) < 1e-9:
        continue
    b = ((gx - p[0, 0]) * (p[2, 1] - p[0, 1]) - (p[2, 0] - p[0, 0]) * (gy - p[0, 1])) / area
    c = ((p[1, 0] - p[0, 0]) * (gy - p[0, 1]) - (gx - p[0, 0]) * (p[1, 1] - p[0, 1])) / area
    a = 1 - b - c
    inside = (a >= -0.02) & (b >= -0.02) & (c >= -0.02)
    if not inside.any():
        continue
    past = a[inside][:, None] * d[0] + b[inside][:, None] * d[1] + c[inside][:, None] * d[2]
    value = np.maximum(step(past[:, 0]), step(past[:, 1]))
    x, y = gx[inside] % SIZE, gy[inside] % SIZE
    clash += (seen[y, x] & (np.abs(image[y, x] - value) > 0.25)).sum()
    image[y, x], seen[y, x] = value, True
print("COVERED", seen.mean(), "CLASH", clash)
assert clash < 200, "two places of the body share their texture"
# Past the edges of each island, so that nothing bleeds when it is seen from far.
for _ in range(16):
    total, count = np.zeros_like(image), np.zeros_like(image)
    for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        s = np.roll(seen, (dy, dx), (0, 1))
        total += np.where(s, np.roll(image, (dy, dx), (0, 1)), 0)
        count += s
    grow = ~seen & (count > 0)
    image[grow] = total[grow] / count[grow]
    seen |= grow
picture = bpy.data.images.new("Bare", SIZE, SIZE, alpha=False)
picture.colorspace_settings.name = "Non-Color"
picture.pixels.foreach_set(np.stack([image, image, image, np.ones_like(image)], 2).ravel())
bpy.context.scene.render.image_settings.color_mode = "BW"
picture.filepath_raw, picture.file_format = out, "PNG"
picture.save()
