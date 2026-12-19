import os
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from extract import build, load_sources
from mechanics import charge_once, charge_sequence, combat_settings, normalize_mode, normalize_effects

SETTINGS = {'turnDurationMs': 500, 'maxEnergy': 100}


def fixture(key='move:368', raw_id='ROLLOUT_FAST', turns=2, power=7, energy=13, effects=None):
    return {'id': key, 'sourceIds': [raw_id], 'reviewCategory': 'standard-template',
            'templates': {'pvp': 'COMBAT_V0001_MOVE_' + raw_id},
            'pvp': {'power': power, 'energyDelta': energy, 'durationTurnsRaw': turns,
                    'effects': effects or {}, 'type': 'NORMAL'}}


class MechanicsTests(unittest.TestCase):
    def test_duration_offset_and_missing(self):
        for raw, actual in [(None, 1), (0, 1), (1, 2), (2, 3), (3, 4), (4, 5)]:
            with self.subTest(raw=raw):
                move = normalize_mode(fixture(turns=raw), 'pvp', SETTINGS)
                self.assertEqual((move['durationTurns'], move['durationMs']), (actual, actual * 500))

    def test_charged_move_has_no_fast_duration(self):
        m = normalize_mode(fixture(raw_id='EARTHQUAKE', energy=-65, turns=None), 'pvp', SETTINGS)
        self.assertEqual(m['role'], 'charged')
        self.assertEqual(m['energyCost'], 65)
        self.assertIsNone(m['durationTurns'])
        self.assertIsNone(m['durationMs'])

    def test_variant_role(self):
        m = normalize_mode(fixture(raw_id='WATER_GUN_FAST_BLASTOISE'), 'pvp', SETTINGS)
        self.assertEqual(m['role'], 'fast')

    def test_negative_duration_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Invalid PvP duration'):
            normalize_mode(fixture(turns=-1), 'pvp', SETTINGS)

    def test_inconsistent_role_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Energy sign'):
            normalize_mode(fixture(energy=-5), 'pvp', SETTINGS)

    def test_missing_power_policy(self):
        self.assertEqual(normalize_mode(fixture('move:231', 'SPLASH_FAST', power=None), 'pvp', SETTINGS)['power'], 0)
        self.assertEqual(normalize_mode(fixture(power=None), 'pvp', SETTINGS)['status'], 'incomplete-stats')
        self.assertIsNone(normalize_mode(fixture('move:231', 'OTHER_FAST', power=None), 'pvp', SETTINGS)['power'])

    def test_effect_targets_and_probability(self):
        raw = {'buffActivationChance': 0.3, 'targetDefenseStatStageChange': -1, 'attackerAttackStatStageChange': 2}
        self.assertEqual(normalize_effects(raw), {'probability': 0.3, 'changes': [
            {'target': 'self', 'stat': 'attack', 'stages': 2},
            {'target': 'opponent', 'stat': 'defense', 'stages': -1}]})

    def test_unknown_effect_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Unrecognized PvP effect'):
            normalize_effects({'buffActivationChance': 1, 'newEffect': 1})
        with self.assertRaisesRegex(ValueError, 'Invalid PvP effect probability'):
            normalize_effects({'buffActivationChance': 2})

    def test_carry_over_sequence(self):
        fast = normalize_mode(fixture(turns=1, energy=8), 'pvp', SETTINGS)
        charged = normalize_mode(fixture(raw_id='TEST_CHARGED', turns=None, energy=-35), 'pvp', SETTINGS)
        result = charge_sequence(fast, charged, SETTINGS)
        self.assertEqual([x['fastUses'] for x in result], [5, 4, 5, 4])
        self.assertEqual([x['remainingEnergy'] for x in result], [5, 2, 7, 4])
        self.assertEqual([x['chargingTimeMs'] for x in result], [5000, 4000, 5000, 4000])

    def test_energy_cap(self):
        self.assertEqual(charge_once(13, 100, 1500, 100, 95), {
            'fastUses': 1, 'chargingTimeMs': 1500, 'startingEnergy': 95,
            'energyBeforeCharge': 100, 'remainingEnergy': 0})

    def test_already_charged(self):
        self.assertEqual(charge_once(0, 35, 500, 100, 70)['fastUses'], 0)
        self.assertEqual(charge_once(0, 35, 500, 100, 70)['remainingEnergy'], 35)

    def test_zero_gain(self):
        self.assertIsNone(charge_once(0, 35, 500, 100))

    def test_invalid_charging_inputs(self):
        for parameters in [(8, 101, 1000, 100), (8, 0, 1000, 100), (-1, 35, 1000, 100), (8, 35, 0, 100), (8, 35, 1000, 100, 101)]:
            with self.subTest(parameters=parameters), self.assertRaises(ValueError):
                charge_once(*parameters)

    def test_transform_excluded_from_charging(self):
        fast = normalize_mode(fixture('move:242', 'TRANSFORM_FAST', power=None, energy=None), 'pvp', SETTINGS)
        charged = normalize_mode(fixture(raw_id='EARTHQUAKE', energy=-65), 'pvp', SETTINGS)
        self.assertEqual(fast['status'], 'transform')
        self.assertIsNone(charge_sequence(fast, charged, SETTINGS))


@unittest.skipUnless(os.environ.get('POKEGO_SOURCES'), 'Set POKEGO_SOURCES to test against real sources')
class MechanicsIntegrationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.db, cls.report = build(load_sources(Path(os.environ['POKEGO_SOURCES'])))
        cls.moves = {m['id']: m for m in cls.db['moves']}
        cls.settings = cls.db['combatSettings']

    def test_all_normalized_fast_durations(self):
        for m in self.moves.values():
            pvp = m['normalized']['pvp']
            if pvp and pvp['role'] == 'fast':
                self.assertEqual(pvp['durationTurns'], (m['pvp']['durationTurnsRaw'] or 0) + 1)
                self.assertEqual(pvp['durationMs'], pvp['durationTurns'] * self.settings['turnDurationMs'])

    def test_all_ordinary_pvp_pairs(self):
        fast, charged = [], []
        for m in self.moves.values():
            n = m['normalized']['pvp']
            if n and n['status'] == 'ordinary':
                (fast if n['role'] == 'fast' else charged).append(n)
        for f in fast:
            for c in charged:
                sequence = charge_sequence(f, c, self.settings)
                if f['energyGain'] == 0:
                    self.assertIsNone(sequence)
                    continue
                for step in sequence:
                    self.assertGreaterEqual(step['energyBeforeCharge'], c['energyCost'])
                    self.assertLessEqual(step['energyBeforeCharge'], self.settings['maxEnergy'])
                    self.assertGreaterEqual(step['remainingEnergy'], 0)
                    if step['fastUses']:
                        self.assertLess(step['startingEnergy'] + (step['fastUses'] - 1) * f['energyGain'], c['energyCost'])

    def test_special_records_not_ordinary(self):
        for m in self.moves.values():
            if m['category'] != 'standard':
                for n in m['normalized'].values():
                    if n:
                        self.assertNotEqual(n['status'], 'ordinary')

    def test_reviewed_snapshot_examples(self):
        # Check the specific downloaded source only; don't freeze future balance changes.
        if self.db['sourceSha256']['latest.json'] != '5c947ac64d1de8859bea1b3bf044609d74b6e8429d53f8cb1aa30a72a46dce84':
            self.skipTest('Different Game Master snapshot')
        self.assertEqual(self.settings['turnDurationMs'], 500)
        self.assertEqual(self.settings['maxEnergy'], 100)
        self.assertEqual(self.settings['shadowAttackMultiplier'], 1.2)
        self.assertAlmostEqual(self.settings['shadowDefenseMultiplier'], 1 / 1.2, places=6)
        f = self.moves['move:368']['normalized']['pvp']
        c = self.moves['move:31']['normalized']['pvp']
        self.assertEqual((f['power'], f['energyGain'], f['durationMs']), (7, 13, 1500))
        self.assertEqual((c['power'], c['energyCost']), (120, 65))
        self.assertEqual(charge_sequence(f, c, self.settings)[0]['chargingTimeMs'], 7500)
        self.assertEqual(self.moves['move:133']['normalized']['pve']['energyCost'], 0)
        self.assertEqual(self.moves['move:133']['normalized']['pvp']['energyCost'], 100)
        self.assertEqual(self.moves['move:319']['normalized']['pvp']['effects'], {
            'probability': 1.0, 'changes': [{'target': 'self', 'stat': 'attack', 'stages': 1}]})


if __name__ == '__main__':
    unittest.main()
