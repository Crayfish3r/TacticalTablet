#!/usr/bin/env python3
"""Publish a NEW full named-world copy from a verified 04 bundle; never modify a source world."""
import argparse, hashlib, json, os, shutil, subprocess, sys, tempfile
from pathlib import Path
import migration_bundle as M

ACK = 'I_VERIFY_LAUNCHER_ONLY_ACCESS'
FILES = {'utopia-market.json','utopia-market.json.bak','utopia-market.sha256','utopia-safes054.dat','utopia-antennas.json'}

def java_run(*args):
    # Use the same exact pinned persistence source set as the updated migration tool.
    source=sorted((M.REPO/'src/main/java/com/makar/utopia/persistence/player').glob('*.java'))
    M.require({p.name for p in source}==set(M.PINNED),'Persistence source set differs; review before migration')
    for p in source:
        M.plain(p); b=p.read_bytes().replace(b'\r\n',b'\n')
        M.require(hashlib.sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()==M.PINNED[p.name],f'Source mismatch {p.name}')
    tool=M.REPO/'tools/migration/ActivationTool.java'
    M.plain(tool)
    with tempfile.TemporaryDirectory(prefix='utopia063-') as td:
        subprocess.run(['javac','--release','17','-encoding','UTF-8','-d',td,*map(str,source),str(tool)],check=True)
        subprocess.run(['java','-cp',td,'com.makar.utopia.persistence.player.ActivationTool',*map(str,args)],check=True)

def activate(bundle,target):
    M.distinct(bundle,target)
    with M.exclusive(target):
        M.require(not os.path.lexists(target),'Destination exists; never replace a world')
        m=M.verify(bundle); before=M.inventory(bundle); cand=bundle/'candidate'; source=bundle/'source'; crash=m['durability']=='PROCESS_CRASH_ONLY'
        M.require({p.name for p in (cand/'data').iterdir()}==FILES,'Unexpected candidate store set')
        M.require(set(p.name for p in (cand/'playerdata').iterdir())=={p.name for p in (source/'playerdata').glob('*.dat')},'Candidate playerdata set differs')
        M.require(not (source/'utopia').exists() or not any((source/'utopia').iterdir()),'Source has named data; no merge')
        with tempfile.TemporaryDirectory(prefix='.'+target.name+'.activation-',dir=target.parent) as td:
            stage=Path(td)/'world'; M.copy_snapshot(source,stage,m['source'])
            for name in FILES: shutil.copyfile(cand/'data'/name,stage/'data'/name)
            for p in (cand/'playerdata').iterdir():
                M.plain(p); shutil.copyfile(p,stage/'playerdata'/p.name)
                # Stale legacy fallback must not become authority; retained in bundle/source.
                old=stage/'playerdata'/(p.name+'_old')
                if old.exists(): old.unlink()
            if (stage/'utopia').exists(): (stage/'utopia').rmdir()
            shutil.copytree(cand/'utopia',stage/'utopia')
            root=stage/'utopia'; shutil.copyfile(bundle/'mapping.tsv',root/'identities.tsv')
            marker={'schema':1,'authority':'NAME_JSON','durability':m['durability'],'mappingSha256':M.sha_file(root/'identities.tsv')[1],'launcherOnly':True}
            (root/'activation-063.json').write_text(json.dumps(marker,sort_keys=True)+'\n',encoding='utf-8')
            java_run('verify',stage)
            M.require(M.inventory(bundle)==before,'Bundle changed during activation')
            M.publish(stage,target,crash)
        print('PUBLISHED NAMED WORLD COPY:',target,'; Forge acceptance still required')

def enroll(source,mapping,target,cents):
    M.distinct(source,target); M.distinct(mapping,target)
    with M.exclusive(target):
        M.require(not os.path.lexists(target),'Destination exists')
        before=M.inventory(source); identity=M.sha_file(mapping)
        with tempfile.TemporaryDirectory(prefix='.'+target.name+'.enroll-',dir=target.parent) as td:
            stage=Path(td)/'world';M.copy_snapshot(source,stage,before)
            marker=json.loads((stage/'utopia/activation-063.json').read_text(encoding='utf-8'),object_pairs_hook=M.unique_object)
            java_run('enroll',stage,mapping,cents)
            M.require(M.inventory(source)==before and M.sha_file(mapping)==identity,'Source/mapping changed')
            M.publish(stage,target,marker['durability']=='PROCESS_CRASH_ONLY')
        print('PUBLISHED NEW ENROLLMENT COPY:',target)

def main():
    p=argparse.ArgumentParser(description=__doc__);sub=p.add_subparsers(dest='command',required=True)
    for name in ('activate','enroll'):
        q=sub.add_parser(name);q.add_argument('--destination',required=True);q.add_argument('--server-stopped',action='store_true',required=True);q.add_argument('--launcher-only',required=True,choices=[ACK])
        if name=='activate':q.add_argument('--bundle',required=True)
        else:q.add_argument('--world',required=True);q.add_argument('--mapping',required=True);q.add_argument('--starting-cents',required=True,type=int)
    a=p.parse_args();target=M.destination(a.destination)
    if a.command=='activate':activate(Path(a.bundle).resolve(strict=True),target)
    else:
        M.require(0<=a.starting_cents<=9223372036854775807,'Starting cents outside long range');enroll(Path(a.world).resolve(strict=True),Path(a.mapping).resolve(strict=True),target,a.starting_cents)
if __name__=='__main__':
    try:main()
    except (RuntimeError,OSError,ValueError,subprocess.CalledProcessError) as e:print('BLOCKED:',e,file=sys.stderr);sys.exit(1)
