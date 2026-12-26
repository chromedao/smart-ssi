"""The Chromes' head accessories (chromedao/chrome-avatar, traits/*.glb) -> Traits/<id>.usdz and Traits/materials.json.

blender -b --factory-startup -P build-traits-usdz.py -- <traits dir> <out dir> [id ...]

Run by sync-chrome.mjs, for the ones that changed.

The shapes stay in the avatar's rest space. The app paints them itself (Wardrobe.swift) from
materials.json, the numbers of the GLB as they are; the files only bring the textures. The shade
between the locks of hair, a grey vertex colour in the GLB, becomes a second set of UVs.
"""
import glob
import json
import os
import re
import struct
import sys

import bpy
from mathutils import Matrix

source, out, *only = sys.argv[sys.argv.index("--") + 1:]
os.makedirs(out, exist_ok=True)
# Worn without its relief picture: baked on thousands of crumbs, RealityKit draws it as facets where the web
# does not. The curls are round enough by their shape alone.
SMOOTH = {"afro"}
plain = lambda name: re.sub(r"[^A-Za-z0-9]+", "_", name)


def gltf(path):
    data = open(path, "rb").read()
    return json.loads(data[20:20 + struct.unpack("<I", data[12:16])[0]])


def save_picture(image, path):
    copy = image.copy()
    copy.pixels[0]  # loads it
    copy.file_format = "JPEG"
    copy.save(filepath=path, quality=93)


every = {os.path.basename(path)[:-4]: path for path in glob.glob(os.path.join(source, "*.glb"))}
known = os.path.join(out, "materials.json")
book = json.load(open(known)) if only and os.path.exists(known) else {}
book = {trait: paints for trait, paints in book.items() if trait in every}
for trait, path in sorted(every.items()):
    if only and trait not in only:
        continue
    paints = {}
    for m in gltf(path)["materials"]:
        pbr = m["pbrMetallicRoughness"]
        paints[plain(m["name"])] = {
            "color": pbr.get("baseColorFactor", [1, 1, 1, 1])[:3],
            "alpha": pbr.get("baseColorFactor", [1, 1, 1, 1])[3] if m.get("alphaMode") == "BLEND" else 1,
            "metal": pbr.get("metallicFactor", 1), "rough": pbr.get("roughnessFactor", 1),
            "glow": m.get("emissiveFactor", [0, 0, 0]),
            "power": m.get("extensions", {}).get("KHR_materials_emissive_strength", {}).get("emissiveStrength", 1),
        }
    book[trait] = paints

    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=path)
    for obj in list(bpy.data.objects):
        if obj.type != "MESH" or (obj.parent is None and obj.name.startswith("Icosphere")):
            bpy.data.objects.remove(obj)  # hair hangs still: no joints
            continue
    for material in bpy.data.materials:
        material.name = plain(material.name)
    for obj in bpy.data.objects:
        for modifier in list(obj.modifiers):
            obj.modifiers.remove(modifier)
        mesh = obj.data
        if not mesh.uv_layers:
            mesh.uv_layers.new(name="UVMap")
        while len(mesh.uv_layers) > 1:
            mesh.uv_layers.remove(mesh.uv_layers[-1])
        shade = mesh.uv_layers.new(name="st1", do_init=False)
        colors = mesh.color_attributes[0] if mesh.color_attributes else None
        for i, uv in enumerate(shade.data):
            uv.uv = (colors.data[i if colors.domain == "CORNER" else mesh.loops[i].vertex_index].color[0] if colors else 1.0, 0.0)
        for polygon in mesh.polygons:
            if min(shade.data[i].uv[0] for i in polygon.loop_indices) < 0.98:
                paints[mesh.materials[polygon.material_index].name]["shaded"] = True
        while mesh.color_attributes:
            mesh.color_attributes.remove(mesh.color_attributes[0])
        mesh.uv_layers[0].active_render = True
        mesh.uv_layers.active_index = 0
    # One object per paint, named after it: RealityKit does not always keep the names of materials.
    for i, obj in enumerate(list(bpy.data.objects)):
        obj.data.transform(obj.matrix_world)
        obj.parent = None
        obj.matrix_world = Matrix.Identity(4)
    for obj in [o for o in bpy.data.objects if o.type != "MESH"]:
        bpy.data.objects.remove(obj)
    bpy.ops.object.select_all(action="SELECT")
    bpy.context.view_layer.objects.active = bpy.data.objects[0]
    if len(bpy.data.objects) > 1:
        bpy.ops.object.join()
    if len(bpy.context.object.data.materials) > 1:
        bpy.ops.mesh.separate(type="MATERIAL")
    for obj in bpy.data.objects:
        obj.name = obj.data.name = obj.data.materials[obj.data.polygons[0].material_index].name
    if trait in SMOOTH:
        for material in bpy.data.materials:
            for node in list(material.node_tree.nodes if material.node_tree else []):
                if node.type == "NORMAL_MAP":
                    material.node_tree.nodes.remove(node)
    # RealityKit does not read the Hub's WebP; none of these pictures is see-through.
    for image in bpy.data.images:
        if image.size[0] and image.users:
            color = image.colorspace_settings.name
            path = os.path.join(bpy.app.tempdir, plain(trait + "_" + image.name) + ".jpg")
            save_picture(image, path)
            for material in bpy.data.materials:
                for node in material.node_tree.nodes:
                    if node.type == "TEX_IMAGE" and node.image == image:
                        node.image = bpy.data.images.load(path)
                        node.image.colorspace_settings.name = color
    assert {o.name for o in bpy.data.objects} <= set(paints), (trait, [o.name for o in bpy.data.objects])
    bpy.ops.wm.usd_export(
        filepath=os.path.join(out, trait + ".usdz"), export_animation=False, export_materials=True,
        export_textures_mode="NEW", export_uvmaps=True, export_normals=True, generate_preview_surface=True,
        convert_orientation=True, export_global_forward_selection="NEGATIVE_Z", export_global_up_selection="Y",
        root_prim_path="/Trait", triangulate_meshes=True)
    print("TRAIT", trait, [len(o.data.polygons) for o in bpy.data.objects], os.path.getsize(os.path.join(out, trait + ".usdz")) // 1024, "KB")
json.dump(book, open(known, "w"), indent=1, sort_keys=True)
