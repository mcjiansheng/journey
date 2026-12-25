import sys,os,glob,math,shutil,subprocess as sp,json
from pathlib import Path
sys.path.insert(0,'lib')
from PIL import Image,ImageFont,ImageDraw,ImageFilter,ImageOps,ImageEnhance
import cv2, numpy as np
from functools import lru_cache
cv2.setNumThreads(2)
W,H=1920,1080
FPS=24
FFMPEG=os.environ.get('FFMPEG') or shutil.which('ffmpeg') or 'ffmpeg'
_pf=glob.glob('/System/Library/AssetsV2/com_apple_MobileAsset_Font*/*/AssetData/PingFang.ttc')
PF=_pf[0] if _pf else r'C:\Windows\Fonts\NotoSansSC-VF.ttf'
ST='/System/Library/Fonts/Supplemental/Songti.ttc' if os.path.exists('/System/Library/Fonts/Supplemental/Songti.ttc') else r'C:\Windows\Fonts\NotoSerifSC-VF.ttf'
_USE_VF=PF.endswith('-VF.ttf')
ink='#172e35'; green='#255f50'; gold='#d59330'; ivory='#fffdf6'
def clamp(t):return min(1,max(0,t))
def lin(t,a,b):return clamp((t-a)/(b-a))
def ease(t,a,b):
 x=lin(t,a,b);return x*x*(3-2*x)
def out(t,a,b):return 1-(1-lin(t,a,b))**3
def mix(a,b,u):return a+(b-a)*u
def plane(w=W,h=H,c=(0,0,0,0)):return Image.new('RGBA',(int(w),int(h)),c)
@lru_cache(500)
def font(size,b=0):
 if _USE_VF:
  f=ImageFont.truetype(ST if b==3 else PF,int(size))
  try:f.set_variation_by_axes([{0:400,1:500,2:650,3:650}[b]])
  except Exception:pass
  return f
 return ImageFont.truetype(ST if b==3 else PF,int(size),index={0:3,1:7,2:11,3:0}[b])
@lru_cache(900)
def letters(s,size,col,b,stroke):
 f=font(size,b); x,y,r,v=f.getbbox(s,anchor='ls')
 im=plane(r-x+stroke*2+4,v-y+stroke*2+4);ImageDraw.Draw(im).text((2+stroke-x,2+stroke-y),s,font=f,fill=col,anchor='ls',stroke_width=stroke,stroke_fill=(0,0,0,190))
 return im
def paste(im,layer,x,y,alpha=1):
 if alpha<=0:return
 if alpha<1:
  layer=layer.convert('RGBA');layer.putalpha(layer.getchannel(3).point(lambda v:int(v*alpha)))
 pos=(round(x),round(y))
 if layer.mode=='RGBA':
  if im.mode=='RGBA':im.alpha_composite(layer,pos)
  else:im.paste(layer,pos,layer)
 else:im.paste(layer,pos)
def txt(im,x,y,s,size=44,col=ink,b=1,anchor='l',alpha=1,stroke=0):
 if not s:return
 p=letters(s,size,col,b,stroke)
 paste(im,p,x-p.width*{'l':0,'m':.5,'r':1}[anchor],y-p.height*.5,alpha)
def rect(im,x,y,w,h,r,fill,edge=None,sw=1):
 ImageDraw.Draw(im).rounded_rectangle((int(x),int(y),int(x+w-1),int(y+h-1)),radius=r,fill=fill,outline=edge,width=sw)
def line(im,pts,c='white',w=3):ImageDraw.Draw(im).line(pts,fill=c,width=w,joint='curve')
@lru_cache(100)
def mask(w,h,r):
 m=Image.new('L',(w*2,h*2),0);ImageDraw.Draw(m).rounded_rectangle((0,0,w*2-1,h*2-1),radius=r*2,fill=255);return m.resize((w,h),Image.Resampling.LANCZOS)
def rounded(im,r):
 p=im.convert('RGBA');p.putalpha(mask(*p.size,r));return p
@lru_cache(50)
def shadow(w,h,r):
 p=plane(w+144,h+144);rect(p,72,84,w,h,r,(5,23,33,80));return p.filter(ImageFilter.GaussianBlur(28))
def panel(im,layer,x,y,alpha=1,r=34):
 if alpha<=0:return
 paste(im,shadow(*layer.size,r),x-72,y-72,alpha)
 paste(im,rounded(layer,r),x,y,alpha)
@lru_cache(25)
def photo(file):return Image.open(file).convert('RGB')
@lru_cache(36)
def avatar(a,d):
 x,y,side={'林':(281,169,117),'周':(409,144,119),'乐':(555,162,113)}[a]
 s=1.68;u=int((x-side/2)*s);v=int((y-side/2)*s);w=int(side*s)
 return rounded(photo('h3/cast.jpg').crop((u,v,u+w,v+w)).resize((d,d),Image.Resampling.LANCZOS),d//2)
names={'林':'小林','周':'小周','乐':'阿乐'}
videos={}
def source(name,t):
 path='h3/'+name+'.mp4' if ('/' not in name and '\\' not in name) else name
 if path not in videos: videos[path]=[cv2.VideoCapture(path),-100,None]
 val=videos[path];cap=val[0];n=max(0,min(round(t*cap.get(5)),int(cap.get(7))-1))
 if val[1]!=n:
  if val[1]>n or n-val[1]>35:cap.set(cv2.CAP_PROP_POS_FRAMES,n)
  else:
   for _ in range(n-val[1]-1):cap.grab()
  ok,fr=cap.read()
  if not ok:raise RuntimeError((path,t,n))
  val[1:]=[n,Image.fromarray(cv2.cvtColor(fr,cv2.COLOR_BGR2RGB))]
 return val[2]
def fit(im,w=W,h=H,cx=.5,cy=.5,zoom=1):
 sw,sh=im.size; k=max(w/sw,h/sh)*zoom;u=round(w/k);v=round(h/k);x=round((sw-u)*cx);y=round((sh-v)*cy)
 return im.crop((x,y,x+u,y+v)).resize((w,h),Image.Resampling.BICUBIC)
def movie(name,t,zoom=1,cx=.5,cy=.5):return fit(source(name,t),zoom=zoom,cx=cx,cy=cy)
@lru_cache(30)
def backdrop(name,t,shade=.48,blur=24):
 im=movie(name,t);im=im.resize((480,270)).filter(ImageFilter.GaussianBlur(blur/4)).resize((W,H),Image.Resampling.BICUBIC)
 return ImageEnhance.Brightness(im).enhance(shade)
def blend(a,b,u):return Image.blend(a,b,clamp(u))
def dissolve(im,c,opacity):return blend(im,Image.new('RGB',im.size,c),opacity)
def label(im,x,y,s,col='white',b=2,size=42):
 txt(im,x+1,y+3,s,size,'#131a21',b,alpha=.5);txt(im,x,y,s,size,col,b)
@lru_cache(4)
def shadebottom():
 a=np.zeros((H,W,4),dtype=np.uint8);a[:,:,3]=(np.linspace(0,1,H)[:,None]**7*205).astype('uint8');return Image.fromarray(a)
def sub(im,s,t,a,b):
 k=ease(t,a,a+.15)*ease(t,b,b-.15)
 if k:
  paste(im,shadebottom(),0,0,k);txt(im,W/2,965,s,57,'white',2,'m',k,2)
def place(im,t,s,small,a,b):
 k=out(t,a,a+.65)*ease(t,b,b-.45)
 if k:
  xx=117-38*(1-k);p=plane(750,170)
  txt(p,0,37,s,58,ivory,3,stroke=1);txt(p,3,114,small,32,'#fff6d9',1,stroke=1)
  paste(im,p,xx,800,k)
def code(n):return next(Path('shots').glob(f'{n:02d}-*.png')).as_posix()
def shot(n):return photo(code(n))
def save(im,file):im.convert('RGB').save(file,quality=92)
