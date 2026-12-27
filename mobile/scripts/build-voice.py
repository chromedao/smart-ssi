#!/usr/bin/env python3
"""The voice of the Chrome: a throat, some breath and a mouth that changes shape, made from nothing but numbers.

It imitates nobody. Each sound has a few takes, so that it never laughs twice the same way.
Run from anywhere on a Mac: python3 mobile/scripts/build-voice.py
"""
import math, random, struct, subprocess, tempfile, wave
from pathlib import Path

RATE = 44100
OUT = Path(__file__).resolve().parent.parent / "ios/SmartSSI/Chrome/Voice"
# The mouth: three resonances, in Hz, for an adult. A smaller body moves them up.
MOUTH = {"a": (800, 1250, 2600), "i": (310, 2250, 3000), "e": (470, 1950, 2700), "o": (460, 860, 2500),
         "u": (330, 760, 2300), "x": (520, 1450, 2500), "m": (260, 950, 2200)}
WIDTH = (80, 110, 170, 260)
# Pitch in Hz, size of the body, breath, roughness and speed: a small, quick creature.
VOICE = dict(pitch=430, size=1.38, breath=1.0, rough=0.012, pace=1.10)


def laugh(starts, vowel, high, low, long=0.085, loud=1.0):
    """Puffs of breath, each one opening on a short voiced note that drops."""
    keys, n = [], len(starts)
    for k, t in enumerate(starts):
        f = high + (low - high) * k / max(1, n - 1)
        f *= (1.0, 1.06, 0.97, 1.03)[k % 4]
        v = loud * (1 - 0.45 * k / n) * (1.0, 0.86, 1.0, 0.8)[k % 4]
        keys += [(t, f * 1.12, 0, 0.0, vowel), (t + 0.022, f * 1.14, 0.0, 0.62 * v, vowel), (t + 0.048, f * 1.18, 0.75 * v, 0.26 * v, vowel),
                 (t + 0.066, f * 1.12, v, 0.06, vowel), (t + long, f * 0.98, 0.55 * v, 0.07, vowel), (t + long + 0.035, f * 0.9, 0, 0.05 * v, "x")]
    return keys + [(starts[-1] + long + 0.1, low * 0.9, 0, 0, "x")]

# time s, pitch (1 = the voice's own), throat, breath, mouth
SOUNDS = {
    "giggle": [
        laugh([0, .145, .275, .40, .53], "i", 1.32, 1.05),
        laugh([0, .13, .27, .39], "i", 1.18, 1.36),
        laugh([0, .16, .29, .41, .52, .66], "e", 1.42, 1.08),
    ],
    "laugh": [
        laugh([0, .17, .33, .485, .64, .80, .975, 1.17], "a", 1.45, 0.92, 0.1),
        laugh([0, .15, .30, .46, .61, .79, .99], "a", 1.28, 1.04, 0.1),
    ],
    "oh": [
        [(0, 1.0, 0, 0.06, "o"), (.05, 1.12, .8, .04, "o"), (.13, 1.52, 1, .02, "o"), (.22, 1.4, .8, .02, "o"), (.36, 1.05, .3, .04, "u"), (.44, .98, 0, .0, "u")],
        [(0, 1.1, 0, 0.06, "o"), (.04, 1.2, .8, .04, "o"), (.12, 1.35, 1, .02, "o"), (.24, 1.72, .7, .03, "u"), (.33, 1.8, 0, .02, "u")],
    ],
    "whoa": [
        [(0, .95, 0, 0, "u"), (.06, 1.0, .7, .02, "u"), (.17, 1.3, 1, .02, "o"), (.32, 1.75, 1, .03, "a"), (.46, 1.6, .95, .03, "a"), (.62, 1.72, .8, .04, "o"), (.8, 1.2, .35, .06, "o"), (.92, 1.0, 0, 0, "u")],
        [(0, 1.0, 0, 0, "u"), (.05, 1.08, .7, .02, "u"), (.15, 1.5, 1, .02, "o"), (.27, 1.3, .95, .03, "a"), (.40, 1.62, 1, .03, "a"), (.53, 1.36, .9, .03, "o"), (.7, 1.05, .35, .05, "o"), (.8, .95, 0, 0, "u")],
    ],
    "ouch": [
        [(0, 1.3, 0, 0, "a"), (.025, 1.6, 1, .06, "a"), (.11, 1.5, 1, .03, "a"), (.2, 1.22, .7, .03, "o"), (.31, .98, .3, .05, "u"), (.39, .9, 0, 0, "u")],
        [(0, 1.2, 0, 0, "a"), (.025, 1.42, 1, .10, "a"), (.09, 1.36, 1, .04, "a"), (.17, 1.55, .8, .03, "i"), (.29, 1.2, .3, .05, "i"), (.37, 1.1, 0, 0, "i")],
    ],
    "mmm": [
        [(0, .92, 0, 0, "m"), (.12, .98, .8, .01, "m"), (.35, 1.2, 1, .01, "m"), (.62, 1.04, .9, .01, "m"), (.9, .86, .5, .02, "m"), (1.1, .8, 0, .10, "x"), (1.35, .8, 0, 0, "x")],
        [(0, 1.05, 0, 0, "m"), (.1, 1.1, .8, .01, "m"), (.3, .96, 1, .01, "m"), (.55, 1.16, .9, .01, "m"), (.85, .9, .4, .02, "m"), (1.0, .85, 0, 0, "m")],
    ],
    "hmph": [[(0, 1.05, 0, 0, "m"), (.03, 1.12, .9, .0, "m"), (.13, .92, .8, .0, "m"), (.17, .85, 0, .05, "m"), (.20, .8, 0, .55, "x"), (.30, .8, 0, .18, "x"), (.40, .8, 0, 0, "x")]],
    "dizzy": [[(0, 1.1, 0, 0, "u"), (.08, 1.25, .8, .02, "u"), (.26, .92, .9, .02, "o"), (.44, 1.2, .9, .02, "u"), (.64, .84, .85, .03, "o"), (.86, 1.08, .75, .03, "u"), (1.1, .74, .6, .05, "x"), (1.35, .62, 0, .04, "u"), (1.45, .6, 0, 0, "u")]],
}
# How loud each one is, next to the others.
LEVEL = {"mmm": .13, "hmph": .15, "laugh": .24}


def make(keys, voice, seed):
    dice = random.Random(seed)
    keys = [(t / voice["pace"],) + tuple(rest) for t, *rest in keys]
    keys = [(t, f, v, b, MOUTH[m] if isinstance(m, str) else m) for t, f, v, b, m in keys]
    n = int(RATE * (keys[-1][0] + 0.03)); out = [0.0] * n
    phase = drift = flow0 = air = 0.0; k = 0; shimmer = 1.0
    y1 = [0.0] * 4; y2 = [0.0] * 4; co = [(0, 0, 0)] * 4; STEP = 32
    f0 = throat = breath = 0.0
    for i in range(n):
        if i % STEP == 0:
            t = i / RATE
            while k < len(keys) - 2 and t >= keys[k + 1][0]: k += 1
            a, b = keys[k], keys[k + 1]
            s = min(1, max(0, (t - a[0]) / max(1e-4, b[0] - a[0]))); s = s * s * (3 - 2 * s)
            drift += (dice.gauss(0, 1) - drift) * 0.05
            f0 = voice["pitch"] * (a[1] + (b[1] - a[1]) * s) * (1 + voice["rough"] * drift * 3 + 0.008 * math.sin(38 * t))
            throat = a[2] + (b[2] - a[2]) * s; breath = (a[3] + (b[3] - a[3]) * s) * voice["breath"]
            shape = [(p + (q - p) * s) * voice["size"] for p, q in zip(a[4], b[4])] + [3700 * voice["size"]]
            shape[0] = max(shape[0], f0 * 1.02)  # a high voice opens its mouth to follow
            for j in range(4):
                r = math.exp(-math.pi * WIDTH[j] * (1.3 if j else 1.5) / RATE); c = -r * r
                d = 2 * r * math.cos(2 * math.pi * shape[j] / RATE); co[j] = (1 - d - c, d, c)
        phase += f0 / RATE
        if phase >= 1: phase -= 1; shimmer = 1 + dice.gauss(0, 1) * voice["rough"] * 4
        # The throat opens slowly and closes fast.
        if phase < 0.42: flow = 0.5 - 0.5 * math.cos(math.pi * phase / 0.42)
        elif phase < 0.62: flow = math.cos(math.pi / 2 * (phase - 0.42) / 0.20)
        else: flow = 0.0
        beat = (flow - flow0) * RATE / (f0 * 9); flow0 = flow
        air += (dice.uniform(-1, 1) - air) * 0.55
        x = throat * shimmer * beat + breath * air * 0.9 * (0.55 + 0.45 * flow if throat > 0.05 else 1)
        for j in range(4):
            g, d, c = co[j]; y = g * x + d * y1[j] + c * y2[j]; y2[j] = y1[j]; y1[j] = x = y
        out[i] = x
    e = min(len(out), 260)
    for i in range(e): out[i] *= i / e if i < 40 else 1; out[-1 - i] *= i / e
    for _ in range(2):   # no rumble
        mean = 0.0
        for i, v in enumerate(out): mean += (v - mean) * 0.02; out[i] = v - mean
    dull = 0.0
    for i, v in enumerate(out): dull += (v - dull) * 0.2; out[i] = v + 2.6 * (v - dull)   # clear on a small speaker
    return out

def loudness(x):
    w = int(RATE * 0.05); return max(math.sqrt(sum(v * v for v in x[i:i + w]) / w) for i in range(0, max(1, len(x) - w), w // 2))


OUT.mkdir(exist_ok=True)
for k, (sound, takes) in enumerate(SOUNDS.items()):
    for n, keys in enumerate(takes):
        x = make(keys, VOICE, 7 + k + 20 * n)
        gain = LEVEL.get(sound, .21) / loudness(x)
        x = [math.tanh(v * gain * 1.15) / 1.15 for v in x]
        name = f"Voice-{sound}-{n + 1}"
        with tempfile.TemporaryDirectory() as folder:
            plain = Path(folder) / "a.wav"
            with wave.open(str(plain), "wb") as file:
                file.setnchannels(1); file.setsampwidth(2); file.setframerate(RATE)
                file.writeframes(b"".join(struct.pack("<h", int(max(-1, min(1, v)) * 32767)) for v in x))
            subprocess.run(["afconvert", "-f", "m4af", "-d", "aac", "-b", "96000", str(plain), str(OUT / f"{name}.m4a")], check=True)
        print(name, f"{len(x) / RATE:.2f} s", (OUT / f"{name}.m4a").stat().st_size, "bytes")
