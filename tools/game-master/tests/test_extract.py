import json
import os
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from extract import build, load_sources, parse_localization, stable_move_key, short_type, index_unique
from translations import load_fallbacks, resolve_name, review_form


class UnitTests(unittest.TestCase):
    def test_multiline_localization(self):
        data = b'RESOURCE ID: first\r\nTEXT: line 1\r\nline 2\r\n\r\nRESOURCE ID: second\r\nTEXT: second value\r\n'
        self.assertEqual(parse_localization(data), {'first': 'line 1\r\nline 2', 'second': 'second value'})

    def test_duplicate_localization_rejected(self):
        with self.assertRaises(ValueError):
            parse_localization(b'RESOURCE ID: x\nTEXT: a\nRESOURCE ID: x\nTEXT: b\n')

    def test_localization_priority(self):
        fallback = {'nameFr': 'Secours', 'speciesId': 'TEST'}
        self.assertEqual(resolve_name('key', {'key': 'APK'}, {'key': 'Remote'}, fallback, 'TEST', 'speciesId'), ('Remote', 'go-remote'))
        self.assertEqual(resolve_name('key', {'key': 'APK'}, {'key': ''}, fallback, 'TEST', 'speciesId'), ('APK', 'go-apk'))
        self.assertEqual(resolve_name('key', {}, {}, fallback, 'TEST', 'speciesId'), ('Secours', 'reviewed-fallback'))
        self.assertEqual(resolve_name('key', {}, {}, None, 'TEST', 'speciesId'), (None, None))

    def test_fallback_identity_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Fallback identity mismatch'):
            resolve_name('key', {}, {}, {'nameFr': 'Secours', 'speciesId': 'OTHER'}, 'TEST', 'speciesId')

    def test_unreviewed_form_label_not_promoted(self):
        fallback, _ = load_fallbacks()
        entry = {'formId': 'TEST_UNKNOWN', 'speciesId': 'TEST', 'isCostume': None,
                 'formLabelCandidateFr': 'English placeholder'}
        self.assertEqual(review_form(entry, fallback)['category'], 'unreviewed')
        self.assertIsNone(review_form(entry, fallback)['labelFr'])

    def test_stable_move_key(self):
        self.assertEqual(stable_move_key('COMBAT_V0368_MOVE_ROLLOUT_FAST', 'ROLLOUT_FAST'), 'move:368')
        self.assertEqual(stable_move_key('V0368_MOVE_ROLLOUT_FAST', 368), 'move:368')
        self.assertEqual(stable_move_key('VN_BM_001', 'VN_BM_001'), 'special:VN_BM_001')

    def test_unknown_type_rejected(self):
        with self.assertRaises(ValueError):
            short_type('POKEMON_TYPE_UNKNOWN')

    def test_duplicate_id_rejected(self):
        with self.assertRaises(ValueError):
            index_unique([('id', 1), ('id', 2)], 'record')


@unittest.skipUnless(os.environ.get('POKEGO_SOURCES'), 'Set POKEGO_SOURCES to test against real sources')
class IntegrationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.sources = load_sources(Path(os.environ['POKEGO_SOURCES']))
        cls.database, cls.report = build(cls.sources)
        cls.moves = {m['id']: m for m in cls.database['moves']}
        cls.pokemon = {p['id']: p for p in cls.database['pokemon']}

    def test_review_only(self):
        self.assertFalse(self.report['publicationReady'])
        self.assertEqual(self.database['schemaVersion'], 0)

    def test_bulbasaur(self):
        p = self.pokemon['V0001_POKEMON_BULBASAUR']
        self.assertEqual(p['nameFr'], 'Bulbizarre')
        self.assertEqual(p['types'], ['GRASS', 'POISON'])
        self.assertIn('move:214', p['moves']['fast'])
        self.assertTrue(p['familyId'])

    def test_weather_ball_distinct(self):
        records = [self.moves[f'move:{n}'] for n in (292, 293, 294, 295, 352)]
        self.assertEqual(len({m['id'] for m in records}), 5)
        self.assertEqual(len({m['pvp']['type'] for m in records}), 5)
        self.assertTrue(all(m['nameFr'] for m in records))

    def test_french_species_fallback(self):
        p = self.pokemon['V1009_POKEMON_WALKINGWAKE']
        self.assertEqual(p['nameFr'], 'Serpente-Eau')
        self.assertIn(p['nameOrigin'], ['go-apk', 'go-remote', 'reviewed-fallback'])

    def test_numeric_move_fallback(self):
        self.assertEqual(self.moves['move:497']['nameFr'], 'Plasma Punch')
        self.assertTrue(self.moves['move:497']['nameOrigin'])

    def test_effect_only_not_ordinary(self):
        for key in ('move:594', 'move:595'):
            m = self.moves[key]
            self.assertEqual(m['reviewCategory'], 'effect-only')
            self.assertNotIn(key, {r['id'] for r in self.report['missingOrdinaryMoveNames']})

    def test_regional_form_label(self):
        p = self.pokemon['V0052_POKEMON_MEOWTH_ALOLA']
        self.assertEqual(p['formReview']['labelFr'], 'Forme d’Alola')
        self.assertEqual(p['formReview']['category'], 'regional')

    def test_normal_pair_conflicts_preserved(self):
        # The supplied snapshot has a defense discrepancy; future snapshots may fix it.
        base = self.pokemon['V0051_POKEMON_DUGTRIO']
        normal = self.pokemon['V0051_POKEMON_DUGTRIO_NORMAL']
        if base['baseStats'] != normal['baseStats']:
            pair = next(x for x in self.report['baseNormalCombatConflicts'] if x['baseId'] == base['id'])
            self.assertIn('baseStats', pair['combatDifferences'])
        self.assertEqual(len(self.database['pokemon']), self.report['pokemonRecords'])

    def test_reference_integrity(self):
        for p in self.pokemon.values():
            for group in [*p['moves'].values(), p['shadowMoves'], p['purifiedMoves']]:
                self.assertTrue(set(group) <= self.moves.keys())

    def test_invalid_reference_rejected(self):
        broken = dict(self.sources)
        templates = json.loads(broken['latest.json'])
        p = next(x['data']['pokemonSettings'] for x in templates if 'pokemonSettings' in x['data'])
        p['quickMoves'] = ['NONEXISTENT_TEST_MOVE']
        broken['latest.json'] = json.dumps(templates).encode('utf-8')
        with self.assertRaisesRegex(ValueError, 'Unresolved move reference'):
            build(broken)

    def test_determinism(self):
        self.assertEqual(build(self.sources), (self.database, self.report))


if __name__ == '__main__':
    unittest.main()
