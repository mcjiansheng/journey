import numpy as np
import pathlib
ROOT=pathlib.Path('/Library/Application Support/Logic/EXS Factory Samples')
def load(path,channels):
 a=np.memmap(path,'>i2','r',offset=4096).reshape(-1,channels)
 z=np.max(np.abs(a[:len(a)//32*32].reshape(-1,32*channels)),axis=1)
 nz=np.where(z>1)[0]
 i=np.where(np.diff(nz)>10)[0]
 start=np.r_[nz[0],nz[i+1]]*32
 end=np.r_[nz[i]+1,nz[-1]+1]*32
 return a,start,end
def estimate(x,sr=44100):
 x=x[:int(.85*sr)]
 n=131072
 spec=abs(np.fft.rfft(x*np.hanning(len(x)),n))
 peaks=np.where((spec[1:-1]>spec[2:]) & (spec[1:-1]>spec[:-2]))[0]+1
 peaks=peaks[np.argsort(spec[peaks])[::-1]]
 f0=peaks[0]*sr/n
 q=peaks[(peaks>30*n/sr)&(spec[peaks]>spec[peaks[0]]*.15)][:8]
 f0=min(q)*sr/n if len(q) else f0
 return round(69+12*np.log2(f0/440),2)
if __name__=='__main__':
 for path,c in [(next(ROOT.glob('07 Guitars/02*/*.caf')),1),(next(ROOT.glob('01*/*.caf')),2)]:
  a,b,e=load(path,c)
  print(path,len(b))
  for i,(s,t) in enumerate(zip(b,e)):
   if t-s<5000:continue
   print(i,round(s/44100,2),round((t-s)/44100,2),np.max(abs(a[s:t])),estimate(a[s:t,0]))
