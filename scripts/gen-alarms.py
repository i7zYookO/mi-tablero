"""Genera los sonidos de alarma de los workflows (sounds/alarm-01.wav ... alarm-12.wav).
Todo es sintetizado aquí mismo (sin grabaciones de nadie). Se usan en la web y dentro del APK.
Uso: python3 scripts/gen-alarms.py"""
import os, wave
import numpy as np

SR = 22050
OUT = os.path.join(os.path.dirname(__file__), "..", "sounds")

def buf(sec): return np.zeros(int(SR * sec))

def osc(kind, f, n, f2=None):
    t = np.arange(n) / SR
    if f2 is None: ph = 2 * np.pi * f * t
    else:
        k = np.log(f2 / f) / (n / SR)
        ph = 2 * np.pi * f * (np.exp(k * t) - 1) / k
    s = np.sin(ph)
    if kind == "square": s = np.sign(s) * 0.6
    elif kind == "tri": s = 2 / np.pi * np.arcsin(s)
    elif kind == "saw": s = 2 * ((ph / (2 * np.pi)) % 1) - 1; s *= 0.5
    return s

def env(n, a=0.005, decay=None, sustain=True):
    t = np.arange(n) / SR
    e = np.minimum(1, t / max(a, 1e-4))
    if decay: e *= np.exp(-t / decay)
    r = min(n, int(SR * 0.012))  # sin chasquidos al final
    if r: e[-r:] *= np.linspace(1, 0, r)
    return e

def mix(*xs):
    n = max(len(x) for x in xs); o = np.zeros(n)
    for x in xs: o[: len(x)] += x
    return o

def add(b, at, s, v=0.5):
    i = int(at * SR); j = min(len(b), i + len(s)); b[i:j] += s[: j - i] * v

def note(kind, f, d, decay=None, f2=None, a=0.005):
    n = int(SR * d); return osc(kind, f, n, f2) * env(n, a, decay)

def bell(f, d, decay=0.5):
    n = int(SR * d); s = np.zeros(n)
    for m, v in ((1, 1), (2.76, .45), (5.4, .25), (8.9, .1)): s += osc("sine", f * m, n) * v * env(n, .002, decay / m ** .5)
    return s / 1.8

def noise(d, decay=0.05):
    n = int(SR * d); return np.random.default_rng(7).uniform(-1, 1, n) * env(n, .001, decay)

def save(i, b, name):
    b = b / (np.max(np.abs(b)) or 1) * 0.85
    path = os.path.join(OUT, "alarm-%02d.wav" % i)
    with wave.open(path, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes((b * 32767).astype("<i2").tobytes())
    print(path, name)

N = {}
# 1 Clásica: bip-bip, bip-bip
b = buf(2.0)
for k, t in enumerate((0, .2, .7, .9)): add(b, t, note("square", 880, .13))
N[1] = (b, "Clásica")
# 2 Digital: cuatro bips rápidos, dos veces
b = buf(2.0)
for r in (0, .8):
    for k in range(4): add(b, r + k * .11, note("square", 2000, .07), .45)
N[2] = (b, "Digital")
# 3 Campanas
b = buf(2.4)
for t, f in ((0, 659), (.35, 523), (.7, 784), (1.05, 659)): add(b, t, bell(f, 1.2, .6), .6)
N[3] = (b, "Campanas")
# 4 Suave: acorde que crece
b = buf(2.4)
for k, f in enumerate((523, 659, 784, 1047)): add(b, k * .22, note("sine", f, 1.6 - k * .2, decay=.7, a=.12), .35)
N[4] = (b, "Suave")
# 5 Marimba
b = buf(2.0)
for k, f in enumerate((587, 659, 880, 988, 880, 1175)): add(b, k * .16, mix(note("sine", f, .5, decay=.12), note("sine", f * 4, .2, decay=.03) * .3), .6)
N[5] = (b, "Marimba")
# 6 Sirena
b = buf(2.0); add(b, 0, note("sine", 600, .75, f2=1300, a=.05), .5); add(b, .75, note("sine", 1300, .75, f2=600), .5)
N[6] = (b, "Sirena")
# 7 Arcade
b = buf(2.0)
for r in (0, .75):
    for k, f in enumerate((1047, 1319, 1568, 2093)): add(b, r + k * .08, note("square", f, .08), .35)
    add(b, r + .34, note("square", 2093, .22, decay=.12), .35)
N[7] = (b, "Arcade")
# 8 Despertador: timbre que vibra
b = buf(2.2)
for k in range(22): add(b, k * .045, mix(note("tri", 1450 if k % 2 else 1650, .04), noise(.03, .01) * .15), .5)
N[8] = (b, "Despertador")
# 9 Pulso grave
b = buf(2.0)
for k in range(3):
    n = int(SR * .35); s = osc("sine", 440, n) * env(n, .03, .3) * (1 + .4 * np.sin(2 * np.pi * 18 * np.arange(n) / SR))
    add(b, k * .45, s, .55)
N[9] = (b, "Pulso")
# 10 Gotas
b = buf(2.0)
for t, f in ((0, 1500), (.18, 1200), (.32, 1700), (.55, 1300), (.7, 1600), (1.0, 1400)): add(b, t, note("sine", f, .12, f2=f * .35, decay=.05), .55)
N[10] = (b, "Gotas")
# 11 Ascenso: escalera de notas
b = buf(2.2)
for k, f in enumerate((523, 587, 659, 784, 880, 1047, 1175, 1319)): add(b, k * .13, note("tri", f, .3, decay=.12), .5)
N[11] = (b, "Ascenso")
# 12 Cristal
b = buf(2.2)
for t, f in ((0, 2093), (.12, 3136), (.24, 2637), (.5, 2093), (.62, 3136), (.74, 3520)): add(b, t, mix(note("sine", f, .9, decay=.25), note("sine", f * 1.5, .5, decay=.1) * .2), .35)
N[12] = (b, "Cristal")

if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    for i in sorted(N): save(i, *N[i])
