"""Generate the port's own navigation tones for NVPocket.

Only five of the sixteen tones are made here: the quiet tick for an unchanged role, the first-item
and last-item blips, and the rising and falling pairs for entering and leaving a list. They have no
counterpart in the Navigation Sounds add-on's default pack, which is where the eleven role tones
come from; see LICENCES/NOTICE.txt for that attribution and the commit they were taken from.

Run from the repository root:

    python3 tools/make-earcons.py

Each tone is mono, 22.05 kHz, 16-bit and under 100 ms, so it never delays the speech that follows
it. The five together are under 14 KB.
"""



import math, struct, wave, os, random

RATE = 22050
OUT = "/workspace/talking-eye-git/app/src/main/res/raw"

def fade(samples, ms=5):
    n = int(RATE * ms / 1000)
    n = min(n, len(samples)//2)
    for i in range(n):
        g = i / n
        samples[i] *= g
        samples[-1-i] *= g
    return samples

def tone(freq, ms, amp=0.5, attack_ms=3, decay_ms=8):
    n = int(RATE * ms / 1000)
    out = []
    for i in range(n):
        t = i / RATE
        out.append(amp * math.sin(2*math.pi*freq*t))
    fade(out, 5)
    a = int(RATE*attack_ms/1000)
    for i in range(min(a, len(out))):
        out[i] *= i/a
    d = int(RATE*decay_ms/1000)
    for i in range(min(d, len(out))):
        out[-1-i] *= i/d
    return out

def sweep(f1, f2, ms, amp=0.5):
    n = int(RATE * ms / 1000)
    out = []
    phase = 0.0
    for i in range(n):
        f = f1 + (f2-f1) * i / n
        phase += 2*math.pi*f/RATE
        out.append(amp*math.sin(phase))
    return fade(out, 5)

def noise(ms, amp=0.4):
    n = int(RATE*ms/1000)
    random.seed(7)
    return fade([amp*(random.random()*2-1) for _ in range(n)], 2)

def silence(ms):
    return [0.0]*int(RATE*ms/1000)

def mix(a, b):
    n = max(len(a), len(b))
    return [(a[i] if i < len(a) else 0.0) + (b[i] if i < len(b) else 0.0) for i in range(n)]

tones = {
    "tick":     tone(1800, 12, 0.18),
    "first":    tone(320, 55, 0.5),
    "last":     tone(1500, 55, 0.5),
    "list_enter": tone(520, 35, 0.5) + tone(780, 40, 0.5),
    "list_leave": tone(780, 35, 0.5) + tone(520, 40, 0.5),
}

total = 0
for name, samples in tones.items():
    path = os.path.join(OUT, "earcon_%s.wav" % name)
    data = b"".join(struct.pack("<h", max(-32767, min(32767, int(s*32767)))) for s in samples)
    with wave.open(path, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE)
        w.writeframes(data)
    size = os.path.getsize(path)
    total += size
    print("%-14s %6d bytes  %5.0f ms" % (name, size, 1000*len(samples)/RATE))
print("TOTAL %d bytes (%.1f KB)" % (total, total/1024))
