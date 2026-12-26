#!/usr/bin/env python3
"""The two sounds of the Chrome in the hand: Thud (on its bottom) and Pop (a finger on its skin).

Made from nothing but numbers. Run from anywhere on a Mac: python3 mobile/scripts/build-touch-sounds.py
"""
import math, random, struct, subprocess, tempfile, wave
from pathlib import Path

RATE = 44100
OUT = Path(__file__).resolve().parent.parent / "ios/SmartSSI/Chrome"


def sweep(seconds, start, end, bend, fade):
    """A tone that slides from one pitch to another and dies away."""
    phase, out = 0.0, []
    for i in range(int(RATE * seconds)):
        t = i / RATE
        phase += 2 * math.pi * (end + (start - end) * math.exp(-t * bend)) / RATE
        out.append(math.sin(phase) * math.exp(-t * fade) * min(1, t / 0.002))
    return out


def thud():
    random.seed(4)
    body = sweep(0.5, 150, 58, 26, 11)
    low = 0.0
    for i in range(len(body)):
        # The slap of it, muffled, over the weight.
        low += (random.uniform(-1, 1) - low) * 0.09
        body[i] = body[i] * 0.8 + low * 1.5 * math.exp(-i / RATE * 34)
    return body


def pop():
    return [a * 0.8 + b * 0.18 for a, b in zip(sweep(0.16, 260, 620, 30, 34), sweep(0.16, 520, 1240, 30, 60))]


for name, sound in (("Thud", thud()), ("Pop", pop())):
    top = max(abs(x) for x in sound)
    with tempfile.TemporaryDirectory() as folder:
        plain = Path(folder) / "a.wav"
        with wave.open(str(plain), "wb") as file:
            file.setnchannels(1); file.setsampwidth(2); file.setframerate(RATE)
            file.writeframes(b"".join(struct.pack("<h", int(x / top * 0.8 * 32767)) for x in sound))
        subprocess.run(["afconvert", "-f", "m4af", "-d", "aac", "-b", "96000", str(plain), str(OUT / f"{name}.m4a")], check=True)
    print(name, (OUT / f"{name}.m4a").stat().st_size, "bytes")
