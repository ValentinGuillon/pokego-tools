import gzip
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from publication_test import prepare, verify, manifest_for, RAW, MANIFEST, FIXTURE


class PublicationFixtureTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.directory = self.root / 'publication-test'

    def test_roundtrip(self):
        self.assertEqual(prepare(self.directory), 'created')
        self.assertEqual(verify(self.directory)['status'], 'synthetic-test-only')
        self.assertEqual(gzip.decompress((self.directory / FIXTURE).read_bytes()), RAW)
        self.assertFalse((self.root / MANIFEST).exists())

    def test_second_run_unchanged(self):
        prepare(self.directory)
        original = (self.directory / MANIFEST).read_bytes()
        self.assertEqual(prepare(self.directory), 'unchanged')
        self.assertEqual(original, (self.directory / MANIFEST).read_bytes())

    def test_refuse_non_test_directory(self):
        with self.assertRaises(ValueError):
            prepare(self.root / 'data')

    def test_corruption_rejected(self):
        prepare(self.directory)
        f = self.directory / FIXTURE
        f.write_bytes(f.read_bytes() + b'x')
        with self.assertRaises(ValueError):
            verify(self.directory)
        with self.assertRaises(ValueError):
            prepare(self.directory)

    def test_other_payload_rejected_even_with_recomputed_hash(self):
        prepare(self.directory)
        payload = gzip.compress(b'{"not":"the test fixture"}', mtime=0)
        (self.directory / FIXTURE).write_bytes(payload)
        (self.directory / MANIFEST).write_text(json.dumps(manifest_for(payload)))
        with self.assertRaises(ValueError):
            verify(self.directory)

    def test_partial_directory_is_not_overwritten(self):
        self.directory.mkdir()
        (self.directory / MANIFEST).write_text('{}')
        with self.assertRaises(ValueError):
            prepare(self.directory)
        self.assertEqual((self.directory / MANIFEST).read_text(), '{}')

    def test_symlink_rejected(self):
        self.directory.symlink_to(self.root, target_is_directory=True)
        with self.assertRaises(ValueError):
            prepare(self.directory)
