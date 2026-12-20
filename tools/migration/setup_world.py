#!/usr/bin/env python3
"""Utopia 0.5.6: stopped-world setup. Every path publishes a NEW copy; never edit a source world."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import uuid
import migration_bundle as M
import activate_world as A

ACK = A.ACK
MAX_CENTS = 9223372036854775807

def identity(nick, value, offline, output):
    M.require(re.fullmatch(r'[A-Za-z0-9_]{3,16}', nick) and not re.fullmatch(r'CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]', nick, re.I), 'Invalid or reserved nickname')
    if offline:
        ident = uuid.UUID(bytes=hashlib.md5(('OfflinePlayer:' + nick).encode('utf-8')).digest(), version=3)
        evidence = 'operator-confirmed vanilla offline UUID and launcher identity'
    else:
        ident = uuid.UUID(value)
        M.require(str(ident) == value and ident.int != 0, 'Use exact canonical UUID from verified launcher export or server log')
        evidence = 'operator-confirmed launcher identity and server UUID'
    M.require(ident != uuid.UUID(bytes=hashlib.md5(b'utopia:admin_safe_test').digest(),version=3),'Reserved technical UUID')
    with output.open('x', encoding='utf-8', newline='\n') as f:
        f.write(f'{ident}\t{nick}\t{evidence}\n'); f.flush(); os.fsync(f.fileno())
    print(f'IDENTITY TSV: {output} ({nick}, {ident}); this is not authentication')

def run_fresh(stage, mapping, cents, mode):
    src = sorted((M.REPO/'src/main/java/com/makar/utopia/persistence/player').glob('*.java'))
    M.require({p.name for p in src} == set(M.PINNED), 'Persistence source set differs; review before setup')
    for p in src:
        M.plain(p); b = p.read_bytes().replace(b'\r\n', b'\n')
        M.require(hashlib.sha1(f'blob {len(b)}\0'.encode()+b).hexdigest() == M.PINNED[p.name], f'Source mismatch {p.name}')
    tools = [M.REPO/'tools/migration'/name for name in ('ActivationTool.java','FreshWorldTool.java')]
    for tool in tools: M.plain(tool)
    with tempfile.TemporaryDirectory(prefix='utopia064-javac-') as td:
        subprocess.run(['javac','--release','17','-encoding','UTF-8','-d',td,*map(str,src),*map(str,tools)],check=True)
        subprocess.run(['java','-cp',td,'com.makar.utopia.persistence.player.FreshWorldTool',str(stage),str(mapping),str(cents),mode],check=True)

def fresh(source, mapping, target, cents, crash_only):
    M.require(0 <= cents <= MAX_CENTS, 'Starting cents outside long range')
    M.distinct(source,target); M.distinct(mapping,target)
    mode = 'PROCESS_CRASH_ONLY' if crash_only else 'REQUIRE_DIRECTORY_FORCE'
    with M.exclusive(target):
        M.require(not os.path.lexists(target), 'Destination exists; never replace a world')
        before = M.inventory(source); identity_before = M.sha_file(mapping)
        M.require(shutil.disk_usage(target.parent).free >= sum(v[0] for v in before['files'].values()), 'Not enough free space for full map copy')
        with tempfile.TemporaryDirectory(prefix='.'+target.name+'.fresh-',dir=target.parent) as td:
            stage = Path(td)/'world'; M.copy_snapshot(source,stage,before)
            copied = Path(td)/'mapping.tsv'; shutil.copyfile(mapping,copied)
            M.require(M.sha_file(copied) == identity_before, 'Identity export changed during copy')
            run_fresh(stage,copied,cents,mode)
            M.require(M.inventory(source) == before and M.sha_file(mapping) == identity_before, 'Source or mapping changed; no publication')
            M.publish(stage,target,crash_only)
    print('PUBLISHED FRESH NAMED COPY:',target,'; original map unchanged; Forge acceptance required')

def migrate(source, mapping, bundle, target, crash_only):
    M.distinct(source,target); M.distinct(mapping,target); M.distinct(bundle,target)
    M.require(not os.path.lexists(target), 'Destination exists; never replace a world')
    M.prepare(source,mapping,bundle,crash_only)
    A.activate(bundle,target)
    print('MIGRATION COMPLETE ON COPY:',target,'; preserve both source and bundle')

def main():
    parser=argparse.ArgumentParser(description=__doc__);sub=parser.add_subparsers(dest='command',required=True)
    p=sub.add_parser('identity',help='Create a new TSV for one approved account')
    p.add_argument('--nick',required=True); p.add_argument('--output',required=True)
    g=p.add_mutually_exclusive_group(required=True);g.add_argument('--uuid');g.add_argument('--vanilla-offline-id',action='store_true')
    for cmd in ('fresh','migrate'):
        p=sub.add_parser(cmd);p.add_argument('--world',required=True);p.add_argument('--mapping',required=True);p.add_argument('--destination',required=True)
        p.add_argument('--server-stopped',action='store_true',required=True);p.add_argument('--launcher-only',required=True,choices=[ACK]);p.add_argument('--process-crash-only',action='store_true')
        if cmd=='fresh':p.add_argument('--starting-cents',required=True,type=int)
        else:p.add_argument('--bundle',required=True)
    p=sub.add_parser('verify');p.add_argument('--world',required=True);p.add_argument('--server-stopped',action='store_true',required=True)
    args=parser.parse_args()
    if args.command=='identity':identity(args.nick,args.uuid,args.vanilla_offline_id,M.destination(args.output));return
    world=Path(args.world).resolve(strict=True);M.plain(world,True)
    if args.command=='verify':A.java_run('verify',world);return
    mapping=Path(args.mapping).resolve(strict=True);M.plain(mapping)
    target=M.destination(args.destination)
    if args.command=='fresh':fresh(world,mapping,target,args.starting_cents,args.process_crash_only)
    else:migrate(world,mapping,M.destination(args.bundle),target,args.process_crash_only)

if __name__=='__main__':
    try:main()
    except (OSError,ValueError,RuntimeError,subprocess.CalledProcessError) as e:
        print('BLOCKED:',e,file=sys.stderr);sys.exit(1)
