#!/usr/bin/env python3
"""Generate and validate the user's private, debug-only Android database assets."""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'tools' / 'game-master'))
from sync_database import LocalSources, sync
from delivery import prepare, verify, read_bounded, sha

RELATIVE = 'app/src/debug/assets/pokego-db'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def git(*args):
    return subprocess.run(['git', '-C', str(ROOT), *args], capture_output=True, text=True)


def safe_destination():
    require(git('rev-parse', '--show-toplevel').stdout.strip() == str(ROOT), 'Expected the project Git repository')
    result = git('ls-files', '--', RELATIVE)
    require(result.returncode == 0 and not result.stdout.strip(), 'Preview assets must not be tracked')
    require(git('check-ignore', '--quiet', '--no-index', '--', RELATIVE + '/manifest.json').returncode == 0,
            'Preview output is not ignored by Git; refusing to write')
    path = ROOT / RELATIVE
    require(path.resolve() == path, 'Preview destination must not use symbolic links')
    require(not (path / 'snapshots').is_symlink(), 'Snapshot directory must not be a symbolic link')
    return path


def atomic_copy(source, destination):
    destination.parent.mkdir(parents=True, exist_ok=True)
    require(not destination.is_symlink(), 'Destination must not be a symbolic link')
    fd, name = tempfile.mkstemp(prefix='.preview-', dir=destination.parent)
    try:
        with os.fdopen(fd, 'wb') as stream:
            stream.write(source.read_bytes())
        os.replace(name, destination)
    finally:
        Path(name).unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sources', type=Path, required=True, help='Local pokego-sources.zip or source directory')
    args = parser.parse_args()
    try:
        destination = safe_destination()
        with tempfile.TemporaryDirectory(prefix='pokego-android-preview-') as name:
            tmp = Path(name)
            # Run the existing full validation suite on the exact local inputs.
            sync(LocalSources(args.sources.resolve()), None, tmp / 'candidate')
            _, manifest = prepare(tmp / 'candidate', tmp / 'delivery')
            require(manifest['status'] == 'preview-only', 'Expected a private preview')
            verify(tmp / 'delivery')
            destination = safe_destination()
            relative = manifest['databaseFile']
            # Android can strip a final .gz suffix during APK packaging. Keep the
            # delivery manifest unchanged and use an opaque .bin suffix for assets.
            # The verified delivery bytes must survive the copy exactly.
            packaged = destination / (relative + '.bin')
            legacy = destination / relative
            require(not legacy.is_symlink(), 'Legacy snapshot must not be a symbolic link')
            atomic_copy(tmp / 'delivery' / relative, packaged)
            compressed = read_bounded(packaged, manifest['compressedSizeBytes'])
            require(len(compressed) == manifest['compressedSizeBytes'] and
                    sha(compressed) == manifest['compressedSha256'], 'Packaged snapshot integrity mismatch')
            # Switch the manifest only after the new asset has been verified.
            atomic_copy(tmp / 'delivery' / 'manifest.json', destination / 'manifest.json')
            require((destination / 'manifest.json').read_bytes() ==
                    (tmp / 'delivery' / 'manifest.json').read_bytes(), 'Packaged manifest mismatch')
            # Remove only the obsolete local copy of this exact snapshot.
            legacy.unlink(missing_ok=True)
        print('Android debug database preview: OK')
        print('SHA-256:', manifest['contentSha256'])
        print('Counts:', manifest['counts'])
        print('Local assets:', destination)
        print('Excluded from Git and release builds. Do not distribute the debug APK.')
    except (ValueError, KeyError, TypeError, OSError, EOFError, subprocess.SubprocessError) as exc:
        print(f'Preview generation failed: {exc}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
