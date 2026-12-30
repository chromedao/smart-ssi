"""What a Chrome wears and rides, ready to draw on Android -> app/src/main/assets/{traits,gear,ring,skills}/<name>.shape.

blender -b --factory-startup -P build-android-shapes.py -- traits <dir of the avatar release's traits> <out dir> [id ...]
blender -b --factory-startup -P build-android-shapes.py -- gear <ios/SmartSSI/Chrome/Gear> <out dir>
blender -b --factory-startup -P build-android-shapes.py -- ring <ios/SmartSSI/Ring> <app/src/main/assets/ring>
blender -b --factory-startup -P build-android-shapes.py -- medals <ios/SmartSSI/Skills> <app/src/main/assets/skills>

A .shape is read as it is, away from the main thread, so that trying something on never holds a frame up: the length of
the notes (4 bytes), the notes (JSON: parts and paints), then the points and the corners of each part. A point is 32
bytes: place (3 floats), tangent frame (Filament's quaternion, 4 shorts), picture place (2 floats), colour (4 bytes).
The pictures stay the release's own files, beside it. Run by sync-chrome.mjs, for the ones that changed.
"""
import glob
import json
import os
import re
import struct
import sys
import zipfile
import zlib

import bpy
import numpy as np

kind, source, out, *only = sys.argv[sys.argv.index("--") + 1:]
os.makedirs(out, exist_ok=True)
plain = lambda name: re.sub(r"[^A-Za-z0-9]+", "_", name)
POINT = np.dtype([("place", "<f4", 3), ("frame", "<i2", 4), ("uv", "<f4", 2), ("colour", "u1", 4)])
assert POINT.itemsize == 32


def frames(n, t=None, sign=None):
    """Filament's tangent frames: the turn from x, y, z to tangent, bitangent, normal; mirrored when w is below 0."""
    n = n / np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-9)
    if t is None:
        t = np.cross(np.where(np.abs(n[:, 1:2]) < 0.99, [[0.0, 1, 0]], [[1.0, 0, 0]]), n)
    t = t - n * (t * n).sum(1, keepdims=True)
    size = np.linalg.norm(t, axis=1, keepdims=True)
    lost = size[:, 0] < 1e-6
    t = np.where(lost[:, None], np.cross(np.where(np.abs(n[:, 1:2]) < 0.99, [[0.0, 1, 0]], [[1.0, 0, 0]]), n), t)
    t /= np.maximum(np.linalg.norm(t, axis=1, keepdims=True), 1e-9)
    b = np.cross(n, t)
    # Four ways to read a turn off its axes: the surest one for each point.
    xx, yx, zx, xy, yy, zy, xz, yz, zz = t[:, 0], b[:, 0], n[:, 0], t[:, 1], b[:, 1], n[:, 1], t[:, 2], b[:, 2], n[:, 2]
    ways = np.stack([
        np.stack([1 + xx - yy - zz, xy + yx, xz + zx, yz - zy], 1), np.stack([xy + yx, 1 - xx + yy - zz, yz + zy, zx - xz], 1),
        np.stack([xz + zx, yz + zy, 1 - xx - yy + zz, xy - yx], 1), np.stack([yz - zy, zx - xz, xy - yx, 1 + xx + yy + zz], 1)], 1)
    best = np.argmax(np.stack([ways[:, i, i] for i in range(4)], 1), 1)
    q = ways[np.arange(len(n)), best]
    q /= np.linalg.norm(q, axis=1, keepdims=True)
    q *= np.where(q[:, 3:] < 0, -1, 1)
    # Twelve bits are plenty, and pack well. Never quite 0 for w: its sign says something.
    q = np.round(q * 2047) * 16
    q[:, 3] = np.maximum(q[:, 3], 16)
    if sign is not None:
        q *= np.where(sign[:, None] < 0, -1, 1)
    return q.astype("<i2")


def weld(points):
    """Each different point once, in the order they are drawn; and the corners. To 0.03 mm and an eighth of a pixel."""
    points = points.copy()
    points["place"] = np.round(points["place"] * 32768) / 32768 + 0.0
    points["uv"] = np.round(points["uv"] * 8192) / 8192 + 0.0
    raw = points.view(np.dtype((np.void, POINT.itemsize))).ravel()
    _, first, corners = np.unique(raw, return_index=True, return_inverse=True)
    order = np.argsort(first)
    rank = np.empty_like(order)
    rank[order] = np.arange(len(order))
    return points[first[order]], rank[corners.ravel()]


def write(name, parts, paints, more):
    """`parts`: node, paint, points, corners."""
    body, notes = b"", []
    for node, paint, points, corners in parts:
        low, high = points["place"].min(0), points["place"].max(0)
        wide = len(points) > 65535
        lines = corners.astype("<u4" if wide else "<u2").tobytes()
        lines += b"\0" * (-len(lines) % 4)
        notes.append({"node": node, "paint": paint, "points": len(points), "at": len(body), "corners": len(corners), "order": len(body) + points.nbytes,
                      "wide": wide, "box": [round(float(v), 4) for v in [*(low + high) / 2, *np.maximum((high - low) / 2, 0.001)]]})
        body += points.tobytes() + lines
    head = json.dumps({"parts": notes, "paints": paints, **more}, separators=(",", ":")).encode()
    head += b" " * (-len(head) % 4)
    path = os.path.join(out, name + ".shape")
    with open(path, "wb") as file:
        file.write(struct.pack("<I", len(head)) + head + body)
    print("SHAPE", name, len(parts), "parts,", sum(len(p[3]) for p in parts) // 3, "triangles,", os.path.getsize(path) // 1024, "KB")


def png(path, pixels):
    high, wide, _ = pixels.shape
    chunk = lambda tag, data: struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))
    rows = b"".join(b"\0" + row.tobytes() for row in pixels)
    with open(path, "wb") as file:
        file.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", wide, high, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b""))


def strands():
    """The hairs of a lock: their relief, and how dark it is between them (the Hub's lib/world/hair.ts)."""
    wide, long = 256, 64
    u, v = np.meshgrid(np.arange(wide) / wide, np.arange(long) / long)

    def hairs(u):
        height = weight = 0
        for ridges, share, wander in [(9, 1.0, 0.35), (23, 0.9, 0.45), (51, 0.6, 0.6)]:
            x = u * ridges + wander * np.sin(2 * np.pi * (v + u * 2)) * 0.5
            cell = np.floor(x)
            own = np.sin((cell % ridges + ridges * 100) * 127.1 + 11.7) * 43758.5453
            height = height + share * (0.35 + 0.65 * (own - np.floor(own))) * np.maximum(0, np.sin(np.pi * (x - cell))) ** 0.8
            weight += share
        return height / weight

    slope = (hairs(u + 1 / wide) - hairs(u - 1 / wide)) * 3.2
    size = np.hypot(slope, 1)
    png(os.path.join(out, "hair-relief.png"), np.stack([127.5 - slope / size * 127.5, np.full_like(size, 127), np.minimum(255, 127.5 + 127.5 / size)], 2).astype(np.uint8))
    png(os.path.join(out, "hair-shade.png"), np.repeat((255 * (0.82 + 0.18 * np.minimum(1, hairs(u) * 1.6)))[..., None], 3, 2).astype(np.uint8))


def trait(name, path):
    data = open(path, "rb").read()
    head = struct.unpack("<I", data[12:16])[0]
    model, blob = json.loads(data[20:20 + head]), data[28 + head:]
    paints, pictures = {}, {}

    def picture(ref):
        if not ref:
            return None
        texture = model["textures"][ref["index"]]
        at = texture.get("extensions", {}).get("EXT_texture_webp", texture)["source"]
        if at not in pictures:
            image = model["images"][at]
            view = model["bufferViews"][image["bufferView"]]
            pictures[at] = f"{name}-{at}.{image['mimeType'].split('/')[1]}"
            with open(os.path.join(out, pictures[at]), "wb") as file:
                file.write(blob[view.get("byteOffset", 0):view.get("byteOffset", 0) + view["byteLength"]])
        return pictures[at]

    for m in model["materials"]:
        pbr, more = m["pbrMetallicRoughness"], m.get("extensions", {})
        paint = {
            "color": pbr.get("baseColorFactor", [1, 1, 1, 1])[:3], "alpha": pbr.get("baseColorFactor", [1, 1, 1, 1])[3] if m.get("alphaMode") == "BLEND" else 1,
            "metal": pbr.get("metallicFactor", 1), "rough": pbr.get("roughnessFactor", 1),
            "glow": m.get("emissiveFactor", [0, 0, 0]), "power": more.get("KHR_materials_emissive_strength", {}).get("emissiveStrength", 1),
            "picture": picture(pbr.get("baseColorTexture")), "relief": picture(m.get("normalTexture")), "light": picture(m.get("emissiveTexture")),
        }
        paints[plain(m["name"])] = {k: [round(c, 5) for c in v] if isinstance(v, list) else round(v, 4) if isinstance(v, float) else v for k, v in paint.items() if v is not None}

    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=path)
    found = {}
    for obj in list(bpy.data.objects):
        if obj.type != "MESH" or (obj.parent is None and obj.name.startswith("Icosphere")):
            continue
        mesh = obj.data
        assert all(len(p.vertices) == 3 for p in mesh.polygons), name
        if not mesh.uv_layers:
            mesh.uv_layers.new(name="UVMap")
        mesh.calc_tangents(uvmap=mesh.uv_layers[0].name)
        loops, count = len(mesh.loops), len(mesh.polygons)
        read = lambda things, key, size: (lambda flat: (things.foreach_get(key, flat), flat.reshape(-1, size))[1])(np.empty(len(things) * size, np.float32))
        corner = np.empty(loops, np.int32)
        mesh.loops.foreach_get("vertex_index", corner)
        # Blender's axes back to the Hub's: y up, z ahead.
        move = np.array(obj.matrix_world, np.float64)
        spin = np.linalg.inv(move[:3, :3]).T
        axes = np.array([[1, 0, 0], [0, 0, 1], [0, -1, 0]], np.float64)
        points = np.zeros(loops, POINT)
        points["place"] = ((read(mesh.vertices, "co", 3) @ move[:3, :3].T + move[:3, 3]) @ axes.T)[corner]
        points["frame"] = frames(read(mesh.loops, "normal", 3) @ spin.T @ axes.T, read(mesh.loops, "tangent", 3) @ move[:3, :3].T @ axes.T, read(mesh.loops, "bitangent_sign", 1)[:, 0])
        uv = read(mesh.uv_layers[0].data, "uv", 2)
        points["uv"] = np.stack([uv[:, 0], 1 - uv[:, 1]], 1)
        points["colour"] = 255
        if mesh.color_attributes:
            # Linear light, whatever it is kept in.
            shade = read(mesh.color_attributes[0].data, "color", 4)[:, :3]
            shade = shade if mesh.color_attributes[0].domain == "CORNER" else shade[corner]
            points["colour"][:, :3] = np.round(np.clip(shade, 0, 1) * 255)
        which = np.empty(count, np.int32)
        mesh.polygons.foreach_get("material_index", which)
        for i in np.unique(which):
            found.setdefault(plain(mesh.materials[i].name), []).append(points.reshape(-1, 3)[which == i].ravel())
    assert set(found) <= set(paints), (name, list(found))
    # Glass last: it lets the rest through.
    write(name, [("", paint, *weld(np.concatenate(found[paint]))) for paint in sorted(found, key=lambda p: paints[p]["alpha"] < 1)],
          {k: v for k, v in paints.items() if k in found}, {})


def gear(name, path):
    from pxr import Usd, UsdGeom
    stage = Usd.Stage.Open(path)
    paints, same, nodes, found = {}, {}, {}, {}
    for prim in stage.Traverse():
        if prim.GetTypeName() == "Material":
            get = {a.GetName()[7:]: a.Get() for c in prim.GetChildren() for a in c.GetAttributes() if a.GetName().startswith("inputs:")}
            paint = {"color": [round(float(c), 5) for c in get.get("diffuseColor") or (1, 1, 1)], "alpha": round(float(get["opacity"]), 4), "metal": round(float(get["metallic"]), 4),
                     "rough": round(float(get["roughness"]), 4), "glow": [round(float(c), 5) for c in get["emissiveColor"]], "power": 1}
            if get.get("file"):
                paint["picture"] = get["file"].path
                with zipfile.ZipFile(path) as pack, open(os.path.join(out, get["file"].path), "wb") as file:
                    file.write(pack.read(get["file"].path))
            same[prim.GetName()] = same.setdefault(json.dumps(paint), prim.GetName())
            paints.setdefault(same[prim.GetName()], paint)
        elif prim.GetTypeName() == "Mesh":
            mesh, node = UsdGeom.Mesh(prim), prim.GetParent()
            nodes[node.GetName()] = [round(float(v), 5) for v in node.GetAttribute("xformOp:translate").Get()]
            corners = np.array(mesh.GetFaceVertexIndicesAttr().Get())
            points = np.zeros(len(mesh.GetPointsAttr().Get()), POINT)
            points["place"] = np.array(mesh.GetPointsAttr().Get())
            points["frame"] = frames(np.array(mesh.GetNormalsAttr().Get(), np.float64))
            uv = np.array(UsdGeom.PrimvarsAPI(prim).GetPrimvar("st").Get())
            points["uv"] = np.stack([uv[:, 0], 1 - uv[:, 1]], 1)
            points["colour"] = 255
            paint = same[prim.GetRelationship("material:binding").GetTargets()[0].name]
            if "picture" not in paints[paint]:
                points["uv"] = 0
            found.setdefault((node.GetName(), paint), []).append(points[corners])
    write(name, [(node, paint, *weld(np.concatenate(some))) for (node, paint), some in sorted(found.items(), key=lambda f: paints[f[0][1]]["alpha"] < 1)], paints, {"nodes": nodes})


def ring(name, path):
    """The Ring of build-ring-usdz.mjs, in the paints of ios/SmartSSI/Chrome/RingStage.swift."""
    from pxr import Usd, UsdGeom
    light = lambda c: round(c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4, 5)
    metal = lambda tone, rough, metallic: {"color": [light(tone)] * 3, "alpha": 1, "metal": metallic, "rough": rough, "glow": [0, 0, 0], "power": 1}
    alone = {**metal(1, 1, 0), "flat": True}
    paints = {"Body": metal(0.93, 0.045, 1), "Clips": metal(0.03, 0.34, 0), "Wall": metal(0.05, 0.62, 0), "Light": alone,
              "Logo": {**metal(0.42, 0.36, 1), "alpha": 0.999, "picture": "RingLogo.png", "relief": "RingLogoNormal.png"}, "Code": {**alone, "alpha": 0.999}}
    parts = {}
    stage = Usd.Stage.Open(path)
    for prim in stage.Traverse():
        if prim.GetTypeName() != "Mesh":
            continue
        mesh = UsdGeom.Mesh(prim)
        points, normals = np.array(mesh.GetPointsAttr().Get(), np.float64), np.array(mesh.GetNormalsAttr().Get(), np.float64)
        uv = np.array(UsdGeom.PrimvarsAPI(prim).GetPrimvar("st").Get())
        out = np.zeros(len(points), POINT)
        # The logo's relief reads from left to right, round the Ring.
        out["place"], out["frame"] = points, frames(normals, np.stack([points[:, 2], np.zeros(len(points)), -points[:, 0]], 1))
        out["uv"], out["colour"] = np.stack([uv[:, 0], 1 - uv[:, 1]], 1), 255
        parts[prim.GetName()] = weld(out[np.array(mesh.GetFaceVertexIndicesAttr().Get())])
    assert set(parts) == set(paints), list(parts)
    write(name, [("", paint, *parts[paint]) for paint in paints], paints, {})


def medals(name, path):
    """The medals of build-medals-usdz.mjs, a part for each piece, for the skills of the game. MedalStage paints them."""
    from pxr import Usd, UsdGeom
    game = ["wingsuit", "freefall", "lighteater", "bicycle", "rockstar", "secret"]
    parts = []
    stage = Usd.Stage.Open(path)
    for prim in stage.Traverse():
        what = prim.GetName().removeprefix("Skill_")
        if prim.GetTypeName() != "Mesh" or (what != prim.GetName() and what not in game):
            continue
        mesh = UsdGeom.Mesh(prim)
        uv = np.array(UsdGeom.PrimvarsAPI(prim).GetPrimvar("st").Get())
        out = np.zeros(len(uv), POINT)
        out["place"], out["frame"] = np.array(mesh.GetPointsAttr().Get()), frames(np.array(mesh.GetNormalsAttr().Get(), np.float64))
        out["uv"], out["colour"] = np.stack([uv[:, 0], 1 - uv[:, 1]], 1), 255
        parts.append((what, "", *weld(out[np.array(mesh.GetFaceVertexIndicesAttr().Get())])))
    assert {p[0] for p in parts} == {"Rim", "Clips", "Line", "Dish", "Scene", "Back", *game}, [p[0] for p in parts]
    write(name, parts, {}, {})


if kind == "medals":
    medals("Medals", os.path.join(source, "Medals.usdz"))
elif kind == "ring":
    ring("Ring", os.path.join(source, "Ring.usdz"))
elif kind == "traits":
    strands()
    for path in sorted(glob.glob(os.path.join(source, "*.glb"))):
        if not only or os.path.basename(path)[:-4] in only:
            for old in glob.glob(os.path.join(out, os.path.basename(path)[:-4] + "-[0-9]*.webp")):
                os.remove(old)
            trait(os.path.basename(path)[:-4], path)
else:
    for name in ("Bicycle", "Wingsuit"):
        gear(name, os.path.join(source, name + ".usdz"))
