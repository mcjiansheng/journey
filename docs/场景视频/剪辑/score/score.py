"""同行 · 人形攻略机下岗记 — synced UI effects (pure Python + NumPy + FFmpeg)."""
import os, math, subprocess, re, shutil, pathlib
import numpy as np

OUT = pathlib.Path(__file__).resolve().parent
FFMPEG = os.environ.get('FFMPEG') or shutil.which('ffmpeg') or 'ffmpeg'
SR = 48000
N = 120 * SR
pi = math.pi
rng = np.random.default_rng(41308)

def r(a, b): return rng.uniform(a, b)
def secs(d): return np.arange(round(d * SR)) / SR
def freq(n): return 440 * 2 ** ((n - 69) / 12)
def norm(x, d=.215):
    return x / max(1e-8, np.sqrt(np.mean(x[:round(d * SR)] ** 2)))
def filter_audio(x, lo=0, hi=20000, rate=SR):
    n = 2 ** (len(x) + 127).bit_length()
    f = np.fft.rfftfreq(n, 1 / rate)
    g = 1 / np.sqrt(1 + (f / hi) ** 6)
    if lo: g /= np.sqrt(1 + (lo / np.maximum(f, 1)) ** 4)
    return np.fft.irfft(np.fft.rfft(x, n) * g, n)[:len(x)]
def noise(t, lo, hi):
    return norm(filter_audio(rng.normal(size=len(t)), lo, hi))
def fade(t, d, tail):
    return np.cos(np.clip((t - d) / tail, 0, 1) * (pi / 2)) ** 2
def put(track, start, x, level, pan=0):
    i = round(start * SR)
    if i < 0: x = x[-i:]; i = 0
    x = x[:N - i]
    track[i:i + len(x), 0] += x * (level * math.sqrt(1 - pan))
    track[i:i + len(x), 1] += x * (level * math.sqrt(1 + pan))
def room(track, mix, rt):
    for c in range(2):
        t = secs(rt * 1.1)
        ir = filter_audio(rng.normal(size=len(t)), 200, 4500) * np.exp(-6.91 * t / rt) * np.clip((t - .018) / .065, 0, 1)
        ir /= np.linalg.norm(ir)
        for delay, amp in zip([.019, .029, .037, .052, .069], [.59, -.46, .31, .32, -.23]):
            ir[round((delay + r(-.003, .003)) * SR)] += amp
        x = track[:, c] * .62 + track[:, 1 - c] * .38
        n = 131072; step = n - len(ir)
        kernel = np.fft.rfft(ir, n)
        for i in range(0, len(x), step):
            y = np.fft.irfft(np.fft.rfft(x[i:i + step], n) * kernel, n)
            track[i:i + n, c] += y[:N - i] * mix
def write(name, track, target):
    track[-int(.44 * SR):] *= np.linspace(1, 0, int(.44 * SR))[:, None] ** 2
    track = track.astype('<f4')
    ff = [FFMPEG, '-hide_banner', '-nostats', '-f', 'f32le', '-ar', str(SR), '-ac', '2', '-i', '-']
    stats = subprocess.run(ff + ['-af', 'ebur128=peak=true', '-f', 'null', '-'], input=track.tobytes(), capture_output=True, check=True).stderr.decode().split('Summary:')[-1]
    measured = float(re.search(r'I:\s+(-?[\d.]+)', stats)[1])
    peak = float(re.search(r'Peak:\s+(-?[\d.]+)', stats)[1])
    gain = target - measured
    print(name, 'raw LUFS, peak, gain:', measured, peak, gain, flush=True)
    x = track * 10 ** (gain / 20)
    over = np.abs(x) > .5
    x[over] = np.sign(x[over]) * (.5 + .32 * np.tanh((abs(x[over]) - .5) / .32))
    print('peak rounded samples:', over.sum(), 'peak', 20 * np.log10(np.max(abs(x))), flush=True)
    subprocess.run(ff + ['-v', 'error', '-y', '-c:a', 'pcm_s24le', str(OUT / (name + '.wav'))], input=x.tobytes(), check=True)

def effects():
    track = np.zeros((N, 2), 'f')
    def sound(s, x, v, p=0, d=.05): put(track, s, norm(x, d), v, p)
    def pop(s, f, v, p=0):
        t = secs(.175)
        sound(s, np.sin(2 * pi * (f * t + f * .0045 * (1 - np.exp(-t / .007)))) * np.exp(-t / .024) * (1 - np.exp(-t / .001)), v, p)
    def bell(s, f, v, p):
        t = secs(.61)
        z = 2 * pi * f * t
        x = (np.sin(z) + .14 * np.sin(2.007 * z) * np.exp(-19 * t) + .06 * np.sin(3.51 * z) * np.exp(-30 * t))
        sound(s, x * np.exp(-t / .095) * (1 - np.exp(-t / .003)) * fade(t, .49, .10), v, p)

    # Notification / UI confirmation chimes aligned to the revised cut
    for s, n1, n2, v in [
        (5.96, 76, 81, 0.96),   # Zhou msg 1
        (7.36, 74, 79, 0.65),   # Zhou msg 2
        (34.30, 74, 79, 0.72),  # Invite card sent to group
        (36.40, 74, 81, 0.86),  # Zhou: "宝石山我来排！"
        (50.30, 74, 78, 0.75),  # Zhou clicks "完成"
        (54.20, 76, 81, 0.82),  # Lin receives synced Baoshishan
        (71.85, 73, 78, 0.78),  # Ale opens Day 1
        (84.05, 73, 76, 0.78),  # Lin: "西湖骑行挪到明天吧。"
        (88.35, 73, 78, 0.80),  # Ale sees Longjing Tea next
        (110.65, 76, 81, 0.94), # Ale: "下次去哪？这次我来建旅程。"
    ]:
        pop(s, 375, .018 * v, -.08)
        bell(s + .014, freq(n1), .063 * v, -.09)
        bell(s + .117, freq(n2), .047 * v, .1)

    # Send swoosh only for Lin's "截图了。" (no send at 30.8s because she pauses mid-draft!)
    for s in (113.15,):
        t = secs(.34)
        sound(s, np.sin(2 * pi * (430 * t + 480 * (t - .075 * (1 - np.exp(-t / .075))))) * np.sin(pi * np.clip(t / .19, 0, 1)) ** 2 * np.exp(-12 * t), .040, .14)
        pop(s, 260, .034, .09)

    # Chat scroll swipes
    for s, pan in [(11.1, -1), (15.2, 1)]:
        t = secs(.32)
        x = noise(t, 630, 3200) * np.sin(pi * t / .32) ** 3
        sound(s, x * (1 - t / .32), .015, -pan * .34, .32)
        sound(s, x * t / .32, .015, pan * .34, .32)

    # Typing clicks: memo items + "几点？哪个入口？" (18.35..21.8), then half-typed "所以我们几点到" (28.25..29.75)
    for s, offsets in [
        (18.35, [0, .13, .26, .95, 1.09, 1.78, 1.92, 2.06, 2.52, 2.66, 2.81, 2.95, 3.10, 3.24, 3.39, 3.53]),
        (28.25, [0, .15, .31, .48, .66, .84, 1.05, 1.24, 1.42]),
    ]:
        for off in offsets:
            t = secs(.086)
            f = r(435, 650)
            x = (noise(t, 860, 4100) * np.exp(-t / .005) * .65 + np.sin(2 * pi * f * t) * np.exp(-t / .009) + .37 * np.sin(2 * pi * f * 2.65 * t) * np.exp(-t / .004))
            sound(s + off, x * (1 - np.exp(-t / .0005)), r(.014, .023), r(-.2, .2), .036)

    # Camera shutter at 109.2s (Broken Bridge selfie)
    for off, v, lo, hi, d in [(0, .029, 900, 5300, .009), (.014, .061, 550, 6800, .018), (.027, .038, 250, 2600, .019), (.116, .056, 650, 4900, .021), (.14, .038, 300, 3300, .013), (.159, .025, 230, 1400, .026)]:
        t = secs(.19)
        x = (noise(t, lo, hi) + np.sin(2 * pi * r(170, 360) * t) * .54) * np.exp(-t / d) * (1 - np.exp(-t / .00045))
        sound(109.2 + off, x, v, r(-.09, .09), .035)

    room(track, .105, .50)
    write('fx', track, -24)

if __name__ == '__main__':
    effects()
