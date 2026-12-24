from common import *
@lru_cache(240)
def message(a,s,me=False,accent=False,sz=46):
 lines=s.split('|');f=font(sz,1);mx=max(int(f.getlength(l)) for l in lines)
 w=mx+76;h=56+(sz+16)*len(lines);p=plane(w+133,h+52)
 x=5 if me else 120
 paste(p,avatar(a,94),w+29 if me else 0,46)
 txt(p,x+w-5 if me else x+2,18,names[a],33,'#f2f5f5',2,'r' if me else 'l',stroke=1)
 c='#b8ebce' if me else ('#ffedba' if accent else '#f8f9f8')
 rect(p,x,46,w,h,28,c)
 xx=x+w if me else x;d=1 if me else -1
 ImageDraw.Draw(p).polygon([(xx-2*d,75),(xx+15*d,90),(xx-2*d,105)],fill=c)
 for i,st in enumerate(lines): txt(p,x+38,46+int((sz+16)/2)+28+i*(sz+16),st,sz,ink,1)
 return p
def bubble(im,t,at,a,s,x,y,me=False,accent=False,sz=46,alpha=1):
 u=out(t,at,at+.34)
 if u:
  p=message(a,s,me,accent,sz);paste(im,p,x-(p.width if me else 0),y+(1-u)*46,u*alpha)
def mark(im,x,y,d):
 rect(im,x,y,d,d,d*.31,'#24695b');u=d/64
 for pts in [[(18,43),(18,22),(32,17),(46,22),(46,43),(32,48),(18,43)],[(32,17),(32,48)],[(18,22),(32,27),(46,22)]]:
  line(im,[(x+i*u,y+j*u) for i,j in pts],ivory,max(2,int(3*u)))
def role(im,a,x,y,opacity=1,s=None):
 p=plane(460,90);paste(p,avatar(a,82),0,3);txt(p,107,45,s or names[a],43,'#fffdf6',2,stroke=1)
 paste(im,p,x,y,opacity)
def topchat(im,x,y):
 txt(im,x,y,'元旦杭州三人组',40,'#f9f5ed',2,'m');txt(im,x+210,y,'(3)',34,'#d0dbda',1,'m')
 line(im,[(x-460,y+56),(x+460,y+56)],'#8b9599',2)
def history(t):
 im=backdrop('night',2,.46,30).copy();topchat(im,960,111)
 msgs=[
  ('乐','元旦去杭州吧！'),
  ('周','宝石山想去'),
  ('林','记下了，还有呢？'),
  ('周','想在西湖边骑车'),
  ('乐','龙井村喝茶！'),
  ('周','我订好车票了'),
  ('乐','我第一天下午才到'),
  ('林','那就别排太早了'),
  ('周','住的地方离湖边远吗？'),
  ('乐','我来看看公交'),
  ('周','第一天是先去宝石山，|还是先去湖边？几点集合？')
 ]
 # Scroll up to clue 1 (宝石山想去) then scroll far down across unrelated chat to clue 2 (我第一天下午才到)
 y=385-9*192+8.93*192*ease(t,9.6,11.2)-5*192*ease(t,13.5,15.3)
 p=plane(1040,860)
 for i,(a,s) in enumerate(msgs):
  yy=y+192*i-185
  if yy<-250 or yy>860:continue
  high=(i==1 and 10.95<t<13.85) or (i==6 and t>15.0)
  bubble(p,t,0,a,s,971 if a=='林' else 58,yy,a=='林',high,44,1 if high or 9.6<t<11.05 or 13.55<t<15.15 else .62)
 m=np.minimum(1,np.minimum(np.arange(860)/80,np.arange(859,-1,-1)/100))
 p.putalpha(Image.fromarray((np.array(p.getchannel(3))*m[:,None]).astype('uint8')))
 paste(im,p,440,185);return im
def note(t):
 p=plane(832,853,'#fffdf4')
 line(p,[(57,83),(36,63),(57,42)],'#bf842d',5);txt(p,82,63,'备忘录',38,'#a16b24',1)
 for i in range(3):rect(p,723+i*18,60,10,10,5,'#b78535')
 txt(p,70,188,'元旦杭州三日',62,ink,2)
 # Highlight the unresolved question after returning from map
 hi=ease(t,25.0,25.45)
 if hi>0:
  rect(p,322,296,356,84,16,(252,233,168,int(195*hi)))
 items=[('宝石山',18.35),('西湖',19.35),('龙井村',20.15)]
 for i,(s,start) in enumerate(items):
  if t<start:continue
  n=math.floor(clamp((t-start)/.65)*len(s)+.001)
  yy=338+134*i
  xx=71
  rect(p,xx,yy-17,35,35,18,None,'#b9aa85',3)
  txt(p,xx+69,yy,s[:n],56,ink,1)
  if t<start+.85 and (n<len(s) or t*3%1<.6):
   w_cur=int(font(56,1).getlength(s[:n]))
   rect(p,xx+73+w_cur,yy-34,5,68,2,'#c69227')
 # Add "几点？哪个入口？" right after "宝石山"
 q_str='几点？哪个入口？'
 q_start=20.85
 if t>=q_start:
  qn=math.floor(clamp((t-q_start)/1.05)*len(q_str)+.001)
  qx=336
  txt(p,qx,338,q_str[:qn],42,'#b5651d',2)
  qw=int(font(42,2).getlength(q_str[:qn]))
  if (t<q_start+1.35 or t>=25.0) and (qn<len(q_str) or t*2.4%1<.58):
   rect(p,qx+qw+6,308,4,60,2,'#c69227')
 for yy in [405,539,673]:line(p,[(68,yy),(762,yy)],'#e5dfd1',2)
 return p
def intro(t):
 if t<5.95:
  im=movie('night',t)
  paste(im,shadebottom(),0,0,.52);place(im,t,'凌晨三点','小林的宿舍',.55,4.8)
  if t<.5:im=dissolve(im,'#06101a',1-ease(t,0,.5))
  return im
 if t<9.6:
  im=movie('night',6.16+(t-5.95)*.82)
  bubble(im,t,5.96,'周','第一天是先去宝石山，|还是先去湖边？',1070,254,sz=47)
  bubble(im,t,7.36,'周','几点集合？',1070,552,sz=47)
  return im
 if t<17.85:return history(t)
 if t<27.6:
  im=movie('night',9.20+(t-17.85)*.28,1.035,.6)
  u=out(t,17.85,18.28);v=ease(t,22.25,22.72)-ease(t,24.55,25.05)
  xx=982+(1-u)*880
  if v<1:panel(im,note(t),xx-1020*v,100,u*(1-v**2),38)
  if v>0:
   m=shot(20).crop((0,359,780,1215)).resize((780,856))
   panel(im,m,1010+(1-v)*970,100,v,38)
  return im
 # Return to group chat, type half-finished "所以我们几点到" and PAUSE on the unfinished draft
 im=movie('night',11.82+(t-27.6)*.41,1.055,.45)
 bubble(im,t,27.6,'周','几点集合？',1078,225)
 s='所以我们几点到'
 n=min(len(s),int(max(0,t-28.25)*4.5))
 p=plane(810,136,'#f0f4f2')
 rect(p,20,19,621,98,21,'white')
 txt(p,46,67,s[:n],45,ink,1)
 cw=int(font(45,1).getlength(s[:n])) if n else 0
 if (t*2)%1<.56:rect(p,49+cw,36,4,60,1,green)
 rect(p,659,19,131,98,23,'#8db0a6' if t>29.8 else green)
 txt(p,725,67,'发送',38,'white',2,'m')
 panel(im,p,995,658,out(t,27.95,28.35),27)
 return im
