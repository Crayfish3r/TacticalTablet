#!/usr/bin/env python3
"""Optional offline icon renderer. Needs numpy and Pillow only; generated icon is shipped."""
from pathlib import Path
import math,json
import numpy as np
from PIL import Image
R=Path(__file__).resolve().parents[2]/'src/main/resources/assets/utopia'
m=json.loads((R/'models/block/player_safe_mesh.json').read_text()); tex=np.asarray(Image.open(R/'textures/block/player_safe.png').convert('RGBA'))
N=256; pivot=np.array(m['pivot']); angle=math.radians(m['closed']); rot=np.array([[math.cos(angle),0,math.sin(angle)],[0,1,0],[-math.sin(angle),0,math.cos(angle)]])
cam=np.array([.78,.53,-1.35]); cam/=np.linalg.norm(cam); right=np.cross([0,1,0],cam);right/=np.linalg.norm(right); up=np.cross(cam,right)
faces=[]
for part in ['body','door']:
 for f in m[part]:
  f=np.array(f,dtype=float); xyz=f[:,:3].copy()
  if part=='door': xyz=(xyz-pivot)@rot.T+pivot
  normal=np.cross(xyz[1]-xyz[0],xyz[2]-xyz[0]); n=np.linalg.norm(normal)
  if n<1e-8: continue
  normal/=n
  screen=np.stack([xyz@right,-xyz@up,xyz@cam],axis=1); faces.append((screen,f[:,3:],normal))
coords=np.concatenate([f[0] for f in faces]); lo=coords[:,:2].min(axis=0); hi=coords[:,:2].max(axis=0); scale=(N-24)/max(hi-lo); center=(lo+hi)/2
out=np.zeros((N,N,4),dtype=np.uint8); zbuf=np.full((N,N),-np.inf)
light=np.array([-.45,.85,-.65]);light/=np.linalg.norm(light)
for v,uv,normal in faces:
 v=v.copy(); v[:,:2]=(v[:,:2]-center)*scale+N/2
 shade=.60+.40*max(0.,float(normal@light))
 for ids in ((0,1,2),(0,2,3)):
  a,b,c=v[list(ids)]; u=uv[list(ids)]; den=(b[1]-c[1])*(a[0]-c[0])+(c[0]-b[0])*(a[1]-c[1]);
  if abs(den)<1e-9:continue
  x0=max(0,int(np.floor(min(a[0],b[0],c[0])))); x1=min(N-1,int(np.ceil(max(a[0],b[0],c[0])))); y0=max(0,int(np.floor(min(a[1],b[1],c[1])))); y1=min(N-1,int(np.ceil(max(a[1],b[1],c[1]))));
  yy,xx=np.mgrid[y0:y1+1,x0:x1+1]; x=xx+.5;y=yy+.5
  l=((b[1]-c[1])*(x-c[0])+(c[0]-b[0])*(y-c[1]))/den; k=((c[1]-a[1])*(x-c[0])+(a[0]-c[0])*(y-c[1]))/den;j=1-l-k
  depth=l*a[2]+k*b[2]+j*c[2]; good=(l>=-1e-7)&(k>=-1e-7)&(j>=-1e-7)&(depth>zbuf[yy,xx]);
  tx=np.clip(((l*u[0,0]+k*u[1,0]+j*u[2,0])*tex.shape[1]).astype(int),0,tex.shape[1]-1);ty=np.clip(((l*u[0,1]+k*u[1,1]+j*u[2,1])*tex.shape[0]).astype(int),0,tex.shape[0]-1); colors=tex[ty,tx].copy();good&=colors[:,:,3]>127
  colors[:,:,:3]=(colors[:,:,:3]*shade).astype(np.uint8);out[yy[good],xx[good]]=colors[good];zbuf[yy[good],xx[good]]=depth[good]
Image.fromarray(out).resize((128,128),Image.Resampling.LANCZOS).save(R/'textures/item/player_safe.png')
