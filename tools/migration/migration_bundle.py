#!/usr/bin/env python3
"""Offline rehearsal. Source is never written; a bundle is not a runnable Minecraft world."""
import argparse
import contextlib
import hashlib
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import sys
import tempfile

REPO = Path(__file__).resolve().parents[2]
CLASS = 'com.makar.utopia.persistence.player.MigrationCandidate'
SCHEMA = 1
BASE = '1846d968d785a67d43f7ad4ae7dd20803a9f52d2'
PINNED = {
    "ActivationManifest.java": "d3a4f9f42a8d678853f453b8fbd765e133957dd6",
    "AutoRegistration.java": "4c06ee7ab9fdf3cf842215d543357ba28fb66139",
    "CheckpointImages.java": "5838be8788e7984912e1df51807096c881a297eb",
    "EnrollmentTicket.java": "502c214014c71c0e6c449e732ff75857138b7e10",
    "InventoryReceipt.java": "decda4f73a819cfd2e5ad0910f4d3ce2a09a3e14",
    "LegacyWalletGuard.java": "a198290e6ebe711fa1fc01e8ac38bbb0612a16b7",
    "MigrationDryRun.java": "a2567535c7cb0b1a198e864f75bebe5e5f8440ea",
    "NamedOwnership.java": "e161e13f5486bfd55e7d36a7f5f5f688efee9897",
    "NamedStoreProjection.java": "1de5aaec5bac7b3b2200e34ca5136c50ad4f090f",
    "Nickname.java": "fa2acfddbd9468292f4d48abcccaae9d54945389",
    "ParticipantScope.java": "1929c962b8f08dfaad784e06377ec9b5e09db340",
    "PlayerDataStore.java": "1ea4529d40b711db64391c8d308dc2573ac9c635",
    "PlayerProfile.java": "a5033a17a1ba52ef17559df38dfd219592167983",
    "PlayerWalletBackend.java": "d573ce7acc859e213535e5f8a1241ccf8a55ba20",
    "ProfileAdministration.java": "f4eeed0fc5df1affb7194118d93524f265985aa6",
    "StrictJson.java": "c5e63930fb80e9e5b72fe7ff06178abe8bdeb6b3",
    "TransactionCoordinator.java": "48f281140645689a30e92b2321ff209e45430323",
    "TypedNbt.java": "9731ef49d8d471976e6b03f78f862de43752a6e3",
    "VerifiedIdentities.java": "0a7bb014ccf45aedb6215e7dda35ffdc0149cb04"
}
MAX_FILES = 1_000_000


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def plain(p, directory=False):
    s = p.lstat()
    require(not stat.S_ISLNK(s.st_mode) and not getattr(s, 'st_file_attributes', 0) & 0x400,
            f'Symlink/reparse point: {p}')
    require(stat.S_ISDIR(s.st_mode) if directory else stat.S_ISREG(s.st_mode), f'Unsupported file: {p}')
    return s


def sha_file(p):
    before = plain(p)
    h = hashlib.sha256()
    with p.open('rb') as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b''):
            h.update(chunk)
    after = plain(p)
    require((before.st_size, before.st_mtime_ns, before.st_ino) == (after.st_size, after.st_mtime_ns, after.st_ino), f'File changed during read: {p}')
    return [before.st_size, h.hexdigest()]


def inventory(root):
    plain(root, True)
    files, dirs = {}, []
    def walk(directory):
        names = set()
        for p in sorted(directory.iterdir(), key=lambda p: p.name):
            name = p.name.casefold()
            require(name not in names, f'Case collision: {p}')
            names.add(name)
            s = p.lstat()
            rel = p.relative_to(root).as_posix()
            if stat.S_ISDIR(s.st_mode):
                plain(p, True)
                dirs.append(rel)
                walk(p)
            else:
                files[rel] = sha_file(p)
            require(len(files) + len(dirs) <= MAX_FILES, 'Inventory limit exceeded')
    walk(root)
    return {'files': files, 'dirs': sorted(dirs)}


def sync_dir(path, crash_only):
    try:
        fd = os.open(path, os.O_RDONLY | getattr(os, 'O_DIRECTORY', 0))
        try:
            os.fsync(fd)
        finally:
            os.close(fd)
    except OSError:
        if not crash_only:
            raise RuntimeError(f'Directory fsync unsupported/failed: {path}; no strict publication')


def sync_tree(root, crash_only):
    for directory, _, files in os.walk(root, topdown=False, followlinks=False):
        p = Path(directory)
        plain(p, True)
        for name in files:
            q = p / name
            plain(q)
            with q.open('r+b') as f:
                os.fsync(f.fileno())
        sync_dir(p, crash_only)


def copy_snapshot(source, target, expected):
    target.mkdir(mode=0o700)
    for rel in expected['dirs']:
        (target / rel).mkdir(mode=0o700)
    for rel in expected['files']:
        p = source / rel
        plain(p)
        with p.open('rb') as src, (target / rel).open('xb') as dst:
            shutil.copyfileobj(src, dst, 1024 * 1024)
            dst.flush()
            os.fsync(dst.fileno())
    require(inventory(target) == expected, 'Backup checksum mismatch')
    require(inventory(source) == expected, 'Source changed during backup; stop all writers')


def distinct(a, b):
    require(a != b and a not in b.parents and b not in a.parents, f'Paths overlap: {a} / {b}')


def destination(path):
    p = Path(path).absolute()
    parent = p.parent.resolve(strict=True)
    plain(parent, True)
    return parent / p.name


@contextlib.contextmanager
def exclusive(target):
    lock = target.with_name('.' + target.name + '.migration-lock')
    # Keep one stable lock inode; the OS releases its lock when the process dies.
    if os.path.lexists(lock):
        plain(lock)
    fd = os.open(lock, os.O_CREAT | os.O_RDWR | getattr(os, 'O_NOFOLLOW', 0), 0o600)
    with os.fdopen(fd, 'r+b') as f:
        plain(lock)
        if os.name == 'nt':
            import msvcrt
            if os.fstat(f.fileno()).st_size == 0:
                f.write(b'0'); f.flush(); os.fsync(f.fileno())
            f.seek(0)
            msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
            try:
                yield
            finally:
                f.seek(0); msvcrt.locking(f.fileno(), msvcrt.LK_UNLCK, 1)
        else:
            import fcntl
            fcntl.flock(f.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
            try:
                yield
            finally:
                fcntl.flock(f.fileno(), fcntl.LOCK_UN)


def publish(stage, target, crash_only):
    sync_tree(stage, crash_only)
    sync_dir(target.parent, crash_only)
    require(not os.path.lexists(target), f'Destination exists: {target}')
    # Single cooperating operator under exclusive(). Never replace a nonempty directory.
    os.rename(stage, target)
    try:
        sync_dir(target.parent, crash_only)
    except RuntimeError as ex:
        raise RuntimeError(f'PUBLISHED but parent sync failed: {target}; verify before any retry: {ex}') from ex


def java_run(*args):
    java = shutil.which('java')
    javac = shutil.which('javac')
    require(java and javac, 'JDK 17+ with java and javac on PATH is required')
    src = sorted((REPO / 'src/main/java/com/makar/utopia/persistence/player').glob('*.java'))
    require({p.name for p in src} == set(PINNED), 'Persistence source set differs from audited 06.3')
    for p in src:
        plain(p)
        content = p.read_bytes().replace(b'\r\n', b'\n')
        digest = hashlib.sha1(f'blob {len(content)}\0'.encode('ascii') + content).hexdigest()
        require(digest == PINNED[p.name], f'Persistence source differs from audited blob: {p.name}')
    with tempfile.TemporaryDirectory(prefix='utopia04-javac-') as td:
        subprocess.run([javac, '--release', '17', '-encoding', 'UTF-8', '-d', td, *map(str, src), str(REPO / 'tools/migration/MigrationCandidate.java')], check=True)
        subprocess.run([java, '-cp', td, CLASS, *map(str, args)], check=True)


def unique_object(items):
    result = {}
    for k, v in items:
        require(k not in result, 'Duplicate manifest key')
        result[k] = v
    return result


def manifest(bundle):
    plain(bundle, True)
    p = bundle / 'manifest.json'
    require(plain(p).st_size <= 256 * 1024 * 1024, 'Manifest too large')
    m = json.loads(p.read_text(encoding='utf-8'), object_pairs_hook=unique_object)
    require(set(m) == {'schema', 'base', 'status', 'source', 'candidate', 'mapping', 'durability'} and m['schema'] == SCHEMA and m['base'] == BASE and m['status'] == 'CANDIDATE_ONLY', 'Unsupported bundle manifest')
    require(m['durability'] in ('REQUIRE_DIRECTORY_FORCE', 'PROCESS_CRASH_ONLY'), 'Invalid durability')
    return m


def verify(bundle, backup_only=False):
    m = manifest(bundle)
    require(inventory(bundle / 'source') == m['source'], 'Source backup differs from manifest')
    if not backup_only:
        require(set(p.name for p in bundle.iterdir()) == {'source', 'candidate', 'mapping.tsv', 'manifest.json'}, 'Unexpected bundle entries')
        require(sha_file(bundle / 'mapping.tsv') == m['mapping'], 'Mapping changed')
        require(inventory(bundle / 'candidate') == m['candidate'], 'Candidate differs from manifest')
        require(not os.path.lexists(bundle / 'candidate/level.dat'), 'Runnable candidate prohibited')
    return m


def prepare(source, mapping, target, crash_only):
    distinct(source, target)
    distinct(mapping, target)
    expected = inventory(source)
    identity = sha_file(mapping)
    mode = 'PROCESS_CRASH_ONLY' if crash_only else 'REQUIRE_DIRECTORY_FORCE'
    with exclusive(target):
        if os.path.lexists(target):
            m = verify(target)
            require(m['source'] == expected and m['mapping'] == identity and m['durability'] == mode, 'Existing bundle is from a different source/mapping/durability; choose a NEW name')
            require(inventory(source) == expected and sha_file(mapping) == identity, 'Source or mapping changed')
            print('ALREADY PREPARED; verified, no writes. ACTIVATION BLOCKED')
            return
        require(shutil.disk_usage(target.parent).free >= sum(v[0] for v in expected['files'].values()), 'Not enough free space for source backup alone')
        stage = Path(tempfile.mkdtemp(prefix='.' + target.name + '.partial-', dir=target.parent))
        try:
            copy_snapshot(source, stage / 'source', expected)
            shutil.copyfile(mapping, stage / 'mapping.tsv')
            require(sha_file(stage / 'mapping.tsv') == identity and sha_file(mapping) == identity, 'Mapping changed')
            java_run('export', stage / 'source', stage / 'mapping.tsv', stage / 'candidate', mode)
            require(inventory(stage / 'source') == expected and inventory(source) == expected, 'Source changed during candidate creation')
            require(sha_file(mapping) == identity, 'Mapping changed during candidate creation')
            m = {'schema': SCHEMA, 'base': BASE, 'status': 'CANDIDATE_ONLY', 'source': expected,
                 'candidate': inventory(stage / 'candidate'), 'mapping': identity, 'durability': mode}
            (stage / 'manifest.json').write_text(json.dumps(m, ensure_ascii=True, sort_keys=True, indent=2) + '\n', encoding='utf-8')
            verify(stage)
            publish(stage, target, crash_only)
            print(f'PREPARED: {target}; ACTIVATION BLOCKED')
        finally:
            # Never remove the published directory. Crash leftovers are deliberately not reused.
            if stage.exists():
                shutil.rmtree(stage)


def restore(bundle, target, crash_only):
    distinct(bundle, target)
    with exclusive(target):
        require(not os.path.lexists(target), 'Restore destination must not exist; never overwrite a world')
        m = verify(bundle, backup_only=True)
        stage = Path(tempfile.mkdtemp(prefix='.' + target.name + '.restore-', dir=target.parent))
        try:
            copy_snapshot(bundle / 'source', stage / 'world', m['source'])
            publish(stage / 'world', target, crash_only)
            print(f'RESTORED LEGACY CONTENT: {target}; use matching legacy code/config/mods')
        finally:
            shutil.rmtree(stage)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    for name in ('dry-run', 'prepare'):
        p = sub.add_parser(name)
        p.add_argument('--world', required=True); p.add_argument('--mapping', required=True)
        p.add_argument('--server-stopped', action='store_true', required=True)
        if name == 'prepare':
            p.add_argument('--bundle', required=True); p.add_argument('--process-crash-only', action='store_true')
    p = sub.add_parser('verify'); p.add_argument('--bundle', required=True)
    p = sub.add_parser('restore'); p.add_argument('--bundle', required=True); p.add_argument('--destination', required=True)
    p.add_argument('--server-stopped', action='store_true', required=True); p.add_argument('--process-crash-only', action='store_true')
    a = parser.parse_args()
    if a.command in ('dry-run', 'prepare'):
        source = Path(a.world).resolve(strict=True); mapping = Path(a.mapping).resolve(strict=True)
        plain(source, True); plain(mapping)
        if a.command == 'dry-run':
            before = inventory(source); identity = sha_file(mapping)
            java_run('inspect', source, mapping)
            require(inventory(source) == before and sha_file(mapping) == identity, 'Source/mapping changed')
            print('DRY-RUN OK (structural candidate only; ACTIVATION BLOCKED)')
        else:
            prepare(source, mapping, destination(a.bundle), a.process_crash_only)
    elif a.command == 'verify':
        verify(Path(a.bundle).resolve(strict=True)); print('BUNDLE VERIFIED; ACTIVATION BLOCKED')
    else:
        restore(Path(a.bundle).resolve(strict=True), destination(a.destination), a.process_crash_only)


if __name__ == '__main__':
    try:
        main()
    except (OSError, RuntimeError, ValueError, subprocess.CalledProcessError) as e:
        print(f'BLOCKED: {e}', file=sys.stderr)
        sys.exit(1)
