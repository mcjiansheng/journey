"""Original score in D major. Each bar is two seconds; the intro moves in half-time."""
from score import *

track=np.zeros((N,2),'f')
piano=load(next(ROOT.glob('01*/*.caf')),2)
guitar=load(next(ROOT.glob('07 Guitars/02*/*.caf')),1)
keys={n:160+2*(n-48)//3 for n in range(48,85,3)}
keys[45]=158
guit={43:22,45:31,47:26,48:88,50:29,52:24,53:87,55:35,57:49,59:37,60:39,62:51,64:63,65:82,67:43,69:54,71:77,72:86,74:56,76:80,79:75}
bass={28:'1E1X01',33:'2A1X02',36:'1C2X06',40:'2E2X01',41:'2F2X03',43:'2G2X02',45:'2A2X01',47:'2B2X02',50:'1D3X01'}
strings={43:'08',45:'10',48:'13',51:'16',54:'19',57:'22',60:'25',63:'28',66:'31',70:'35'}
@functools.lru_cache(None)
def sample(ins,n,variation):
    mapping={'p':keys,'g':guit,'b':bass,'s':strings}[ins]
    root=min(mapping,key=lambda x:abs(x-n))
    index=mapping[root]; pitch=root
    if ins in 'pg':
        a,b,e=piano if ins=='p' else guitar
        if ins=='p':
            if variation:index=211+(root-60)//3
            pitch+=.075
        else:
            if variation and root not in (48,53,62,72):index+=1
            pitch+={43:-.04,45:-.03,47:-.025,48:-.08,50:-.08,52:-.10,53:-.07,55:-.02,57:-.02,59:-.06,60:-.06,62:-.02,64:.01,65:-.03,67:-.04,69:-.05,71:-.06,72:-.05,74:-.05,76:-.06,79:-.03}[root]
        z=a[b[index]:e[index]].astype('f').mean(1)
    elif ins=='b':
        f=LIB/'Upright Jazz Bass'/('KBLONS'+index)
        z=np.fromfile(f,dtype='>i2',offset=62,count=44100*3).astype('f')
        pitch+={36:.12,40:.04,41:.11,43:.11,45:.06,47:.04}.get(root,0)
    else:
        f=next((LIB/'String Ensemble').glob(index+'n7*.wav'))
        z=np.frombuffer(subprocess.check_output(['ffmpeg','-v','error','-i',str(f),'-ac','1','-ar','44100','-f','f32le','-']),'<f4')
        pitch+={48:-.06,51:-.06,54:-.08,60:-.15,63:-.01,66:-.09,70:-.09}.get(root,0)
    step=44100/SR*2**((n-pitch)/12)
    x=np.interp(np.arange(0,min(len(z)-1,4.8*SR*step),step),np.arange(len(z)),z)
    lo,hi={'p':(91,5700),'g':(115,4550),'b':(37,1250),'s':(155,3100)}[ins]
    x=filter_audio(x,lo,hi)
    return norm(x,.95 if ins=='s' else .23)
def play(ins,s,n,d,v,pan=None):
    if pan is None:pan={'p':-.08,'e':.18,'g':-.39,'b':.0,'s':.28,'l':.23}[ins]
    pan+=r(-.035,.035)
    tail={'g':.16,'p':.30,'b':.14,'s':.75,'e':.33,'l':.88}[ins]
    if ins in 'pgbs':
        x=sample(ins,n,ins in 'pg' and rng.random()<.43)
        x=x[:round((d+tail)*SR)]
        t=np.arange(len(x))/SR
        attack={'p':.0007,'g':.0011,'b':.003,'s':.215}[ins]
        x=x*(1-np.exp(-t/attack))*fade(t,min(len(t)/SR-tail,d),tail)
    else:
        t=secs(d+tail)
        a=2*pi*freq(n)*t
        if ins=='l':
            x=(np.sin(a)+.30*np.sin(2.751*a)*np.exp(-5.5*t)+.105*np.sin(5.39*a)*np.exp(-13*t)+.20*np.sin(1.003*a))*np.exp(-3*t)
        else:
            x=(np.sin(a+.32*np.sin(a)*np.exp(-t*7))+.175*np.sin(2.003*a)*np.exp(-1.9*t)+.084*np.sin(3.005*a)*np.exp(-4*t)+.054*np.sin(6.98*a)*np.exp(-16*t))*np.exp(-1.38*t)
            x*=1+.074*np.sin(2*pi*(4.48*t+s*4.48))
        x=norm(x*(1-np.exp(-t/.0045)))*fade(t,d,tail)
    put(track,s,x,v*r(.935,1.07),pan)
def chord(ins,s,notes,d,v,spread=.018,pan=None):
    for i,n in enumerate(notes):
        play(ins,s+i*spread+r(-.004,.004),n,d-i*spread,v*(1 if i in (0,len(notes)-1) else .84),pan)
def line(start,text,v=.036,ins='p',unit=.25):
    # Numbers are MIDI notes. Dashes sustain, dots are rests.
    tokens=text.split()
    for i,q in enumerate(tokens):
        if q in ('.','-'):continue
        k=1
        while i+k<len(tokens) and tokens[i+k]=='-':k+=1
        timing=i*unit+(.019 if i%2 else 0)+r(-.012,.014)
        d=(k-.13)*unit
        play(ins,start+timing,int(q),d,v*([1,.79,.91,.85][i%4]))
def kit(s,style,amount):
    def hit(offset,name,v):
        t=secs(.36)
        if name=='kick':
            x=(np.sin(2*pi*(55*t+1.65*(1-np.exp(-58*t))))+.20*np.sin(2*pi*111*t))*np.exp(-17*t)+.08*noise(t,300,2400)*np.exp(-125*t)
            p=0
        elif name=='brush':
            x=(noise(t,430,5100)+.25*noise(t,110,1450)+.41*np.sin(2*pi*187*t)*np.exp(-13*t))*np.exp(-16*t)
            p=.19
        else:
            x=noise(t,4000,10400)*np.exp(-33*t)*np.sin(np.minimum(pi/2,t*162))
            p=-.28
        put(track,s+offset+r(-.008,.008),norm(x*(1-np.exp(-t/.0018)),.09),v*amount*r(.91,1.08),p)
    hit(0,'kick',.031)
    if style%3!=1:hit(.778 if style%2==0 else 1,'kick',.019)
    if style%4==3:hit(1.774,'kick',.012)
    for off in (.515,1.516):hit(off,'brush',.0098)
    if style%4==2:hit(1.358,'brush',.0038)
    for i,v in enumerate([.0038,.0054,.0029,.0045,.0039,.0056,.0026,.0051]):
        if style%2==0 and i==6:continue
        hit(i*.25+(.022 if i%2 else 0),'hat',v)
# Bass root, electric piano voicing, and an acoustic guitar voicing
H={
'D':(38,[54,57,61,64],[50,57,62,64,69]),'D6':(38,[54,59,64,69],[50,57,62,66,71]),
'Ac':(37,[52,57,61,64],[49,52,57,61,64]),'B':(35,[54,57,61,62],[47,54,59,62,69]),
'Ba':(33,[54,59,62,66],[45,54,59,62,66]),'F':(42,[52,57,61,66],[49,54,57,61,64]),
'G':(31,[54,59,62,69],[43,50,59,62,69]),'Df':(42,[57,62,64,69],[54,57,62,66,69]),
'E':(40,[55,59,62,66],[52,55,59,62,67]),'As':(33,[55,59,62,64],[45,52,55,59,62]),
'A':(33,[55,59,61,64],[45,52,57,61,64]),'Ag':(43,[52,57,61,64],[52,57,61,64,69]),
'B7':(35,[51,57,60,66],[47,54,57,63,66]),'Gm':(31,[52,58,62,67],[43,52,58,62,67]),
'Da':(33,[54,57,62,64],[45,54,57,62,66]),'F7':(42,[52,58,61,67],[54,58,61,64,67]),
'Bm':(35,[54,57,62,64],[47,54,57,62,64]),'EmA':(33,[55,59,62,64],[45,52,55,59,64]),
}
def strings_at(s,notes,d,v):
    for j,n in enumerate(notes):
        play('s',s-.108+r(-.038,.052),n,d,v,[-.49,.42,.12][j])
def backing(s,names,style,level=1):
    for i,name in enumerate(names.split()):
        b,k,g=H[name]; a=s+2*i
        # Meter breathes between phrases.
        if style=='full':
            kit(a,i,level*.87)
            chord('e',a+.016,k,1.21,.0117*level)
            if i%3!=2:chord('e',a+1.285,k[1:],.32,.0083*level,.009)
            play('b',a+.012,b,.82,.035*level)
            if i%4!=3:
                play('b',a+1.005,b+(7 if name in ['B','F','G','E','D','A'] else 0),.47,.022*level)
            else:
                play('b',a+1.27,b,.38,.018*level)
            if i%4 in (0,2):
                play('g',a,g[0],.53,.020*level)
                chord('g',a+.274,g[1:],.59,.010*level,.014)
                play('g',a+1,g[1],.56,.014*level)
                chord('g',a+1.267,g[1:4][::-1],.45,.011*level,.019)
            else:
                for j,h in enumerate([0,2,3,4,1,3,2]):
                    if j==3 and i%3==0:continue
                    play('g',a+.25*j+(.018 if j%2 else 0),g[h],.63,.014*level*(1 if j<4 else .82))
        elif style in ('walk','tea','sky'):
            chord('e',a,k,1.56,.0122*level,.026)
            play('b',a+.022,b,1.43,.030*level)
            if style!='walk':kit(a,i,.45*level)
            for j,h in enumerate(([0,1,3,4,2,1] if i%2==0 else [0,2,3,1,4,2])):
                at=[0,.28,.51,.79,1.26,1.53][j]
                play('g',a+at+r(-.012,.012),g[h],.83,.0155*level*(1.1 if j==0 else .92))
            if style=='sky':strings_at(a,k[1:],1.87,.0064*level)
        else:
            chord('e',a,k,1.63,.0103*level,.034)
            if i%2==0:play('b',a,b,1.74,.021*level)
            else:play('p',a,b+12,1.7,.017*level)
            for j,h in enumerate([1,3,2]):
                play('g',a+[.03,.79,1.51][j],g[h],.76,.012*level)
def score():
    # 0–32. The opening sixth is left waiting for its answer.
    for i,name in enumerate('B F G Df E B G F7 B Ba G Df E As F7'.split()):
        a=i*2+.09
        b,k,g=H[name]
        play('p' if i%2==0 else 'g',a,b+12,.88 if i%2==0 else .37,.020)
        chord('e',a+(.48 if i%3 else .28),k[:3],.89 if i%3 else 1.31,.012,.027)
        if i in [2,4,6,8,9,11,12,13]:
            play('g',a+1.27,g[3],.28,.014)
            if i>7:play('g',a+1.54,g[2],.26,.012)
        if 8<=i<14:play('b',a,b,.49,.018)
    line(.37,'66 - - 69 71 - - -  . . 69 - 64 - . .',.032)
    line(4.13,'62 - 66 - 69 - - -  . . . . 66 - 64 -',.028,'g')
    line(8.15,'. . 67 - 66 - 64 -  62 - - . . 61 62 -',.027)
    line(12.2,'59 - 62 - 66 - 69 -  67 - 66 - 61 - - -',.027,'e')
    line(16.35,'66 - - 69 71 - - 73  74 - - . 69 - . .',.031)
    line(20.0,'71 - - . . 69 66 -  64 - . . 62 - - .',.027,'p')
    line(24.0,'59 - 62 - 64 - 66 -  67 - 66 - 64 - - .',.030,'g')
    line(28.08,'61 - . 64 . 67 - .',.023)
    play('l',29.46,78,.16,.012)
    # 32–64. Full answer, then a second phrase walking down through the bass.
    backing(32,'D Ac B F G Df E As','full',.98)
    backing(48,'G Ag F B7 E Gm Da A','full',1.02)
    line(32,'66 - - 69 71 - 76 -  73 - - 71 69 - . 66')
    line(36,'74 - - 73 71 - 69 -  66 - - - . . 64 -')
    line(40,'67 - - 69 71 - 74 -  69 - 66 - 64 - 62 -')
    line(44,'64 - - 66 67 - 71 -  69 - - - . . 64 -')
    line(48,'71 - - 74 78 - 76 -  73 - - 71 69 - 71 -',.032)
    line(52,'69 - 66 - 64 - 61 -  63 - - 66 69 - - .',.032)
    line(56,'67 - - 71 74 - 71 -  70 - - 67 64 - - .',.035)
    line(60,'62 - 66 - 69 - 74 -  73 - - 71 69 - . .',.035)
    for a,n in [(33,83),(33.5,88),(36,86),(40,79),(41.5,86),(46,81),(49,90),(52,81),(60,74),(61.5,86)]:
        play('l',a+.025,n,.53,.0068)
    # 64–80. Question and reply on guitar and piano.
    backing(64,'G Df E As G F E A','walk',.86)
    line(64,'71 - - . . . 69 -  66 - 69 - 74 - - -',.027,'g')
    line(68,'. . 71 - 67 - 66 -  64 - - - . . 62 -',.027,'p')
    line(72,'67 - 69 - 71 - - -  . . . 69 66 - - .',.027,'g')
    line(76,'67 - - 71 74 - 71 -  69 - 64 - 61 - - .',.031)
    # 80–94. Rain: space, descending bass line, no kit.
    backing(80,'B Ba G E F G A','rain',.92)
    line(80,'74 - - - . 73 71 -  69 - - - . . 66 -',.024)
    line(84,'67 - - 69 71 - . .  67 - 66 - 64 - - -',.025)
    line(88,'61 - 64 - 66 - - -  67 - - 69 71 - 74 -',.024)
    line(92,'73 - - 71 69 - . 64',.028)
    for a,n in [(80.28,86),(81.75,78),(82.29,81),(83.54,76),(85.54,83),(87.27,79),(90.8,81),(91.55,86)]:
        play('l',a,n,.5,.0056,-.25 if a<84 else .27)
    # 94–110. Tea and a sunset reprise, strings widening into the shutter.
    backing(94,'G A F B','tea',.96)
    line(94,'67 - 69 - 71 - - 74  73 - - 71 69 - 64 -',.031)
    line(98,'66 - - 69 73 - 76 -  74 - - - 71 - . 69',.033)
    backing(102,'G Ag F B','sky',1.00)
    line(102,'71 - - 74 78 - 81 -  76 - - 73 69 - 71 -',.035)
    line(106,'69 - - 73 76 - 78 -  74 - - - - . . .',.035)
    for a,n in [(102,83),(103,90),(103.52,93),(104,88),(108,86)]:
        play('l',a+.018,n,.66,.0075)
    # 110–120. A softer reply to the two messages and a delayed title cadence.
    for a,name in [(110,'E'),(112,'Df'),(114,'G'),(115.65,'As')]:
        b,k,g=H[name]
        play('b',a,b,.96,.023)
        chord('e',a+.03,k,1.07,.011)
        chord('g',a+.28,g[1:],.86,.009,.036)
    line(110,'67 - - 71 74 - - .  . . 69 - 66 - . .',.026)
    line(114,'67 - - 69 . . 71 -  69 - 64 .',.025)
    play('b',117,38,1.85,.035)
    chord('g',117,[50,57,62,66,69],1.88,.015,.027)
    chord('e',117.03,[54,59,64,69],1.82,.012,.035)
    line(117,'66 - 69 71 74 - - - - -',.033)
    play('l',118.015,86,.88,.0115)
    room(track,.17,1.48)
    track[round(29.72*SR):round(30.15*SR)]*=np.linspace(1,0,round(.43*SR))[:,None]
    track[round(30.15*SR):round(31.94*SR)]=0
    write('music',track,-20)
if __name__=='__main__':score()
