import copy
import json
import os
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app_database import build_app_database, canonical_bytes, validate_app_database
from catalog import build_catalog, pokemon_display_name, search_species
from compare import compare_databases, diff_fields, main, project
from extract import build, load_sources, FILES
from translations import resolve_english_name
from test_catalog import form


class FallbackTests(unittest.TestCase):
    def test_english_priority(self):
        self.assertEqual(resolve_english_name('p', {'p': 'First'}, {'p': 'Second'}, 'TEST'), ('Second', 'go-en-remote'))
        self.assertEqual(resolve_english_name('p', {'p': 'First'}, {'p': ''}, 'TEST'), ('First', 'go-en-apk'))
        self.assertEqual(resolve_english_name('p', {}, {}, 'TEST_NAME'), ('Test Name', 'source-id-fallback'))

    def test_display_format_and_french_priority(self):
        for number, expected in [(7, 'N°007 Test'), (133, 'N°133 Test'), (1025, 'N°1025 Test')]:
            row = {'nameFr': None, 'nameEn': 'Test', 'pokedexNumber': number, 'speciesId': 'TEST'}
            self.assertEqual(pokemon_display_name(row), expected)
            row['nameFr'] = 'Essai'
            self.assertEqual(pokemon_display_name(row), 'Essai')

    def test_optional_english_source_bundle(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            for name in (*FILES, 'english-apk.txt'):
                (path / name).write_bytes(name.encode())
            result = load_sources(path)
            self.assertIn('english-apk.txt', result)
            self.assertNotIn('english-remote.txt', result)
            zip_path = path / 'sources.zip'
            with zipfile.ZipFile(zip_path, 'w') as archive:
                for name, value in result.items():
                    archive.writestr(name, value)
            self.assertEqual(load_sources(zip_path), result)

    def test_english_name_search_and_family(self):
        first = form('first', 1, 'FIRST', name=None)
        first['nameEn'] = 'Example Name'
        second = form('second', 2, 'SECOND', name='Autre')
        catalog, _ = build_catalog([first, second])
        for q in ('Example', '1'):
            result = search_species(catalog, [first, second], q)
            self.assertEqual([x['pokedexNumber'] for x in result], [1, 2])
            self.assertEqual(pokemon_display_name(result[0]), 'N°001 Example Name')
        self.assertEqual(search_species(catalog, [first, second], 'FIRST'), [])


class FieldDiffTests(unittest.TestCase):
    def test_scalar_and_membership(self):
        result = diff_fields({'baseStats': {'attack': 100}, 'moves': {'fast': ['a', 'b']}},
                             {'baseStats': {'attack': 110}, 'moves': {'fast': ['b', 'c']}})
        self.assertEqual(result[0], {'path': ['baseStats', 'attack'], 'kind': 'changed', 'before': 100, 'after': 110})
        self.assertEqual(result[1]['added'], ['c'])
        self.assertEqual(result[1]['removed'], ['a'])
        self.assertEqual(result[1]['kind'], 'membership')

    def test_null_is_not_missing(self):
        result = diff_fields({'a': None, 'b': 1}, {'a': 0, 'c': None})
        self.assertEqual([x['kind'] for x in result], ['changed', 'removed', 'added'])
        self.assertIsNone(result[0]['before'])
        self.assertIsNone(result[2]['after'])

    def test_set_order_ignored_but_type_order_preserved(self):
        self.assertEqual(diff_fields(['a', 'b'], ['b', 'a'], ('fast',)), [])
        self.assertTrue(diff_fields(['FIRE', 'FLYING'], ['FLYING', 'FIRE'], ('types',)))


@unittest.skipUnless(os.environ.get('POKEGO_SOURCES'), 'Set POKEGO_SOURCES to test against real sources')
class ChangelogIntegrationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.sources = load_sources(Path(os.environ['POKEGO_SOURCES']))
        cls.review, _ = build(cls.sources)
        cls.old = build_app_database(cls.review)

    def compare(self, new):
        return compare_databases(self.old, new)

    def test_unchanged(self):
        result = self.compare(copy.deepcopy(self.old))
        self.assertEqual(result['totals'], {'added': 0, 'removed': 0, 'modified': 0})
        self.assertFalse(result['contentChanged'])
        self.assertFalse(result['hasMeaningfulChanges'])

    def test_new_species_and_form(self):
        new = copy.deepcopy(self.old)
        number = max(x['pokedexNumber'] for x in new['pokemonCatalog']['species']) + 1
        id_ = 'V9999_POKEMON_TEST'
        p = copy.deepcopy(new['pokemonCatalog']['profiles'][0])
        p.update(id='profile:' + id_, pokedexNumber=number, representativeFormId=id_, memberFormIds=[id_])
        new['pokemonCatalog']['profiles'].append(p)
        new['pokemonCatalog']['species'].append({'pokedexNumber': number, 'speciesId': 'TEST', 'nameFr': 'Essai',
                                                'familyIds': [], 'profileIds': [p['id']], 'formIds': [id_]})
        new['pokemonForms'].append({'id': id_, 'pokedexNumber': number, 'formId': None, 'familyId': None,
                                    'isCostume': False, 'formReview': {'category': 'base', 'labelFr': None}})
        new['pokemonCatalog']['formLinks'][id_] = {'profileId': p['id'], 'evolvesTo': [], 'evolvesFrom': []}
        r = self.compare(new)
        self.assertEqual(r['sections']['species']['added'][0]['id'], str(number))
        self.assertEqual(r['sections']['forms']['added'][0]['id'], id_)
        reverse = compare_databases(new, self.old)
        self.assertEqual(reverse['sections']['species']['removed'][0]['id'], str(number))

    def test_move_power_and_effect(self):
        new = copy.deepcopy(self.old)
        move = next(m for m in new['moves'] if m['pvp'] and m['pvp']['status'] == 'ordinary' and m['pvp']['effects']['changes'])
        move['pvp']['power'] += 10
        chance = move['pvp']['effects']['probability']
        move['pvp']['effects']['probability'] = 0.5 if chance != 0.5 else 0.25
        r = self.compare(new)
        self.assertEqual(r['totals'], {'added': 0, 'removed': 0, 'modified': 1})
        changes = r['sections']['moves']['modified'][0]['changes']
        self.assertEqual({tuple(x['path']) for x in changes}, {('pvp', 'power'), ('pvp', 'effects', 'probability')})
        self.assertEqual(r['sections']['moves']['modified'][0]['nameAfter'], move['nameFr'])

    def test_new_move_and_removed_move(self):
        new = copy.deepcopy(self.old)
        move = copy.deepcopy(next(m for m in new['moves'] if m['pvp'] and m['pvp']['status'] == 'ordinary'))
        move.update(id='move:999999', nameFr='Attaque test')
        new['moves'].append(move)
        r = self.compare(new)
        self.assertEqual(r['sections']['moves']['added'][0]['name'], 'Attaque test')
        self.assertEqual(compare_databases(new, self.old)['sections']['moves']['removed'][0]['id'], move['id'])

    def test_base_stats_and_moveset(self):
        new = copy.deepcopy(self.old)
        profile = new['pokemonCatalog']['profiles'][0]
        profile['baseStats']['attack'] += 5
        move = next(m for m in new['moves'] if m['pvp'] and m['pvp']['role'] == 'fast' and m['id'] not in profile['moves']['fast'])
        profile['moves']['fast'].append(move['id'])
        r = self.compare(new)
        records = r['sections']['forms']['modified']
        self.assertEqual({f['id'] for f in records}, set(profile['memberFormIds']))
        self.assertEqual(r['sections']['species']['modified'], [])
        for record in records:
            fields = {tuple(c['path']): c for c in record['changes']}
            self.assertEqual(fields[('moves', 'fast')]['added'], [move['id']])
            self.assertEqual(fields[('baseStats', 'attack')]['after'] - fields[('baseStats', 'attack')]['before'], 5)

    def test_derived_profile_identity_not_a_pokemon_change(self):
        new = copy.deepcopy(self.old)
        c = new['pokemonCatalog']
        p = c['profiles'][0]
        old_id = p['id']
        new_id = old_id + ':renamed'
        p['id'] = new_id
        for f in p['memberFormIds']:
            c['formLinks'][f]['profileId'] = new_id
        for s in c['species']:
            s['profileIds'] = [new_id if k == old_id else k for k in s['profileIds']]
        r = self.compare(new)
        self.assertTrue(r['contentChanged'])
        self.assertFalse(r['hasMeaningfulChanges'])
        self.assertTrue(r['unclassifiedContentChange'])

    def test_french_translation_added(self):
        old = copy.deepcopy(self.old)
        s = old['pokemonCatalog']['species'][0]
        s['nameFr'] = None
        s['nameEn'] = 'Bulbasaur'
        r = compare_databases(old, self.old)
        m = r['sections']['species']['modified'][0]
        self.assertEqual(m['nameBefore'], 'N°001 Bulbasaur')
        self.assertEqual(m['nameAfter'], 'Bulbizarre')
        self.assertFalse(r['sections']['forms']['modified'])

    def test_temporary_evolution_changes(self):
        new = copy.deepcopy(self.old)
        catalog = new['temporaryEvolutionCatalog']
        v = next(v for v in catalog['variants'] if v['baseStats'] is not None)
        stats = dict(v['baseStats'], attack=v['baseStats']['attack'] + 1)
        v['baseStats'] = stats
        for i in catalog['instances']:
            if i['id'] in v['instanceIds']:
                i['baseStats'] = dict(stats)
        r = self.compare(new)
        self.assertEqual([x['id'] for x in r['sections']['temporaryEvolutions']['modified']], [v['id']])

    def test_combat_settings_and_type_chart(self):
        new = copy.deepcopy(self.old)
        new['combatSettings']['shadowAttackMultiplier'] += 0.1
        new['typeChart']['FIRE']['GRASS'] = 1.7
        r = self.compare(new)
        self.assertEqual(r['sections']['combatSettings']['modified'][0]['changes'][0]['path'], ['shadowAttackMultiplier'])
        self.assertEqual(r['sections']['typeChart']['modified'][0]['changes'][0]['path'], ['GRASS'])

    def test_invalid_candidate_rejected(self):
        new = copy.deepcopy(self.old)
        new['pokemonForms'].pop()
        with self.assertRaises(ValueError):
            self.compare(new)

    def test_direct_comparison_covers_skipped_versions(self):
        mid = copy.deepcopy(self.old)
        mid['moves'][0]['nameFr'] = 'Premier changement'
        new = copy.deepcopy(mid)
        new['moves'][1]['nameFr'] = 'Second changement'
        self.assertEqual(compare_databases(mid, new)['totals']['modified'], 1)
        self.assertEqual(self.compare(new)['totals']['modified'], 2)

    def test_cli_and_determinism(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            old = path / 'old.json'
            new = path / 'new.json'
            out = path / 'diff.json'
            old.write_bytes(canonical_bytes(self.old))
            new.write_bytes(canonical_bytes(self.old))
            self.assertEqual(main(['--old', str(old), '--new', str(new), '--output', str(out)]), 0)
            self.assertEqual(json.loads(out.read_bytes()), self.compare(self.old))
            self.assertEqual(out.read_bytes(), canonical_bytes(self.compare(self.old)))

    def test_english_source_actual_extraction(self):
        # Simulate the real French resource disappearing, and supply actual
        # name via the same key in the English source (synthetic fixture).
        import re
        sources = dict(self.sources)
        for filename in ('french-apk.txt', 'french-remote.txt'):
            sources[filename] = re.sub(rb'^RESOURCE ID: pokemon_name_0001\r?\nTEXT: .*?(?=^RESOURCE ID: |\Z)', b'', sources[filename], flags=re.M | re.S)
        sources['english-apk.txt'] = b'RESOURCE ID: pokemon_name_0001\nTEXT: Bulbasaur\n'
        review, report = build(sources)
        db = build_app_database(review)
        first = db['pokemonCatalog']['species'][0]
        self.assertEqual(pokemon_display_name(first), 'N°001 Bulbasaur')
        self.assertEqual(report['missingSpeciesNames'][0]['nameEnOrigin'], 'go-en-apk')
        self.assertIn('english-apk.txt', review['sourceSha256'])


if __name__ == '__main__':
    unittest.main()
