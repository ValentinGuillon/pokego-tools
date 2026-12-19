#!/usr/bin/env python3
"""Prepare and verify immutable database delivery packages; publication is gated.

No network or Git credentials are used here. A real publication must be a
single Git commit containing the new manifest and its referenced snapshot.
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import io
import json
from pathlib import Path
import sys

from app_database import SCHEMA_VERSION, canonical_bytes, validate_app_database
from sync_database import SHA256, validate_state, utc_now, write_json

DELIVERY_VERSION = 1
MAX_RAW_BYTES = 32 * 1024 * 1024
MAX_COMPRESSED_BYTES = 16 * 1024 * 1024


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read_json(path):
    return json.loads(path.read_text(encoding='utf-8'))


def counts(db):
    return {'species': len(db['pokemonCatalog']['species']),
            'forms': len(db['pokemonForms']),
            'combatProfiles': len(db['pokemonCatalog']['profiles']),
            'moves': len(db['moves']),
            'temporaryVariants': len(db['temporaryEvolutionCatalog']['variants'])}


def snapshot_path(content_sha):
    require(isinstance(content_sha, str) and SHA256.fullmatch(content_sha), 'Invalid content fingerprint')
    return f'snapshots/{content_sha}.json.gz'


def read_bounded(path, limit):
    require(path.is_file() and not path.is_symlink(), f'Expected regular file: {path.name}')
    with path.open('rb') as f:
        result = f.read(limit + 1)
    require(0 < len(result) <= limit, f'Invalid file size: {path.name}')
    return result


def candidate(directory):
    directory = Path(directory)
    manifest = read_json(directory / 'app-database-manifest.json')
    state = read_json(directory / 'status.json')
    audit = read_json(directory / 'audit-report.json')
    validate_state(state)
    raw = read_bounded(directory / 'app-database.json', MAX_RAW_BYTES)
    database = json.loads(raw)
    validate_app_database(database)
    require(raw == canonical_bytes(database), 'Candidate is not canonical')
    require(manifest['schemaVersion'] == SCHEMA_VERSION and manifest['databaseFile'] == 'app-database.json', 'Invalid candidate manifest')
    require(manifest['status'] == 'preview-only', 'Expected a validated extraction preview')
    require(sha(raw) == manifest['contentSha256'] == state['lastValidatedContentSha256'], 'Candidate SHA-256 mismatch')
    require(len(raw) == manifest['sizeBytes'], 'Candidate size mismatch')
    require(counts(database) == manifest['counts'] == state['counts'], 'Candidate count mismatch')
    require(manifest['gameMasterTimestampMs'] == state['gameMasterTimestampMs'], 'Game Master timestamp mismatch')
    require(audit['pendingReview'] == state['pendingReview'], 'Candidate review status mismatch')
    require(not audit['missingOrdinaryMoveNames'] and not audit['catalogUnresolvedEvolutions'], 'Candidate has unresolved ordinary records')
    return raw, manifest, state, audit


def verify(directory, published_only=False):
    """Independent consumer-style verification, including bounded decompression."""
    directory = Path(directory)
    manifest = read_json(directory / 'manifest.json')
    require(manifest['deliveryVersion'] == DELIVERY_VERSION and manifest['schemaVersion'] == SCHEMA_VERSION, 'Unsupported delivery or database schema')
    require(manifest['status'] in ('preview-only', 'published'), 'Unknown delivery status')
    if published_only:
        require(manifest['status'] == 'published', 'Not a published database')
    require((manifest['status'] == 'published' and isinstance(manifest['publishedAt'], str) and bool(manifest['publishedAt'])) or
            (manifest['status'] == 'preview-only' and manifest['publishedAt'] is None), 'Invalid publication date')
    require(manifest['encoding'] == 'gzip', 'Unsupported encoding')
    expected = snapshot_path(manifest['contentSha256'])
    require(manifest['databaseFile'] == expected, 'Unexpected snapshot path')
    require(not (directory / 'snapshots').is_symlink(), 'Snapshot directory may not be a symbolic link')
    compressed = read_bounded(directory / expected, MAX_COMPRESSED_BYTES)
    require(len(compressed) == manifest['compressedSizeBytes'] and sha(compressed) == manifest['compressedSha256'], 'Compressed snapshot integrity mismatch')
    limit = manifest['sizeBytes']
    require(type(limit) is int and 0 < limit <= MAX_RAW_BYTES, 'Invalid uncompressed size')
    with gzip.GzipFile(fileobj=io.BytesIO(compressed), mode='rb') as f:
        raw = f.read(limit + 1)
    require(len(raw) == limit and sha(raw) == manifest['contentSha256'], 'Database integrity mismatch')
    database = json.loads(raw)
    validate_app_database(database)
    require(raw == canonical_bytes(database) and counts(database) == manifest['counts'], 'Database content/count mismatch')
    return manifest


def prepare(candidate_dir, destination, *, publish=False, approved=False, clock=utc_now):
    """Write a local preview or stage a reviewed publication in a local checkout.

    This function never pushes. The caller must commit manifest and snapshot
    together. Unchanged content keeps the exact previous published manifest.
    """
    raw, source_manifest, state, audit = candidate(candidate_dir)
    destination = Path(destination)
    if publish:
        require(approved, 'Explicit distribution approval required')
        require(audit['publicationReady'] is True and not audit['pendingReview'], 'Candidate is still review-only')
        require(state['sourceMode'] == 'github', 'Publication requires pinned remote sources')
    else:
        require(not approved, 'Distribution approval is not needed for a local preview')
    if (destination / 'manifest.json').exists():
        previous = verify(destination, published_only=publish)
        require(publish or previous['status'] == 'preview-only', 'Cannot replace a publication with a preview')
        if previous['contentSha256'] == sha(raw):
            return 'unchanged', previous
    destination.mkdir(parents=True, exist_ok=True)
    relative = snapshot_path(sha(raw))
    snapshot = destination / relative
    require(not snapshot.parent.is_symlink(), 'Snapshot directory may not be a symbolic link')
    snapshot.parent.mkdir(exist_ok=True)
    if snapshot.exists():
        compressed = read_bounded(snapshot, MAX_COMPRESSED_BYTES)
        # Reuse an existing immutable object only if its decompressed content
        # exactly matches the new candidate (compression may vary by runtime).
        with gzip.GzipFile(fileobj=io.BytesIO(compressed), mode='rb') as f:
            require(f.read(len(raw) + 1) == raw, 'Existing immutable snapshot mismatch')
    else:
        compressed = gzip.compress(raw, compresslevel=9, mtime=0)
        require(len(compressed) <= MAX_COMPRESSED_BYTES, 'Compressed snapshot too large')
        with snapshot.open('xb') as f:
            f.write(compressed)
    result = {'deliveryVersion': DELIVERY_VERSION, 'schemaVersion': SCHEMA_VERSION,
              'status': 'published' if publish else 'preview-only',
              'publishedAt': clock() if publish else None,
              'databaseFile': relative, 'encoding': 'gzip',
              'contentSha256': sha(raw), 'compressedSha256': sha(compressed),
              'sizeBytes': len(raw), 'compressedSizeBytes': len(compressed),
              'gameMasterTimestampMs': source_manifest['gameMasterTimestampMs'],
              'sourceDates': {name: data.get('lastChangedAt') for name, data in state['sources'].items()},
              'counts': counts(json.loads(raw))}
    # The local file replacement is atomic; publishing still requires a
    # single Git commit and normal (non-force) push of the two files together.
    temporary = destination / '.manifest.json.tmp'
    require(not temporary.exists(), 'Unexpected temporary manifest')
    write_json(temporary, result)
    temporary.replace(destination / 'manifest.json')
    verify(destination, published_only=publish)
    return 'created', result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    prep = commands.add_parser('prepare')
    prep.add_argument('--candidate', type=Path, required=True)
    prep.add_argument('--output', type=Path, required=True)
    ver = commands.add_parser('verify')
    ver.add_argument('--directory', type=Path, required=True)
    ver.add_argument('--published-only', action='store_true')
    args = parser.parse_args()
    try:
        if args.command == 'prepare':
            decision, manifest = prepare(args.candidate, args.output)
            print(f'Delivery preview: {decision}')
        else:
            manifest = verify(args.directory, args.published_only)
            print('Delivery verification: OK')
        print(f"Content SHA-256: {manifest['contentSha256']}")
        print(f"Compressed size: {manifest['compressedSizeBytes']} bytes")
        print(f"Status: {manifest['status']}; no network publication performed")
    except (ValueError, KeyError, TypeError, OSError, EOFError) as exc:
        print(f'Delivery operation failed: {exc}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
