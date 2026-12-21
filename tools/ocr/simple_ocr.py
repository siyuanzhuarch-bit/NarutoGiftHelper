"""Reference for the Java port: same steps, numpy only (no OpenCV contours), axis-aligned boxes."""
import numpy as np, onnxruntime as ort, sys, time
from PIL import Image
from collections import deque
M='wheel/rapidocr_onnxruntime/models/'
det=ort.InferenceSession(M+'ch_PP-OCRv3_det_infer.onnx'); rec=ort.InferenceSession(M+'ch_PP-OCRv3_rec_infer.onnx')
chars=['blank']+open('labels.txt',encoding='utf-8').read().splitlines()+[' ']

def resize(img, w, h):  # img HxWx3 uint8 (BGR), bilinear like Bitmap.createScaledBitmap(filter=true)
    return np.asarray(Image.fromarray(img[:,:,::-1]).resize((w,h), Image.BILINEAR))[:,:,::-1]

def detect(bgr, max_side):
    H,W=bgr.shape[:2]
    r=min(1.0, max_side/max(H,W)); w=max(32,int(round(W*r/32))*32); h=max(32,int(round(H*r/32))*32)
    x=resize(bgr,w,h).astype(np.float32)/255.
    x=(x-np.array([0.485,0.456,0.406],np.float32))/np.array([0.229,0.224,0.225],np.float32)
    prob=det.run(None,{det.get_inputs()[0].name:x.transpose(2,0,1)[None]})[0][0,0]
    bm=prob>0.3
    # dilation with a 2x2 kernel
    d=bm.copy(); d[1:,:]|=bm[:-1,:]; d[:,1:]|=bm[:,:-1]; d[1:,1:]|=bm[:-1,:-1]
    seen=np.zeros_like(d); boxes=[]
    for y0,x0 in zip(*np.nonzero(d)):
        if seen[y0,x0]: continue
        q=deque([(y0,x0)]); seen[y0,x0]=1; ys=[];xs=[]
        while q:
            y,x=q.popleft(); ys.append(y); xs.append(x)
            for dy,dx in ((1,0),(-1,0),(0,1),(0,-1)):
                ny,nx=y+dy,x+dx
                if 0<=ny<h and 0<=nx<w and d[ny,nx] and not seen[ny,nx]: seen[ny,nx]=1; q.append((ny,nx))
        x1,x2,y1,y2=min(xs),max(xs)+1,min(ys),max(ys)+1
        if min(x2-x1,y2-y1)<3: continue
        if prob[y1:y2,x1:x2].mean()<0.5: continue          # box_thresh, "fast" score = mean over the box
        bw,bh=x2-x1,y2-y1; dist=bw*bh*1.6/(2*(bw+bh))     # unclip
        x1-=dist;x2+=dist;y1-=dist;y2+=dist
        sx,sy=W/w,H/h
        boxes.append((max(0,int(x1*sx)),max(0,int(y1*sy)),min(W,int(x2*sx)),min(H,int(y2*sy))))
    return boxes

def recognize(bgr, b):
    x1,y1,x2,y2=b; crop=bgr[y1:y2,x1:x2]; ch,cw=crop.shape[:2]
    if ch<4 or cw<4: return '',0
    rw=max(1,min(48*40,int(np.ceil(48*cw/ch))))
    x=resize(crop,rw,48).astype(np.float32).transpose(2,0,1)/255.; x=(x-0.5)/0.5
    out=rec.run(None,{rec.get_inputs()[0].name:x[None]})[0][0]
    idx=out.argmax(1); prob=out.max(1); s=[];ps=[];last=-1
    for i,p in zip(idx,prob):
        if i!=0 and i!=last: s.append(chars[i]); ps.append(p)
        last=i
    return ''.join(s), (float(np.mean(ps)) if ps else 0)

def ocr(path, max_side):
    bgr=np.asarray(Image.open(path).convert('RGB'))[:,:,::-1].copy()
    t=time.time(); boxes=detect(bgr,max_side); out=[]
    for b in boxes:
        t_,s=recognize(bgr,b)
        if t_ and s>=0.5: out.append((t_,(b[0]+b[2])//2,(b[1]+b[3])//2,round(s,2)))
    return out, time.time()-t

if __name__=='__main__':
    for side in (int(a) for a in sys.argv[2:]):
        res,dt=ocr(sys.argv[1],side); print(f'-- max_side {side}: {len(res)} texts {dt:.2f}s'); print('   ',' | '.join(r[0] for r in res))
