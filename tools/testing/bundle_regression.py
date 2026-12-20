#!/usr/bin/env python3
"""Real Java candidate export + Python publication/restore, synthetic data only."""
import argparse
import importlib.util
import os
from pathlib import Path
import subprocess
import sys
import tempfile

MODULE = Path(__file__).resolve().parents[1] / 'migration/migration_bundle.py'
SPEC = importlib.util.spec_from_file_location('migration_bundle', MODULE)
M = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(M)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--classes', required=True)
    classes = str(Path(p.parse_args().classes).resolve())
    crash_only = os.name == 'nt'
    checks = 0
    def ok(condition, why):
        nonlocal checks
        if not condition:
            raise AssertionError(why)
        checks += 1
    def rejects(fn, why):
        try:
            fn()
        except (RuntimeError, OSError, subprocess.CalledProcessError):
            ok(True, why)
        else:
            raise AssertionError('Expected rejection: ' + why)
    def run_java(*args):
        subprocess.run(['java', '-cp', classes, M.CLASS, *map(str, args)], check=True)
    # Use the same candidate Java classes compiled once by the regression runner.
    M.java_run = run_java
    with tempfile.TemporaryDirectory(prefix='utopia04-bundle-') as td:
        root = Path(td).resolve()
        source, mapping = root / 'legacy', root / 'mapping.tsv'
        subprocess.run(['java', '-cp', classes, 'com.makar.utopia.persistence.player.MigrationRegressionProbe', 'fixture', str(source), str(mapping)], check=True)
        baseline = M.inventory(source)
        run_java('inspect', source, mapping)
        ok(M.inventory(source) == baseline, 'read-only inspect')
        bundle = root / 'bundle'
        M.prepare(source, mapping, bundle, crash_only)
        before = M.inventory(bundle)
        ok(M.verify(bundle)['source'] == baseline, 'verified whole backup')
        ok(M.inventory(source) == baseline, 'original unchanged')
        ok(not (bundle / 'candidate/level.dat').exists(), 'not runnable')
        ok((bundle / 'source/empty').is_dir(), 'empty dirs preserved')
        ok(any((bundle / 'source/playerdata').glob('*.dat_old')), 'old backup preserved')
        M.prepare(source, mapping, bundle, crash_only)
        ok(M.inventory(bundle) == before, 'byte-identical repeat')
        rejects(lambda: M.prepare(source, mapping, source / 'inside', crash_only), 'nested output')
        rejects(lambda: M.restore(bundle, source, crash_only), 'existing restore refused')
        original_mapping = mapping.read_bytes()
        mapping.write_bytes(original_mapping + b'# another evidence export\n')
        rejects(lambda: M.prepare(source, mapping, bundle, crash_only), 'mapping changed')
        mapping.write_bytes(original_mapping)
        # Failure before publication: actual child dies without Python finally.
        child = r'''
import importlib.util,os,sys,subprocess
from pathlib import Path
spec=importlib.util.spec_from_file_location('mb',sys.argv[1]); m=importlib.util.module_from_spec(spec); spec.loader.exec_module(m)
m.java_run=lambda *a: subprocess.run(['java','-cp',sys.argv[2],m.CLASS,*map(str,a)],check=True)
original=m.publish
def fail(stage,target,mode):
    if sys.argv[7]=='after': original(stage,target,mode)
    os._exit(91)
m.publish=fail
m.prepare(Path(sys.argv[3]),Path(sys.argv[4]),Path(sys.argv[5]),sys.argv[6]=='1')
'''
        for phase in ('before', 'after'):
            target = root / ('crash-' + phase)
            result = subprocess.run([sys.executable, '-c', child, str(MODULE), classes, str(source), str(mapping), str(target), '1' if crash_only else '0', phase], capture_output=True)
            ok(result.returncode == 91, 'abrupt subprocess exit ' + phase)
            ok(target.exists() == (phase == 'after'), 'publication boundary ' + phase)
            M.prepare(source, mapping, target, crash_only)
            ok(M.verify(target)['source'] == baseline, 'retry verified ' + phase)
            ok(M.inventory(source) == baseline, 'source after crash ' + phase)
        # A corrupt candidate never impedes restoring the independently verified original backup.
        damaged = next((bundle / 'candidate/utopia/players').glob('*.json'))
        damaged.write_bytes(b'bad')
        rejects(lambda: M.verify(bundle), 'candidate corruption')
        restored = root / 'restored'
        M.restore(bundle, restored, crash_only)
        ok(M.inventory(restored) == baseline, 'full content restore')
        ok(M.inventory(source) == baseline, 'restore source unchanged')
        (bundle / 'source/region/r.0.0.mca').write_bytes(b'bad')
        rejects(lambda: M.restore(bundle, root / 'bad-restore', crash_only), 'corrupt backup')
        ok(not (root / 'bad-restore').exists(), 'no partial restore')
        # Refuse symlink source entry and case collision (where supported).
        if os.name != 'nt':
            (source / 'link').symlink_to(mapping)
            rejects(lambda: M.inventory(source), 'symlink refused')
            (source / 'link').unlink()
            (source / 'CASE').write_bytes(b'a'); (source / 'case').write_bytes(b'b')
            rejects(lambda: M.inventory(source), 'case collision refused')
    print(f'Bundle regression PASS: {checks} checks (synthetic source; 2 abrupt process exits)')


if __name__ == '__main__':
    main()
