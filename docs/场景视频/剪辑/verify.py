from common import *
from preview import sheet
p=next(Path('delivery').glob('*.mp4'))
sheet(lambda t:source(str(p),t),[.8,6.5,12,16.8,21.6,25.5,31.5,36.9,40.5,45.83,49.6,51.9,52.5,54.6,56.4,61.2,65.7,71.8,75.7,78.6,83,86.8,90.1,92.7,96,100.2,107.6,112.6,115.4,119.6],'edit/verified.jpg',5,362)
def cover():
 im=movie('bridge',1.2)
 im=fit(im,1920,1080,0,.32,1.19)
 grad=np.zeros((1080,1920,4),np.uint8);grad[:,:,:3]=[10,35,44];grad[:,:,3]=np.interp(np.arange(1920),[0,360,720,1010,1920],[182,152,5,0,0])
 paste(im,Image.fromarray(grad),0,0)
 txt(im,107,427,'同 行',185,'#fffaf0',3)
 txt(im,120,623,'人形攻略机下岗记',61,'#ffffff',3)
 line(im,[(124,723),(240,723)],'#ffcf8c',6)
 txt(im,119,805,'元旦 · 杭州三日',37,'#fff9e5',1)
 save(im,'delivery/同行-封面.jpg');save(im.resize((850,478)),'edit/cover.jpg')
cover()
