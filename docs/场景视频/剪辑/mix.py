import os, subprocess as sp, numpy as np, json, pathlib, shutil
FFMPEG = os.environ.get('FFMPEG') or shutil.which('ffmpeg') or 'ffmpeg'
R = 48000
def num(t): return round(R * t)
def audio(path):
    return np.frombuffer(
        sp.check_output([FFMPEG, '-v', 'error', '-i', path, '-vn', '-ar', '48000', '-ac', '2', '-f', 'f32le', '-']),
        dtype='<f4'
    ).reshape(-1, 2)
def gain(db): return 10 ** (db / 20)
def envelope(x, a, b, edge=.3, db=-6):
    v = x[num(a):num(b)]
    k = min(num(edge), len(v) // 2)
    r = np.full(len(v), gain(db), dtype=np.float32)
    r[:k] = np.linspace(1, gain(db), k)
    r[-k:] = r[:k][::-1]
    v *= r[:, None]

music = audio('score/music.wav').copy()
fx = audio('score/fx.wav').copy()

# Duck music cleanly under all dialogue and key pauses
for a, b, db in [
    (0, 4, -2),
    (27.5, 31.8, -3),
    (64.2, 67.9, -7),
    (76.4, 80.0, -7),
    (91.6, 94.9, -7),
    (108.6, 110.0, -3),
]:
    envelope(music, a, b, .45, db)

# Protect spoken lines from overlapping FX
for a, b in [(64.3, 67.8), (76.5, 80.0), (91.5, 94.9)]:
    envelope(fx, a, b, .12, -21)

mix = music + fx * gain(-2)
sounds = {s: audio('h3/' + s + '.mp4') for s in ['night', 'bridge', 'ale_door', 'plan', 'rain', 'walk', 'tea']}

def lay(s, t, a, b, db=0, f=.09):
    v = sounds[s][num(a):num(b)].copy()
    k = min(len(v) // 2, num(f))
    if k > 0:
        v[:k] *= np.linspace(0, 1, k)[:, None]
        v[-k:] *= np.linspace(1, 0, k)[:, None]
    start = num(t)
    end = min(len(mix), start + len(v))
    mix[start:end] += v[:end - start] * gain(db)

# Intro (0-32s)
lay('night', 0, 0, 6.05, 6)
lay('night', 6.1, 6.1, 10.5, 8)
lay('night', 12.6, 7.2, 10.1, 2)
lay('night', 28.0, 11.1, 13.62, 9)

# Before (32-64s)
lay('plan', 38.4, 0.55, 3.35, 7)
lay('plan', 54.0, 4.6, 5.92, 4)
lay('plan', 59.6, 6.6, 11.0, 6)

# Doorway (64-80s) — new ale_door.mp4 with Xiao Zhou asking & Ale answering!
lay('ale_door', 64.0, 0.0, 4.0, -1, 0.06)
lay('ale_door', 68.0, 4.35, 6.55, 2, 0.08)
lay('ale_door', 75.9, 8.20, 12.25, -1, 0.05)

# Wet (80-102s) — rain, sequential edit, Ale "那我们先去喝茶！", new walk.mp4, tea.mp4
lay('rain', 79.85, 0.0, 4.2, 5, 0.25)
lay('rain', 84.0, 0.3, 4.7, 2, 0.35)
lay('rain', 88.2, 0.35, 3.6, 3, 0.30)
lay('rain', 91.6, 5.07, 8.37, -2, 0.08)
lay('walk', 94.85, 0.40, 4.15, 6, 0.15)
lay('tea', 98.45, 0.40, 4.15, 8, 0.25)

# End (102-120s)
lay('bridge', 101.9, 0.45, 7.5, -6, 0.5)

print('pre-normalization', 20 * np.log10(abs(mix).max()))
pathlib.Path('edit/mix.f32').write_bytes(mix.astype('<f4').tobytes())
cmd = [FFMPEG, '-hide_banner', '-y', '-ar', '48000', '-ac', '2', '-f', 'f32le', '-i', 'edit/mix.f32', '-af']
norm = 'loudnorm=I=-16:TP=-1.7:LRA=11:print_format=json'
s = sp.run(cmd + [norm, '-f', 'null', '-'], stderr=sp.PIPE, check=True).stderr.decode()
data = json.JSONDecoder().raw_decode(s[s.rfind('{'):])[0]
print(data)
args = (norm + ':measured_I={input_i}:measured_TP={input_tp}:measured_LRA={input_lra}:measured_thresh={input_thresh}:offset={target_offset}:linear=true,aresample=48000,atrim=end_sample=5760000').format(**data)
s = sp.run(cmd + [args, '-c:a', 'pcm_s24le', 'edit/master.wav'], stderr=sp.PIPE, check=True).stderr.decode()
print(s[s.rfind('{'):])
