from graphics import *
takes=[p.as_posix() for p in sorted(Path('shots/hi').glob('*/*.mp4'))]
def take(n,t):return source(takes[n-1],t)
def detail(p,y,h,w=960,x=0,width=780):
 return p.crop((x,round(y),x+width,round(y)+h)).resize((w,round(h*w/width)),Image.Resampling.LANCZOS)
def clean_link(im):
 # Remove unrelated bottom URL input ("链接 / ehall.nju.edu.cn") visible around y=1365..1560 in take 1.
 out_im=im.copy()
 bg=out_im.getpixel((100,1362))
 ImageDraw.Draw(out_im).rectangle((60,1365,720,1575),fill=bg)
 return out_im
def phone(im,p,x,y,w,opacity=1):
 h=round(w*1688/780);b=round(w/42);box=plane(w+b*2,h+b*2,'#1c282b')
 paste(box,rounded(p.resize((w,h),Image.Resampling.LANCZOS),int(w*.062)),b,b);panel(im,box,x-b,y-b,opacity,int(w*.08))
def poi(im,x,y,w,h,t,a,b):
 k=ease(t,a,a+.2)*ease(t,b,b-.18)
 if k:
  z=plane(w+12,h+12);rect(z,5,5,w,h,21,(254,200,92,22),'#ef9e32',6);paste(im,z,x-5,y-5,k)

def invite(t):
 u=out(t,32,32.45);im=backdrop('night',4,.57,26).copy()
 if t<33.85:
  # Brief flash of create-trip form showing the trip name "元旦杭州三日"
  a=shot(1).crop((39,39,741,1080));p=detail(a,0,1041,608,0,702)
  panel(im,p,241,77+(1-u)*75,u)
 else:
  # Show invite link copied & sent into the group chat
  p=shot(2).crop((39,39,741,900));p=detail(p,0,861,648,0,702)
  panel(im,p,215,72)
  q=shot(2).crop((96,1480,675,1599));panel(im,q.resize((648,133)),215,882,out(t,33.9,34.2),23)
 mark(im,1010,138,84);txt(im,1120,178,'同行',68,ivory,3)
 bubble(im,t,32.2,'林','这次，咱们一起排吧。',1768,266,True,sz=48)
 if t>=34.3:
  # Clearly show the invite card sent by Xiao Lin into the group chat
  k=out(t,34.3,34.72)
  wrap=plane(750,248)
  paste(wrap,avatar('林',86),652,46)
  txt(wrap,630,18,'小林 · 发到群聊',30,'#e8f0ef',2,'r',stroke=1)
  card=plane(614,192,ivory);mark(card,28,38,114)
  txt(card,172,68,'元旦杭州三日',48,ink,2);txt(card,174,132,'邀请你加入旅程',33,green,1)
  paste(wrap,rounded(card,30),16,46)
  paste(im,wrap,1022,492+(1-k)*42,k)
 bubble(im,t,36.4,'周','宝石山我来排！',1020,782,sz=49)
 return im

def sync(t):
 im=backdrop('plan',2,.54,30).copy()
 if t<51.8:
  u=out(t,41.2,41.6)
  role(im,'周',760,92,u)
  if t<44.2:
   # Step 1: Select AMap POI (skip search waiting)
   v=float(np.interp(t,[41.2,42.0,43.3,44.2],[3.55,4.35,5.10,5.55]))
   fr=take(1,v);phone(im,fr,169,63,441,u)
   crop=detail(fr,1139,339,1000,46,688);yy=336
   panel(im,crop,761,yy,u,33)
   poi(im,797,yy+285,937,193,t,41.85,43.95)
  elif t<47.4:
   # Step 2: Day 1 + 15:00
   v=float(np.interp(t,[44.2,45.2,46.7,47.4],[5.85,6.45,7.60,7.95]))
   fr=take(1,v);phone(im,fr,169,63,441)
   crop=detail(fr,510,650,854,46,688);yy=118
   panel(im,crop,765,yy+72,1,32)
   poi(im,804,yy+72+647,773,127,t,45.25,47.2)
  elif t<49.4:
   # Step 3: Meeting note (cropped strictly above unrelated bottom link field)
   v=float(np.interp(t,[47.4,49.4],[9.15,10.25]))
   fr=clean_link(take(1,v));phone(im,fr,169,63,441)
   crop=detail(fr,955,395,980,46,688);yy=258
   panel(im,crop,760,yy,1,32)
   poi(im,798,yy+224,906,272,t,47.75,49.25)
  elif t<50.65:
   # Step 4: Crisp focus & click on "完成" button (06-zhou-click-done 0.90..1.48s before dialog closes)
   v6=float(np.interp(t,[49.4,50.55],[0.90,1.48]))
   fr6=take(6,v6);phone(im,fr6,169,63,441)
   crop=detail(fr6,16,480,960,32,716);yy=232
   panel(im,crop,760,yy,1,32)
   poi(im,760+724,yy+34,184,122,t,49.55,50.58)
   # Touch press pulse right on "完成" as Zhou taps it (50.20..50.62)
   pr=lin(t,50.20,50.62)
   if pr>0:
    rad=int(20+32*pr);al=int(220*(1-pr))
    rip=plane(rad*2+8,rad*2+8)
    ImageDraw.Draw(rip).ellipse((4,4,rad*2+4,rad*2+4),fill=(90,214,179,al//3),outline=(18,137,109,al),width=5)
    paste(im,rip,760+816-rad-4,yy+95-rad-4)
  else:
   # Confirmation on Zhou's saved Day 1 before dual-phone sync
   v=float(np.interp(t,[50.65,51.8],[11.15,11.80]))
   fr=take(1,v);phone(im,fr,169,63,441)
   panel(im,detail(fr,182,895,720),820,192,1,32)
  return im

 # Dual-phone sync (51.8 - 59.8s, 8.0s): show BOTH "15:00 宝石山 (宝石山入口集合)" AND "16:00 西湖骑行" below!
 k=out(t,51.8,52.45)
 role(im,'周',155,86);role(im,'林',1055,86,k)
 q_left=take(1,11.85+min(t-51.8,2.0))
 panel(im,detail(q_left,182,895,720),145,192)
 if k:
  # Right phone starts on Day 1 with "16:00 西湖骑行" as item #1, then syncs in "15:00 宝石山" on top.
  q_right=shot(3) if t<54.2 else take(2,min(2.55,(t-54.2)*.52))
  rx=1045+round(80*(1-k))
  panel(im,detail(q_right,182,895,720),rx,192,k)
  if t>54.15:
   # Highlight newly synced "15:00 宝石山" card while leaving "16:00 西湖骑行" clearly readable underneath
   poi(im,rx+35,412,650,295,t,54.35,59.5)
 u=ease(t,53.25,54.2)
 for i in range(3):rect(im,922+28*i,568,14,14,7,'#ffce79' if u>i/3 else '#aabbb6')
 return im

def before(t):
 if t<38.5:return invite(t)
 if t<41.2:return movie('plan',.65+(t-38.5))
 if t<59.8:return sync(t)
 tt=t-59.8;im=movie('plan',6.8+tt,1.19,0.0,.13)
 k=out(tt,0,.45)*ease(tt,3.8,3.2)
 if k:
  p=detail(shot(8),182,895,620);panel(im,p,75,180+(1-k)*50,k)
 return im

def doorway(t):
 # 64.0 - 68.0: Hear the question (Xiao Zhou asks Ale at university gate)
 if t<68.0:
  im=movie('ale_door',t-64.0)
  sub(im,'今天先去哪儿，几点集合，你看到了吗？',t,64.45,67.65)
  return im
 # 68.0 - 70.2: Ale takes out phone and looks down
 if t<70.2:
  return movie('ale_door',4.35+(t-68.0))
 # 70.2 - 75.9: Ale opens his own Day 1 itinerary and reads "15:00 宝石山 / 宝石山入口集合"
 if t<75.9:
  im=backdrop('ale_door',6.5,.56,28).copy()
  u=out(t,70.2,70.65)
  v5=float(np.interp(t,[70.2,71.75,72.4,75.9],[0.55,1.72,2.25,4.85]))
  fr5=take(5,v5)
  phone(im,fr5,196,63,441,u)
  role(im,'乐',780,88,u)
  if t<71.85:
   # Zoom on Ale's trip entry card "继续旅程 · 元旦杭州三日" as he taps it
   crop=detail(fr5,175,640,860,30,720)
   panel(im,crop,780,210,u,34)
   poi(im,818,460,784,452,t,70.6,71.75)
  else:
   # Crisp zoom on Ale's Day 1 itinerary with "15:00 宝石山 · 宝石山入口集合" & "16:00 西湖骑行"
   k=out(t,71.85,72.25)
   panel(im,detail(fr5,182,895,730),780,192,k,34)
   poi(im,815,415,660,298,t,72.35,75.7)
  return im
 # 75.9 - 80.0: Ale looks up smiling and answers from his own phone
 im=movie('ale_door',8.20+(t-75.9))
 sub(im,'看到了，三点，宝石山入口碰头！',t,76.75,79.90)
 return im

cuts={'before':(before,32,64),'door':(doorway,64,80)}

def wet(t):
 if t<84.0:
  im=movie('rain',t-80.0)
  paste(im,shadebottom(),0,0,.44);place(im,t,'杭州  ·  西湖','第一天下午',80.45,83.4)
  return im
 if t<91.6:
  im=backdrop('rain',3.8,.56,24).copy()
  if t<86.9:
   # Step 1a: Lin moves "西湖骑行" from Day 1 to Day 2
   v=float(np.interp(t,[84.0,84.8,85.45,86.35,86.9],[2.35,3.25,4.05,5.28,6.13]))
   p=take(3,v);phone(im,p,180,60,444)
   bubble(im,t,84.05,'林','西湖骑行挪到明天吧。',765,126,sz=49)
   q=detail(p,309,424,1008,47,686)
   panel(im,q,762,359)
   poi(im,801,782,912,143,t,84.65,86.7)
  elif t<88.25:
   # Step 1b: Confirm "西湖骑行" is now on Day 2 (sequential, single focus)
   p=take(3,float(np.interp(t,[86.9,88.25],[9.6,11.45])))
   k=out(t,86.9,87.22)
   role(im,'林',540,78,k)
   panel(im,detail(p,182,560,840),540,192+(1-k)*35,k,34)
   poi(im,582,455,756,278,t,87.15,88.15)
  else:
   # Step 2: Cut sequentially to Ale's Day 1 (keep "第1天 01/01" header visible!) and highlight "龙井村喝茶"
   k=out(t,88.25,88.62);z=ease(t,88.85,90.15)
   role(im,'乐',530,54,k)
   cy=round(mix(182,192,z));ch=round(mix(895,875,z));pw=round(mix(750,800,z))
   crop=detail(shot(15),cy,ch,pw)
   px=round((W-crop.width)/2);py=round(162+(892-crop.height)/2)
   panel(im,crop,px,py,k,34)
   sc=pw/780
   bx=px+round(36*sc);by=py+round((812-cy)*sc);bw=round(708*sc);bh=round(240*sc)
   poi(im,bx,by,bw,bh,t,88.75,91.45)
  return im
 if t<94.9:
  # H3 rendered Ale's spoken line in-frame ("那我们先去喝茶！"). Keep complete original line.
  return movie('rain',5.07+(t-91.6))
 if t<98.6:
  # Replacement walk shot along solid stone-paved lakeside path with continuous guardrail
  return movie('walk',0.40+(t-94.9)*1.24)
 return movie('tea',0.45+(t-98.6)*1.60)

def souvenir(t):
 if t<109.2:
  im=movie('bridge',0.46+(t-102.0)*1.07)
  if t<102.47:im=blend(movie('tea',5.95+(t-102.0)),im,ease(t,102.0,102.47))
  paste(im,shadebottom(),0,0,.26)
  place(im,t,'断桥','雨停了',102.56,105.2)
  return im
 im=backdrop('bridge',7.92,.44,58).copy()
 k=ease(t,109.32,110.42)
 fr=movie('bridge',8.17)
 if t<109.4:return dissolve(fr,'#ffffff',1-ease(t,109.20,109.40))
 w=round(mix(1920,816,k));h=round(w*9/16);b=round(26*k);bot=round(111*k)
 album=plane(w+b*2,h+b+bot,ivory)
 paste(album,fr.resize((w,h),Image.Resampling.LANCZOS),b,b)
 if k>.65:
  txt(album,b+19,h+b+53,'杭州 · 断桥',42,ink,3,alpha=ease(k,.65,1))
  txt(album,w+b-20,h+b+53,'元旦杭州三日',30,green,1,'r',ease(k,.65,1))
 album=album.rotate(4.3*k,Image.Resampling.BICUBIC,expand=True)
 paste(im,album,mix(960,541,k)-album.width/2,544-album.height/2)
 bubble(im,t,110.65,'乐','下次去哪？|这次我来建旅程。',1051,235,sz=54)
 bubble(im,t,113.15,'林','截图了。',1775,610,True,sz=54)
 return im

def end(t):
 # Staggered transition: fade chat/photo OUT completely (115.95-116.75), THEN fade title IN (116.95-117.75).
 bg=dissolve(backdrop('bridge',.4,.92,48).copy(),'#fffaf0',.87)
 if t<116.8:
  return blend(souvenir(115.95),bg,ease(t,115.95,116.75))
 im=bg.copy()
 k=out(t,116.95,117.75);p=plane()
 mark(p,679,318,177);txt(p,910,400,'同 行',164,green,3)
 txt(p,960,604,'人形攻略机下岗记',64,ink,3,'m')
 txt(p,960,752,'journey.jscloud.wang',40,green,1,'m')
 txt(p,960,983,'产品画面取自同行网页版录屏    ·    动画由 MiniMax H3 生成',28,'#565e60',0,'m')
 paste(im,p,0,34*(1-k),k)
 return im

def finish(t):return souvenir(t) if t<115.95 else end(t)
cuts.update({'wet':(wet,80,102),'end':(finish,102,120)})
