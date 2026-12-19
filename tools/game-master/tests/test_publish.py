"""Publication integration tests use only synthetic data and local Git."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app_database import TYPES, MOVE_ROLES, canonical_bytes
from delivery import counts, sha, verify
from extract import FILES
from publish import gate, plan, publish, verify_public, previous_manifest
from sync_database import write_json

STAMP = '2026-12-19T04:17:00Z'


def make_candidate(directory, *, attack=100, reviewed=True, remote=True):
    directory.mkdir()
    form = 'TEST_FORM'
    profile = 'TEST_PROFILE'
    database = {
        'schemaVersion': 1,
        'combatSettings': {'maxEnergy': 100},
        'typeChart': {a: {b: 1 for b in sorted(TYPES)} for a in sorted(TYPES)},
        'pokemonForms': [{'id': form, 'pokedexNumber': 99999, 'familyId': None}],
        'pokemonCatalog': {
            'species': [{'pokedexNumber': 99999, 'nameFr': 'Fictif', 'formIds': [form],
                         'profileIds': [profile], 'familyIds': []}],
            'profiles': [{'id': profile, 'pokedexNumber': 99999, 'memberFormIds': [form],
                          'representativeFormId': form, 'types': ['NORMAL'],
                          'baseStats': {'attack': attack, 'defense': 100, 'stamina': 100},
                          'moves': {role: ['TEST_FAST'] if role == 'fast' else [] for role in MOVE_ROLES},
                          'shadowMoves': [], 'purifiedMoves': []}],
            'formLinks': {form: {'profileId': profile, 'evolvesTo': [], 'evolvesFrom': []}},
            'families': {}},
        'moves': [{'id': 'TEST_FAST', 'nameFr': 'Fictif', 'category': 'standard',
                   'pvp': {'mode': 'pvp', 'type': 'NORMAL', 'status': 'ordinary',
                           'role': 'fast', 'power': 3, 'energyGain': 5, 'durationMs': 500}, 'pve': None}],
        'temporaryEvolutionCatalog': {'variants': [], 'instances': [], 'byParentFormId': {}, 'byPokedexNumber': {}}}
    raw = canonical_bytes(database)
    metadata = {'gameMasterTimestampMs': 1, 'counts': counts(database)}
    pending = [] if reviewed else ['Review test data']
    state = {**metadata, 'stateVersion': 1, 'sourceMode': 'github' if remote else 'local',
             'pipelineSha256': 'a' * 64, 'lastValidatedContentSha256': sha(raw),
             'sources': {name: {'blobSha': 'b' * 40, 'lastChangedAt': STAMP} for name in FILES},
             'pendingReview': pending}
    manifest = {**metadata, 'schemaVersion': 1, 'databaseFile': 'app-database.json',
                'status': 'preview-only', 'contentSha256': sha(raw), 'sizeBytes': len(raw)}
    audit = {'publicationReady': reviewed, 'pendingReview': pending, 'missingOrdinaryMoveNames': [],
             'catalogUnresolvedEvolutions': []}
    (directory / 'app-database.json').write_bytes(raw)
    write_json(directory / 'status.json', state)
    write_json(directory / 'app-database-manifest.json', manifest)
    write_json(directory / 'audit-report.json', audit)
    return state


class PublicationGateTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.candidate = self.root / 'candidate'
        self.state = make_candidate(self.candidate)
        self.destination = self.root / 'uninitialized'

    def test_explicit_approval_required(self):
        self.assertEqual(gate(self.state, False), 'blocked-approval')
        self.assertEqual(gate(self.state, 'true'), 'blocked-approval')
        self.assertEqual(gate(self.state, True), 'allowed')

    def test_pending_review_blocks_approved_publication(self):
        self.state['pendingReview'] = ['Unresolved form']
        self.assertEqual(gate(self.state, True), 'blocked-review')
        self.assertEqual(plan(self.state, self.candidate, self.destination, True), 'blocked-review')
        self.assertFalse(self.destination.exists())

    def test_local_status_never_eligible(self):
        self.state['sourceMode'] = 'local'
        with self.assertRaisesRegex(ValueError, 'pinned GitHub'):
            gate(self.state, True)

    def test_initial_publication_plan(self):
        self.assertEqual(plan(self.state, self.candidate, self.destination, True), 'publish')

    def test_previously_validated_but_unpublished_requires_extraction(self):
        self.assertEqual(plan(self.state, self.root / 'missing', self.destination, True), 'extract')

    def test_candidate_status_mismatch(self):
        self.state['lastValidatedContentSha256'] = 'f' * 64
        with self.assertRaisesRegex(ValueError, 'current check status'):
            plan(self.state, self.candidate, self.destination, True)

    def test_audit_gate_independent_of_status(self):
        path = self.candidate / 'audit-report.json'
        audit = json.loads(path.read_text())
        audit['publicationReady'] = False
        write_json(path, audit)
        with self.assertRaisesRegex(ValueError, 'still review-only'):
            plan(self.state, self.candidate, self.destination, True)
        self.assertFalse(self.destination.exists())

    def test_unapproved_plan_does_not_read_destination(self):
        with patch('publish.previous_manifest', side_effect=AssertionError('unexpected access')):
            self.assertEqual(plan(self.state, self.candidate, self.destination, False), 'blocked-approval')


class PublicationGitTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.remote = self.root / 'remote.git'
        self.repo = self.root / 'repo'
        self.git(self.root, 'init', '--bare', str(self.remote))
        self.git(self.root, 'init', '-b', 'main', str(self.repo))
        self.git(self.repo, 'config', 'user.name', 'Test')
        self.git(self.repo, 'config', 'user.email', 'test@example.invalid')
        (self.repo / 'README.md').write_text('Synthetic data repository\n')
        (self.repo / 'publication-test').mkdir()
        (self.repo / 'publication-test' / 'fixture.txt').write_text('unrelated fixture')
        self.git(self.repo, 'add', '.')
        self.git(self.repo, 'commit', '-m', 'Initial commit')
        self.git(self.repo, 'remote', 'add', 'origin', str(self.remote))
        self.git(self.repo, 'push', 'origin', 'main')
        self.initial = self.tip()
        self.candidate = self.root / 'candidate'
        self.state = make_candidate(self.candidate)

    def git(self, repo, *args):
        return subprocess.run(['git', '-C', str(repo), *args], check=True,
                              capture_output=True, text=True).stdout.strip()

    def tip(self):
        return self.git(self.remote, 'rev-parse', 'refs/heads/main')

    def publish(self, path=None, **options):
        return publish(path or self.candidate, self.repo,
                       **{'approved': True, 'allowed_remotes': {str(self.remote)},
                          'clock': lambda: STAMP, **options})

    def fetch(self, commit, path, limit):
        data = subprocess.run(['git', '-C', str(self.remote), 'show', f'{commit}:{path}'],
                              check=True, capture_output=True).stdout
        self.assertLessEqual(len(data), limit)
        return data

    def test_publish_atomic_commit_and_public_download(self):
        result, commit, manifest = self.publish()
        self.assertEqual(result, 'published')
        self.assertEqual(commit, self.tip())
        self.assertEqual(self.git(self.remote, 'rev-parse', f'{commit}^'), self.initial)
        self.assertEqual(set(self.git(self.remote, 'diff-tree', '--no-commit-id', '--name-only', '-r', commit).splitlines()),
                         {'manifest.json', manifest['databaseFile']})
        self.assertEqual(verify_public(commit, manifest, self.fetch), manifest)
        self.assertEqual((self.repo / 'publication-test' / 'fixture.txt').read_text(), 'unrelated fixture')

    def test_unchanged_does_not_commit_or_reextract(self):
        _, commit, manifest = self.publish()
        self.assertEqual(plan(self.state, self.root / 'missing', self.repo, True), 'unchanged')
        result, after, repeated = self.publish(clock=lambda: 'later')
        self.assertEqual((result, after, repeated), ('unchanged', commit, manifest))
        self.assertEqual(self.tip(), commit)

    def test_update_retains_immutable_previous_snapshot(self):
        _, first, before = self.publish()
        second_input = self.root / 'second'
        state = make_candidate(second_input, attack=101)
        self.assertEqual(plan(state, second_input, self.repo, True), 'publish')
        _, second, after = self.publish(second_input)
        self.assertNotEqual(first, second)
        self.assertNotEqual(before['databaseFile'], after['databaseFile'])
        self.assertEqual(self.fetch(first, before['databaseFile'], before['compressedSizeBytes']),
                         self.fetch(second, before['databaseFile'], before['compressedSizeBytes']))
        self.assertEqual(verify(self.repo, published_only=True), after)

    def test_rejected_push_keeps_previous_publication(self):
        _, first, before = self.publish()
        hook = self.remote / 'hooks' / 'pre-receive'
        hook.write_text('#!/bin/sh\nexit 1\n')
        hook.chmod(0o755)
        second_input = self.root / 'second'
        make_candidate(second_input, attack=101)
        with self.assertRaises(subprocess.CalledProcessError):
            self.publish(second_input)
        self.assertEqual(self.tip(), first)
        self.assertEqual(verify_public(first, before, self.fetch), before)

    def test_stale_checkout_rejected(self):
        _, commit, _ = self.publish()
        self.git(self.repo, 'reset', '--hard', self.initial)
        with self.assertRaisesRegex(ValueError, 'not the current main tip'):
            self.publish()
        self.assertEqual(self.tip(), commit)

    def test_unrelated_changes_rejected(self):
        (self.repo / 'unrelated.txt').write_text('local data')
        with self.assertRaisesRegex(ValueError, 'must be clean'):
            self.publish()
        self.assertEqual(self.tip(), self.initial)

    def test_wrong_remote_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Unexpected data repository remote'):
            self.publish(allowed_remotes={'elsewhere'})
        self.assertEqual(self.tip(), self.initial)

    def test_unapproved_and_unreviewed_candidates_never_push(self):
        with self.assertRaisesRegex(ValueError, 'gate is closed'):
            self.publish(approved=False)
        pending = self.root / 'pending'
        make_candidate(pending, reviewed=False)
        with self.assertRaisesRegex(ValueError, 'gate is closed'):
            self.publish(pending)
        self.assertEqual(self.tip(), self.initial)

    def test_corrupted_existing_publication_not_overwritten(self):
        _, commit, manifest = self.publish()
        (self.repo / manifest['databaseFile']).write_bytes(b'bad')
        with self.assertRaises(ValueError):
            previous_manifest(self.repo)
        self.assertEqual(self.tip(), commit)

    def test_public_download_corruption_rejected(self):
        _, commit, manifest = self.publish()
        def bad(commit, path, limit):
            data = self.fetch(commit, path, limit)
            if path != 'manifest.json':
                data = bytes([data[0] ^ 1]) + data[1:]
            return data
        with self.assertRaisesRegex(ValueError, 'Compressed snapshot integrity'):
            verify_public(commit, manifest, bad, attempts=1)

    def test_public_download_retry(self):
        _, commit, manifest = self.publish()
        calls = []
        def intermittent(commit, path, limit):
            calls.append(path)
            if len(calls) == 1:
                raise OSError('temporary connection failure')
            return self.fetch(commit, path, limit)
        self.assertEqual(verify_public(commit, manifest, intermittent, pause=lambda _: None), manifest)
        self.assertEqual(calls, ['manifest.json', 'manifest.json', manifest['databaseFile']])


if __name__ == '__main__':
    unittest.main()
