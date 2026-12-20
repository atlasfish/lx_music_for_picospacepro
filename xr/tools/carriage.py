"""Static passenger cabin plus separate mobile scenic layers. All dimensions in m.
+x = along the train, +y = up, -z = looking out to sea. Keep the listener still.
"""
import sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent))
from geometry import Mesh, rgb, mix, TAU, cos, sin, pi
from interior import Interior

m=Interior()
ivory='C6A890'
steel='9E8F82'
rim='594746'
shade='2A2632'
velour='1F535D'
dark='162F3C'
brass='BE8F56'
lit='FFDCA2'

def box(x,y,z,w,h,d,c,bright=False):
    start=len(m.p)
    m.box((x,y,z),(w,h,d),c,lit=not bright)
    if isinstance(m,Interior) and ((w>1.86 and h>.32) or (w>.1 and h>1.45) or
            (w>.9 and h>.4) or (abs(x)>6.88 and d>.56 and h>.41) or
            (w>.082 and h>.63 and h<.83) or c=='645350' or c=='F3B777'):
        m.mark('maple',start)

def pole(p,q,r=.014,col='B7B4AD',sides=12):
    m.rod(p,q,r,col,sides,True)

def strap(x,z,dy=0):
    # The loop folds around the longitudinal support.
    box(x,.886,z+.0305*(1 if z<0 else -1),.039,.025,.086,'795444')
    if abs(x)>2.99:
        box(x,.746,z,.032,.304,.018,'805342')
        pole((x-.05,.499,z),(x+.05,.499,z),.009,'D4BD99',6)
        for side in [-1,1]:
            pole((x+side*.05,.499,z),(x,.608,z),.009,'D4BD99',6)
        return
    color='FFEDC8'
    y=.435+dy
    box(x,.71+dy*.5,z,.033,.353-dy,.014,'754F37')
    box(x,.567+dy,z,.042,.055,.026,'986647')
    for side in [-1,1]:
        box(x+.014*side,.689+dy,z+(.0075 if z<0 else -.0075),.002,.216,.002,'B58B62')
        if abs(x)<1:
            for k in range(10):
                a,b=x+.011*side,.592+.0137*k+dy
                t=z+(.0073 if z<0 else -.0073)
                Mesh.face(m,[(a,b,t),(a+.0018,b,t),(a+.0018,b+.006,t),(a,b+.006,t)],'CBA373')
    pole((x,.566+dy,z-.019),(x,.566+dy,z+.018),.01,'483835')
    pole((x,.566+dy,z-.02),(x,.566+dy,z+.02),.0065,'BBA17B')
    pole((x-.023,.541+dy,z),(x+.023,.541+dy,z),.012,'BB9770')
    points=[(-.025,.105),(.025,.105),(.059,.026),(.054,.008),(.039,0),(-.039,0),(-.054,.008),(-.059,.026)]
    for j,(dx,h) in enumerate(points):
        a,b=points[j-1]
        pole((x+dx,y+h,z),(x+a,y+b,z),.0105,color,12)


def bench(x,z,width,sign):
    front=z+sign*.465
    box(x,-.915,z+sign*.232,width,.418,.435,'45414A')
    box(x,-.975,z+sign*.452,width-.05,.13,.009,'27252B')
    for j in range(14):
        box(x+(j-6.5)*.055,-.976,z+sign*.46,.018,.103,.007,'161B23')
    # Upholstery and rolled piping.
    m.bench(x,z,sign,width)
    box(x,-.739,front+sign*.046,width,.019,.021,steel)

m.floor()
box(0,1.069,.22,14.6,.062,2.68,'C5BDAE')
for z in [-.672,.04,.91,1.312]:
    box(0,1.02,z,14.5,.034,.162,'867467')
    box(0,.995,z,14.45,.021,.135,'FFF0CF',True)
    for i in range(-3,4): box(i*2.044, .974,z,.027,.024,.161,'766961')
for z in (-1.002,1.489):
    box(0,-1.075,z,14.21,.102,.054,'514143')
    box(0,-1.032,z,14.21,.012,.059,'B68C67')
    # Coving between ceiling and side panels.
    box(0,1.001,z,14.21,.09,.096,'A38168')
    box(0,.961,z,14.21,.016,.114,'654C42')
for j in range(-3,4):
    box(j*2.05,1.02,.2,.043,.038,2.54,'918679')
    for z,d in [(-1.067,1),(1.554,-1)]:
        x=j*2.05
        is_door=abs(j)==2
        # Wide split panes with independent recessed sash and metal catches.
        edge=z+d*.038
        wall=rgb(ivory,.97 if z<0 else .86)
        box(x,.807,z,2.05,.49,.085,wall)
        box(x,-.745,z,2.05,.816,.084,'947B6A' if d>0 else 'C79472')
        for dx in [-.955,.955]:
            box(x+dx,.12,z,.14,1.56,.087,wall)
        if not is_door:
            m.gasket(x,.124,edge,d)
            box(x-.364,.108,z,0.017,.90,.08,rim)
            box(x-.359,.108,z+d*.044,.009,.90,.012,'CF956D')
            box(x,.326,edge+d*.011,1.70,.029,.018,'47313A')
            box(x,.317,edge+d*.022,1.68,.003,.01,'F6C597')
            box(x,.325,edge,1.683,.017,.023,'4A393B')
            box(x,.338,edge+.012*d,1.683,.007,.028,'C3ACA0')
            for dx in [-.787,.787]:
                box(x+dx,.31,edge+.024*d,.044,.032,.035,brass)
        if not is_door:
            box(x,-.32,edge+.028*d,1.89,.037,.097,'F3B777')
            box(x,-.355,edge+.018*d,1.937,.035,.086,'584040')
        box(x,.61,edge,1.939,.051,.034,'645350')
        box(x,.642,edge+d*.02,1.938,.011,.023,'FFCC98',True)
        # Luggage shelf, longitudinal rails and hand holds.
        outer=z+d*.394
        for l in range(6): pole((x-1.027,.797,edge+d*(.048+l*.057)),(x+1.027,.797,edge+d*(.048+l*.057)),.007,steel,8)
        pole((x-1.029,.798,outer),(x+1.029,.798,outer),.02)
        pole((x-1.026,.897,z+.559*d),(x+1.026,.897,z+.559*d),.017)
        for dx in ([-.784,.74] if not j and d>0 else [-.76,-.26,.26,.76]):
            strap(x+dx,z+.498*d,.022*(j%2))
        if is_door:
            # Split sliding doors, through openings with dark rubber returns,
            # kick plates and ribbed thresholds. Keep glazing at the pane plane.
            for side in [-1,1]:
                cx=x+.497*side
                for offset in (.058,.914):
                    box(x+side*offset,.122,z+.066*d,.116,.91,.083,'AC9887')
                box(cx,-.694,z+.074*d,.972,.858,.077,'BA9680')
                box(cx,.736,z+.074*d,.972,.46,.077,'BEAC94')
                for offset in (.107,.844):
                    box(x+side*offset,.121,z+.113*d,.033,.774,.034,'3B3439')
                for height in (-.265,.505):
                    box(x+.475*side,height,z+.113*d,.771,.037,.034,'45383A')
                box(cx,-1.005,z+.119*d,.928,.177,.02,'796966')
                box(cx,-.846,z+.116*d,.923,.008,.014,'725748')
                box(x+.138*side,-.465,z+.122*d,.095,.222,.023,'645252')
                box(x+.138*side,-.465,z+.134*d,.059,.186,.011,'2F2931')
                pole((x+.138*side,-.56,z+.143*d),(x+.138*side,-.37,z+.143*d),.012,steel,8)
            for dx in [-.976,0,.976]:
                box(x+dx,-.05,z+.109*d,.033,2.10,.06,'504C4B')
            box(x,-1.114,z+.208*d,1.972,.022,.184,'6D5A52')
            for k in range(3):
                box(x,-1.103,z+(.18+.043*k)*d,1.92,.006,.011,'BCA489')
        else:
            bench(x,edge,1.994,d)
        h=x+.992
        pole((h,.76,outer),(h,.922,edge),.017)
        pole((h,.8,outer),(h,.8,edge),.013)
        pole((h,-1.123,z+.596*d),(h,.897,z+.596*d),.017)
        pole((h,.897,z+.596*d),(h,.897,z+.559*d),.018)
        pole((h,-1.121,z+.596*d),(h,-1.081,z+.596*d),.034,'7C6454')
        pole((h,-1.086,z+.596*d),(h,-1.079,z+.596*d),.029,'D6B791')
        # Route the end rail through the gap between the two benches.
        stop=h+.033
        pole((stop,-.45,z+.596*d),(stop,-.45,edge),.014)
        pole((h,-.45,z+.596*d),(stop,-.45,z+.596*d),.016)
        # Subtle edge catches and seat-end grab rails.
        box(h,.115,edge+.025*d,.085,.72,.025,'92796E')
        box(h,.156,edge+.043*d,.057,.161,.014,'534342')
        box(h,.155,edge+.051*d,.044,.147,.01,'CAB9A2')
        box(h,.176,edge+.058*d,.032,.05,.008,'413838')
        box(h,.127,edge+.059*d,.027,.012,.008,'EC9F5B')
        if abs(j)<2:
            for k in range(5):
                box(h,.098+k*.0032,edge+.059*d,.028,.0014,.003,'4E3D32')
            for y0 in [.146,.202]:
                box(h,y0,edge+.063*d,.032,.0018,.004,'ECB779')
            for side in [-1,1]:
                for k in range(2):
                    pole((h+.018*side,.092+.129*k,edge+.056*d),(h+.018*side,.092+.129*k,edge+.061*d),.002,'856E5C',7)
            for s in [-1,1]:
                for k in range(8):
                    box(h+s*.029,.272+.009*k,edge+.042*d,.013,.003,.002,'B6977C')
        for hh in [-.189,.378]:
            pole((h,hh,edge+d*.03),(h,hh,edge+d*.044),.009,steel,8)
        if abs(j)<2 and not is_door:
            for dx in [-.797,.793]:
                box(x+dx,.31,edge+d*.052,.053,.036,.013,'373538')
                box(x+dx,.314,edge+d*.061,.047,.021,.006,'E4B682')
                for delta in [-.014,.014]:
                    pole((x+dx+delta,.312,edge+d*.064),(x+dx+delta,.312,edge+d*.07),.004,rim,8)
            box(x,-.264,edge+d*.009,1.676,.009,.017,'D89866')
            box(x,-.28,edge+d*.031,1.706,.013,.039,'CB996A')
            box(x,-.292,edge+d*.032,1.709,.009,.048,'574038')
            if j or d<0:
                box(x+.64,-.202,edge-d*.014,.251,.055,.006,'766653')
                for k in range(6):
                    box(x+.539+.039*k,-.195,edge-d*.010,.023,.003,.003,'B5AA8C')
            for hh in [.29,-.42]:
                pole((h,hh-.016,z+d*.596),(h,hh+.016,z+d*.596),.023,'85624E')
                pole((h,hh+.01,z+d*.596),(h,hh+.018,z+d*.596),.024,'E7C193')
# End bulkheads, gangway window, amber marker lamps.
for x in [-7.16,7.16]:
    s=1 if x<0 else -1
    def panel(depth,y,z,w,h,col,thick=.022):
        box(x+s*depth,y,.2435+z,thick,h,w,col)
    panel(0,-.03,0,2.7,2.26,'968373',.15)
    panel(.091,-.061,0,1.045,2.13,'44353B',.042)
    panel(.116,-.07,0,.965,2.05,'BB9879')
    panel(.13,.161,0,.822,1.136,'6D5150')
    panel(.144,.161,0,.771,1.085,'2C2730')
    panel(.154,.161,0,.727,1.041,'3E454D')
    # Reflections fall within the tinted end glazing.
    for offset,span,tint in [(-.18,.078,'59616A'),(-.119,.014,'746F6A'),(.095,.036,'534D54')]:
        m.box((x+s*.166,.161,.2435+offset),(.006,1.009,span),tint,(-13,0,0))
    panel(.17,.621,0,.722,.018,'A28973')
    panel(.166,-.943,0,.905,.232,'79655F')
    panel(.183,-1.114,0,1.058,.043,'AC9478',.224)
    panel(.143,.867,0,.796,.149,'29252E',.076)
    for j in range(-5,6):
        panel(.185,.866,.054*j,.035,.045,lit,.017)
    for side in [-1,1]:
        panel(.105,.015,.537*side,.026,2.03,'DAAB7F',.072)
        panel(.089,-.662,.891*side,.641,.902,'816554')
        panel(.112,-.242,.891*side,.674,.034,'D7AB81',.056)
        panel(.095,.76,.891*side,.512,.244,'6F5F52')
        for j in range(5):
            panel(.112,.677+j*.04,.891*side,.445,.015,'423437')
        for y in (-.62,.49):
            panel(.137,y,.688*side,.094,.092,'5B4947',.115)
        grab_z=.2435+.688*side
        pole((x+s*.194,-.63,grab_z),(x+s*.194,.505,grab_z),.021)
    panel(.146,-.555,.32,.119,.222,'644E49',.048)
    panel(.168,-.555,.32,.081,.193,'3B3033')
    panel(.186,-.554,.32,.02,.195,steel)
# Recessed steel passenger information panel in the lintel.
# The front surface is filled by the lyrics in StageWords at runtime.
for dx in [-.52,.52]:
    box(-.08+dx,.692,-.95,.066,.208,.09,'58473E')
    pole((-.08+dx,.663,-1.013),(-.08+dx,.663,-.934),.02,'57483C')
for w,h,depth,color in [(1.335,.219,-.965,'312936'),(1.316,.207,-.943,'846556'),
                        (1.305,.2,-.934,'F2CEA0'),(1.292,.186,-.927,'574640'),
                        (1.274,.168,-.917,'2B2731'),(1.24,.142,-.909,'15141B')]:
    box(-.08,.636,depth,w,h,.012,color)
for dx in [-.63,.63]:
    for dy in [.061,-.061]:
        pole((dx-.08,.636+dy,-.911),(dx-.08,.636+dy,-.902),.0065,'AF8C66')
for i in range(9):
    for side in [-1,1]:
        box(-.08+side*.586,.638+(i-4)*.012,-.9,.052,.005,.005,'40343A')
# Fine wire gasket around the information display and warm lamp reflectors.
for dy in [-.077,.077]:
    box(-.08,.636+dy,-.9,1.232,.003,.006,'875D45')
for s in [-1,1]:
    for k in range(3):
        box(-.08+s*.575,.635+.019*(k-1),-.899,.024,.004,.004,'B58159')
for p in [-.877,.877]:
    for t in [-.226,.448]:
        pole((p,t,-1.016),(p,t,-.987),.0062,'CCAE7F',12)
        box(p,t,-.985,.0075,.0018,.0016,'46342B')
m.shade()
source=Path(sys.argv[sys.argv.index('--')+1]) if '--' in sys.argv else Path(__file__).resolve().parents[3]/'Logs/lx-public'
m.material_parts(source)
from sunlight import stream
stream(m,'local_line')
m.save('local_line')
if '--cabin-only' in sys.argv:
    # Blender executes this file as a script. Skip regenerating outdoor assets.
    print('Cabin complete')
else:
    from coast import exterior
    exterior()
