import copy
import gzip
import json
import os
from pathlib import Path
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app_database import canonical_bytes
from delivery import prepare, verify, candidate, sha, snapshot_path
from sync_database import LocalSources, sync, write_json


class DeliveryUnitTests(unittest.TestCase):
    def test_snapshot_name_content_addressed(self):
        self.assertEqual(snapshot_path('a' * 64), 'snapshots/' + 'a' * 64 + '.json.gz')

    def test_invalid_fingerprint_cannot_form_path(self):
        for value in ('../outside', 'A' * 64, '', None):
            with self.subTest(value=value), self.assertRaises(ValueError):
                snapshot_path(value)


@unittest.skipUnless(os.environ.get('POKEGO_SOURCES'), 'Set POKEGO_SOURCES for real database delivery tests')
class DeliveryIntegrationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        cls.source_candidate = Path(cls.temp.name) / 'candidate'
        sync(LocalSources(Path(os.environ['POKEGO_SOURCES'])), None, cls.source_candidate,
             validator=lambda _: None, clock=lambda: '2026-12-19T04:17:00Z')

    def setUp(self):
        self.work = tempfile.TemporaryDirectory()
        self.addCleanup(self.work.cleanup)
        self.root = Path(self.work.name)
        self.input = self.root / 'candidate'
        shutil.copytree(self.source_candidate, self.input)
        self.output = self.root / 'delivery'

    def modify_json(self, path, fn):
        obj = json.loads(path.read_text(encoding='utf-8'))
        fn(obj)
        write_json(path, obj)

    def test_package_roundtrip(self):
        decision, manifest = prepare(self.input, self.output)
        self.assertEqual(decision, 'created')
        self.assertEqual(verify(self.output), manifest)
        self.assertEqual(manifest['status'], 'preview-only')
        self.assertIsNone(manifest['publishedAt'])
        self.assertEqual(set(p.name for p in self.output.iterdir()), {'manifest.json', 'snapshots'})
        raw = gzip.decompress((self.output / manifest['databaseFile']).read_bytes())
        self.assertEqual(raw, (self.input / 'app-database.json').read_bytes())
        self.assertLess(manifest['compressedSizeBytes'], manifest['sizeBytes'])

    def test_unchanged_does_not_replace_manifest(self):
        _, initial = prepare(self.input, self.output)
        original = (self.output / 'manifest.json').read_bytes()
        self.modify_json(self.input / 'status.json', lambda x: x.update(lastSuccessfulCheckAt='later'))
        decision, after = prepare(self.input, self.output)
        self.assertEqual(decision, 'unchanged')
        self.assertEqual(initial, after)
        self.assertEqual(original, (self.output / 'manifest.json').read_bytes())

    def test_changed_content_keeps_previous_immutable_snapshot(self):
        _, first = prepare(self.input, self.output)
        old = (self.output / first['databaseFile']).read_bytes()
        db = json.loads((self.input / 'app-database.json').read_bytes())
        db['pokemonCatalog']['species'][0]['nameFr'] += ' (Test)'
        raw = canonical_bytes(db)
        (self.input / 'app-database.json').write_bytes(raw)
        self.modify_json(self.input / 'app-database-manifest.json', lambda x: x.update(contentSha256=sha(raw), sizeBytes=len(raw)))
        self.modify_json(self.input / 'status.json', lambda x: x.update(lastValidatedContentSha256=sha(raw)))
        decision, second = prepare(self.input, self.output)
        self.assertEqual(decision, 'created')
        self.assertNotEqual(first['databaseFile'], second['databaseFile'])
        self.assertEqual((self.output / first['databaseFile']).read_bytes(), old)
        self.assertEqual(verify(self.output), second)

    def test_modified_candidate_rejected(self):
        p = self.input / 'app-database.json'
        p.write_bytes(p.read_bytes() + b' ')
        with self.assertRaisesRegex(ValueError, 'not canonical'):
            prepare(self.input, self.output)
        self.assertFalse(self.output.exists())

    def test_state_hash_mismatch_rejected(self):
        self.modify_json(self.input / 'status.json', lambda x: x.update(lastValidatedContentSha256='f' * 64))
        with self.assertRaisesRegex(ValueError, 'SHA-256 mismatch'):
            prepare(self.input, self.output)

    def test_count_mismatch_rejected(self):
        self.modify_json(self.input / 'app-database-manifest.json', lambda x: x['counts'].update(species=0))
        with self.assertRaisesRegex(ValueError, 'count mismatch'):
            prepare(self.input, self.output)

    def test_corrupted_compressed_file_rejected(self):
        _, manifest = prepare(self.input, self.output)
        p = self.output / manifest['databaseFile']
        raw = p.read_bytes()
        p.write_bytes(raw[:-1] + bytes([raw[-1] ^ 1]))
        with self.assertRaisesRegex(ValueError, 'Compressed snapshot integrity'):
            verify(self.output)

    def test_wrong_uncompressed_hash_rejected(self):
        _, manifest = prepare(self.input, self.output)
        p = self.output / manifest['databaseFile']
        original = gzip.decompress(p.read_bytes())
        data = gzip.compress(b' ' + original[1:], mtime=0)
        p.write_bytes(data)
        self.modify_json(self.output / 'manifest.json', lambda x: x.update(compressedSha256=sha(data), compressedSizeBytes=len(data)))
        with self.assertRaisesRegex(ValueError, 'Database integrity mismatch'):
            verify(self.output)

    def test_unsafe_path_rejected(self):
        prepare(self.input, self.output)
        self.modify_json(self.output / 'manifest.json', lambda x: x.update(databaseFile='../somewhere'))
        with self.assertRaisesRegex(ValueError, 'Unexpected snapshot path'):
            verify(self.output)

    def test_unknown_schema_rejected(self):
        prepare(self.input, self.output)
        self.modify_json(self.output / 'manifest.json', lambda x: x.update(schemaVersion=999))
        with self.assertRaisesRegex(ValueError, 'Unsupported delivery or database schema'):
            verify(self.output)

    def test_inflated_size_bounded(self):
        _, manifest = prepare(self.input, self.output)
        self.modify_json(self.output / 'manifest.json', lambda x: x.update(sizeBytes=manifest['sizeBytes']-1))
        with self.assertRaisesRegex(ValueError, 'Database integrity mismatch'):
            verify(self.output)

    def test_publication_requires_approval_and_review(self):
        with self.assertRaisesRegex(ValueError, 'Explicit distribution approval'):
            prepare(self.input, self.output, publish=True)
        with self.assertRaisesRegex(ValueError, 'still review-only'):
            prepare(self.input, self.output, publish=True, approved=True)
        self.assertFalse(self.output.exists())

    def test_offline_candidate_cannot_be_published(self):
        self.modify_json(self.input / 'audit-report.json', lambda x: x.update(publicationReady=True, pendingReview=[]))
        self.modify_json(self.input / 'status.json', lambda x: x.update(pendingReview=[]))
        with self.assertRaisesRegex(ValueError, 'requires pinned remote sources'):
            prepare(self.input, self.output, publish=True, approved=True)

    def test_preview_not_a_published_database(self):
        prepare(self.input, self.output)
        with self.assertRaisesRegex(ValueError, 'Not a published database'):
            verify(self.output, published_only=True)

    def test_reviewed_mock_candidate_retains_publication_date(self):
        # Exercise the future publication path using a local fixture only.
        self.modify_json(self.input / 'audit-report.json', lambda x: x.update(publicationReady=True, pendingReview=[]))
        self.modify_json(self.input / 'status.json', lambda x: x.update(sourceMode='github', pendingReview=[]))
        stamp = '2026-12-19T04:17:00Z'
        _, first = prepare(self.input, self.output, publish=True, approved=True, clock=lambda: stamp)
        self.assertEqual(verify(self.output, published_only=True), first)
        self.assertEqual(first['publishedAt'], stamp)
        decision, second = prepare(self.input, self.output, publish=True, approved=True, clock=lambda: 'later')
        self.assertEqual(decision, 'unchanged')
        self.assertEqual(first, second)


if __name__ == '__main__':
    unittest.main()
