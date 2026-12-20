"""Original compact belt-drive turntable with a satin brass tonearm."""
from geometry import Mesh, rgb, TAU, pi, sin, cos
from random import Random

m = Mesh()
wood='A66139'
brass='E2B781'
chrome='C7CFD5'
rubber='171C22'
graphite='353A40'
face='51585D'
disc_x=-.052
rng=Random(122)
for x in [-.184,.184]:
    for z in [-.126,.126]:
        m.lathe(x,z,[(.024,-.059,rubber),(.027,-.055,graphite),(.027,-.044,brass),(.024,-.043,rubber),(.024,-.032,rubber), (0,-.032,rubber)],24,.21)
m.plank((0,-.032,0),.446,.336,.013,.018,rubber)
m.plank((0,-.012,0),.46,.35,.033,.019,wood)
# Thin veneer grain along the front face. All stripes share one GPU draw.
for i in range(43):
    m.box((rng.uniform(-.148,.148),rng.uniform(-.026,.002),.17532),
          (rng.uniform(.012,.088),.00029,.00016),rgb(wood,rng.uniform(.57,1.05)))
m.plank((0,.004,0),.46,.35,.0018,.019,brass)
m.plank((0,.009,0),.458,.348,.009,.019,graphite)
m.plank((0,.014,0),.447,.337,.002,.018,'202830')
m.plank((0,.015,0),.442,.332,.001,.017,'434C50')
# Machined platter rim, strobe marks and mat.
m.lathe(disc_x,0,[(.157,.0158,'11151B'),(.157,.019,'A8B3BA'),(.156,.021,'697175'),
    (.156,.032,chrome),(.153,.035,'191E21'),(.153,.038,rubber),(.132,.038,'24262A'),
    (.128,.038,rubber),(.084,.038,'23272A'),(0,.038,rubber)],96,.41)
for j in range(84):
    a=TAU*j/84
    m.box((disc_x+.1563*cos(a),.026,.1563*sin(a)),(.001,.003,.004),chrome,(0,-360*j/84,0))
# Damped arm socket and cue lever.
for x,z,s in [(.159,-.102,1),(.168,.122,.72),(.118,.122,.45)]:
    def ring(r,y,c): return (r*s,.016+y*s,c)
    m.lathe(x,z,[ring(.029,0,rubber),ring(.028,.004,chrome),ring(.026,.006,graphite),
        ring(.024,.018,brass),ring(.023,.02,chrome),ring(.023,.031,face),
        ring(.021,.033,graphite),ring(0,.033,graphite)],40,.48)
    m.box((x,.016+.033*s+.0005,z-.012*s),(.002,.001,.013*s),brass)
m.box((.155,.023,.04),(.014,.016,.02),rubber)
m.rod((.155,.028,.04),(.155,.062,.04),.0035,chrome,12,True)
m.rod((.145,.063,.04),(.164,.063,.04),.003,rubber)
m.box((-.195,.017,.135),(.036,.004,.019),rubber)
m.box((-.195,.0195,.135),(.029,.002,.011),'EEC694')
m.box((-.195,.0208,.135),(.018,.0004,.0016),'FFF1B7')
for x in [.183,.196]:
    m.box((x,.0165,-.033),(.005,.002,.06),rubber)
    m.box((x,.019,-.036 if x>.19 else -.023),(.009,.004,.01),brass)
for x in [-.205,.205]:
    for z in [-.152,.152]: m.rod((x,.015,z),(x,.016,z),.0028,'BABFC1',10,True)
m.box((.146,-.011,.1759),(.075,.019,.0018),rubber)
for i in range(13):
    m.box((.119+i*.0045,-.011,.177),(.002,.006+.004*sin(i*1.7),.0012),brass)
m.save('plinth')

m=Mesh()
profile=[(.15,0,'111314'),(.15,.002,'474D55'),(.149,.0028,'15161A')]
for j in range(41):
    r=.147-j*.00226
    shade=1.44 if j%9==0 else (1.08 if j%2 else .88)
    profile.append((r,.0029,rgb('23252A',shade)))
profile.extend([(.053,.003,brass),(.052,.003,'AD5537'),(.046,.0031,'FCB881'),
                (.041,.0032,'BE5D3B'),(.015,.0032,'F5D596'),(.013,.0033,'7B342D'),(0,.0033,rubber)])
m.lathe(0,0,profile,80,.99)
m.lathe(0,0,[(.004,.003,chrome),(.004,.012,chrome),(0,.013,'EEEEEE')],20,.38)
for j in range(9):
    m.box((.022,.0036,(j-4)*.003),(.016-abs(j-4)*.002,.00045,.00095),'FFE3C6')
m.save('groove')

m=Mesh()
m.lathe(0,0,[(.013,-.016,chrome),(.013,.009,brass),(.013,.016,graphite),(0,.016,rubber)],32,.5)
m.rod((0,0,-.054),(0,0,.143),.0042,brass,18,True)
m.rod((0,0,.143),(-.026,-.006,.183),.0042,brass,18,True)
m.rod((0,0,-.039),(0,0,-.012),.016,graphite,24,True)
m.rod((0,0,-.044),(0,0,-.038),.016,chrome,24,True)
m.rod((-.018,0,0),(.018,0,0),.0065,chrome,22,True)
m.box((-.029,-.009,.194),(.018,.009,.038),rubber,(0,-14,0))
m.box((-.031,-.016,.2),(.015,.008,.018),'D07A3E',(0,-14,0))
m.rod((-.031,-.016,.2),(-.032,-.024,.206),.001,chrome)
m.rod((-.023,-.009,.194),(.003,.003,.194),.0019,brass,10,True)
m.save('stylus_reference')  # comparison only, see adapt_tonearm.py
