"""Project review data into a versioned, deterministic Android catalog preview.

This is a data contract, not a publication or availability decision. Source
metadata is intentionally separate from content so source-only changes do not
invalidate the app database. Review data remains available independently.
"""
from __future__ import annotations

import hashlib
import json
from collections import Counter
from catalog import pokemon_display_name

SCHEMA_VERSION = 1
TYPES = set('NORMAL FIGHTING FLYING POISON GROUND ROCK BUG GHOST STEEL FIRE WATER GRASS ELECTRIC PSYCHIC ICE DRAGON DARK FAIRY'.split())
MOVE_ROLES = {'fast': 'fast', 'charged': 'charged', 'eliteFast': 'fast',
              'eliteCharged': 'charged', 'nonTmCharged': 'charged'}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def pick(value, keys):
    return {key: value[key] for key in keys}


def canonical_bytes(value):
    return (json.dumps(value, ensure_ascii=False, sort_keys=True,
                       separators=(',', ':'), allow_nan=False) + '\n').encode('utf-8')


def digest(value):
    return hashlib.sha256(canonical_bytes(value)).hexdigest()


def index(rows, key):
    result = {}
    for row in rows:
        k = row[key]
        require(k not in result, f'Duplicate app identity: {k}')
        result[k] = row
    return result


def move_mode(move, mode):
    normalized = move['normalized'][mode]
    if normalized is None:
        return None
    result = dict(normalized)
    result['type'] = move[mode]['type']
    if mode == 'pve':
        result.update(pick(move[mode], ('damageWindowStartMs', 'damageWindowEndMs', 'isLocked')))
    return result


def is_selectable(move, mode):
    value = move[mode]
    return bool(move['nameFr'] and value and value['status'] == 'ordinary')


def build_app_database(review):
    require(review['schemaVersion'] == 0, 'Expected schema 0 review database')
    # Ordinary catalog moves, including named nonstandard-stat cases and
    # Transform, remain in the library data. Special battle/effect-only/Mega
    # move templates stay in the review output. No ordinary move-pool reference
    # may disappear: the validator rejects such a future classification change.
    moves = [dict(pick(m, ('id', 'nameFr', 'category')),
                  pvp=move_mode(m, 'pvp'), pve=move_mode(m, 'pve'))
             for m in review['moves'] if m['category'] in ('standard', 'transform')]
    forms = [dict(pick(f, ('id', 'pokedexNumber', 'formId', 'familyId', 'isCostume')),
                  formReview=pick(f['formReview'], ('category', 'labelFr')))
             for f in review['pokemon']]
    # Every form references one shared combat profile via formLinks. The raw
    # review report contains per-form stats and audit evidence, not the app.
    temporary = review['temporaryEvolutionCatalog']
    temporary_catalog = {
        'variants': [pick(v, ('id', 'speciesId', 'pokedexNumber', 'kind', 'nameFr',
                              'instanceIds', 'parentFormIds', 'baseStats', 'types', 'availability'))
                     for v in temporary['variants']],
        'instances': [pick(i, ('id', 'parentFormId', 'kind', 'baseStats', 'types'))
                      for i in temporary['instances']],
        'byParentFormId': temporary['byParentFormId'],
        'byPokedexNumber': temporary['byPokedexNumber'],
    }
    database = {'schemaVersion': SCHEMA_VERSION, 'combatSettings': review['combatSettings'],
                'typeChart': review['typeChart'], 'pokemonForms': forms,
                'pokemonCatalog': review['pokemonCatalog'], 'moves': moves,
                'temporaryEvolutionCatalog': temporary_catalog}
    validate_app_database(database)
    return database


def validate_app_database(db):
    """Reject broken app relationships before packaging the candidate."""
    require(db['schemaVersion'] == SCHEMA_VERSION, 'Unsupported app schema')
    require(set(db['typeChart']) == TYPES, 'Invalid type chart attackers')
    for values in db['typeChart'].values():
        require(set(values) == TYPES and all(type(v) in (int, float) and v > 0 for v in values.values()), 'Invalid type chart defenders')
    def stats(record):
        require(len(record['types']) in (1, 2) and len(set(record['types'])) == len(record['types']) and set(record['types']) <= TYPES, 'Invalid Pokemon types')
        require(set(record['baseStats']) == {'attack', 'defense', 'stamina'} and all(type(v) is int and v > 0 for v in record['baseStats'].values()), 'Invalid Pokemon stats')

    catalog = db['pokemonCatalog']
    species = index(catalog['species'], 'pokedexNumber')
    profiles = index(catalog['profiles'], 'id')
    forms = index(db['pokemonForms'], 'id')
    moves = index(db['moves'], 'id')
    links = catalog['formLinks']
    families = catalog['families']
    require(bool(species) and bool(moves), 'Empty app catalog')
    require(set(forms) == set(links), 'Form links do not cover forms')
    require(Counter(f for s in species.values() for f in s['formIds']) == Counter(forms.keys()), 'Invalid species/form membership')
    require(Counter(p for s in species.values() for p in s['profileIds']) == Counter(profiles.keys()), 'Invalid species/profile membership')
    require(Counter(f for p in profiles.values() for f in p['memberFormIds']) == Counter(forms.keys()), 'Invalid profile/form membership')
    for n, s in species.items():
        require(type(n) is int and n > 0 and (s['nameFr'] is None or isinstance(s['nameFr'], str) and bool(s['nameFr'].strip())), 'Invalid species name or number')
        require('nameEn' not in s or (not s['nameFr'] and isinstance(s['nameEn'], str) and bool(s['nameEn'].strip())), 'Invalid English fallback name')
        require(all(forms[f]['pokedexNumber'] == n for f in s['formIds']), 'Form species mismatch')
        require(all(profiles[p]['pokedexNumber'] == n for p in s['profileIds']), 'Profile species mismatch')
        require(all(n in families.get(f, []) for f in s['familyIds']), 'Missing family membership')
        require(set(s['familyIds']) == {forms[f]['familyId'] for f in s['formIds'] if forms[f]['familyId']}, 'Invalid species family set')
    for family, members in families.items():
        require(len(members) == len(set(members)) and all(n in species and family in species[n]['familyIds'] for n in members), 'Invalid family members')
    for f, link in links.items():
        require(link['profileId'] in profiles and f in profiles[link['profileId']]['memberFormIds'], 'Invalid form profile link')
        for target in link['evolvesTo']:
            require(target in links and f in links[target]['evolvesFrom'], 'Broken forward evolution link')
        for previous in link['evolvesFrom']:
            require(previous in links and f in links[previous]['evolvesTo'], 'Broken reverse evolution link')
    for p in profiles.values():
        stats(p)
        require(p['representativeFormId'] in p['memberFormIds'], 'Missing profile representative')
        require(all(forms[f]['pokedexNumber'] == p['pokedexNumber'] and links[f]['profileId'] == p['id'] for f in p['memberFormIds']), 'Invalid profile members')
        require(set(p['moves']) == set(MOVE_ROLES), 'Invalid move groups')
        for role, refs in [(MOVE_ROLES[k], refs) for k, refs in p['moves'].items()] + [('charged', p['shadowMoves']), ('charged', p['purifiedMoves'])]:
            for ref in refs:
                require(ref in moves, f'Unresolved app move reference: {ref}')
                require(all(moves[ref][mode] is None or moves[ref][mode]['role'] == role for mode in ('pvp', 'pve')), f'App move role mismatch: {ref}')
    for move in moves.values():
        require(move['category'] in ('standard', 'transform'), 'Unexpected app move category')
        require(move['nameFr'] is None or isinstance(move['nameFr'], str) and bool(move['nameFr'].strip()), 'Invalid move name')
        for mode in ('pvp', 'pve'):
            m = move[mode]
            if m is None:
                continue
            require(m['mode'] == mode and m['type'] in TYPES, 'Invalid move mode/type')
            if m['status'] == 'ordinary':
                require(m['role'] in ('fast', 'charged') and type(m['power']) in (int, float) and m['power'] >= 0, 'Invalid ordinary move')
                if m['role'] == 'fast':
                    require(type(m['energyGain']) is int and m['energyGain'] >= 0 and type(m['durationMs']) is int and m['durationMs'] > 0, 'Invalid fast move')
                else:
                    require(type(m['energyCost']) is int and m['energyCost'] >= 0, 'Invalid charged move')
                    if mode == 'pvp':
                        require(0 < m['energyCost'] <= db['combatSettings']['maxEnergy'], 'Invalid PvP charged move cost')
    temporary = db['temporaryEvolutionCatalog']
    variants = index(temporary['variants'], 'id')
    instances = index(temporary['instances'], 'id')
    require(Counter(i for v in variants.values() for i in v['instanceIds']) == Counter(instances.keys()), 'Invalid temporary variant membership')
    require(Counter(i for ids in temporary['byParentFormId'].values() for i in ids) == Counter(instances.keys()), 'Invalid temporary parent index')
    require(Counter(v for ids in temporary['byPokedexNumber'].values() for v in ids) == Counter(variants.keys()), 'Invalid temporary species index')
    for parent, ids in temporary['byParentFormId'].items():
        require(parent in forms and all(instances[i]['parentFormId'] == parent for i in ids), 'Invalid temporary parent')
    for n, ids in temporary['byPokedexNumber'].items():
        require(int(n) in species and all(variants[v]['pokedexNumber'] == int(n) for v in ids), 'Invalid temporary species')
    for i in instances.values():
        stats(i)
    for v in variants.values():
        require(v['availability'] == 'unknown', 'Unsupported temporary availability')
        members = [instances[i] for i in v['instanceIds']]
        require(bool(members) and set(v['parentFormIds']) == {i['parentFormId'] for i in members}, 'Invalid temporary variant parents')
        require(all(forms[i['parentFormId']]['pokedexNumber'] == v['pokedexNumber'] and i['kind'] == v['kind'] for i in members), 'Temporary variant identity mismatch')
        if v['baseStats'] is not None:
            stats(v)
            require(all(i['baseStats'] == v['baseStats'] and i['types'] == v['types'] for i in members), 'Conflicting temporary aggregate')
        else:
            require(v['types'] is None, 'Incomplete temporary aggregate')
    return True


def build_manifest(review, database):
    """Local preview manifest; publication date will be assigned only on release."""
    content = canonical_bytes(database)
    return {'schemaVersion': SCHEMA_VERSION, 'status': 'preview-only',
            'databaseFile': 'app-database.json', 'contentSha256': hashlib.sha256(content).hexdigest(),
            'sizeBytes': len(content), 'gameMasterTimestampMs': review['gameMasterTimestampMs'],
            'sourceSha256': review['sourceSha256'],
            'counts': {'species': len(database['pokemonCatalog']['species']),
                       'forms': len(database['pokemonForms']),
                       'combatProfiles': len(database['pokemonCatalog']['profiles']),
                       'moves': len(database['moves']),
                       'temporaryVariants': len(database['temporaryEvolutionCatalog']['variants'])},
            'unnamedSpecies': [s['pokedexNumber'] for s in database['pokemonCatalog']['species'] if not s['nameFr']],
            'unnamedMoves': [m['id'] for m in database['moves'] if not m['nameFr']]}
