import copy
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from extract import FILES, load_sources
from sync_database import (SOURCES, RemoteSources, LocalSources, blob_sha, pipeline_sha,
                           source_identity, sync, validate_state)
import state_branch

CODE = 'b' * 64
STAMP = '2026-12-19T04:17:00Z'


class FakeGitHub:
    def __init__(self):
        self.data = {name: name.encode() for name in SOURCES}
        self.head = 'a' * 40
        self.api_calls = []
        self.raw_calls = []
        self.bad_download = False

    def api(self, endpoint, **params):
        path = endpoint
        self.api_calls.append((path, params))
        if '/git/ref/heads/' in path:
            return {'object': {'type': 'commit', 'sha': self.head}}
        if '/contents/' in path:
            from urllib.parse import unquote
            repo, directory = path.removeprefix('/repos/').split('/contents/')
            directory = unquote(directory)
            result = []
            for name, (r, _, p) in SOURCES.items():
                parent, filename = p.rsplit('/', 1)
                if r == repo and parent == directory:
                    data = self.data[name]
                    result.append({'name': filename, 'path': p, 'type': 'file',
                                   'sha': blob_sha(data), 'size': len(data)})
            return result
        if path.endswith('/commits'):
            return [{'commit': {'committer': {'date': STAMP}}}]
        raise AssertionError(path)

    def raw(self, repo, commit, path, size):
        self.raw_calls.append((repo, commit, path, size))
        for name, (r, _, p) in SOURCES.items():
            if r == repo and p == path:
                return b'invalid' if self.bad_download else self.data[name]
        raise AssertionError(path)


def state_for(metadata, mode='github'):
    return {'stateVersion': 1, 'sourceMode': mode, 'sources': metadata,
            'pipelineSha256': CODE, 'lastValidatedContentSha256': 'c' * 64,
            'counts': {'species': 1024, 'forms': 2472, 'moves': 326},
            'lastSuccessfulExtractionAt': STAMP, 'lastSuccessfulCheckAt': STAMP,
            'lastCheckResult': 'initial-candidate', 'publicationDecision': 'blocked-review-only',
            'publicationEnabled': False, 'pendingReview': []}


class RemoteSourceTests(unittest.TestCase):
    def setUp(self):
        self.client = FakeGitHub()
        self.provider = RemoteSources(self.client)

    def test_git_blob_hash(self):
        self.assertEqual(blob_sha(b''), 'e69de29bb2d1d6434b8b29ae775ad8c2e48c5391')

    def test_probe_uses_pinned_commits_and_directory_metadata(self):
        metadata = self.provider.probe({})
        self.assertEqual(set(metadata), set(SOURCES))
        self.assertEqual(len([c for c in self.client.api_calls if '/git/ref/' in c[0]]), 2)
        self.assertEqual(len([c for c in self.client.api_calls if '/contents/' in c[0]]), 3)
        self.assertTrue(all(c[1]['ref'] == self.client.head for c in self.client.api_calls if '/contents/' in c[0]))
        self.assertEqual(self.client.raw_calls, [])

    def test_unchanged_files_even_if_repository_head_changes(self):
        metadata = self.provider.probe({})
        self.client.head = 'd' * 40
        self.client.api_calls.clear()
        new = self.provider.probe(metadata)
        self.assertEqual(source_identity(metadata), source_identity(new))
        self.assertFalse(any(c[0].endswith('/commits') for c in self.client.api_calls))
        self.assertNotEqual(metadata['latest.json']['commitSha'], new['latest.json']['commitSha'])

    def test_localization_change_detected(self):
        old = self.provider.probe({})
        self.client.data['french-remote.txt'] += b'change'
        self.client.api_calls.clear()
        new = self.provider.probe(old)
        self.assertNotEqual(source_identity(old), source_identity(new))
        history = [c[1]['path'] for c in self.client.api_calls if c[0].endswith('/commits')]
        self.assertEqual(history, [SOURCES['french-remote.txt'][2]])

    def test_download_is_pinned_and_verified(self):
        metadata = self.provider.probe({})
        self.assertEqual(self.provider.download(metadata), self.client.data)
        self.assertTrue(all(c[1] == self.client.head for c in self.client.raw_calls))
        self.client.bad_download = True
        with self.assertRaisesRegex(ValueError, 'did not match'):
            self.provider.download(metadata)

    def test_unchanged_check_skips_download_and_validator(self):
        old = state_for(self.provider.probe({}))
        def fail(_):
            self.fail('Unchanged check must not validate again')
        with tempfile.TemporaryDirectory() as tmp:
            result = sync(self.provider, old, tmp, validator=fail, code_sha=CODE, clock=lambda: 'later')
            self.assertEqual(result['lastCheckResult'], 'sources-unchanged')
            self.assertEqual(result['lastSuccessfulExtractionAt'], STAMP)
            self.assertEqual(result['lastSuccessfulCheckAt'], 'later')
            self.assertEqual(self.client.raw_calls, [])
            self.assertEqual([p.name for p in Path(tmp).iterdir()], ['status.json'])

    def test_force_and_code_change_require_download(self):
        previous = state_for(self.provider.probe({}))
        for forced, code_sha in [(True, CODE), (False, 'd' * 64)]:
            self.client.raw_calls.clear()
            self.client.bad_download = True
            with tempfile.TemporaryDirectory() as tmp, self.assertRaisesRegex(ValueError, 'did not match'):
                sync(self.provider, previous, tmp, force=forced, code_sha=code_sha)
            self.assertTrue(self.client.raw_calls)

    def test_failure_does_not_save_status(self):
        previous = state_for(self.provider.probe({}))
        self.client.bad_download = True
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(ValueError):
                sync(self.provider, previous, tmp, force=True, code_sha=CODE)
            self.assertFalse((Path(tmp) / 'status.json').exists())

    def test_invalid_prior_state_is_rejected(self):
        state = state_for(self.provider.probe({}))
        state['stateVersion'] = 999
        with self.assertRaisesRegex(ValueError, 'Unknown state version'):
            validate_state(state)

    def test_nonempty_output_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / 'status.json').write_text('{}')
            with self.assertRaisesRegex(ValueError, 'empty output'):
                sync(self.provider, None, tmp, code_sha=CODE)

    def test_pipeline_fingerprint_ignores_docs_but_includes_code(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / 'extract.py').write_text('pass\n')
            one = pipeline_sha(root)
            (root / 'README.md').write_text('documentation')
            self.assertEqual(one, pipeline_sha(root))
            (root / 'extract.py').write_text('x = 1\n')
            self.assertNotEqual(one, pipeline_sha(root))


class StateBranchTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.repo = self.root / 'repo'
        self.remote = self.root / 'remote.git'
        self.run_git(self.root, 'init', '--bare', str(self.remote))
        self.run_git(self.root, 'init', '-b', 'main', str(self.repo))
        self.run_git(self.repo, 'config', 'user.email', 'test@example.invalid')
        self.run_git(self.repo, 'config', 'user.name', 'Test')
        (self.repo / 'README.md').write_text('main branch')
        self.run_git(self.repo, 'add', 'README.md')
        self.run_git(self.repo, 'commit', '-m', 'Initial')
        self.run_git(self.repo, 'remote', 'add', 'origin', str(self.remote))
        self.run_git(self.repo, 'push', 'origin', 'main')
        self.main = self.run_git(self.repo, 'rev-parse', 'HEAD')
        self.original_git = state_branch.git
        self.addCleanup(patch.stopall)
        def repo_git(*args, **kwargs):
            return self.original_git('-C', str(self.repo), *args, **kwargs)
        patch.object(state_branch, 'git', repo_git).start()
        self.status = state_for(RemoteSources(FakeGitHub()).probe({}))
        self.status_file = self.root / 'candidate.json'
        self.status_file.write_text(json.dumps(self.status))

    def run_git(self, cwd, *args):
        return subprocess.run(['git', *args], cwd=cwd, check=True, capture_output=True, text=True).stdout.strip()

    def test_create_and_update_independent_state_branch(self):
        first = self.root / 'first'
        state_branch.read_state(first)
        self.assertEqual((first / 'parent.txt').read_text(), '')
        state_branch.write_state(first, self.status_file)
        second = self.root / 'second'
        state_branch.read_state(second)
        self.assertEqual(json.loads((second / 'status.json').read_text()), self.status)
        parent = (second / 'parent.txt').read_text()
        self.status['lastSuccessfulCheckAt'] = 'later'
        self.status_file.write_text(json.dumps(self.status))
        state_branch.write_state(second, self.status_file)
        tip = self.run_git(self.remote, 'rev-parse', 'database-state')
        self.assertEqual(self.run_git(self.remote, 'rev-parse', f'{tip}^'), parent)
        self.assertEqual(self.run_git(self.remote, 'ls-tree', '--name-only', tip), 'status.json')
        self.assertEqual(self.run_git(self.remote, 'rev-parse', 'main'), self.main)
        self.assertEqual(self.run_git(self.repo, 'status', '--porcelain'), '')

    def test_offline_state_cannot_be_pushed(self):
        first = self.root / 'first'
        state_branch.read_state(first)
        self.status['sourceMode'] = 'local'
        self.status_file.write_text(json.dumps(self.status))
        with self.assertRaisesRegex(ValueError, 'Only remote review status'):
            state_branch.write_state(first, self.status_file)

    def test_stale_writer_rejected_without_force(self):
        one, two = self.root / 'one', self.root / 'two'
        state_branch.read_state(one)
        state_branch.read_state(two)
        state_branch.write_state(one, self.status_file)
        self.status['lastSuccessfulCheckAt'] = 'later'
        self.status_file.write_text(json.dumps(self.status))
        with self.assertRaises(subprocess.CalledProcessError):
            state_branch.write_state(two, self.status_file)


@unittest.skipUnless(os.environ.get('POKEGO_SOURCES'), 'Set POKEGO_SOURCES to test against real sources')
class SyncIntegrationTests(unittest.TestCase):
    def test_first_unchanged_irrelevant_and_meaningful_update(self):
        provider = LocalSources(Path(os.environ['POKEGO_SOURCES']))
        calls = []
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            def validate(path):
                self.assertTrue((path / 'latest.json').is_file())
                calls.append(path)
            first = sync(provider, None, root / 'first', validator=validate, code_sha=CODE)
            self.assertEqual(first['lastCheckResult'], 'initial-candidate')
            self.assertFalse(first['publicationEnabled'])
            self.assertEqual(len(calls), 1)
            unchanged = sync(provider, first, root / 'unchanged', validator=validate, code_sha=CODE)
            self.assertEqual(unchanged['lastCheckResult'], 'sources-unchanged')
            self.assertEqual(len(calls), 1)
            provider.sources['french-remote.txt'] += b'\n\nRESOURCE ID: unused_pokego_sync_test\nTEXT: Rien\n'
            irrelevant = sync(provider, unchanged, root / 'irrelevant', validator=validate, code_sha=CODE)
            self.assertEqual(irrelevant['lastCheckResult'], 'content-unchanged')
            self.assertEqual(irrelevant['lastValidatedContentSha256'], first['lastValidatedContentSha256'])
            self.assertEqual(len(calls), 2)
            provider.sources['french-remote.txt'] += b'\n\nRESOURCE ID: pokemon_name_0001\nTEXT: Bulbizarre Test\n'
            # Replace existing override if already present, so the parser will
            # not encounter a duplicate on an updated source snapshot.
            from extract import parse_localization
            # Current test snapshot has no remote override for Bulbasaur. If
            # upstream adds one, replace the text instead of appending.
            try:
                parse_localization(provider.sources['french-remote.txt'])
            except ValueError:
                import re
                raw = provider.sources['french-remote.txt'].rsplit(b'\n\nRESOURCE ID: pokemon_name_0001\nTEXT: Bulbizarre Test\n', 1)[0]
                provider.sources['french-remote.txt'] = re.sub(rb'(^RESOURCE ID: pokemon_name_0001\r?\nTEXT: ).*?(?=^RESOURCE ID: |\Z)',
                    rb'\g<1>Bulbizarre Test\n\n', raw, flags=re.M | re.S)
            changed = sync(provider, irrelevant, root / 'changed', validator=validate, code_sha=CODE)
            self.assertEqual(changed['lastCheckResult'], 'candidate-changed')
            self.assertEqual(changed['publicationDecision'], 'blocked-review-only')
            self.assertNotEqual(changed['lastValidatedContentSha256'], first['lastValidatedContentSha256'])
            self.assertEqual(len(calls), 3)

    def test_validator_failure_no_status(self):
        provider = LocalSources(Path(os.environ['POKEGO_SOURCES']))
        def broken(_):
            raise ValueError('Test validator failure')
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaisesRegex(ValueError, 'Test validator failure'):
                sync(provider, None, tmp, validator=broken, code_sha=CODE)
            self.assertFalse((Path(tmp) / 'status.json').exists())


if __name__ == '__main__':
    unittest.main()
