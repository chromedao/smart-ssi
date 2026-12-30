#!/usr/bin/env python3
"""The light of the Chrome's studio on Android, of the Ring's and of the medals': app/src/main/assets/Sky.png, ring/Sky.png
and skills/Sky.png.

The same pictures as iOS's (Studio.sky in mobile/ios/SmartSSI/Chrome/MyChrome.swift, RingStage.studio, MedalStage.studio), blurred here once for each roughness
instead of by the phone at every launch. Five sizes side by side, 256 to 16 pixels; in each, the six faces of the cube
from top to bottom (+x -x +y -y +z -z). Needs numpy and Pillow.
"""
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

OUT = Path(__file__).resolve().parents[1] / "android/app/src/main/assets"
SIZE, LEVELS, SAMPLES = 256, 5, 1024


def picture():
    stops = [0, 0.46, 0.53, 0.68, 1]
    tones = [(0.05, 0.05, 0.07), (0.16, 0.15, 0.20), (0.62, 0.50, 0.58), (0.36, 0.42, 0.66), (0.12, 0.16, 0.34)]
    up = 1 - (np.arange(512) + 0.5) / 512
    rows = np.stack([np.interp(up, stops, [t[c] for t in tones]) for c in range(3)], 1)
    image = Image.fromarray((np.repeat(rows[:, None], 1024, 1) * 255).round().astype(np.uint8))
    for x, y, w, h, tone in [(600, 300, 90, 130, (1, 1, 1)), (330, 300, 90, 130, (1, 1, 1)),
                             (40, 270, 60, 120, (0.35, 1, 0.55)), (900, 270, 60, 120, (0.45, 0.85, 1))]:
        mask = Image.new("L", image.size)
        ImageDraw.Draw(mask).rounded_rectangle([x, 512 - y - h, x + w, 512 - y], 14, fill=255)
        colour = Image.new("RGB", image.size, tuple(round(c * 255) for c in tone))
        # A soft box and its glow.
        image.paste(colour, mask=mask.filter(ImageFilter.GaussianBlur(13)))
        image.paste(colour, mask=mask)
    return light(np.asarray(image, np.float32) / 255)


def bands():
    """Light from all round at each height: on the Ring's chrome it makes bands that run along it."""
    stops = [(0, 0.80, 0.81, 0.84), (0.13, 0.70, 0.71, 0.75), (0.23, 0.60, 0.62, 0.67), (0.31, 0.30, 0.32, 0.39), (0.375, 0.05, 0.055, 0.08),
             (0.395, 0.04, 0.045, 0.07), (0.405, 1, 1, 1), (0.45, 0.93, 0.94, 0.97), (0.60, 0.66, 0.68, 0.74), (0.66, 0.10, 0.11, 0.15),
             (0.78, 0.55, 0.57, 0.63), (0.88, 0.10, 0.11, 0.15), (1, 0.04, 0.045, 0.07)]
    up = 1 - (np.arange(512) + 0.5) / 512
    rows = np.stack([np.interp(up, [s[0] for s in stops], [s[c + 1] for s in stops]) for c in range(3)], 1)
    return light(np.repeat(rows[:, None], 1024, 1))


def shelf():
    """The Ring's studio again, darker here and there round the room: a medal that turns catches it."""
    stops = [(0, 0.77, 0.78, 0.80), (0.13, 0.60, 0.62, 0.65), (0.27, 0.24, 0.25, 0.29), (0.36, 0.04, 0.047, 0.067), (0.42, 0.03, 0.035, 0.05),
             (0.44, 1, 1, 1), (0.475, 0.93, 0.93, 0.96), (0.56, 0.56, 0.58, 0.62), (0.63, 0.08, 0.09, 0.11), (0.76, 0.43, 0.45, 0.49),
             (0.84, 0.96, 0.96, 0.97), (0.9, 0.42, 0.44, 0.47), (1, 0.06, 0.067, 0.086)]
    # Where, what tone, how much of it.
    shade = [(0, 0, 0.72), (0.22, 0, 0.1), (0.36, 1, 0.16), (0.5, 0, 0.12), (0.68, 0, 0.55), (0.8, 0, 0.05), (1, 0, 0.72)]
    up, along = 1 - (np.arange(512) + 0.5) / 512, (np.arange(1024) + 0.5) / 1024
    rows = np.stack([np.interp(up, [s[0] for s in stops], [s[c + 1] for s in stops]) for c in range(3)], 1)[:, None]
    much = np.interp(along, [s[0] for s in shade], [s[2] for s in shade])[None, :, None]
    tone = np.interp(along, [s[0] for s in shade], [s[1] * s[2] for s in shade])[None, :, None]
    return light(rows * (1 - much) + tone)


def light(s):
    return np.where(s <= 0.04045, s / 12.92, ((s + 0.055) / 1.055) ** 2.4).astype(np.float32)


def look(sky, d):
    """The sky in these directions, between its pixels."""
    x = (np.arctan2(d[..., 0], d[..., 2]) / np.pi + 1) * 512 - 0.5
    y = (1 - np.arcsin(np.clip(d[..., 1], -1, 1)) * 2 / np.pi) * 256 - 0.5
    x0, y0 = np.floor(x).astype(int), np.floor(y).astype(int)
    fx, fy = (x - x0)[..., None], (y - y0)[..., None]
    at = lambda i, j: sky[np.clip(j, 0, 511), i % 1024]
    return (at(x0, y0) * (1 - fx) + at(x0 + 1, y0) * fx) * (1 - fy) + (at(x0, y0 + 1) * (1 - fx) + at(x0 + 1, y0 + 1) * fx) * fy


def faces(n):
    s = (np.arange(n) + 0.5) / n * 2 - 1
    u, v = np.meshgrid(s, s)
    one = np.ones_like(u)
    d = np.stack([np.stack(f, -1) for f in [(one, -v, -u), (-one, -v, u), (u, one, v), (u, -one, -v), (u, -v, one), (-u, -v, -one)]])
    return (d / np.linalg.norm(d, axis=-1, keepdims=True)).astype(np.float32).reshape(-1, 3)


def blur(sky, n, rough):
    """What a surface this rough sees: GGX, seen from the front (Filament's split sum)."""
    d = faces(n)
    if rough == 0:
        return look(sky, d)
    i = np.arange(SAMPLES)
    a = (i + 0.5) / SAMPLES
    b = i * 0.6180339887 % 1 * 2 * np.pi
    cos = np.sqrt((1 - a) / (1 + (rough ** 4 - 1) * a))
    sin = np.sqrt(1 - cos ** 2)
    half = np.stack([sin * np.cos(b), sin * np.sin(b), cos], -1)
    light = 2 * half[:, 2:] * half - [0, 0, 1]
    light = light[light[:, 2] > 0].astype(np.float32)
    helper = np.where(np.abs(d[:, 1:2]) < 0.99, [[0, 1, 0]], [[1, 0, 0]]).astype(np.float32)
    side = np.cross(helper, d)
    side /= np.linalg.norm(side, axis=1, keepdims=True)
    over = np.cross(d, side)
    out = np.zeros((len(d), 3))
    for l in light:
        out += look(sky, side * l[0] + over * l[1] + d * l[2]) * l[2]
    return out / light[:, 2].sum()


def write(sky, out):
    sheet = Image.new("RGB", (sum(SIZE >> k for k in range(LEVELS)), SIZE * 6))
    left = 0
    for k in range(LEVELS):
        n = SIZE >> k
        c = np.clip(blur(sky, n, 1 - np.sqrt(1 - k / (LEVELS - 1))), 0, 1)
        c = np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)
        sheet.paste(Image.fromarray((c * 255).round().astype(np.uint8).reshape(n * 6, n, 3)), (left, 0))
        left += n
    out.parent.mkdir(exist_ok=True)
    sheet.save(out, optimize=True)
    print(out, sheet.size, out.stat().st_size)


write(picture(), OUT / "Sky.png")
write(bands(), OUT / "ring/Sky.png")
write(shelf(), OUT / "skills/Sky.png")
