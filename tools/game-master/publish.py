#!/usr/bin/env python3
"""Publish a reviewed database in one non-force Git push, with explicit gates.

The scheduled workflow must opt in via DATA_PUBLICATION_APPROVED=true. This
is not an approval of the source data by itself: the extractor's review gate
must independently pass. No credentials are handled by this program.
"""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
from urllib.request import Request, urlopen

from delivery import candidate, prepare, verify, read_bounded, MAX_COMPRESSED_BYTES
from sync_database import validate_state

TARGET = 'ValentinGuillon/pokego-tools-data'
TARGET_REF = 'refs/heads/main'
TARGET_URLS = frozenset(f'{prefix}{TARGET}{suffix}'
                        for prefix in ('git@github.com:', 'ssh://git@github.com/', 'https://github.com/')
                        for suffix in ('', '.git'))
MAX_MANIFEST_BYTES = 64 * 1024
COMMIT = re.compile(r'[0-9a-f]{40}\Z')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_status(path):
    return json.loads(read_bounded(Path(path), 512 * 1024))


def gate(state, approved):
    validate_state(state)
    require(state['sourceMode'] == 'github', 'Publication requires pinned GitHub sources')
    require(isinstance(state.get('pendingReview'), list), 'Missing review status')
    if approved is not True:
        return 'blocked-approval'
    if state['pendingReview']:
        return 'blocked-review'
    return 'allowed'


def previous_manifest(repository):
    repository = Path(repository)
    path = repository / 'manifest.json'
    require(not path.is_symlink(), 'Manifest may not be a symbolic link')
    if not path.exists():
        return None
    # Never replace an invalid existing publication with an unverified one.
    return verify(repository, published_only=True)


def plan(state, candidate_dir, repository, approved):
    decision = gate(state, approved)
    if decision != 'allowed':
        return decision
    previous = previous_manifest(repository)
    if previous and previous['contentSha256'] == state['lastValidatedContentSha256']:
        return 'unchanged'
    if not (Path(candidate_dir) / 'app-database.json').exists():
        # A previous validated candidate is not the same as a published one.
        # A failed/disabled earlier publication must be retried even when
        # the upstream files have not changed.
        return 'extract'
    _, manifest, candidate_state, audit = candidate(candidate_dir)
    require(candidate_state == state, 'Candidate does not match the current check status')
    require(manifest['contentSha256'] == state['lastValidatedContentSha256'], 'Candidate hash mismatch')
    require(audit['publicationReady'] is True, 'Candidate is still review-only')
    return 'publish'


def git(repository, *args):
    return subprocess.run(['git', '-C', str(repository), *args], check=True,
                          capture_output=True, text=True).stdout.strip()


def check_checkout(repository, allowed_remotes):
    repository = Path(repository).resolve()
    require(Path(git(repository, 'rev-parse', '--show-toplevel')).resolve() == repository,
            'Destination must be the data checkout root')
    require(git(repository, 'remote', 'get-url', 'origin') in allowed_remotes and
            git(repository, 'remote', 'get-url', '--push', 'origin') in allowed_remotes,
            'Unexpected data repository remote')
    require(not git(repository, 'status', '--porcelain', '--untracked-files=all'),
            'Data checkout must be clean')
    head = git(repository, 'rev-parse', 'HEAD')
    require(COMMIT.fullmatch(head), 'Unexpected Git commit format')
    line = git(repository, 'ls-remote', '--exit-code', 'origin', TARGET_REF)
    require(line == f'{head}\t{TARGET_REF}', 'Data checkout is not the current main tip')
    return head


def publish(candidate_dir, repository, *, approved=False, allowed_remotes=TARGET_URLS, clock=None):
    """Use an isolated clean checkout. On failure it may be dirty, but no
    old remote publication is modified unless the complete commit is pushed.
    """
    _, _, state, audit = candidate(candidate_dir)
    require(gate(state, approved) == 'allowed', 'Publication approval/review gate is closed')
    require(audit['publicationReady'] is True, 'Candidate is still review-only')
    repository = Path(repository).resolve()
    head = check_checkout(repository, allowed_remotes)
    kwargs = {'clock': clock} if clock else {}
    result, manifest = prepare(candidate_dir, repository, publish=True, approved=True, **kwargs)
    if result == 'unchanged':
        require(not git(repository, 'status', '--porcelain'), 'Unchanged publication modified the checkout')
        return result, head, manifest
    # The only allowed publication is a manifest replacement and (if new)
    # its immutable snapshot. Existing snapshots are never deleted or edited.
    path = manifest['databaseFile']
    git(repository, 'add', '--', 'manifest.json', path)
    changes = {tuple(line.split('\t')) for line in git(repository, 'diff', '--cached', '--name-status', '--no-renames').splitlines()}
    require(bool(changes) and changes <= {('A', 'manifest.json'), ('M', 'manifest.json'), ('A', path)}
            and any(p == 'manifest.json' for _, p in changes), 'Unexpected staged publication paths')
    verify(repository, published_only=True)
    git(repository, '-c', 'user.name=github-actions[bot]',
        '-c', 'user.email=41898282+github-actions[bot]@users.noreply.github.com',
        'commit', '-m', f"Publish database {manifest['contentSha256'][:12]}")
    commit = git(repository, 'rev-parse', 'HEAD')
    require(git(repository, 'rev-parse', 'HEAD^') == head, 'Unexpected publication commit parent')
    # No force, no partial upload: manifest and snapshot become visible together.
    git(repository, 'push', 'origin', f'HEAD:{TARGET_REF}')
    return 'published', commit, manifest


def fetch_public(commit, path, limit):
    url = f'https://raw.githubusercontent.com/{TARGET}/{commit}/{path}'
    request = Request(url, headers={'User-Agent': 'pokego-tools-database'})
    with urlopen(request, timeout=30) as response:
        data = response.read(limit + 1)
    require(0 < len(data) <= limit, 'Public download exceeds the permitted size')
    return data


def verify_public(commit, expected, fetch=fetch_public, attempts=4, pause=time.sleep):
    require(COMMIT.fullmatch(commit), 'Invalid publication commit')
    # Validate the path before using it in a URL or as a local path.
    from delivery import snapshot_path
    path = snapshot_path(expected['contentSha256'])
    require(path == expected['databaseFile'], 'Invalid public snapshot path')
    for attempt in range(attempts):
        try:
            with tempfile.TemporaryDirectory(prefix='pokego-public-check-') as tmp:
                root = Path(tmp)
                data = fetch(commit, 'manifest.json', MAX_MANIFEST_BYTES)
                require(0 < len(data) <= MAX_MANIFEST_BYTES, 'Invalid public manifest size')
                require(json.loads(data) == expected, 'Public manifest does not match the committed publication')
                (root / 'manifest.json').write_bytes(data)
                size = expected['compressedSizeBytes']
                require(type(size) is int and 0 < size <= MAX_COMPRESSED_BYTES, 'Invalid compressed size')
                blob = fetch(commit, path, size)
                require(len(blob) == size, 'Invalid public snapshot size')
                (root / 'snapshots').mkdir()
                (root / path).write_bytes(blob)
                return verify(root, published_only=True)
        except (OSError, ValueError, EOFError):
            if attempt + 1 == attempts:
                raise
            pause(2 ** attempt)
    raise ValueError('Public verification was not attempted')


def output(name, value):
    if os.getenv('GITHUB_OUTPUT'):
        with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as stream:
            stream.write(f'{name}={value}\n')


def summary(text):
    print(text)
    if os.getenv('GITHUB_STEP_SUMMARY'):
        with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as stream:
            stream.write(f'\n{text}\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    g = commands.add_parser('gate')
    g.add_argument('--status', type=Path, required=True)
    p = commands.add_parser('plan')
    p.add_argument('--status', type=Path, required=True)
    p.add_argument('--candidate', type=Path, required=True)
    p.add_argument('--directory', type=Path, required=True)
    w = commands.add_parser('publish')
    w.add_argument('--candidate', type=Path, required=True)
    w.add_argument('--directory', type=Path, required=True)
    v = commands.add_parser('verify-current')
    v.add_argument('--directory', type=Path, required=True)
    args = parser.parse_args()
    approved = os.getenv('DATA_PUBLICATION_APPROVED') == 'true'
    try:
        if args.command == 'gate':
            result = gate(read_status(args.status), approved)
            output('allowed', str(result == 'allowed').lower())
            summary(f'Database publication gate: {result}')
        elif args.command == 'plan':
            result = plan(read_status(args.status), args.candidate, args.directory, approved)
            output('action', result)
            summary(f'Database publication plan: {result}')
        elif args.command == 'verify-current':
            require(approved, 'Explicit distribution approval required')
            commit = check_checkout(args.directory, TARGET_URLS)
            manifest = verify(args.directory, published_only=True)
            verify_public(commit, manifest)
            summary(f'Database delivery: unchanged; public verification OK; commit {commit}')
        else:
            result, commit, manifest = publish(args.candidate, args.directory, approved=approved)
            # Use an immutable commit URL, not a possibly cached branch URL.
            # If this fails after push, the next run can inspect the published
            # manifest; the commit itself is complete and no old objects lost.
            verify_public(commit, manifest)
            summary(f'Database delivery: {result}; public verification OK; commit {commit}')
    except (ValueError, KeyError, TypeError, OSError, EOFError, subprocess.SubprocessError) as exc:
        # Avoid dumping subprocess command output that could include credentials.
        print(f'Database publication failed: {exc if not isinstance(exc, subprocess.SubprocessError) else "Git command failed"}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
