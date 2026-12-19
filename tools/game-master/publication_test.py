#!/usr/bin/env python3
"""Create and verify a strictly synthetic cross-repository publication test.

This never reads Game Master data or credentials and cannot produce an app
manifest. Run only against the dedicated publication-test subdirectory.
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import io
import json
from pathlib import Path
import sys

FORMAT = 'pokego-publication-test-v1'
RAW = b'{"kind":"synthetic-publication-test","message":"Pokego Tools delivery test; no game data."}\n'
MANIFEST = 'manifest.json'
FIXTURE = 'fixture.json.gz'
LIMIT = 4096


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read_file(path):
    require(path.is_file() and not path.is_symlink(), f'Expected regular file: {path.name}')
    with path.open('rb') as stream:
        data = stream.read(LIMIT + 1)
    require(0 < len(data) <= LIMIT, f'Invalid test file size: {path.name}')
    return data


def manifest_for(compressed):
    return {'format': FORMAT, 'status': 'synthetic-test-only',
            'databaseFile': FIXTURE, 'encoding': 'gzip',
            'contentSha256': sha(RAW), 'sizeBytes': len(RAW),
            'compressedSha256': sha(compressed), 'compressedSizeBytes': len(compressed)}


def verify(directory):
    directory = Path(directory)
    require(directory.is_dir() and not directory.is_symlink(), 'Expected regular test directory')
    manifest = json.loads(read_file(directory / MANIFEST))
    compressed = read_file(directory / FIXTURE)
    require(manifest == manifest_for(compressed), 'Unexpected synthetic manifest or invalid fingerprint')
    with gzip.GzipFile(fileobj=io.BytesIO(compressed), mode='rb') as stream:
        raw = stream.read(len(RAW) + 1)
    require(raw == RAW, 'Not the expected synthetic fixture')
    return manifest


def prepare(directory):
    directory = Path(directory)
    require(directory.name == 'publication-test', 'Write only to a publication-test directory')
    require(not directory.is_symlink(), 'Test directory may not be a symbolic link')
    if directory.exists():
        # Never overwrite existing files, including a partial/corrupt test.
        verify(directory)
        return 'unchanged'
    directory.mkdir()
    compressed = gzip.compress(RAW, mtime=0)
    with (directory / FIXTURE).open('xb') as stream:
        stream.write(compressed)
    with (directory / MANIFEST).open('x', encoding='utf-8') as stream:
        json.dump(manifest_for(compressed), stream, sort_keys=True, indent=2)
        stream.write('\n')
    verify(directory)
    return 'created'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['prepare', 'verify'])
    parser.add_argument('--directory', type=Path, required=True)
    args = parser.parse_args()
    try:
        if args.command == 'prepare':
            print('Synthetic publication fixture:', prepare(args.directory))
        else:
            verify(args.directory)
            print('Synthetic publication verification: OK')
    except (ValueError, OSError, EOFError) as exc:
        print(f'Synthetic publication test failed: {exc}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
