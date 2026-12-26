"""The materials of a dressed Chrome, as node graphs RealityKit compiles on the phone -> Dress.usda.

python3 build-dress-usda.py <Dress.usda>

Skin: skin above the neck and past the wrists, the outfit between, the circuits in the accent (the Hub's
lib/world/skins.ts). Hair: fine strands along each lock and the shade between the locks (lib/world/hair.ts).
Wear, Glass: other parts with a shade of their own, or a drawn light. The second UVs carry what the
shaders need of the rest pose (build-chrome-usdz.py, build-traits-usdz.py).
"""
import sys


class Graph:
    def __init__(self, name, **inputs):
        self.name, self.inputs, self.nodes, self.count = name, inputs, [], 0

    def ref(self, name):
        return f"</Root/{self.name}.inputs:{name}>"

    def node(self, kind, out, **inputs):
        """`inputs`: name=(type, value); a value that starts with < is a wire."""
        self.count += 1
        at = f"N{self.count}"
        outs = out if isinstance(out, dict) else {"out": out}
        lines = [f'        def Shader "{at}"', "        {", f'            uniform token info:id = "{kind}"']
        for key, (type_, value) in inputs.items():
            wired = isinstance(value, str) and value.startswith("<")
            lines.append(f"            {type_} inputs:{key}{'.connect' if wired else ''} = {value}")
        lines += [f"            {type_} outputs:{key}" for key, type_ in outs.items()] + ["        }"]
        self.nodes.append("\n".join(lines))
        wires = {key: f"</Root/{self.name}/{at}.outputs:{key}>" for key in outs}
        return wires if isinstance(out, dict) else wires["out"]

    def image(self, name, type_="color3f", kind="ND_image_color3"):
        return self.node(kind, type_, file=("asset", self.ref(name)), uaddressmode=("string", '"periodic"'), vaddressmode=("string", '"periodic"'),
                         texcoord=("float2", self.node("ND_texcoord_vector2", "float2", index=("int", 0))))

    def color(self, name):
        return self.node("ND_convert_vector3_color3", "color3f", **{"in": ("float3", self.ref(name))})

    def second(self):
        uv = self.node("ND_texcoord_vector2", "float2", index=("int", 1))
        return self.node("ND_separate2_vector2", {"outx": "float", "outy": "float"}, **{"in": ("float2", uv)})

    def times(self, a, b):
        return self.node("ND_multiply_color3", "color3f", in1=("color3f", a), in2=("color3f", b))

    def scale(self, a, b):
        return self.node("ND_multiply_color3FA", "color3f", in1=("color3f", a), in2=("float", b))

    def surface(self, **inputs):
        self.end = self.node("ND_realitykit_pbr_surfaceshader", "token", **inputs)

    def text(self):
        head = [f'    def Material "{self.name}"', "    {"]
        head += [f"        {type_} inputs:{key} = {value}" for key, (type_, value) in self.inputs.items()]
        head += [f"        token outputs:mtlx:surface.connect = {self.end}", ""]
        return "\n".join(head) + "\n" + "\n\n".join(self.nodes) + "\n    }\n"


V3, F, C, T = "float3", "float", "color3f", ("asset", "@@")

skin = Graph("Skin", outfit=(V3, "(0.04, 0.04, 0.05)"), bare=(V3, "(0.04, 0.04, 0.05)"), accent=(V3, "(0, 1, 0.05)"), mask=T)
past = skin.second()
edge = lambda wire: skin.node("ND_smoothstep_float", F, **{"in": (F, wire), "low": (F, -0.025), "high": (F, 0.025)})
bare = skin.node("ND_max_float", F, in1=(F, edge(past["outx"])), in2=(F, edge(past["outy"])))
lit = skin.node("ND_separate3_color3", {"outr": F, "outg": F, "outb": F}, **{"in": (C, skin.image("mask"))})["outg"]
skin.surface(
    baseColor=(C, skin.node("ND_mix_color3", C, fg=(C, skin.color("bare")), bg=(C, skin.color("outfit")), mix=(F, bare))),
    emissiveColor=(C, skin.scale(skin.color("accent"), skin.node("ND_multiply_float", F, in1=(F, lit), in2=(F, 1.7)))),
    metallic=(F, 0.22), roughness=(F, skin.node("ND_mix_float", F, fg=(F, 0.42), bg=(F, 0.6), mix=(F, bare))))

hair = Graph("Hair", tint=(V3, "(0.5, 0.5, 0.5)"), strands=T, relief=T)
shade = hair.node("ND_multiply_float", F, in1=(F, hair.second()["outx"]), in2=(F, 1.35))
bump = hair.node("ND_multiply_vector3", V3, in1=(V3, hair.node("ND_subtract_vector3", V3, in1=(V3, hair.image("relief", V3, "ND_image_vector3")), in2=(V3, "(0.5, 0.5, 0.5)"))), in2=(V3, "(0.6, 0.6, 2)"))
hair.surface(
    baseColor=(C, hair.scale(hair.times(hair.color("tint"), hair.image("strands")), shade)),
    normal=(V3, hair.node("ND_normalize_vector3", V3, **{"in": (V3, bump)})),
    metallic=(F, 0.0), roughness=(F, 0.56), specular=(F, 0.13), ambientOcclusion=(F, 0.55))

graphs = [skin, hair]
for name in ("Wear", "Glass"):
    wear = Graph(name, tint=(V3, "(1, 1, 1)"), glow=(V3, "(0, 0, 0)"), picture=T, light=T, metal=(F, 0), rough=(F, 0.5), alpha=(F, 1))
    more = {"opacity": (F, wear.ref("alpha"))} if name == "Glass" else {}
    wear.surface(
        baseColor=(C, wear.scale(wear.times(wear.color("tint"), wear.image("picture")), wear.second()["outx"])),
        emissiveColor=(C, wear.times(wear.color("glow"), wear.image("light"))),
        metallic=(F, wear.ref("metal")), roughness=(F, wear.ref("rough")), **more)
    graphs.append(wear)

with open(sys.argv[1], "w") as out:
    out.write('#usda 1.0\n(\n    defaultPrim = "Root"\n    metersPerUnit = 1\n    upAxis = "Y"\n)\n\ndef Xform "Root"\n{\n' + "\n".join(g.text() for g in graphs) + "}\n")
