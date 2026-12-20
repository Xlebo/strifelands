#!/usr/bin/env python3
"""
Original music + sound effects for the Clash MVP, synthesised from scratch (no samples, no third-party material).

    python tools/audio/generate_audio.py

Writes 22.05 kHz mono 16-bit WAVs to game/android/src/main/assets/audio/:
    music_menu.wav    16-bar D-minor theme, slow and warm (harp + flute + pad)
    music_battle.wav  32-bar A-minor theme, driving (bass, plucks, strings, lead, drums)
    stinger_win.wav / stinger_lose.wav
    sfx_*.wav

The loops are rendered with a reverb tail that is folded back onto the start, so they repeat seamlessly.
Everything is deterministic (fixed random seed). Edit the note tables below to change the tunes.
"""
import math
import os
import random
import wave

SR = 22050
OUT_DIR = os.path.normpath(os.path.join(
    os.path.dirname(os.path.abspath(__file__)), '..', '..', 'game', 'android', 'src', 'main', 'assets', 'audio'))
TAU = 2 * math.pi
rng = random.Random(7)


def mtof(m):
    return 440.0 * 2 ** ((m - 69) / 12.0)


# ── Voices (each returns a list of float samples) ────────────────────────────


def lead(freq, dur, gain=1.0, bright=1.0):
    """Soft flute/brass-like lead with delayed vibrato."""
    dur *= 0.96
    n = int(dur * SR)
    a, r = int(0.035 * SR), int(min(0.16, dur * 0.5) * SR) or 1
    out, ph = [0.0] * n, 0.0
    for i in range(n):
        t = i / SR
        f = freq * (1 + 0.0045 * math.sin(TAU * 5.3 * t) * min(1.0, t / 0.35))
        ph += TAU * f / SR
        s = math.sin(ph) + 0.38 * bright * math.sin(2 * ph) + 0.16 * bright * math.sin(3 * ph)
        out[i] = s * min(1.0, i / a) * min(1.0, (n - i) / r) * 0.45 * gain
    return out


def harp(freq, dur, gain=1.0):
    """Plucked string: in tune (sine partials), fast-decaying upper partials."""
    n = int(max(dur, 0.25) * SR)
    out, ph = [0.0] * n, 0.0
    for i in range(n):
        t = i / SR
        ph += TAU * freq / SR
        s = (math.sin(ph) + 0.5 * math.sin(2 * ph) * math.exp(-t * 7) + 0.25 * math.sin(3 * ph) * math.exp(-t * 11)
             + 0.1 * math.sin(4 * ph) * math.exp(-t * 16))
        out[i] = s * math.exp(-t * 3.2) * min(1.0, i / (0.002 * SR)) * 0.4 * gain
    return out


def bass(freq, dur, gain=1.0, punch=2.4):
    n = int(dur * SR)
    out, ph = [0.0] * n, 0.0
    r = int(min(0.06, dur * 0.4) * SR) or 1
    for i in range(n):
        t = i / SR
        ph += TAU * freq / SR
        s = math.sin(ph) + 0.45 * math.sin(2 * ph) + 0.2 * math.sin(3 * ph)
        out[i] = s * (0.35 + 0.65 * math.exp(-t * punch)) * min(1.0, i / (0.004 * SR)) * min(1.0, (n - i) / r) * 0.55 * gain
    return out


def pad(freqs, dur, gain=1.0, attack=0.3, release=0.45):
    """Warm string/organ pad: detuned stacked partials."""
    n = int((dur + release) * SR)
    a = int(attack * SR)
    r = int(release * SR)
    hold = int(dur * SR)
    out = [0.0] * n
    for f in freqs:
        for det, w in ((0.997, 0.5), (1.003, 0.5)):
            ph = 0.0
            for i in range(n):
                ph += TAU * f * det / SR
                env = min(1.0, i / a) * (1.0 if i < hold else max(0.0, 1.0 - (i - hold) / r))
                out[i] += (math.sin(ph) + 0.45 * math.sin(2 * ph) + 0.22 * math.sin(3 * ph) + 0.1 * math.sin(4 * ph)) * env * w * 0.11 * gain
    return out


def kick(gain=1.0):
    n = int(0.28 * SR)
    out, ph = [0.0] * n, 0.0
    for i in range(n):
        t = i / SR
        ph += TAU * (46 + 95 * math.exp(-t * 32)) / SR
        out[i] = math.sin(ph) * math.exp(-t * 13) * 0.95 * gain
    return out


def snare(gain=1.0):
    n = int(0.22 * SR)
    out, ph = [0.0] * n, 0.0
    for i in range(n):
        t = i / SR
        ph += TAU * 185 / SR
        out[i] = (rng.uniform(-1, 1) * math.exp(-t * 21) * 0.62 + math.sin(ph) * math.exp(-t * 28) * 0.42) * gain
    return out


def hat(gain=1.0, open_=False):
    n = int((0.16 if open_ else 0.05) * SR)
    out, prev = [0.0] * n, 0.0
    for i in range(n):
        t = i / SR
        x = rng.uniform(-1, 1)
        out[i] = (x - prev) * math.exp(-t * (28 if open_ else 95)) * 0.3 * gain
        prev = x
    return out


def taiko(gain=1.0, pitch=1.0):
    n = int(0.55 * SR)
    out, ph = [0.0] * n, 0.0
    for i in range(n):
        t = i / SR
        ph += TAU * (62 + 55 * math.exp(-t * 14)) * pitch / SR
        out[i] = (math.sin(ph) * math.exp(-t * 6.5) + rng.uniform(-1, 1) * math.exp(-t * 60) * 0.25) * 0.85 * gain
    return out


# ── Mixing helpers ───────────────────────────────────────────────────────────


class Mix:
    def __init__(self, seconds):
        self.n = int(seconds * SR)
        self.buf = [0.0] * self.n

    def add(self, t, samples, gain=1.0):
        s = int(t * SR)
        if s >= self.n:
            return
        end = min(self.n, s + len(samples))
        buf = self.buf
        for i in range(s, end):
            buf[i] += samples[i - s] * gain


def reverb(x, wet=0.16):
    """Small Schroeder reverb (4 combs + 2 allpasses)."""
    n = len(x)
    out = [0.0] * n
    for delay, g in ((0.0297, 0.80), (0.0371, 0.78), (0.0411, 0.76), (0.0437, 0.74)):
        d = int(delay * SR)
        comb = [0.0] * n
        for i in range(n):
            comb[i] = x[i] + (comb[i - d] * g if i >= d else 0.0)
        for i in range(n):
            out[i] += comb[i] * 0.25
    for delay, g in ((0.0050, 0.7), (0.0017, 0.7)):
        d = int(delay * SR)
        ap = [0.0] * n
        for i in range(n):
            xd = out[i - d] if i >= d else 0.0
            yd = ap[i - d] if i >= d else 0.0
            ap[i] = -g * out[i] + xd + g * yd
        out = ap
    return [x[i] * (1 - wet * 0.5) + out[i] * wet for i in range(n)]


def finish_loop(mix, loop_seconds, wet):
    """Reverb, fold the tail back onto the start (seamless loop), normalise."""
    buf = reverb(mix.buf, wet)
    loop_n = int(loop_seconds * SR)
    for i in range(len(buf) - loop_n):
        buf[i] += buf[loop_n + i]
    return normalise(buf[:loop_n])


def normalise(buf, peak=0.82):
    m = max(abs(v) for v in buf) or 1.0
    k = peak / m
    return [math.tanh(v * k * 1.15) / math.tanh(1.15) for v in buf]


def write_wav(name, samples):
    os.makedirs(OUT_DIR, exist_ok=True)
    path = os.path.join(OUT_DIR, name + '.wav')
    with wave.open(path, 'wb') as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(b''.join(int(max(-1.0, min(1.0, v)) * 32767).to_bytes(2, 'little', signed=True) for v in samples))
    peak = max(abs(v) for v in samples)
    rms = math.sqrt(sum(v * v for v in samples) / len(samples))
    print('%-18s %5.1fs  %5.0f KB  peak %.2f  rms %.3f' % (name, len(samples) / SR, os.path.getsize(path) / 1024, peak, rms))


# ── Music: menu theme (D minor, 78 BPM, 16 bars) ─────────────────────────────

# chord = (bass root, [chord tones for pad/arpeggio])
DM, BB, F_, C_, GM, A_ = (
    (38, [50, 53, 57]), (34, [46, 50, 53]), (41, [53, 57, 60]),
    (36, [48, 52, 55]), (43, [55, 58, 62]), (45, [57, 61, 64]))
MENU_CHORDS = [DM, BB, F_, C_, DM, BB, GM, A_, DM, BB, F_, C_, BB, GM, A_, A_]
# melody per bar: (midi, beats); beats sum to 4
MENU_MELODY = [
    [(74, 3), (72, 1)], [(70, 2), (74, 1), (72, 1)], [(69, 3), (72, 1)], [(67, 2), (76, 1), (74, 1)],
    [(74, 2), (77, 1), (76, 1)], [(74, 3), (70, 1)], [(67, 1), (70, 1), (74, 2)], [(73, 2), (76, 1), (73, 1)],
    [(77, 2), (76, 1), (74, 1)], [(74, 1), (77, 1), (74, 1), (70, 1)], [(72, 2), (69, 1), (72, 1)], [(76, 2), (74, 1), (72, 1)],
    [(74, 2), (72, 1), (70, 1)], [(70, 2), (74, 2)], [(76, 1), (73, 1), (69, 2)], [(69, 4)],
]


def make_menu():
    bpm = 78
    beat = 60.0 / bpm
    bars = 16
    loop = bars * 4 * beat
    mix = Mix(loop + 3.0)
    for b, (root, tones) in enumerate(MENU_CHORDS):
        t0 = b * 4 * beat
        mix.add(t0, pad([mtof(m + 12) for m in tones], 4 * beat, 1.0), 0.9)
        mix.add(t0, bass(mtof(root), 2 * beat, 1.0, 1.6), 0.8)
        mix.add(t0 + 2 * beat, bass(mtof(root), 2 * beat, 0.8, 1.6), 0.6)
        # harp arpeggio, eighth notes: up and back down
        arp = [tones[0], tones[1], tones[2], tones[0] + 12, tones[2], tones[1], tones[0] + 12, tones[1]]
        for k, m in enumerate(arp):
            mix.add(t0 + k * beat / 2, harp(mtof(m + 12), beat), 0.34 if k % 2 == 0 else 0.26)
        # melody enters on the second pass of each 4-bar phrase for a gentle build, full from bar 5
        t = t0
        for midi, beats in MENU_MELODY[b]:
            mix.add(t, lead(mtof(midi), beats * beat, 1.0), 0.8 if b >= 2 else 0.6)
            t += beats * beat
        if b % 4 == 0:
            mix.add(t0, taiko(0.55, 0.9), 0.5)
    write_wav('music_menu', finish_loop(mix, loop, 0.30))


# ── Music: battle theme (A minor, 140 BPM, 32 bars = 2 passes of a 16-bar loop) ─

AM, FM, GM2, EM, DMN = (
    (45, [57, 60, 64]), (41, [53, 57, 60]), (43, [55, 59, 62]), (40, [56, 59, 64]), (38, [50, 53, 57]))
BATTLE_CHORDS = [AM, AM, FM, GM2, AM, AM, FM, EM, DMN, DMN, AM, AM, FM, GM2, EM, EM]
BATTLE_MELODY = [
    [(69, 1.5), (72, 0.5), (76, 2)], [(74, 1), (72, 1), (69, 2)], [(72, 1.5), (69, 0.5), (77, 2)], [(76, 1), (74, 1), (71, 2)],
    [(69, 1.5), (72, 0.5), (76, 2)], [(79, 1), (76, 1), (72, 2)], [(77, 1.5), (76, 0.5), (74, 1), (72, 1)], [(71, 1), (68, 1), (71, 1), (76, 1)],
    [(74, 2), (77, 1), (76, 1)], [(74, 1), (72, 1), (69, 2)], [(72, 2), (76, 1), (79, 1)], [(76, 2), (74, 1), (72, 1)],
    [(77, 2), (76, 1), (72, 1)], [(74, 1.5), (71, 0.5), (74, 1), (79, 1)], [(76, 2), (71, 1), (68, 1)], [(71, 2), (68, 2)],
]


def make_battle():
    bpm = 140
    beat = 60.0 / bpm
    bars = 32
    loop = bars * 4 * beat
    mix = Mix(loop + 3.0)
    for b in range(bars):
        second = b >= 16
        root, tones = BATTLE_CHORDS[b % 16]
        t0 = b * 4 * beat
        intro = b < 4
        mix.add(t0, pad([mtof(m + 12) for m in tones], 4 * beat, 1.0, 0.12, 0.3), 0.8 if second else 0.6)
        # driving eighth-note bass, octave pop on the off-beats
        for k in range(8):
            m = root + (12 if k % 4 == 3 else 0)
            mix.add(t0 + k * beat / 2, bass(mtof(m), beat / 2 * 0.9, 1.0, 5.0), 0.78 if k % 2 == 0 else 0.6)
        # sixteenth-note pluck arpeggio, quieter on the first pass
        arp = [tones[0], tones[1], tones[2], tones[1]]
        for k in range(16):
            mix.add(t0 + k * beat / 4, harp(mtof(arp[k % 4] + 12), beat / 2), 0.2 if second else 0.12)
        # drums
        for k in range(4):
            tb = t0 + k * beat
            if k in (0, 2) or (k == 3 and b % 2 == 1 and not intro):
                mix.add(tb, kick(), 0.85 if k != 3 else 0.55)
            if k in (1, 3) and not intro:
                mix.add(tb, snare(), 0.65)
            mix.add(tb, hat(), 0.5)
            mix.add(tb + beat / 2, hat(open_=(k == 3 and second)), 0.4)
        if second and b % 2 == 0:
            mix.add(t0, taiko(0.8), 0.7)
            mix.add(t0 + 2.5 * beat, taiko(0.7, 1.15), 0.5)
        # lead melody: flute-like first pass, doubled an octave up with brighter tone on the second
        t = t0
        for midi, beats in BATTLE_MELODY[b % 16]:
            if b >= 2:
                mix.add(t, lead(mtof(midi), beats * beat, 1.0, 1.0), 0.75)
            if second:
                mix.add(t, lead(mtof(midi + 12), beats * beat, 0.7, 1.4), 0.4)
            t += beats * beat
    write_wav('music_battle', finish_loop(mix, loop, 0.14))


# ── Stingers ─────────────────────────────────────────────────────────────────


def make_stingers():
    # Win: rising A-major fanfare then a held chord
    mix = Mix(4.5)
    for i, m in enumerate([69, 73, 76, 81]):
        mix.add(i * 0.16, lead(mtof(m), 0.5, 1.0, 1.4), 0.9)
        mix.add(i * 0.16, harp(mtof(m - 12), 1.2), 0.5)
    mix.add(0.7, pad([mtof(m) for m in (57, 61, 64, 69)], 1.6, 1.0, 0.05, 0.8), 1.1)
    mix.add(0.7, lead(mtof(88), 1.6, 0.9, 1.2), 0.5)
    mix.add(0.0, taiko(0.9), 0.8)
    mix.add(0.7, taiko(0.9, 1.1), 0.8)
    write_wav('stinger_win', finish_loop_nofold(mix, 4.0, 0.22))
    # Lose: slow falling minor figure
    mix = Mix(5.0)
    for i, m in enumerate([76, 72, 69, 64]):
        mix.add(i * 0.42, lead(mtof(m), 0.7, 0.9, 0.7), 0.8)
    mix.add(1.5, pad([mtof(m) for m in (45, 52, 57, 60)], 2.0, 1.0, 0.1, 1.0), 1.0)
    mix.add(0.0, taiko(0.8, 0.8), 0.7)
    write_wav('stinger_lose', finish_loop_nofold(mix, 4.5, 0.25))


def finish_loop_nofold(mix, seconds, wet):
    buf = normalise(reverb(mix.buf, wet))
    n = int(seconds * SR)
    buf = buf[:n]
    fade = int(0.25 * SR)
    for i in range(fade):
        buf[n - 1 - i] *= i / fade
    return buf


# ── Sound effects ────────────────────────────────────────────────────────────


def lowpassed_noise(n, k):
    out, y = [0.0] * n, 0.0
    for i in range(n):
        y += k * (rng.uniform(-1, 1) - y)
        out[i] = y
    return out


def sfx(name, samples, peak=0.85):
    write_wav('sfx_' + name, normalise(samples, peak))


def make_sfx():
    # UI click
    n = int(0.05 * SR)
    sfx('click', [math.sin(TAU * 880 * i / SR) * math.exp(-i / SR * 70) for i in range(n)], 0.5)

    # Card placed: soft thud + two-note chime
    mix = Mix(0.6)
    mix.add(0, kick(), 0.6)
    mix.add(0.03, harp(mtof(76), 0.4), 0.7)
    mix.add(0.11, harp(mtof(81), 0.4), 0.7)
    sfx('place', mix.buf[:int(0.55 * SR)], 0.8)

    # Melee hit: noise crack + metallic ring
    n = int(0.3 * SR)
    nz = lowpassed_noise(n, 0.5)
    sfx('hit', [nz[i] * math.exp(-i / SR * 45) * 1.3 +
                (math.sin(TAU * 520 * i / SR) + 0.6 * math.sin(TAU * 1130 * i / SR)) * math.exp(-i / SR * 16) * 0.35
                for i in range(n)], 0.8)

    # Bow / crossbow: twang + short whoosh
    n = int(0.3 * SR)
    ph, out = 0.0, []
    nz = lowpassed_noise(n, 0.35)
    for i in range(n):
        t = i / SR
        ph += TAU * (620 - 900 * min(t, 0.12)) / SR
        out.append(math.sin(ph) * math.exp(-t * 20) * 0.7 + nz[i] * math.sin(min(1.0, t / 0.2) * math.pi) * 0.5 * math.exp(-t * 6))
    sfx('bow', out, 0.7)

    # Musket: sharp crack + low thump
    n = int(0.45 * SR)
    nz = lowpassed_noise(n, 0.7)
    sfx('gun', [nz[i] * math.exp(-i / SR * 24) * 1.2 + math.sin(TAU * 78 * i / SR) * math.exp(-i / SR * 14) * 0.8 for i in range(n)], 0.9)

    # Cannon: heavier, longer
    n = int(0.9 * SR)
    nz = lowpassed_noise(n, 0.22)
    sfx('cannon', [nz[i] * math.exp(-i / SR * 6.5) * 1.6 + math.sin(TAU * (52 + 40 * math.exp(-i / SR * 9)) * i / SR) * math.exp(-i / SR * 5) for i in range(n)], 0.95)

    # Minion spit: bubbly upward chirp
    n = int(0.16 * SR)
    ph, out = 0.0, []
    for i in range(n):
        t = i / SR
        ph += TAU * (320 + 2600 * t) / SR
        out.append(math.sin(ph) * math.exp(-t * 14))
    sfx('spit', out, 0.6)

    # Fireball cast: rising whoosh
    n = int(0.6 * SR)
    out, y = [], 0.0
    for i in range(n):
        t = i / SR
        k = 0.05 + 0.6 * (t / 0.6)
        y += k * (rng.uniform(-1, 1) - y)
        out.append(y * math.sin(math.pi * min(1.0, t / 0.6)) ** 1.5)
    sfx('fireball', out, 0.8)

    # Explosion: boomy filtered noise + sub
    n = int(1.3 * SR)
    nz = lowpassed_noise(n, 0.12)
    sfx('explosion', [nz[i] * math.exp(-i / SR * 3.4) * 2.2 + math.sin(TAU * (40 + 50 * math.exp(-i / SR * 8)) * i / SR) * math.exp(-i / SR * 3) * 0.9 for i in range(n)], 0.95)

    # Tower destroyed: long rumble + falling debris crackle
    n = int(2.0 * SR)
    nz = lowpassed_noise(n, 0.1)
    out = []
    for i in range(n):
        t = i / SR
        pop = rng.uniform(-1, 1) * 0.5 if rng.random() < 0.01 * math.exp(-t * 1.2) * 8 else 0.0
        out.append(nz[i] * min(1.0, t / 0.05) * math.exp(-t * 1.6) * 2.0 + pop * math.exp(-t * 1.5) +
                   math.sin(TAU * (36 + 30 * math.exp(-t * 4)) * t) * math.exp(-t * 1.8) * 0.8)
    sfx('tower_destroyed', out, 0.95)


def make_ui_sfx():
    """Own RNG so adding effects never changes the noise (and so the bytes) of the older files."""
    # Denied: two short low buzzes
    n = int(0.3 * SR)
    out = [0.0] * n
    for burst in (0.0, 0.14):
        for i in range(int(0.11 * SR)):
            t = i / SR
            j = int(burst * SR) + i
            out[j] += (math.sin(TAU * 165 * t) + 0.6 * math.sin(TAU * 247 * t) + 0.3 * math.sin(TAU * 330 * t)) * min(1.0, t / 0.005) * math.exp(-t * 14)
    sfx('denied', out, 0.7)
    # Double elixir: rising shimmering chime
    mix = Mix(1.4)
    for k, m in enumerate((76, 81, 88)):
        mix.add(k * 0.11, harp(mtof(m), 0.9), 0.8)
        mix.add(k * 0.11, lead(mtof(m + 12), 0.5, 0.5, 0.6), 0.3)
    sfx('double', mix.buf[:int(1.3 * SR)], 0.8)
    # Zap: a bright electric crack, then a fizzing buzz
    zr = random.Random(21)
    n = int(0.55 * SR)
    out = []
    prev = 0.0
    for i in range(n):
        t = i / SR
        white = zr.uniform(-1, 1)
        crackle = (white - prev) * 0.9                       # crude high-pass: all the brightness
        prev = white
        crack = crackle * math.exp(-t * 22) * 1.6
        fizz = crackle * (0.5 + 0.5 * math.sin(TAU * 38 * t)) * math.exp(-t * 7) * 0.7
        buzz = math.sin(TAU * (210 + 90 * math.exp(-t * 14)) * t) * math.exp(-t * 9) * 0.5
        out.append(crack + fizz + buzz)
    sfx('zap', out, 0.85)


if __name__ == '__main__':
    make_sfx()
    make_stingers()
    make_menu()
    make_battle()
    make_ui_sfx()
