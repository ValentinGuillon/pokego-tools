"""Normalize move mechanics and provide a reference charging calculator.

This is not a battle simulator. Raw fields are retained by the extractor.
"""
from __future__ import annotations

import math
import re

# Explicitly reviewed defaults for the current source format, not a blanket
# rule that every absent numeric field is zero.
ZERO_POWER_MOVES = {'move:231': ['SPLASH_FAST'], 'move:287': ['YAWN_FAST']}
EFFECT_FIELDS = {
    'attackerAttackStatStageChange': ('self', 'attack'),
    'attackerDefenseStatStageChange': ('self', 'defense'),
    'targetAttackStatStageChange': ('opponent', 'attack'),
    'targetDefenseStatStageChange': ('opponent', 'defense'),
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def number(value):
    return type(value) in (int, float) and math.isfinite(value)


def combat_settings(raw):
    seconds = raw['turnDurationSeconds']
    cap = raw['maxEnergy']
    require(number(seconds) and seconds > 0 and float(seconds * 1000).is_integer(), 'Invalid PvP turn duration')
    require(type(cap) is int and cap > 0, 'Invalid PvP energy cap')
    result = {'turnDurationMs': int(seconds * 1000), 'maxEnergy': cap,
              'shadowAttackMultiplier': raw['shadowPokemonAttackBonusMultiplier'],
              'shadowDefenseMultiplier': raw['shadowPokemonDefenseBonusMultiplier'],
              'sameTypeAttackBonusMultiplier': raw['sameTypeAttackBonusMultiplier']}
    for key in ('shadowAttackMultiplier', 'shadowDefenseMultiplier', 'sameTypeAttackBonusMultiplier'):
        require(number(result[key]) and result[key] > 0, f'Invalid combat setting: {key}')
    return result


def normalize_effects(raw):
    require(isinstance(raw, dict), 'Invalid move effects')
    if not raw:
        return {'probability': None, 'changes': []}
    unknown = set(raw) - set(EFFECT_FIELDS) - {'buffActivationChance'}
    require(not unknown, f'Unrecognized PvP effect fields: {sorted(unknown)}')
    chance = raw.get('buffActivationChance')
    require(number(chance) and 0 <= chance <= 1, 'Invalid PvP effect probability')
    changes = []
    for key, (target, stat) in EFFECT_FIELDS.items():
        if key in raw:
            stages = raw[key]
            require(type(stages) is int, f'Invalid stat stage change: {key}')
            if stages:
                changes.append({'target': target, 'stat': stat, 'stages': stages})
    return {'probability': chance, 'changes': changes}


def move_category(move):
    """Classify explicit source kinds; this does not assert release status."""
    if move['reviewCategory'] == 'effect-only':
        return 'effect-only'
    templates = list(move['templates'].values())
    if move['reviewCategory'] == 'special-template':
        if all('VM_MOVE_TEMP_EVOLUTION_' in t for t in templates):
            return 'temporary-evolution'
        if all(t.startswith('VN_BM_') for t in templates):
            return 'special-battle'
        return 'unreviewed-special'
    if move['id'] == 'move:242' and move['sourceIds'] == ['TRANSFORM_FAST']:
        return 'transform'
    return 'standard'


def normalize_mode(move, mode, settings):
    raw = move[mode]
    if raw is None:
        return None
    category = move_category(move)
    energy = raw['energyDelta']
    power = raw['power']
    require(energy is None or type(energy) is int, f'Invalid energy: {move["id"]} {mode}')
    require(power is None or (number(power) and power >= 0), f'Invalid power: {move["id"]} {mode}')
    # Source template name conveys the role, including zero-energy moves.
    template = move['templates'][mode]
    if category in ('standard', 'transform'):
        role = 'fast' if re.search(r'_FAST(?:_|$)', template) else 'charged'
        require(energy is None or energy == 0 or (energy > 0) == (role == 'fast'),
                f'Energy sign contradicts role: {move["id"]} {mode}')
    else:
        role = None
    if power is None and ZERO_POWER_MOVES.get(move['id']) == move['sourceIds'] and role == 'fast':
        power = 0
    if mode == 'pve' and move['id'] == 'move:133' and move['sourceIds'] == ['STRUGGLE'] and energy is None:
        energy = 0
    # Transformation changes the moveset; do not infer missing power/energy.
    duration_turns = None
    duration_ms = None
    if mode == 'pvp':
        if role == 'fast':
            offset = raw['durationTurnsRaw']
            require(offset is None or (type(offset) is int and offset >= 0), f'Invalid PvP duration: {move["id"]}')
            duration_turns = (offset if offset is not None else 0) + 1
            duration_ms = duration_turns * settings['turnDurationMs']
        effects = normalize_effects(raw['effects'])
    else:
        duration_ms = raw['durationMs']
        require(duration_ms is None or (type(duration_ms) is int and duration_ms > 0), f'Invalid PvE duration: {move["id"]}')
        effects = None
    status = category
    if category == 'standard':
        if power is None or energy is None or (role == 'fast' and duration_ms is None):
            status = 'incomplete-stats'
        elif mode == 'pve' and move['id'] in ('move:328', 'move:329'):
            # Unusual source values (9000/9001 power), no PvP records. Keep
            # them for research; do not assume conventional move mechanics.
            status = 'review-required'
        elif mode == 'pvp' and role == 'charged' and not (0 < -energy <= settings['maxEnergy']):
            status = 'review-required'
        else:
            status = 'ordinary'
    return {'mode': mode, 'role': role, 'power': power, 'energyDelta': energy,
            'energyGain': energy if role == 'fast' else None,
            'energyCost': -energy if role == 'charged' and energy is not None else None,
            'durationTurns': duration_turns, 'durationMs': duration_ms,
            'effects': effects, 'status': status}


def charge_once(gain, cost, fast_duration_ms, max_energy, starting_energy=0):
    """Return uninterrupted fast-move count/time and energy after spending.

    A zero-gain move is unchargeable unless sufficient energy is already held.
    No charged animation, opponent, damage, shields or switching is simulated.
    """
    require(all(type(x) is int for x in (gain, cost, fast_duration_ms, max_energy, starting_energy)), 'Expected integer charging parameters')
    require(gain >= 0 and fast_duration_ms > 0 and max_energy > 0 and 0 < cost <= max_energy and 0 <= starting_energy <= max_energy, 'Invalid charging parameters')
    needed = max(0, cost - starting_energy)
    if needed and gain == 0:
        return None
    count = (needed + gain - 1) // gain if needed else 0
    filled = min(max_energy, starting_energy + count * gain)
    return {'fastUses': count, 'chargingTimeMs': count * fast_duration_ms,
            'startingEnergy': starting_energy, 'energyBeforeCharge': filled,
            'remainingEnergy': filled - cost}


def charge_sequence(fast, charged, settings, repetitions=4, starting_energy=0):
    require(type(repetitions) is int and repetitions >= 0, 'Invalid repeat count')
    require(fast['mode'] == charged['mode'] == 'pvp', 'Expected PvP moves')
    require(fast['role'] == 'fast' and charged['role'] == 'charged', 'Wrong move roles')
    # Transform or incomplete moves must not yield misleading charging estimates.
    if fast['status'] != 'ordinary' or charged['status'] != 'ordinary':
        return None
    result = []
    for _ in range(repetitions):
        step = charge_once(fast['energyGain'], charged['energyCost'], fast['durationMs'], settings['maxEnergy'], starting_energy)
        if step is None:
            return None
        result.append(step)
        starting_energy = step['remainingEnergy']
    return result


def name_giver_charge_seconds(fast, charged, settings):
    """Initial (zero-energy) charge time rounded up for the nickname only."""
    sequence = charge_sequence(fast, charged, settings, repetitions=1, starting_energy=0)
    if sequence is None:
        return None
    return (sequence[0]['chargingTimeMs'] + 999) // 1000
