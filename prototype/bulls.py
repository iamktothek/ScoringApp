import cv2, numpy as np, sys

def detect_bulls(img):
    g = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    g = cv2.medianBlur(g, 5)
    c = cv2.HoughCircles(g, cv2.HOUGH_GRADIENT, dp=1.5, minDist=150,
                         param1=120, param2=60, minRadius=85, maxRadius=115)
    return [] if c is None else c[0]

if __name__ == "__main__":
    for p in sys.argv[1:]:
        img = cv2.imread(p)
        b = detect_bulls(img)
        print(p, len(b))
        for x,y,r in sorted(b, key=lambda t:(round(t[1]/150),t[0])):
            print(f"  {x:.0f},{y:.0f} r={r:.0f}")
            cv2.circle(img,(int(x),int(y)),int(r),(0,255,0),3)
            cv2.circle(img,(int(x),int(y)),4,(0,0,255),-1)
        cv2.imwrite(p.replace('.png','_bulls.png'), cv2.resize(img,(960,540)))
