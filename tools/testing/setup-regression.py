#!/usr/bin/env python3
"""Real detached Java + full-copy Python tools; only synthetic fixtures."""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'migration'))
import migration_bundle as M
import activate_world as A
import setup_world as S

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--classes',required=True);classes=str(Path(parser.parse_args().classes).resolve());n=0
    def ok(b,why):
        nonlocal n
        if not b:raise AssertionError(why)
        n+=1
    def rejects(f,why):
        try:f()
        except (RuntimeError,ValueError,OSError,subprocess.CalledProcessError):ok(True,why)
        else:raise AssertionError('Expected rejection: '+why)
    def run(cls,*a):subprocess.run(['java','-cp',classes,'com.makar.utopia.persistence.player.'+cls,*map(str,a)],check=True)
    M.java_run=lambda *a:run('MigrationCandidate',*a)
    A.java_run=lambda *a:run('ActivationTool',*a)
    S.run_fresh=lambda *a:run('FreshWorldTool',*a)
    with tempfile.TemporaryDirectory(prefix='utopia064-setup-') as td:
        d=Path(td).resolve();src=d/'seed';mapping=d/'mapping.tsv';target=d/'named'
        run('FinalStabilityProbe','fixture',src,mapping);before=M.inventory(src);mode=os.name=='nt'
        S.fresh(src,mapping,target,1000,mode);ok(M.inventory(src)==before,'seed unchanged');ok((target/'level.dat').read_bytes()==(src/'level.dat').read_bytes(),'level preserved');ok((target/'region/r.0.0.mca').read_bytes()==(src/'region/r.0.0.mca').read_bytes(),'map unchanged');ok(not list((target/'playerdata').glob('*.dat')),'no fake vanilla files')
        run('ActivationTool','verify',target);snapshot=M.inventory(target)
        rejects(lambda:S.fresh(src,mapping,target,1000,mode),'no target overwrite');ok(M.inventory(target)==snapshot,'target unchanged');rejects(lambda:S.fresh(src,mapping,src/'inside',1000,mode),'no nested target')
        (src/'playerdata/legacy.dat_old').write_bytes(b'old');dirty=M.inventory(src);rejects(lambda:S.fresh(src,mapping,d/'bad',1000,mode),'old playerdata refused');ok(not (d/'bad').exists() and M.inventory(src)==dirty,'no partial target');(src/'playerdata/legacy.dat_old').unlink()
        ident=d/'identity.tsv';S.identity('ZumaTest',None,True,ident);ok(ident.read_text().split('\t')[1]=='ZumaTest','offline UUID identity');rejects(lambda:S.identity('ZumaTest',None,True,ident),'no overwrite identity');rejects(lambda:S.identity('../bad',None,True,d/'invalid.tsv'),'unsafe nick rejected')
        legacy=d/'legacy';lm=d/'legacy.tsv';run('MigrationRegressionProbe','fixture',legacy,lm);original=M.inventory(legacy);bundle=d/'backup';migrated=d/'migrated';S.migrate(legacy,lm,bundle,migrated,mode);ok(M.inventory(legacy)==original,'migration source unchanged');ok(M.verify(bundle)['source']==original,'complete backup verified');run('ActivationTool','verify',migrated)
    print('Setup regression PASS:',n,'checks (real detached Java; synthetic worlds)')
if __name__=='__main__':main()
