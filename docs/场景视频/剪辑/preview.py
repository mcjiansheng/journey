from graphics import *
def sheet(fn,ts,path,n=3,w=480):
 images=[]
 for t in ts:
  im=fn(t).resize((w,int(w*9/16)),Image.Resampling.LANCZOS);ImageDraw.Draw(im).text((5,3),str(t),fill='white',font=font(17),stroke_width=2,stroke_fill='black');images.append(np.asarray(im))
 while len(images)%n:images.append(images[-1]*0)
 save(Image.fromarray(np.vstack([np.hstack(images[j:j+n]) for j in range(0,len(images),n)])),path)
if __name__=='__main__':sheet(intro,[2,5.83,8,10.5,12,16,20,21.6,23,25.46,26.5,29.7,31.5],'edit/intro.jpg')
