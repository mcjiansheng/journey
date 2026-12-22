from graphics import *
def render(fn,a,b,name):
 path='edit/'+name+'.mp4'
 p=sp.Popen(['ffmpeg','-nostdin','-loglevel','error','-y','-f','rawvideo','-vcodec','rawvideo','-pix_fmt','rgb24','-s','1920x1080','-r','24','-i','-','-an','-c:v','libx264','-pix_fmt','yuv420p','-preset','veryfast','-crf','15','-threads','5','-colorspace','bt709','-color_primaries','bt709','-color_trc','bt709','-vf','scale=out_color_matrix=bt709','-g','48',path],stdin=sp.PIPE)
 try:
  for i in range(round(a*24),round(b*24)):
   im=fn(i/24)
   assert im.size==(W,H) and im.mode=='RGB',(i,im.size,im.mode)
   p.stdin.write(im.tobytes())
   if i%144==0:print(name,i/24,flush=True)
 finally:
  p.stdin.close();assert p.wait()==0
if __name__=='__main__':
 if sys.argv[1]=='intro':render(intro,0,32,'intro')
 else:
  from narrative import *
  fn,a,b=cuts[sys.argv[1]];render(fn,a,b,sys.argv[1])
