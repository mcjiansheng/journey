from common import *
from preview import sheet
p=next(Path('delivery').glob('*.mp4'))
sheet(lambda t:source(str(p),t),[
 .8,6.5,12.0,16.0,21.8,26.2,31.0,
 33.2,35.5,37.6,42.8,46.2,48.5,50.35,
 53.0,56.5,61.5,66.0,69.0,71.2,74.0,
 78.2,82.0,85.8,87.6,89.5,93.2,96.5,
 100.5,114.8
],'edit/verified.jpg',5,362)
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
