#!/usr/bin/env python3
"""Synthetic full-copy migration/activation/enrollment tests, using real compiled detached classes."""
import argparse, json, os, subprocess, sys, tempfile
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'migration'))
import migration_bundle as M
import activate_world as A


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--classes',required=True);classes=str(Path(p.parse_args().classes).resolve());n=0
    def ok(b,why):
        nonlocal n
        if not b:raise AssertionError(why)
        n+=1
    def rejects(f,why):
        try:f()
        except (RuntimeError,OSError,subprocess.CalledProcessError):ok(True,why)
        else:raise AssertionError('Expected rejection: '+why)
    def run(cls,*a):subprocess.run(['java','-cp',classes,'com.makar.utopia.persistence.player.'+cls,*map(str,a)],check=True)
    M.java_run=lambda *a:run('MigrationCandidate',*a)
    A.java_run=lambda *a:run('ActivationTool',*a)
    with tempfile.TemporaryDirectory(prefix='utopia063-activation-') as td:
        d=Path(td).resolve();source=d/'legacy';mapping=d/'mapping.tsv';bundle=d/'bundle';target=d/'named'
        run('MigrationRegressionProbe','fixture',source,mapping);before=M.inventory(source)
        M.prepare(source,mapping,bundle,os.name=='nt');saved=M.inventory(bundle)
        A.activate(bundle,target);ok(M.inventory(source)==before,'source untouched');ok(M.inventory(bundle)==saved,'bundle untouched')
        ok((target/'level.dat').read_bytes()==(source/'level.dat').read_bytes(),'level preserved')
        ok((target/'region/r.0.0.mca').read_bytes()==(source/'region/r.0.0.mca').read_bytes(),'region preserved')
        ok(not list((target/'playerdata').glob('*.dat_old')),'only old legacy fallback removed from copy')
        ok(any((bundle/'source/playerdata').glob('*.dat_old')),'backup retained')
        ok(json.loads((target/'utopia/activation-063.json').read_text())['authority']=='NAME_JSON','marker')
        A.java_run('verify',target);snapshot=M.inventory(target)
        rejects(lambda:A.activate(bundle,target),'existing destination')
        extra=d/'new.tsv';extra.write_text('10000000-0000-4000-8000-000000000099\tNewSurvivor\tverified fixture\n',encoding='utf-8')
        enrolled=d/'enrolled';A.enroll(target,extra,enrolled,1000);ok(M.inventory(target)==snapshot,'enrollment source untouched')
        profile=json.loads((enrolled/'utopia/players/NewSurvivor.json').read_text());ok(profile['revision']==0 and profile['economy']['balanceCents']==1000,'initial profile explicit cents')
        ok((enrolled/'utopia/enrollments/NewSurvivor.new').exists(),'enrollment ticket');ok(not (enrolled/'playerdata/10000000-0000-4000-8000-000000000099.dat').exists(),'no fabricated vanilla inventory')
        A.java_run('verify',enrolled);rejects(lambda:A.enroll(enrolled,extra,d/'repeat',1000),'repeat refuses');ok(not (d/'repeat').exists(),'no partial publication')
        marker=enrolled/'utopia/activation-063.json';marker.write_text('{}',encoding='utf-8');rejects(lambda:A.java_run('verify',enrolled),'bad marker')
        damaged=next((bundle/'candidate/utopia/players').glob('*.json'));damaged.write_bytes(b'bad');rejects(lambda:A.activate(bundle,d/'corrupt'),'corrupt candidate');ok(not (d/'corrupt').exists(),'no corrupt publication')
    print('Activation regression PASS:',n,'checks (synthetic worlds; not Forge)')
if __name__=='__main__':main()
