"""Hub avatar (chrome-avatar.glb, Draco) -> Chrome.usdz for RealityKit.

blender -b --factory-startup -P build-chrome-usdz.py -- <chrome-avatar.glb> <Chrome.usdz>

Joints get plain ASCII names (USD would mangle accents and spaces). Eyes and teeth are painted
with vertex colours, which RealityKit's PBR ignores: they become a small palette texture.
"""
import re
import sys

import bpy

source, out = sys.argv[sys.argv.index("--") + 1:]
bpy.ops.wm.read_factory_settings(use_empty=True)
bpy.ops.import_scene.gltf(filepath=source, merge_vertices=True)  # points split along texture seams would shade as seams

PARTS = {
    "Cuisse": "Thigh", "Genou": "KneeHelp", "Tibia": "Shin", "Pied": "Foot", "Orteils": "Toes",
    "Paupière": "White", "Œil": "Eye", "Pupille": "Pupil", "Bras": "Arm", "Avant-bras": "Forearm",
    "Main": "Hand", "Avant-bras haut": "ForearmUpper", "Avant-bras milieu": "ForearmMid",
    "Coude": "ElbowHelp", "Clavicule": "Clavicle", "Epaule": "ShoulderHelp",
}
BODY = {"Haut du corps": "Torso", "Cou": "Neck", "Tête": "Head", "Pelvis": "Pelvis"}


def joint_name(name):
    if name in BODY:
        return BODY[name]
    side = re.match(r"(Droite |Gauche)(.+)$", name)
    if side:
        return PARTS[side[2]] + ("_R" if side[1] == "Droite " else "_L")
    return name.replace(".", "_")


rig = next(o for o in bpy.data.objects if o.type == "ARMATURE")
for o in list(bpy.data.objects):
    if o.type == "MESH" and o.find_armature() is None:
        bpy.data.objects.remove(o)  # the importer's bone display shape
for bone in rig.pose.bones:
    bone.custom_shape = None
for bone in rig.data.bones:
    bone.name = joint_name(bone.name)
rig.name = rig.data.name = "ChromeRig"

SIZE, ROWS, TALL = 256, 8, 32  # rows tall enough that compression and mipmaps never mix two parts
srgb = lambda v: 12.92 * v if v <= 0.0031308 else 1.055 * v ** (1 / 2.4) - 0.055
pixels = [1.0] * (SIZE * ROWS * TALL * 4)
painted = [o for o in bpy.data.objects if o.type == "MESH" and any(m and m.name.startswith("Chrome - Painted") for m in o.data.materials)]
assert len(painted) <= ROWS
for row, obj in enumerate(sorted(painted, key=lambda o: o.name)):
    mesh = obj.data
    colours = [tuple(d.color[:3]) for d in mesh.color_attributes[0].data]
    dark, light = min(colours, key=sum), max(colours, key=sum)
    span = [b - a for a, b in zip(dark, light)]
    length = sum(s * s for s in span) or 1.0
    for x in range(SIZE):
        t = min(1.0, max(0.0, (x - 1) / (SIZE - 3)))
        for y in range(row * TALL, (row + 1) * TALL):
            for c in range(3):
                pixels[(y * SIZE + x) * 4 + c] = srgb(dark[c] + span[c] * t)
    uv = mesh.uv_layers[0].data
    worst = 0.0
    for loop, colour in zip(uv, colours):
        t = min(1.0, max(0.0, sum((v - a) * s for v, a, s in zip(colour, dark, span)) / length))
        worst = max(worst, max(abs(dark[c] + span[c] * t - colour[c]) for c in range(3)))
        loop.uv = ((1.5 + t * (SIZE - 3)) / SIZE, (row + 0.5) / ROWS)
    print("PALETTE", obj.name, "off the ramp by at most", round(worst, 4))
palette = bpy.data.images.new("ChromePalette", SIZE, ROWS * TALL, alpha=False)
palette.pixels = pixels
palette.filepath_raw = bpy.app.tempdir + "ChromePalette.png"
palette.file_format = "PNG"
palette.save()

# RealityKit adds the emissive colour to its texture instead of multiplying them: the Hub's green
# (#00ff41) goes into the masks themselves.
GREEN = (0.0, 1.0, 0x41 / 255)
for image in list(bpy.data.images):
    if "emission" not in image.name.lower():
        continue
    mask = list(image.pixels)
    for i in range(0, len(mask), 4):
        level = max(mask[i:i + 3])
        mask[i:i + 3] = [level * g for g in GREEN]
    # A fresh image: the exporter would write the packed original, or nothing.
    green = bpy.data.images.new(re.sub(r"[^A-Za-z0-9]+", "_", image.name), *image.size, alpha=False)
    green.pixels = mask
    green.filepath_raw = bpy.app.tempdir + green.name + ".png"
    green.file_format = "PNG"
    green.save()
    image.user_remap(green)

paint = bpy.data.materials.new("Painted")
paint.use_nodes = True
bsdf = next(n for n in paint.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
texture = paint.node_tree.nodes.new("ShaderNodeTexImage")
texture.image = palette
paint.node_tree.links.new(texture.outputs["Color"], bsdf.inputs["Base Color"])
bsdf.inputs["Roughness"].default_value = 0.25

# Where the suit of a dressed Chrome ends (the Hub's lib/world/skins.ts): how far each point is past
# the wrists and above the neck, in the pose the avatar was made in, as a second set of UVs.
NECK_SHARE, HAND_SHARE = 0.79, 0.74
meshes = [o for o in bpy.data.objects if o.type == "MESH"]
points = [v.co for o in meshes for v in o.data.vertices]
low, high = min(p.z for p in points), max(p.z for p in points)
neck = low + (high - low) * NECK_SHARE
hand = max(abs(p.x) for p in points) * HAND_SHARE
for obj in meshes:
    first = obj.data.uv_layers[0] if obj.data.uv_layers else obj.data.uv_layers.new(name="UVMap")
    seam = obj.data.uv_layers.new(name="st1", do_init=False)
    for loop, uv in zip(obj.data.loops, seam.data):
        at = obj.data.vertices[loop.vertex_index].co
        uv.uv = (abs(at.x) - hand, at.z - neck)
    obj.data.uv_layers[0].active_render = True
    obj.data.uv_layers.active_index = 0
print("SEAMS neck", round(neck, 3), "hand", round(hand, 3))

for obj in list(bpy.data.objects):
    if obj.type != "MESH":
        continue
    if obj in painted:
        obj.data.materials.clear()
        obj.data.materials.append(paint)
    while obj.data.color_attributes:
        obj.data.color_attributes.remove(obj.data.color_attributes[0])
    if "Eyelid" in obj.name:  # both lids carry the same shapes: USD wants them told apart
        for shape in obj.data.shape_keys.key_blocks[1:]:
            shape.name += "_" + obj.name[-1]
    obj.name = obj.data.name = obj.name.replace("Chrome - ", "").replace(" ", "_")
for material in bpy.data.materials:
    material.name = re.sub(r"[^A-Za-z0-9]+", "_", material.name)

bpy.ops.wm.usd_export(
    filepath=out, export_animation=False, export_armatures=True, export_shapekeys=True,
    export_materials=True, export_textures_mode="NEW", export_uvmaps=True, export_normals=True,
    generate_preview_surface=True, convert_orientation=True,
    export_global_forward_selection="NEGATIVE_Z", export_global_up_selection="Y",
    root_prim_path="/Chrome", triangulate_meshes=True,
)
