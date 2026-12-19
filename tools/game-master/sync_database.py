#!/usr/bin/env python3
"""Probe pinned upstream files, validate changed candidates, record review status.

Stage 8 deliberately does not publish databases. The only persisted remote
output is a small status file; downloaded and extracted data stays on the runner.
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen

from app_database import build_app_database, build_manifest, canonical_bytes
from extract import build, load_sources, FILES, OPTIONAL_FILES

ROOT = Path(__file__).resolve().parent
STATE_VERSION = 1
MAX_FILE_BYTES = 100 * 1024 * 1024
SHA1 = re.compile(r'[0-9a-f]{40}\Z')
SHA256 = re.compile(r'[0-9a-f]{64}\Z')
# File paths, not repository-head timestamps, determine whether to extract.
SOURCES = {
    'latest.json': ('PokeMiners/game_masters', 'master', 'latest/latest.json'),
    'timestamp.txt': ('PokeMiners/game_masters', 'master', 'latest/timestamp.txt'),
    'french-apk.txt': ('PokeMiners/pogo_assets', 'master', 'Texts/Latest APK/French.txt'),
    'french-remote.txt': ('PokeMiners/pogo_assets', 'master', 'Texts/Latest Remote/French.txt'),
    'english-apk.txt': ('PokeMiners/pogo_assets', 'master', 'Texts/Latest APK/English.txt'),
    'english-remote.txt': ('PokeMiners/pogo_assets', 'master', 'Texts/Latest Remote/English.txt'),
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def utc_now():
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec='seconds').replace('+00:00', 'Z')


def blob_sha(data):
    return hashlib.sha1(f'blob {len(data)}\0'.encode('ascii') + data).hexdigest()


def pipeline_sha(root=ROOT):
    paths = sorted([*root.glob('*.py'), *root.glob('*.json'), *root.glob('tests/*.py')])
    return hashlib.sha256(canonical_bytes({p.relative_to(root).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
                                           for p in paths})).hexdigest()


class GitHubClient:
    def __init__(self, token=None):
        self.token = token

    def api(self, endpoint, **params):
        url = 'https://api.github.com' + endpoint
        if params:
            url += '?' + urlencode(params)
        headers = {'Accept': 'application/vnd.github+json', 'User-Agent': 'pokego-tools-database',
                   'X-GitHub-Api-Version': '2022-11-28'}
        if self.token:
            headers['Authorization'] = f'Bearer {self.token}'
        with urlopen(Request(url, headers=headers), timeout=45) as response:
            return json.loads(response.read(8 * 1024 * 1024 + 1))

    def raw(self, repo, commit, path, size):
        # Never pass the API credential to a raw-content endpoint.
        require(type(size) is int and 0 < size <= MAX_FILE_BYTES, f'Invalid source size: {path}')
        url = f'https://raw.githubusercontent.com/{repo}/{commit}/{quote(path, safe="/")}'
        with urlopen(Request(url, headers={'User-Agent': 'pokego-tools-database'}), timeout=90) as response:
            return response.read(size + 1)


class RemoteSources:
    mode = 'github'

    def __init__(self, client):
        self.client = client

    def probe(self, previous):
        heads, directories, result = {}, {}, {}
        for name, (repo, branch, path) in SOURCES.items():
            key = (repo, branch)
            if key not in heads:
                ref = self.client.api(f'/repos/{repo}/git/ref/heads/{quote(branch, safe="")}')
                sha = ref['object']['sha']
                require(ref['object']['type'] == 'commit' and SHA1.fullmatch(sha), f'Invalid upstream commit: {repo}')
                heads[key] = sha
            commit = heads[key]
            parent, filename = path.rsplit('/', 1)
            dk = (repo, commit, parent)
            if dk not in directories:
                listing = self.client.api(f'/repos/{repo}/contents/{quote(parent, safe="/")}', ref=commit)
                require(isinstance(listing, list), f'Expected directory metadata: {parent}')
                directories[dk] = {x['name']: x for x in listing}
            entry = directories[dk].get(filename)
            require(entry is not None and entry['type'] == 'file' and entry['path'] == path,
                    f'Missing upstream source: {repo}/{path}')
            sha, size = entry['sha'], entry['size']
            require(SHA1.fullmatch(sha) and type(size) is int and 0 < size <= MAX_FILE_BYTES,
                    f'Invalid upstream file metadata: {path}')
            old = previous.get(name, {})
            unchanged = (old.get('blobSha') == sha and old.get('repository') == repo
                         and old.get('path') == path and old.get('lastChangedAt'))
            if unchanged:
                date = old['lastChangedAt']
            else:
                history = self.client.api(f'/repos/{repo}/commits', sha=commit, path=path, per_page=1)
                require(isinstance(history, list) and bool(history), f'No commit history for {path}')
                date = history[0]['commit']['committer']['date']
                require(isinstance(date, str) and bool(date), f'Invalid source date: {path}')
            result[name] = {'repository': repo, 'path': path, 'commitSha': commit,
                            'blobSha': sha, 'sizeBytes': size, 'lastChangedAt': date}
        return result

    def download(self, metadata):
        result = {}
        for name, source in metadata.items():
            data = self.client.raw(source['repository'], source['commitSha'], source['path'], source['sizeBytes'])
            require(len(data) == source['sizeBytes'] and blob_sha(data) == source['blobSha'],
                    f'Download did not match pinned upstream file: {name}')
            result[name] = data
        return result


class LocalSources:
    """Offline test/review input, not a way to update remote state."""
    mode = 'local'

    def __init__(self, path):
        self.sources = load_sources(path)

    def probe(self, previous):
        return {name: {'blobSha': blob_sha(data), 'sizeBytes': len(data), 'lastChangedAt': None}
                for name, data in self.sources.items()}

    def download(self, metadata):
        return dict(self.sources)


def source_identity(metadata):
    return {name: (x.get('repository'), x.get('path'), x['blobSha']) for name, x in metadata.items()}


def validate_state(state):
    if state is None:
        return
    require(isinstance(state, dict) and state.get('stateVersion') == STATE_VERSION, 'Unknown state version')
    require(state.get('sourceMode') in ('github', 'local'), 'Invalid previous source mode')
    require(SHA256.fullmatch(state['pipelineSha256']) and SHA256.fullmatch(state['lastValidatedContentSha256']),
            'Invalid previous state fingerprint')
    require(set(FILES) <= set(state['sources']) <= set(SOURCES), 'Invalid previous source set')
    for value in state['sources'].values():
        require(SHA1.fullmatch(value['blobSha']), 'Invalid previous source blob fingerprint')


def run_tests(sources):
    # Full existing suite, with the exact same pinned input as extraction.
    # This includes the new sync unit tests; those tests inject a validator and
    # never recursively invoke this function.
    subprocess.run([sys.executable, '-m', 'unittest', 'discover', '-s', str(ROOT / 'tests'), '-v'],
                   cwd=ROOT, env={**os.environ, 'POKEGO_SOURCES': str(sources)}, check=True)


def write_json(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, sort_keys=True, indent=2) + '\n', encoding='utf-8')


def sync(provider, previous, output, force=False, validator=run_tests, clock=utc_now, code_sha=None):
    validate_state(previous)
    code_sha = code_sha or pipeline_sha()
    require(bool(SHA256.fullmatch(code_sha)), 'Invalid pipeline fingerprint')
    output = Path(output)
    output.mkdir(parents=True, exist_ok=True)
    require(not any(output.iterdir()), 'Use a new empty output directory')
    old = previous if previous and previous['sourceMode'] == provider.mode else None
    metadata = provider.probe(old['sources'] if old else {})
    require(set(FILES) <= set(metadata) <= set(SOURCES), 'Invalid probed source set')
    changed = (not old or source_identity(metadata) != source_identity(old['sources']) or
               code_sha != old['pipelineSha256'])
    if not changed and not force:
        state = {**old, 'sources': metadata, 'lastSuccessfulCheckAt': clock(),
                 'lastCheckResult': 'sources-unchanged', 'publicationDecision': 'no-action'}
        write_json(output / 'status.json', state)
        return state

    inputs = provider.download(metadata)
    require(set(inputs) == set(metadata), 'Downloaded source set differs from probed source set')
    for name, data in inputs.items():
        require(blob_sha(data) == metadata[name]['blobSha'] and len(data) == metadata[name]['sizeBytes'],
                f'Incorrect source contents: {name}')
    review, audit = build(inputs)
    database = build_app_database(review)
    manifest = build_manifest(review, database)
    # A named move catalog remains a French-only catalog. A new missing move
    # translation requires review, not a silently incomplete automatic update.
    require(not audit['missingOrdinaryMoveNames'], 'Untranslated ordinary moves: review French translations')
    require(not audit['catalogUnresolvedEvolutions'], 'Unresolved evolution links: review upstream changes')
    if old:
        for key in ('species', 'forms', 'moves'):
            baseline = old['counts'][key]
            require(manifest['counts'][key] * 10 >= baseline * 9,
                    f'Large {key} count decrease (>10%): review source completeness')
    with tempfile.TemporaryDirectory(prefix='pokego-sync-sources-') as tmp:
        path = Path(tmp)
        for name, data in inputs.items():
            (path / name).write_bytes(data)
        validator(path)
    content_sha = manifest['contentSha256']
    equal = old is not None and content_sha == old['lastValidatedContentSha256']
    state = {'stateVersion': STATE_VERSION, 'sourceMode': provider.mode,
             'sources': metadata, 'pipelineSha256': code_sha,
             'lastSuccessfulCheckAt': clock(), 'lastSuccessfulExtractionAt': clock(),
             'lastValidatedContentSha256': content_sha, 'counts': manifest['counts'],
             'gameMasterTimestampMs': manifest['gameMasterTimestampMs'],
             'lastCheckResult': 'content-unchanged' if equal else ('candidate-changed' if old else 'initial-candidate'),
             'publicationDecision': 'no-content-change' if equal else 'blocked-review-only',
             'publicationEnabled': False,
             'pendingReview': audit['pendingReview']}
    # Candidate files never leave the runner automatically. The status file
    # contains hashes and aggregate counts, not source or extracted records.
    (output / 'app-database.json').write_bytes(canonical_bytes(database))
    write_json(output / 'app-database-manifest.json', manifest)
    write_json(output / 'audit-report.json', audit)
    write_json(output / 'status.json', state)
    return state


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--state', type=Path, help='Previous status.json; omit on first run')
    p.add_argument('--output', type=Path, required=True, help='New empty output directory')
    p.add_argument('--sources', type=Path, help='Offline source ZIP/directory (does not contact GitHub)')
    p.add_argument('--force', action='store_true', help='Re-extract even if source and code fingerprints match')
    args = p.parse_args()
    try:
        previous = json.loads(args.state.read_text(encoding='utf-8')) if args.state else None
        provider = LocalSources(args.sources) if args.sources else RemoteSources(GitHubClient(os.getenv('GH_TOKEN')))
        state = sync(provider, previous, args.output, args.force)
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as exc:
        print(f'Database check failed: {exc}', file=sys.stderr)
        return 1
    print(f"Check result: {state['lastCheckResult']}")
    print(f"Validated content SHA-256: {state['lastValidatedContentSha256']}")
    print(f"Publication: {state['publicationDecision']} (review-only mode)")
    summary = os.getenv('GITHUB_STEP_SUMMARY')
    if summary:
        with open(summary, 'a', encoding='utf-8') as f:
            f.write(f"## Database source check\n\n- Result: `{state['lastCheckResult']}`\n"
                    f"- Candidate SHA-256: `{state['lastValidatedContentSha256']}`\n"
                    f"- Publication: `{state['publicationDecision']}`\n"
                    "- No database or source files were published.\n")
    return 0


if __name__ == '__main__':
    sys.exit(main())
