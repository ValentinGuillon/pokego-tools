import os
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from extract import build, load_sources, short_type, stat_block
from catalog import search_species
from temporary import build_temporary_catalog, temporary_name

MEGA = 'TEMP_EVOLUTION_MEGA'


def parent(id_='base', attack=120):
    return {'id': id_, 'speciesId': 'TEST', 'pokedexNumber': 1, 'nameFr': 'Essai',
            'temporaryEvolutionsRaw': [{'tempEvoId': MEGA,
                'stats': {'baseAttack': attack, 'baseDefense': 110, 'baseStamina': 100},
                'typeOverride1': 'POKEMON_TYPE_STEEL'}]}


def declaration(id_='TEMPORARY_EVOLUTION_V0001_POKEMON_TEST', asset=51):
    return (id_, {'pokemonId': 'TEST', 'temporaryEvolutions': [
        {'temporaryEvolutionId': MEGA, 'assetBundleValue': asset}]})


def catalog(parents, declarations=None, moves=(), apk=None, remote=None):
    return build_temporary_catalog(parents, [declaration()] if declarations is None else declarations,
                                   moves, apk or {}, remote or {}, short_type, stat_block)


class TemporaryUnitTests(unittest.TestCase):
    def test_missing_secondary_override_is_monotype(self):
        p = parent()
        p['types'] = ['STEEL', 'FLYING']
        c, _ = catalog([p])
        self.assertEqual(c['variants'][0]['types'], ['STEEL'])
        self.assertEqual(p['types'], ['STEEL', 'FLYING'])

    def test_conflicting_combat_stats_retained(self):
        c, r = catalog([parent(), parent('other', 121)])
        self.assertEqual(len(c['instances']), 2)
        self.assertIsNone(c['variants'][0]['baseStats'])
        self.assertEqual(r['temporaryEvolutionConflicts'], [c['variants'][0]['id']])
        self.assertEqual({i['baseStats']['attack'] for i in c['instances']}, {120, 121})

    def test_identical_declaration_alias_preserved(self):
        c, r = catalog([parent()], [declaration(), declaration('unexpected-template')])
        self.assertEqual(len(c['variants']), 1)
        self.assertEqual(len(c['variants'][0]['declaration']['templateIds']), 2)
        self.assertEqual(len(r['temporaryEvolutionDuplicateDeclarations']), 1)
        self.assertEqual(len(r['temporaryEvolutionInconsistentTemplates']), 1)

    def test_conflicting_declaration_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Conflicting temporary evolution declarations'):
            catalog([parent()], [declaration(), declaration('other', 52)])

    def test_undeclared_override_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Undeclared temporary evolution'):
            catalog([parent()], [])

    def test_anonymous_visual_override(self):
        p = parent()
        p['temporaryEvolutionsRaw'].append({'camera': {'cylinderRadiusM': 2}})
        c, r = catalog([p])
        self.assertEqual(len(c['instances']), 1)
        self.assertEqual(r['temporaryNonCombatOverrides'], [{'formId': 'base', 'overrideIndex': 1}])

    def test_anonymous_combat_override_rejected(self):
        p = parent()
        p['temporaryEvolutionsRaw'][0].pop('tempEvoId')
        with self.assertRaisesRegex(ValueError, 'Anonymous combat override'):
            catalog([p])

    def test_unmatched_declaration_reported(self):
        p = parent()
        p['temporaryEvolutionsRaw'] = []
        c, r = catalog([p])
        self.assertEqual(c['variants'], [])
        self.assertEqual(r['temporaryEvolutionWithoutCombatOverride'], [{'speciesId': 'TEST', 'kind': MEGA}])

    def test_localization_origin(self):
        key = 'pokemon_name_0001_0001'
        self.assertEqual(temporary_name(1, MEGA, 'Essai', {}, {key: 'Méga-Essai'}),
                         ('Méga-Essai', 'go-remote', key, None))
        self.assertEqual(temporary_name(1, MEGA, 'Essai', {}, {}),
                         ('Méga-Essai', 'generated-fr-label', key, None))
        self.assertEqual(temporary_name(1, MEGA, 'Essai', {key: 'Mega-Test'}, {}),
                         ('Méga-Essai', 'generated-fr-label', key, 'Mega-Test'))

    def test_special_move_pvp_and_pve_alias(self):
        t = 'VM_MOVE_TEMP_EVOLUTION_MEGA_V0001_POKEMON_TEST'
        move = {'id': 'special:1', 'category': 'temporary-evolution',
                'templates': {'pve': t, 'pvp': 'COMBAT_' + t}}
        c, r = catalog([parent()], moves=[move])
        self.assertEqual(c['variants'][0]['specialMoveIds'], ['special:1'])
        self.assertEqual(r['temporaryEvolutionUnlinkedSpecialMoveTemplates'], [])
        self.assertNotIn('moves', c['instances'][0])


@unittest.skipUnless(os.environ.get('POKEGO_SOURCES'), 'Set POKEGO_SOURCES to test against real sources')
class TemporaryIntegrationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.db, cls.report = build(load_sources(Path(os.environ['POKEGO_SOURCES'])))
        cls.temp = cls.db['temporaryEvolutionCatalog']
        cls.variants = {v['id']: v for v in cls.temp['variants']}
        cls.forms = {p['id']: p for p in cls.db['pokemon']}

    def test_instance_and_move_reference_integrity(self):
        members = [i for v in self.variants.values() for i in v['instanceIds']]
        self.assertEqual(sorted(members), sorted(i['id'] for i in self.temp['instances']))
        moves = {m['id']: m for m in self.db['moves']}
        for v in self.variants.values():
            self.assertEqual(v['availability'], 'unknown')
            for id_ in v['specialMoveIds']:
                self.assertEqual(moves[id_]['category'], 'temporary-evolution')
        for i in self.temp['instances']:
            self.assertIn(i['parentFormId'], self.forms)
            self.assertIn(i['id'], self.temp['byParentFormId'][i['parentFormId']])
            p = self.forms[i['parentFormId']]
            self.assertEqual(p['temporaryEvolutionsRaw'][i['overrideIndex']]['tempEvoId'], i['kind'])

    def test_charizard_x_y_separate(self):
        x = self.variants['temporary-variant:CHARIZARD:TEMP_EVOLUTION_MEGA_X']
        y = self.variants['temporary-variant:CHARIZARD:TEMP_EVOLUTION_MEGA_Y']
        self.assertEqual(x['nameFr'], 'Méga-Dracaufeu X')
        self.assertEqual(y['nameFr'], 'Méga-Dracaufeu Y')
        self.assertEqual(x['types'], ['FIRE', 'DRAGON'])
        self.assertEqual(y['types'], ['FIRE', 'FLYING'])
        self.assertNotEqual(x['baseStats'], y['baseStats'])
        self.assertEqual(self.forms['V0006_POKEMON_CHARIZARD']['types'], ['FIRE', 'FLYING'])

    def test_temporary_name_search_and_number(self):
        args = (self.db['pokemonCatalog'], self.db['pokemon'])
        hits = search_species(*args, 'Mega Dracaufeu X', self.temp)
        self.assertEqual(hits[0]['pokedexNumber'], 6)
        self.assertEqual(hits[0]['matchingTemporaryEvolutionIds'], ['temporary-variant:CHARIZARD:TEMP_EVOLUTION_MEGA_X'])
        self.assertEqual({p['pokedexNumber'] for p in hits}, {4, 5, 6})
        self.assertEqual(search_species(*args, '133')[0]['pokedexNumber'], 133)
        self.assertEqual(search_species(*args, '#0133'), [])

    def test_snapshot_temporary_catalog(self):
        if self.db['sourceSha256']['latest.json'] != '5c947ac64d1de8859bea1b3bf044609d74b6e8429d53f8cb1aa30a72a46dce84':
            self.skipTest('Different Game Master snapshot')
        self.assertEqual(len(self.variants), 61)
        self.assertEqual(len(self.temp['instances']), 129)
        self.assertEqual(len(self.report['temporaryNonCombatOverrides']), 7)
        self.assertEqual(self.report['temporaryEvolutionConflicts'], [])
        self.assertEqual(self.report['temporaryEvolutionWithoutCombatOverride'], [])
        self.assertEqual(len(self.report['temporaryEvolutionInconsistentTemplates']), 1)
        self.assertEqual(self.report['temporaryEvolutionUnlinkedSpecialMoveTemplates'], [])
        self.assertEqual(sum(len(v['specialMoveIds']) for v in self.variants.values()), 13)


if __name__ == '__main__':
    unittest.main()
