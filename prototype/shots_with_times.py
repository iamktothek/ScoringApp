import cv2, numpy as np, sys
sys.path.insert(0,'.')
from bulls import detect_bulls
V='shoot1.mp4'
times=["1:33","2:03","2:31","2:58","3:26","3:55","4:14","4:36","4:58","5:25"]
def sec(s): m,x=s.split(':'); return int(m)*60+int(x)
cap=cv2.VideoCapture(V)
def frame(t):
    cap.set(cv2.CAP_PROP_POS_MSEC,t*1000); ok,f=cap.read(); assert ok; return f
def avg(t):
    fs=[]
    for dt in (0,0.2,0.4):
        fs.append(frame(t+dt).astype(np.float32))
    return np.mean(fs,0).astype(np.uint8)
def order(b):
    b=sorted(b,key=lambda t:t[1]); rows=[sorted(b[:4],key=lambda t:t[0]),sorted(b[4:6],key=lambda t:t[0]),sorted(b[6:],key=lambda t:t[0])]
    return [t for r in rows for t in r]
def register(src,dst):
    bs=detect_bulls(src); bd=detect_bulls(dst)
    assert len(bs)==10 and len(bd)==10,(len(bs),len(bd))
    pa=np.float32([[x,y] for x,y,r in order(bs)]); pb=np.float32([[x,y] for x,y,r in order(bd)])
    H,_=cv2.estimateAffinePartial2D(pa,pb,method=cv2.LMEDS)
    return cv2.warpAffine(src,H,(dst.shape[1],dst.shape[0]),flags=cv2.INTER_LINEAR,borderMode=cv2.BORDER_REPLICATE)
out=[]
RINGS=[25,39,52,67,80,100]
import json
res=[]
final=None
for i,ts in enumerate(times):
    t=sec(ts)
    before=avg(t-5); after=avg(t+6)
    bw=register(before,after)
    ga=cv2.GaussianBlur(cv2.cvtColor(after,cv2.COLOR_BGR2GRAY),(0,0),2)
    gb=cv2.GaussianBlur(cv2.cvtColor(bw,cv2.COLOR_BGR2GRAY),(0,0),2)
    d=(gb.astype(int)-ga.astype(int))  # positive where after is darker
    m=(d>28).astype(np.uint8)*255
    m=cv2.morphologyEx(m,cv2.MORPH_OPEN,np.ones((3,3),np.uint8))
    n,lab,st,cen=cv2.connectedComponentsWithStats(m)
    bulls=detect_bulls(after)
    cands=[]
    for k in range(1,n):
        x,y=cen[k]; a=st[k,4]
        w,h=st[k,2],st[k,3]
        if not (40<=a<=700) or max(w,h)>45 or min(w,h)/max(w,h)<0.4: continue
        if ga[int(y),int(x)]>75: continue
        for j,(bx,by,br) in enumerate(bulls):
            if np.hypot(x-bx,y-by)<br+25: cands.append((a,x,y,j,bx,by,br)); break
    cands.sort(reverse=True)
    a,x,y,j,bx,by,br=cands[0]
    # refine bull centre from the bright centre dot
    gx=cv2.cvtColor(after,cv2.COLOR_BGR2GRAY)
    x0,y0=int(bx),int(by); sub=cv2.GaussianBlur(gx,(0,0),1.2)[y0-14:y0+15,x0-14:x0+15]
    dy,dx=np.unravel_index(np.argmax(sub),sub.shape); cx,cy=x0-14+dx,y0-14+dy
    # sub-pixel hole centre: centroid of the thresholded blob
    ys,xs=np.nonzero(lab==[k for k in range(1,n) if abs(cen[k][0]-x)<1e-6 and abs(cen[k][1]-y)<1e-6][0])
    hx,hy=xs.mean(),ys.mean(); hr=np.sqrt(len(xs)/np.pi)
    dist=float(np.hypot(hx-cx,hy-cy))
    zone=next((k for k,rr in enumerate(RINGS) if dist<=rr),None)
    bull_no=[k+1 for k,t in enumerate(order(bulls)) if abs(t[0]-bx)<1 and abs(t[1]-by)<1][0]
    res.append(dict(shot=i+1,time=ts,bull=bull_no,dx=float(hx-cx),dy=float(hy-cy),dist_px=round(dist,1),hole_r_px=round(hr,1),zone=zone))
    print(f"shot {i+1:2d} {ts}  bull {bull_no:2d}  dist={dist:5.1f}px ({dist/br*100:4.0f}% of disc radius)  hole_r~{hr:4.1f}px  zone={zone}")
    final=after; 
    if i==9:
        vis=after.copy()
        for r in res:
            pass
json.dump(res,open('shots.json','w'))
