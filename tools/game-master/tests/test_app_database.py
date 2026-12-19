import copy
import hashlib
import json
import os
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app_database import (build_app_database, build_manifest, canonical_bytes, digest,
                          is_selectable, pokemon_display_name, validate_app_database)
from catalog import build_catalog, search_species
from extract import build, load_sources
from test_catalog import form


class NumberSearchTests(unittest.TestCase):
    def setUp(self):
        self.forms = [form('named', 1, 'FIRST', name='Essai'),
                      form('unnamed', 2, 'SECOND', name=None),
                      form('third', 3, 'THIRD', name=None, family='OTHER')]
        self.catalog, _ = build_catalog(self.forms)

    def test_numeric_search_unnamed_species(self):
        result = search_species(self.catalog, self.forms, '2')
        self.assertEqual([(s['pokedexNumber'], s['match']) for s in result], [(2, 'direct'), (1, 'family')])
        self.assertIsNone(result[0]['nameFr'])
        self.assertEqual(pokemon_display_name(result[0]), 'N°002 Second')

    def test_unnamed_family_member(self):
        result = search_species(self.catalog, self.forms, 'essai')
        self.assertEqual([(s['pokedexNumber'], s['match']) for s in result], [(1, 'direct'), (2, 'family')])

    def test_empty_query_includes_unnamed(self):
        self.assertEqual([s['pokedexNumber'] for s in search_species(self.catalog, self.forms, '')], [1, 2, 3])

    def test_english_search_for_unnamed_only(self):
        self.assertEqual(search_species(self.catalog, self.forms, 'second')[0]['pokedexNumber'], 2)
        for query in ('FIRST', '#2'):
            self.assertEqual(search_species(self.catalog, self.forms, query), [])

    def test_prefer_verified_name(self):
        self.assertEqual(pokemon_display_name(self.catalog['species'][0]), 'Essai')

    def test_unnamed_move_not_selectable(self):
        move = {'nameFr': None, 'pvp': {'status': 'ordinary'}}
        self.assertFalse(is_selectable(move, 'pvp'))
        move['nameFr'] = 'Charge'
        self.assertTrue(is_selectable(move, 'pvp'))
        move['pvp']['status'] = 'transform'
        self.assertFalse(is_selectable(move, 'pvp'))


@unittest.skipUnless(os.environ.get('POKEGO_SOURCES'), 'Set POKEGO_SOURCES to test against real sources')
class AppDatabaseIntegrationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.review, cls.report = build(load_sources(Path(os.environ['POKEGO_SOURCES'])))
        cls.database = build_app_database(cls.review)
        cls.manifest = build_manifest(cls.review, cls.database)
        cls.moves = {m['id']: m for m in cls.database['moves']}

    def test_schema_roundtrip(self):
        data = json.loads(canonical_bytes(self.database))
        self.assertEqual(data, self.database)
        self.assertTrue(validate_app_database(data))
        self.assertEqual(data['schemaVersion'], 1)

    def test_all_forms_and_combat_values_preserved(self):
        forms = {f['id']: f for f in self.database['pokemonForms']}
        profiles = {p['id']: p for p in self.database['pokemonCatalog']['profiles']}
        links = self.database['pokemonCatalog']['formLinks']
        self.assertEqual(set(forms), {p['id'] for p in self.review['pokemon']})
        for original in self.review['pokemon']:
            profile = profiles[links[original['id']]['profileId']]
            for k in ('types', 'baseStats', 'moves', 'shadowMoves', 'purifiedMoves'):
                self.assertEqual(original[k], profile[k])
            self.assertEqual(original['formReview']['labelFr'], forms[original['id']]['formReview']['labelFr'])
            self.assertNotIn('formLabelCandidateFr', forms[original['id']])

    def test_all_standard_moves_and_transform_preserved(self):
        original = {m['id']: m for m in self.review['moves'] if m['category'] in ('standard', 'transform')}
        self.assertEqual(set(self.moves), set(original))
        for id_, m in self.moves.items():
            self.assertEqual(m['nameFr'], original[id_]['nameFr'])
            for mode in ('pvp', 'pve'):
                if original[id_]['normalized'][mode] is None:
                    self.assertIsNone(m[mode])
                    continue
                for k, v in original[id_]['normalized'][mode].items():
                    self.assertEqual(m[mode][k], v)
                self.assertEqual(m[mode]['type'], original[id_][mode]['type'])

    def test_special_records_review_only(self):
        for m in self.review['moves']:
            if m['category'] not in ('standard', 'transform'):
                self.assertNotIn(m['id'], self.moves)
        self.assertTrue(all('specialMoveIds' not in v for v in self.database['temporaryEvolutionCatalog']['variants']))

    def test_manifest_integrity(self):
        raw = canonical_bytes(self.database)
        self.assertEqual(self.manifest['sizeBytes'], len(raw))
        self.assertEqual(self.manifest['contentSha256'], hashlib.sha256(raw).hexdigest())
        self.assertEqual(self.manifest['status'], 'preview-only')
        self.assertEqual(self.manifest['sourceSha256'], self.review['sourceSha256'])
        self.assertNotIn('sourceSha256', self.database)
        self.assertNotIn('gameMasterTimestampMs', self.database)

    def test_source_metadata_only_changes_do_not_change_payload(self):
        review = dict(self.review, gameMasterTimestampMs=self.review['gameMasterTimestampMs'] + 1000,
                      sourceSha256=dict(self.review['sourceSha256'], **{'latest.json': '0' * 64}))
        new = build_app_database(review)
        self.assertEqual(digest(new), digest(self.database))
        self.assertNotEqual(build_manifest(review, new), self.manifest)

    def test_irrelevant_localization_change_does_not_change_payload(self):
        sources = load_sources(Path(os.environ['POKEGO_SOURCES']))
        sources['french-remote.txt'] += b'\n\nRESOURCE ID: unused_pokego_regression_key\nTEXT: Aucune incidence\n'
        changed_review, _ = build(sources)
        self.assertNotEqual(changed_review['sourceSha256'], self.review['sourceSha256'])
        self.assertEqual(digest(build_app_database(changed_review)), digest(self.database))

    def test_app_projection_supports_unnamed_species(self):
        review = copy.deepcopy(self.review)
        species = review['pokemonCatalog']['species'][0]
        species['nameFr'] = None
        for f in review['pokemon']:
            if f['pokedexNumber'] == species['pokedexNumber']:
                f['nameFr'] = None
        db = build_app_database(review)
        number = species['pokedexNumber']
        result = search_species(db['pokemonCatalog'], db['pokemonForms'], str(number))
        self.assertEqual(result[0]['pokedexNumber'], number)
        self.assertEqual(pokemon_display_name(result[0]), f'N°{number:03d} Bulbasaur')
        self.assertIn(number, build_manifest(review, db)['unnamedSpecies'])

    def test_move_stat_change_changes_content_hash(self):
        new = copy.deepcopy(self.database)
        move = next(m for m in new['moves'] if is_selectable(m, 'pvp'))
        move['pvp']['power'] += 1
        self.assertTrue(validate_app_database(new))
        self.assertNotEqual(digest(new), digest(self.database))

    def test_invalid_reference_rejected(self):
        new = copy.deepcopy(self.database)
        new['pokemonCatalog']['profiles'][0]['moves']['fast'].append('missing-move')
        with self.assertRaisesRegex(ValueError, 'Unresolved app move reference'):
            validate_app_database(new)

    def test_missing_form_rejected(self):
        new = copy.deepcopy(self.database)
        new['pokemonForms'].pop()
        with self.assertRaisesRegex(ValueError, 'Form links do not cover forms'):
            validate_app_database(new)

    def test_corrupted_evolution_link_rejected(self):
        new = copy.deepcopy(self.database)
        next(iter(new['pokemonCatalog']['formLinks'].values()))['evolvesTo'].append('missing-form')
        with self.assertRaisesRegex(ValueError, 'Broken forward evolution link'):
            validate_app_database(new)

    def test_unsupported_schema_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Unsupported app schema'):
            validate_app_database(dict(self.database, schemaVersion=999))

    def test_search_using_compact_database(self):
        hits = search_species(self.database['pokemonCatalog'], self.database['pokemonForms'], 'Evoli',
                              self.database['temporaryEvolutionCatalog'])
        self.assertEqual(hits[0]['pokedexNumber'], 133)
        self.assertIn(134, {s['pokedexNumber'] for s in hits})
        hits = search_species(self.database['pokemonCatalog'], self.database['pokemonForms'], 'Mega Dracaufeu X',
                              self.database['temporaryEvolutionCatalog'])
        self.assertEqual(hits[0]['pokedexNumber'], 6)
        self.assertTrue(hits[0]['matchingTemporaryEvolutionIds'])

    def test_temporary_parent_relationships_preserved(self):
        original = {v['id']: v for v in self.review['temporaryEvolutionCatalog']['variants']}
        for v in self.database['temporaryEvolutionCatalog']['variants']:
            self.assertEqual(v['parentFormIds'], original[v['id']]['parentFormIds'])
            self.assertEqual(v['baseStats'], original[v['id']]['baseStats'])
            self.assertEqual(v['types'], original[v['id']]['types'])

    def test_deterministic_serialization(self):
        self.assertEqual(canonical_bytes(build_app_database(self.review)), canonical_bytes(self.database))


if __name__ == '__main__':
    unittest.main()
