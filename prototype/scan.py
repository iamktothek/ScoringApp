import cv2, numpy as np, sys, json
sys.path.insert(0,'.')
from bulls import detect_bulls
V='shoot1.mp4'
STEP=15            # every 15th frame = 2 fps
BASE_T=70          # baseline time (before first shot) -- a live app would take it after calibration
cap=cv2.VideoCapture(V); fps=cap.get(cv2.CAP_PROP_FPS); N=int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
def order(b):
    b=sorted(b,key=lambda t:t[1]); rows=[sorted(b[:4],key=lambda t:t[0]),sorted(b[4:6],key=lambda t:t[0]),sorted(b[6:],key=lambda t:t[0])]
    return [t for r in rows for t in r]
def read_at(t):
    cap.set(cv2.CAP_PROP_POS_MSEC,t*1000); ok,f=cap.read(); return f
base=read_at(BASE_T); bb=detect_bulls(base); assert len(bb)==10
BASEB=np.float32([[x,y] for x,y,r in order(bb)]); BASER=np.mean([r for *_,r in bb])
bgray=cv2.GaussianBlur(cv2.cvtColor(base,cv2.COLOR_BGR2GRAY),(0,0),2).astype(np.float32)
# per-bull face masks in baseline coords (annulus inside the disc; excludes printed labels roughly by using full face)
faces=[]
for (x,y) in BASEB:
    m=np.zeros(base.shape[:2],np.uint8); cv2.circle(m,(int(x),int(y)),int(BASER+10),255,-1); faces.append(m)
allmask=np.zeros(base.shape[:2],np.uint8)
for m in faces: allmask|=m
cands=[]   # dict(x,y,bull,first,last,n)
confirmed=[]
skipped=0; skips=[]
frame_i=0; t=0.0
cap.set(cv2.CAP_PROP_POS_FRAMES,0)
while True:
    ok=cap.grab()
    if not ok: break
    if frame_i%STEP==0:
        ok,f=cap.retrieve(); t=frame_i/fps
        b=detect_bulls(f)
        if len(b)!=10: skipped+=1; skips.append((round(t,1),'bulls=%d'%len(b))); frame_i+=1; continue
        P=np.float32([[x,y] for x,y,r in order(b)])
        H,_=cv2.findHomography(P,BASEB,0)
        res=np.linalg.norm(cv2.perspectiveTransform(P[None],H)[0]-BASEB,axis=1).max()
        if res>6: skipped+=1; skips.append((round(t,1),'align=%.1f'%res)); frame_i+=1; continue
        w=cv2.warpPerspective(f,H,(base.shape[1],base.shape[0]),flags=cv2.INTER_LINEAR,borderMode=cv2.BORDER_REPLICATE)
        g=cv2.GaussianBlur(cv2.cvtColor(w,cv2.COLOR_BGR2GRAY),(0,0),2).astype(np.float32)
        # per-bull brightness normalisation against baseline (auto-exposure drift)
        gn=g.copy()
        for m in faces:
            sel=m>0
            k=np.median(bgray[sel])/max(np.median(g[sel]),1); gn[sel]=g[sel]*k
        d=bgray-gn
        mk=((d>28)&(allmask>0)).astype(np.uint8)*255
        mk=cv2.morphologyEx(mk,cv2.MORPH_OPEN,np.ones((3,3),np.uint8))
        n,lab,st,cen=cv2.connectedComponentsWithStats(mk)
        seen=[]
        for k in range(1,n):
            a=st[k,4]; ww,hh=st[k,2],st[k,3]
            if not (40<=a<=700) or max(ww,hh)>45 or min(ww,hh)/max(ww,hh)<0.4: continue
            x,y=cen[k]
            if gn[int(y),int(x)]>75: continue
            seen.append((x,y,a))
        for (x,y,a) in seen:
            hit=next((c for c in cands if np.hypot(c['x']-x,c['y']-y)<12),None)
            if hit: hit['last']=t; hit['n']+=1; hit['miss']=0
            else: cands.append(dict(x=x,y=y,first=t,last=t,n=1,miss=0,a=a))
        for c in cands:
            if c['last']<t: c['miss']+=1
        for c in list(cands):
            if c['n']>=6 and not any(np.hypot(c['x']-q['x'],c['y']-q['y'])<12 for q in confirmed):
                confirmed.append(dict(c)); 
            if c['miss']>3 and c['n']<6: cands.remove(c)
    frame_i+=1
print("frames skipped (bulls not found / bad alignment):",skipped)
print(f"{len(confirmed)} shots found:")
for i,c in enumerate(sorted(confirmed,key=lambda c:c['first'])):
    print(f"  #{i+1} first seen {int(c['first']//60)}:{c['first']%60:04.1f}  pos=({c['x']:.0f},{c['y']:.0f})  area~{c['a']}")
json.dump([{k:float(v) for k,v in c.items()} for c in confirmed],open('scan.json','w'))
import collections
# group skips into contiguous runs
runs=[];
for tt,why in skips:
    if runs and tt-runs[-1][1]<=1.0: runs[-1][1]=tt; runs[-1][2].add(why.split('=')[0]+'='+why.split('=')[1] if why.startswith('bulls') else 'align')
    else: runs.append([tt,tt,{why if why.startswith('bulls') else 'align'}])
print("skipped runs (start-end s, reason):")
for a,b2,w in runs[:40]: print(f"  {a:6.1f}-{b2:6.1f}  {sorted(w)}")
print("total runs:",len(runs))
