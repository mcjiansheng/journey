from graphics import *
takes=[str(p) for p in sorted(Path('shots/hi').glob('*/*.mp4'))]
def take(n,t):return source(takes[n-1],t)
def detail(p,y,h,w=960,x=0,width=780):
 return p.crop((x,round(y),x+width,round(y)+h)).resize((w,round(h*w/width)),Image.Resampling.LANCZOS)
def phone(im,p,x,y,w,opacity=1):
 h=round(w*1688/780);b=round(w/42);box=plane(w+b*2,h+b*2,'#1c282b')
 paste(box,rounded(p.resize((w,h),Image.Resampling.LANCZOS),int(w*.062)),b,b);panel(im,box,x-b,y-b,opacity,int(w*.08))
def poi(im,x,y,w,h,t,a,b):
 k=ease(t,a,a+.2)*ease(t,b,b-.18)
 if k:
  z=plane(w+12,h+12);rect(z,5,5,w,h,21,(254,200,92,22),'#ef9e32',6);paste(im,z,x-5,y-5,k)
def invite(t):
 u=out(t,32,32.5);im=backdrop('night',4,.57,26).copy()
 if t<35.1:
  a=shot(1).crop((39,39,741,1120));p=detail(a,0,1081,608,0,702)
  panel(im,p,251,77+(1-u)*80,u)
 else:
  p=shot(2).crop((39,39,741,900));p=detail(p,0,861,651,0,702)
  panel(im,p,221,77);q=shot(2).crop((96,1480,675,1599));panel(im,q.resize((651,134)),221,893,out(t,35.2,35.5),23)
 mark(im,1019,176,89);txt(im,1136,217,'同行',72,ivory,3)
 bubble(im,t,32.34,'林','这次，咱们一起排吧。',1752,337,True,sz=49)
 if t>=36.1:
  k=out(t,36.1,36.55);card=plane(600,196,ivory);mark(card,29,40,115)
  txt(card,176,70,'元旦杭州三日',49,ink,2);txt(card,178,134,'邀请你加入旅程',34,green,1)
  panel(im,card,1016,560+(1-k)*45,k,32)
 bubble(im,t,38.64,'周','宝石山我来排！',1020,796,sz=50)
 return im
def sync(t):
 im=backdrop('plan',2,.54,30).copy()
 if t<53.65:
  u=out(t,43.5,43.92)
  v=float(np.interp(t,[43.5,44.35,46.85,47.42,49.95,50.5,52.1,52.65,53.65],[1.68,2.25,5.1,5.82,7.77,8.62,10.16,10.72,11.76]))
  fr=take(1,v);phone(im,fr,169,63,441,u)
  role(im,'周',760,102,u)
  if t<47.16:
   crop=detail(fr,1139,339,1000,46,688);yy=344
   panel(im,crop,761,yy,u,33)
   poi(im,797,yy+285,937,193,t,45.05,46.95)
  elif t<50.3:
   crop=detail(fr,510,650,854,46,688);yy=118
   panel(im,crop,765,yy+72,1,32)
   poi(im,804,yy+72+647,773,127,t,48.83,50.13)
  elif t<52.5:
   crop=detail(fr,952,430,1000,46,688);panel(im,crop,760,255)
  else:
   panel(im,detail(shot(7) if v<10.67 else fr,180,580,950),765,231)
  return im
 k=out(t,53.65,54.32)
 role(im,'周',135,114);role(im,'林',1040,114,k)
 q=take(1,11.85+min(t-53.65,1.9))
 panel(im,detail(q,182,721,766),124,245)
 if k:
  # The second browser stayed open on day one, then received the new schedule.
  q=shot(3) if t<55.33 else take(2,min(3.34,t-55.33))
  panel(im,detail(q,182,721,766),1030+round(85*(1-k)),245,k)
  if t>55.25:poi(im,1066,480,693,310,t,55.42,58.55)
 u=ease(t,54.42,55.35)
 for i in range(3):rect(im,926+28*i,576,14,14,7,'#ffce79' if u>i/3 else '#aabbb6')
 return im
def before(t):
 if t<40:return invite(t)
 if t<43.5:return movie('plan',.55+t-40)
 if t<58.7:return sync(t)
 tt=t-58.7;im=movie('plan',6.65+tt,1.19,0.0,.13)
 k=out(tt,0,.5)*ease(tt,3.15,2.56)
 if k:
  p=detail(shot(8),175,586,725);panel(im,p,65,242+(1-k)*55,k)
 return im
def doorway(t):
 if t<67.55:
  im=movie('door',t-64);sub(im,'第一天先去哪儿，几点集合？',t,64.83,67.35);return im
 if t<70.75:return movie('door',t-67.55+5.02)
 if t<74.25:
  im=backdrop('door',7.91,.56,28).copy()
  w=int(1032+80*ease(t,70.75,74.25));p=detail(shot(11),182,575,w)
  role(im,'周',int((W-w)/2),57);panel(im,p,(W-w)/2,169)
  return im
 if t<78.2:
  im=movie('door',t-74.25+8.22);sub(im,'先去宝石山，三点在入口碰头。',t,74.64,78.16);return im
 im=backdrop('door',2.5,.62,29).copy()
 role(im,'乐',442,70);panel(im,detail(shot(10),182,580,1036),442,181)
 return im
cuts={'before':(before,32,64),'door':(doorway,64,80)}
def wet(t):
 if t<84.8:
  im=movie('rain',t-80)
  paste(im,shadebottom(),0,0,.44);place(im,t,'杭州  ·  西湖','第一天下午',80.45,83.76)
  return im
 if t<91.36:
  im=backdrop('rain',3.8,.56,24).copy()
  if t<88.46:
   v=np.interp(t,[84.8,85.66,86.37,87.85,88.46],[2.35,3.25,4.05,5.28,6.13])
   p=take(3,v);phone(im,p,180,60,444)
   bubble(im,t,84.83,'林','西湖骑行挪到明天吧。',765,126,sz=49)
   q=detail(p,309,424,1008,47,686)
   panel(im,q,762,359)
   poi(im,801,782,912,143,t,85.42,87.89)
  else:
   p=take(3,np.interp(t,[88.46,91.36],[9.16,11.6]))
   role(im,'林',129,87);panel(im,detail(p,179,487,764),125,201)
   k=out(t,88.7,89.15)
   role(im,'乐',1020,87,k);panel(im,detail(shot(15),179,907,705),1016+(1-k)*70,201,k)
   poi(im,1053,784,635,145,t,89.05,91.27)
  return im
 if t<94.68:
  # H3 rendered the spoken line in-frame. Keep the complete original line.
  return movie('rain',5.07+t-91.36)
 if t<98:
  return movie('rain',8.77+(t-94.68)*1.31)
 return movie('tea',.42+(t-98)*1.39)
def souvenir(t):
 if t<109.6:
  im=movie('bridge',.46+(t-102)*1.01)
  if t<102.47:im=blend(movie('tea',6+(t-102)),im,ease(t,102,102.47))
  paste(im,shadebottom(),0,0,.26)
  place(im,t,'断桥','雨停了',102.56,105.3)
  return im
 im=backdrop('bridge',7.92,.44,58).copy()
 k=ease(t,109.72,110.85)
 fr=movie('bridge',8.17)
 if t<109.8:return dissolve(fr,'#ffffff',1-ease(t,109.60,109.80))
 w=round(mix(1920,816,k));h=round(w*9/16);b=round(26*k);bot=round(111*k)
 album=plane(w+b*2,h+b+bot,ivory)
 paste(album,fr.resize((w,h),Image.Resampling.LANCZOS),b,b)
 if k>.65:
  txt(album,b+19,h+b+53,'杭州 · 断桥',42,ink,3,alpha=ease(k,.65,1));txt(album,w+b-20,h+b+53,'元旦杭州三日',30,green,1,'r',ease(k,.65,1))
 album=album.rotate(4.3*k,Image.Resampling.BICUBIC,expand=True)
 paste(im,album,mix(960,541,k)-album.width/2,544-album.height/2)
 bubble(im,t,111.83,'乐','下次去哪？|这次我来建旅程。',1051,235,sz=54)
 bubble(im,t,114.79,'林','截图了。',1775,610,True,sz=54)
 return im
def end(t):
 im=backdrop('bridge',.4,.92,48).copy()
 im=dissolve(im,'#fffaf0',.87)
 k=out(t,116.85,117.58);p=plane()
 mark(p,679,318,177);txt(p,910,400,'同 行',164,green,3)
 txt(p,960,604,'人形攻略机下岗记',64,ink,3,'m')
 txt(p,960,752,'journey.jscloud.wang',40,green,1,'m')
 txt(p,960,983,'产品画面取自同行网页版录屏    ·    动画由 MiniMax H3 生成',28,'#565e60',0,'m')
 paste(im,p,0,37*(1-k),k)
 if t<117.35:im=blend(souvenir(116.88),im,ease(t,116.88,117.35))
 return im
def finish(t):return souvenir(t) if t<116.88 else end(t)
cuts.update({'wet':(wet,80,102),'end':(finish,102,120)})
