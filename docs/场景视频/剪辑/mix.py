import subprocess as sp,numpy as np,json,pathlib
R=48000
def num(t):return round(R*t)
def audio(path):
 return np.frombuffer(sp.check_output(['ffmpeg','-v','error','-i',path,'-vn','-ar','48000','-ac','2','-f','f32le','-']),dtype='<f4').reshape(-1,2)
def gain(db):return 10**(db/20)
def envelope(x,a,b,edge=.3,db=-6):
 v=x[num(a):num(b)];k=min(num(edge),len(v)//2)
 r=np.full(len(v),gain(db),dtype=np.float32);r[:k]=np.linspace(1,gain(db),k);r[-k:]=r[:k][::-1]
 v*=r[:,None]
music=audio('score/music.wav').copy()
fx=audio('score/fx.wav').copy()
for a,b,db in [(0,4,-2),(27,31,-3),(64,67.8,-7),(74,78.7,-7),(91.55,94.4,-7),(108.8,110.2,-3)]:envelope(music,a,b,.48,db)
for a,b in [(64.5,65.8),(73.62,74.42)]:envelope(fx,a,b,.12,-21)
mix=music+fx*gain(-2)
sounds={s:audio('h3/'+s+'.mp4') for s in ['night','bridge','door','plan','rain','tea']}
def lay(s,t,a,b,db=0,f=.09):
 v=sounds[s][num(a):num(b)].copy()
 k=min(len(v)//2,num(f));v[:k]*=np.linspace(0,1,k)[:,None];v[-k:]*=np.linspace(1,0,k)[:,None]
 mix[num(t):num(t)+len(v)]+=v*gain(db)
lay('night',0,0,6.05,6)
lay('night',6.1,6.1,10.5,8)
lay('night',12.6,7.2,10.1,2)
lay('night',28.9,11.1,13.62,9)
lay('plan',39.7,.22,4.46,7)
lay('plan',53.8,4.6,5.92,4)
lay('plan',58.42,6.37,12.2,6)
lay('door',64,0,3.55,-3)
lay('door',67.55,5.02,8.22,2)
lay('door',74.25,8.22,12.24,-3,.045)
lay('rain',79.82,0,4.92,5,.3)
lay('rain',84.27,.3,4.75,2,.42)
lay('rain',88.15,.39,4.08,3,.36)
lay('rain',91.36,5.07,8.39,-2,.09)
lay('rain',94.68,8.79,12.21,4,.15)
lay('tea',97.86,.4,5.12,8,.28)
lay('bridge',101.9,.45,7.5,-6,.5)
print('pre-normalization',20*np.log10(abs(mix).max()))
pathlib.Path('edit/mix.f32').write_bytes(mix.astype('<f4').tobytes())
cmd=['ffmpeg','-hide_banner','-y','-ar','48000','-ac','2','-f','f32le','-i','edit/mix.f32','-af']
norm='loudnorm=I=-16:TP=-1.7:LRA=11:print_format=json'
s=sp.run(cmd+[norm,'-f','null','-'],stderr=sp.PIPE,check=True).stderr.decode()
data=json.JSONDecoder().raw_decode(s[s.rfind('{'):])[0];print(data)
args=norm+':measured_I={input_i}:measured_TP={input_tp}:measured_LRA={input_lra}:measured_thresh={input_thresh}:offset={target_offset}:linear=true,aresample=48000,atrim=end_sample=5760000'.format(**data)
s=sp.run(cmd+[args,'-c:a','pcm_s24le','edit/master.wav'],stderr=sp.PIPE,check=True).stderr.decode()
print(s[s.rfind('{'):])
