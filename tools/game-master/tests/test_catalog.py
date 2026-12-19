import os
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from catalog import build_catalog, combat_signature, fold_search, search_species
from extract import build, load_sources
from translations import load_fallbacks, review_form
from mechanics import name_giver_charge_seconds


def form(id_, number=1, species='TEST', form_id=None, name='Essai', family='FAMILY_TEST',
         attack=100, evolves=(), category='base', label=None):
    return {'id': id_, 'pokedexNumber': number, 'speciesId': species, 'formId': form_id,
            'nameFr': name, 'familyId': family, 'types': ['NORMAL'],
            'baseStats': {'attack': attack, 'defense': 100, 'stamina': 100},
            'moves': {'fast': ['move:1'], 'charged': ['move:2']},
            'shadowMoves': [], 'purifiedMoves': [], 'evolutions': list(evolves),
            'formReview': {'category': category, 'labelFr': label}}


class CatalogUnitTests(unittest.TestCase):
    def test_group_only_identical_combat(self):
        base = form('base')
        normal = form('normal', form_id='TEST_NORMAL', category='normal')
        variant = form('variant', form_id='TEST_OTHER', attack=101)
        c, unresolved = build_catalog([base, normal, variant])
        self.assertEqual(len(c['profiles']), 2)
        self.assertEqual(c['formLinks']['base']['profileId'], c['formLinks']['normal']['profileId'])
        self.assertNotEqual(c['formLinks']['base']['profileId'], c['formLinks']['variant']['profileId'])
        self.assertEqual(unresolved, [])

    def test_same_combat_different_evolution_preserved(self):
        target = form('target', number=2, species='OTHER', name='Autre')
        base = form('base', evolves=[{'speciesId': 'OTHER', 'formId': None}])
        normal = form('normal', form_id='TEST_NORMAL', category='normal')
        c, _ = build_catalog([base, normal, target])
        self.assertEqual(c['formLinks']['base']['profileId'], c['formLinks']['normal']['profileId'])
        self.assertEqual(c['formLinks']['base']['evolvesTo'], ['target'])
        self.assertEqual(c['formLinks']['normal']['evolvesTo'], [])
        self.assertEqual(c['formLinks']['target']['evolvesFrom'], ['base'])

    def test_species_never_grouped_across_dex(self):
        c, _ = build_catalog([form('first'), form('second', number=2, species='OTHER', name='Autre')])
        self.assertEqual(len(c['profiles']), 2)

    def test_duplicate_identity_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Ambiguous species/form'):
            build_catalog([form('first'), form('second')])

    def test_missing_evolution_reported(self):
        c, unresolved = build_catalog([form('base', evolves=[{'speciesId': 'MISSING', 'formId': None}])])
        self.assertEqual(c['formLinks']['base']['evolvesTo'], [])
        self.assertEqual(unresolved, [{'fromId': 'base', 'speciesId': 'MISSING', 'formId': None}])

    def test_search_fold(self):
        self.assertEqual(fold_search(' ÉVOLI  '), 'evoli')
        self.assertEqual(fold_search('Cœur d’Alola'), "coeur d'alola")

    def test_search_french_and_number(self):
        forms = [form('base', name='Évoli'), form('evo', 2, 'OTHER', name='Aquali'),
                 form('irrelevant', 3, 'THIRD', name='Pikachu', family='FAMILY_OTHER')]
        catalog, _ = build_catalog(forms)
        for query in ('evoli', 'ÉVOLI', '1'):
            result = search_species(catalog, forms, query)
            self.assertEqual([(x['pokedexNumber'], x['match']) for x in result], [(1, 'direct'), (2, 'family')])
        self.assertEqual(search_species(catalog, forms, 'TEST'), [])
        self.assertEqual(search_species(catalog, forms, '#0001'), [])
        self.assertEqual(search_species(catalog, forms, '9' * 5000), [])

    def test_reviewed_go_label_not_reused_for_changed_source(self):
        fallbacks, _ = load_fallbacks()
        entry = {'formId': 'ROTOM_FAN', 'speciesId': 'ROTOM', 'isCostume': None,
                 'formLabelCandidateFr': 'Motisma Hélice'}
        self.assertEqual(review_form(entry, fallbacks)['labelFr'], 'Motisma Hélice')
        entry['formLabelCandidateFr'] = 'Unreviewed English placeholder'
        self.assertIsNone(review_form(entry, fallbacks)['labelFr'])

    def test_charge_ceiling(self):
        settings = {'maxEnergy': 100}
        fast = {'mode': 'pvp', 'role': 'fast', 'status': 'ordinary', 'energyGain': 13, 'durationMs': 1500}
        charged = {'mode': 'pvp', 'role': 'charged', 'status': 'ordinary', 'energyCost': 65}
        self.assertEqual(name_giver_charge_seconds(fast, charged, settings), 8)
        fast['durationMs'] = 1000
        self.assertEqual(name_giver_charge_seconds(fast, charged, settings), 5)
        fast['energyGain'] = 0
        self.assertIsNone(name_giver_charge_seconds(fast, charged, settings))


@unittest.skipUnless(os.environ.get('POKEGO_SOURCES'), 'Set POKEGO_SOURCES to test against real sources')
class CatalogIntegrationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.database, cls.report = build(load_sources(Path(os.environ['POKEGO_SOURCES'])))
        cls.forms = cls.database['pokemon']
        cls.catalog = cls.database['pokemonCatalog']
        cls.by_id = {p['id']: p for p in cls.forms}

    def test_all_forms_accounted_for(self):
        members = [id_ for p in self.catalog['profiles'] for id_ in p['memberFormIds']]
        self.assertEqual(sorted(members), sorted(self.by_id))
        for p in self.catalog['profiles']:
            representative = self.by_id[p['representativeFormId']]
            for id_ in p['memberFormIds']:
                self.assertEqual(combat_signature(self.by_id[id_]), combat_signature(representative))
                self.assertEqual(self.by_id[id_]['pokedexNumber'], p['pokedexNumber'])
                self.assertEqual(self.catalog['formLinks'][id_]['profileId'], p['id'])

    def test_bidirectional_evolution_links(self):
        links = self.catalog['formLinks']
        for origin, entry in links.items():
            for target in entry['evolvesTo']:
                self.assertIn(origin, links[target]['evolvesFrom'])
            for previous in entry['evolvesFrom']:
                self.assertIn(origin, links[previous]['evolvesTo'])

    def test_evoli_family(self):
        for query in ('Evoli', 'ÉVOLI', '133'):
            hits = search_species(self.catalog, self.forms, query)
            self.assertEqual(hits[0]['pokedexNumber'], 133)
            self.assertEqual({p['pokedexNumber'] for p in hits}, {133, 134, 135, 136, 196, 197, 470, 471, 700})

    def test_pikachu_and_alola(self):
        hits = search_species(self.catalog, self.forms, '25')
        self.assertEqual([x['pokedexNumber'] for x in hits], [25, 26, 172])
        for query in ('raichu forme d\'alola', 'Raichu Alola'):
            hits = search_species(self.catalog, self.forms, query)
            self.assertIn('V0026_POKEMON_RAICHU_ALOLA', hits[0]['matchingFormIds'])

    def test_nidoran_identity(self):
        female = self.by_id['V0029_POKEMON_NIDORAN_NORMAL']
        male = self.by_id['V0032_POKEMON_NIDORAN_NORMAL']
        self.assertEqual(female['formReview']['category'], 'normal')
        self.assertEqual(male['formReview']['category'], 'normal')
        self.assertNotEqual(self.catalog['formLinks'][female['id']]['profileId'], self.catalog['formLinks'][male['id']]['profileId'])
        self.assertEqual({x['pokedexNumber'] for x in search_species(self.catalog, self.forms, '29')}, {29, 30, 31})

    def test_distinct_costume_profiles(self):
        for id_ in self.report['costumeRecordsWithDistinctCombatProfile']:
            self.assertTrue(self.by_id[id_]['isCostume'])
            profile_id = self.catalog['formLinks'][id_]['profileId']
            for f in self.forms:
                if f['pokedexNumber'] == self.by_id[id_]['pokedexNumber'] and f['formReview']['category'] in ('base', 'normal'):
                    self.assertNotEqual(profile_id, self.catalog['formLinks'][f['id']]['profileId'])

    def test_conflicting_base_normal_profiles(self):
        for pair in self.report['baseNormalCombatConflicts']:
            self.assertNotEqual(self.catalog['formLinks'][pair['baseId']]['profileId'], self.catalog['formLinks'][pair['normalId']]['profileId'])

    def test_snapshot_catalog(self):
        if self.database['sourceSha256']['latest.json'] != '5c947ac64d1de8859bea1b3bf044609d74b6e8429d53f8cb1aa30a72a46dce84':
            self.skipTest('Different Game Master snapshot')
        self.assertEqual(len(self.catalog['species']), 1024)
        self.assertEqual(len(self.catalog['profiles']), 1196)
        self.assertEqual(len(self.catalog['families']), 541)
        self.assertEqual(len(self.report['catalogUnresolvedEvolutions']), 0)
        self.assertEqual(len(self.report['costumeRecordsWithDistinctCombatProfile']), 36)


if __name__ == '__main__':
    unittest.main()
