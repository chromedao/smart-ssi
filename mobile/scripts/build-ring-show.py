#!/usr/bin/env python3
"""The sound of a Ring that connects, and its click when it is turned -> ios/SmartSSI/Ring/RingShow.m4a and
RingTick.m4a, made from numbers alone.

On the clock of ios/SmartSSI/Chrome/RingShow.swift: it draws the code in, holds its breath, bursts, dives into the
tunnel, and comes out on the three notes of its waking.
Run from anywhere on a Mac: python3 mobile/scripts/build-ring-show.py (needs numpy: the Python inside Blender.app has it)
"""
import subprocess, tempfile, wave
from pathlib import Path
import numpy as np

RATE = 48000
HOLD, BURST, DIVE, INSIDE, BACK, END = 1.3, 1.42, 2.3, 2.95, 4.2, 7.6
OUT = Path(__file__).resolve().parent.parent / "ios/SmartSSI/Ring"
t = np.arange(int(END * RATE)) / RATE
rng = np.random.default_rng(314)
left, right = np.zeros_like(t), np.zeros_like(t)


def add(sound, side=0.0):
    """side: -1 left, 1 right."""
    global left, right
    left, right = left + sound * np.sqrt((1 - side) / 2) * 1.414, right + sound * np.sqrt((1 + side) / 2) * 1.414


def swept(pitch):
    return np.sin(2 * np.pi * np.cumsum(pitch) / RATE)


def shape(points):
    return np.interp(t, *zip(*points))


def band(noise, low, high):
    """What is left of a noise between two pitches."""
    f = np.fft.rfft(noise)
    hz = np.fft.rfftfreq(len(noise), 1 / RATE)
    keep = 1 / (1 + (low / np.maximum(hz, 1)) ** 6) / (1 + (hz / high) ** 6)
    return np.fft.irfft(f * keep, len(noise))


noise = [rng.standard_normal(len(t)) for _ in range(2)]
# Drawn in: a tone and a breath that climb together, then nothing at all.
climb = np.clip(t / HOLD, 0, 1)
draw = np.where(t < HOLD, climb ** 2.4, 0) * np.clip((HOLD - t) / 0.012, 0, 1)
pitch = 90 * 2 ** (3.2 * climb ** 1.7)
wobble = 1 - 0.45 * climb * (0.5 + 0.5 * np.sin(2 * np.pi * np.cumsum(6 + 22 * climb) / RATE))
add(0.16 * draw * wobble * (swept(pitch) + 0.5 * swept(pitch * 1.503) + 0.3 * swept(pitch * 2.007)))
for k, side in enumerate((-0.8, 0.8)):
    add(0.30 * draw * band(noise[k], 900, 7500), side)

# The burst: a drop one feels in the chest, a crack, and air.
since = np.maximum(0, t - BURST)
on = (t >= BURST) * 1.0
drop = on * np.exp(-3.1 * since) * swept(34 + 120 * np.exp(-13 * since))
add(np.tanh(2.2 * drop) * 0.72)
add(on * np.exp(-55 * since) * band(noise[0], 1500, 12000) * 0.55)
for k, side in enumerate((-0.9, 0.9)):
    add(on * (1 - np.exp(-60 * since)) * np.exp(-3.4 * since) * band(noise[k], 180, 3200) * 0.36, side)

# The tunnel: wind that comes closer, and a low string under it.
rush = shape([(0, 0), (DIVE - 0.1, 0), (INSIDE, 0.75), (BACK - 0.25, 1), (BACK - 0.02, 1.0), (BACK, 0), (END, 0)])
turning = np.sin(2 * np.pi * 1.7 * t)
for k, side in enumerate((-1, 1)):
    add(0.34 * rush * (1 + 0.35 * side * turning) * band(noise[k], 350, 2600), side * 0.9)
rise = 55 * 2 ** (np.clip((t - DIVE) / (BACK - DIVE), 0, 1) * 1.0)
add(np.tanh(3 * swept(rise) * rush) * 0.13 + 0.05 * rush * swept(rise * 3.01))

# The code going past, glyph by glyph, faster and faster.
at, gap, n = DIVE + 0.25, 0.13, 0
scale = [987.77, 1318.51, 1479.98, 1975.53, 2217.46, 2637.02]
while at < BACK - 0.05:
    s = np.maximum(0, t - at)
    f = scale[(n * 5 + n // 3) % 6]
    add((t >= at) * np.exp(-48 * s) * (np.sin(2 * np.pi * f * s) + 0.4 * np.sin(2 * np.pi * f * 2.76 * s)) * 0.085, 0.85 * np.sin(n * 2.4))
    at, gap, n = at + gap, max(0.032, gap * 0.93), n + 1

# Out: a second, lighter blow, and the Ring's own notes, wide open.
since = np.maximum(0, t - BACK)
on = (t >= BACK) * 1.0
add(np.tanh(1.8 * on * np.exp(-4.2 * since) * swept(40 + 90 * np.exp(-15 * since))) * 0.5)
for k, side in enumerate((-0.9, 0.9)):
    add(on * np.exp(-5 * since) * band(noise[k], 2500, 11000) * 0.16, side)
for f, late, gain, side in ((220, 0, 0.13, 0), (440, 0, 0.17, -0.3), (659.26, 0.11, 0.155, 0.3), (987.77, 0.24, 0.14, -0.2), (1318.51, 0.40, 0.07, 0.4)):
    s = np.maximum(0, t - BACK - late)
    ring = sum(g * np.sin(2 * np.pi * f * k * s) * np.exp(-fall * s) for k, g, fall in ((1, 1, 1.5), (2.01, 0.32, 2.6), (3.98, 0.12, 5)))
    add((t >= BACK + late) * gain * ring * (1 - np.exp(-90 * s)), side)

# A room round it: echoes that thin out, different on each side. The breath before the burst stays dry.
size = int(1.9 * RATE)
k = np.arange(size) / RATE
wet = shape([(0, 0.25), (HOLD - 0.25, 0.1), (HOLD, 0), (BURST, 0.5), (BACK, 0.55), (END, 0.55)])
sides = []
for dry in (left, right):
    room = band(rng.standard_normal(size) * np.exp(-3.4 * k), 250, 5500)
    room /= np.sqrt(np.sum(room ** 2))
    n = len(t) + size
    sides.append(dry + 0.30 * np.fft.irfft(np.fft.rfft(dry * wet, n) * np.fft.rfft(room, n), n)[:len(t)])
sound = np.stack(sides, 1)
hush = shape([(0, 1), (HOLD - 0.004, 1), (HOLD + 0.03, 0.0), (BURST - 0.004, 0.0), (BURST, 1), (END - 1.2, 1), (END, 0)])
sound = np.tanh(sound * hush[:, None] * 1.15)
sound *= 0.89 / np.abs(sound).max()


def write(name, what, rate):
    with tempfile.TemporaryDirectory() as work:
        raw = f"{work}/{name}.wav"
        with wave.open(raw, "wb") as f:
            f.setnchannels(what.shape[1]), f.setsampwidth(2), f.setframerate(RATE)
            f.writeframes((what * 32767).astype("<i2").tobytes())
        subprocess.run(["afconvert", "-f", "m4af", "-d", "aac", "-b", rate, raw, str(OUT / f"{name}.m4a")], check=True)
    print(f"{name}.m4a", (OUT / f"{name}.m4a").stat().st_size // 1024, "KB")


write("RingShow", sound, "160000")
# A notch: a small, dry touch of metal.
k = np.arange(int(0.12 * RATE)) / RATE
click = sum(g * np.sin(2 * np.pi * f * k) * np.exp(-fall * k) for f, g, fall in ((2350, 1, 120), (4120, 0.6, 170), (6890, 0.3, 260))) * (1 - np.exp(-6000 * k))
write("RingTick", (0.7 * click / np.abs(click).max())[:, None], "64000")
for name, a, b in (("draw", 0.7, 1.28), ("breath", 1.34, 1.41), ("burst", 1.42, 1.7), ("tunnel", 3, 4.15), ("out", 4.2, 4.7), ("tail", 6.5, 7.5)):
    part = sound[int(a * RATE):int(b * RATE)]
    print(f"{name:7} rms {np.sqrt((part ** 2).mean()):.3f} peak {np.abs(part).max():.3f}")
