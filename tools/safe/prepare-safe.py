#!/usr/bin/env python3
"""Convert the actual generic Blockbench safe to a two-part render mesh; preserve the author UVs."""
import base64, json, math, sys, uuid
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / 'model-sources/safe/player_safe.bbmodel'
ASSET = ROOT / 'src/main/resources/assets/utopia'

def dump(path, obj):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(obj, ensure_ascii=False, separators=(',', ':')), encoding='utf-8')

def main():
    model = json.loads(SOURCE.read_text(encoding='utf-8'))
    assert model['meta']['model_format'] == 'free'
    elements = {e['uuid']: e for e in model['elements']}
    groups = {}; body = []; door = []; seen = set()
    def walk(children, moving=False):
        for entry in children:
            if isinstance(entry, dict):
                groups[entry['name']] = entry
                is_door = entry['name'] == 'door_pivot'
                if not is_door and any(entry.get('rotation', [0,0,0])):
                    raise ValueError('Unsupported rotated group: '+entry['name'])
                walk(entry['children'], moving or is_door)
                continue
            if entry in seen: raise ValueError('Duplicate element')
            seen.add(entry)
            (door if moving else body).append(elements[entry])
    walk(model['outliner'])
    assert seen == set(elements)
    pivot = groups['door_pivot']; assert pivot['rotation'] == [0.0,3.0,0.0]
    tex = model['textures']; assert len(tex)==1 and tex[0]['source'].startswith('data:image/png;base64,')
    w,h = model['resolution']['width'],model['resolution']['height']
    assert (w,h)==(256,256)
    def mesh(parts):
        out=[]
        def face(points, uv):
            assert len(points) in (3,4) and len(uv)==len(points)
            if len(points)==3: points=points+[points[-1]]; uv=uv+[uv[-1]]
            out.append([[round(x,6),round(y,6),round(z,6),round(u/w,7),round(v/h,7)] for (x,y,z),(u,v) in zip(points,uv)])
        for e in parts:
            if any(e.get('rotation',[0,0,0])): raise ValueError('Rotated element '+e['name'])
            if e['type']=='mesh':
                for f in e['faces'].values():
                    if f['texture']!=0: raise ValueError('Unexpected texture')
                    keys=f['vertices']; o=e['origin']
                    face([[a+b for a,b in zip(e['vertices'][k],o)] for k in keys],[f['uv'][k] for k in keys])
            elif e['type']=='cube':
                x,y,z=e['from']; X,Y,Z=e['to']
                # Corners in outward winding; UVs as seen from outside.
                sides={'north':[(X,Y,z),(X,y,z),(x,y,z),(x,Y,z)],
                       'south':[(x,Y,Z),(x,y,Z),(X,y,Z),(X,Y,Z)],
                       'west':[(x,Y,z),(x,y,z),(x,y,Z),(x,Y,Z)],
                       'east':[(X,Y,Z),(X,y,Z),(X,y,z),(X,Y,z)],
                       'up':[(x,Y,z),(x,Y,Z),(X,Y,Z),(X,Y,z)],
                       'down':[(x,y,Z),(x,y,z),(X,y,z),(X,y,Z)]}
                for name,f in e['faces'].items():
                    if f['texture']!=0 or f.get('rotation',0)!=0: raise ValueError('Unexpected cube face')
                    u,v,U,V=f['uv']; face(sides[name],[(u,v),(u,V),(U,V),(U,v)])
            else: raise ValueError('Unknown element type '+e['type'])
        return out
    data={'pivot':pivot['origin'],'closed':3,'open':100,'durationTicks':12,'scale':1.5/27,'body':mesh(body),'door':mesh(door)}
    dump(ASSET/'models/block/player_safe_mesh.json',data)
    target=ASSET/'textures/block/player_safe.png'; target.parent.mkdir(parents=True,exist_ok=True)
    target.write_bytes(base64.b64decode(tex[0]['source'].split(',',1)[1]))
    print(f"{len(body)} static elements, {len(door)} moving elements; {len(data['body'])+len(data['door'])} faces")
if __name__=='__main__': main()
