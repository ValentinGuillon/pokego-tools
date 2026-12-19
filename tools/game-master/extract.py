#!/usr/bin/env python3
"""Build a review-only candidate database from a local Game Master source bundle."""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import zipfile
from collections import Counter
from pathlib import Path

from translations import load_fallbacks, resolve_name, review_form, FALLBACK_FILE, resolve_english_name
from mechanics import combat_settings, normalize_mode, move_category
from catalog import build_catalog
from temporary import build_temporary_catalog
from app_database import build_app_database, build_manifest, canonical_bytes

FILES = ('latest.json', 'timestamp.txt', 'french-apk.txt', 'french-remote.txt')
OPTIONAL_FILES = ('english-apk.txt', 'english-remote.txt')
TYPES = 'NORMAL FIGHTING FLYING POISON GROUND ROCK BUG GHOST STEEL FIRE WATER GRASS ELECTRIC PSYCHIC ICE DRAGON DARK FAIRY'.split()
MOVE_PATTERN = re.compile(r'^(?:COMBAT_)?V(\d+)_MOVE_')
POKEMON_PATTERN = re.compile(r'^V(\d+)_POKEMON_')
MOVE_FIELDS = {'fast': 'quickMoves', 'charged': 'cinematicMoves', 'eliteFast': 'eliteQuickMove',
               'eliteCharged': 'eliteCinematicMove', 'nonTmCharged': 'nonTmCinematicMoves'}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def parse_localization(raw):
    # The resource block can contain several lines of text.
    result = {}
    for match in re.finditer(r'^RESOURCE ID: ([^\r\n]+)\r?\nTEXT: (.*?)(?=^RESOURCE ID: |\Z)',
                             raw.decode('utf-8-sig'), re.M | re.S):
        key, value = match.groups()
        require(key not in result, f'Duplicate localization key: {key}')
        result[key] = value.strip()
    require(bool(result), 'No localization records parsed')
    return result


def load_sources(path):
    if path.is_dir():
        return {name: (path / name).read_bytes() for name in (*FILES, *OPTIONAL_FILES)
                if name in FILES or (path / name).is_file()}
    with zipfile.ZipFile(path) as archive:
        return {name: archive.read(name) for name in (*FILES, *OPTIONAL_FILES)
                if name in FILES or name in archive.namelist()}


def short_type(value):
    if value is None:
        return None
    require(isinstance(value, str) and value.startswith('POKEMON_TYPE_'), f'Invalid type: {value}')
    value = value.removeprefix('POKEMON_TYPE_')
    require(value in TYPES, f'Unknown type: {value}')
    return value


def records(templates, key):
    return [(x['templateId'], x['data'][key]) for x in templates if key in x['data']]


def index_unique(items, label):
    result = {}
    for key, value in items:
        require(key not in result, f'Duplicate {label}: {key}')
        result[key] = value
    return result


def stat_block(value):
    fields = {'attack': 'baseAttack', 'defense': 'baseDefense', 'stamina': 'baseStamina'}
    result = {k: value[v] for k, v in fields.items()}
    require(all(type(n) is int and n > 0 for n in result.values()), f'Invalid stats: {result}')
    return result


def stable_move_key(template, raw_id):
    match = MOVE_PATTERN.match(template)
    return f'move:{int(match[1])}' if match else f'special:{raw_id}'


def move_stats(data, mode):
    # Preserve the source fields; mechanics.py derives reviewed values separately.
    if mode == 'pvp':
        return {'type': short_type(data.get('type')), 'power': data.get('power'),
                'energyDelta': data.get('energyDelta'),
                'durationTurnsRaw': data.get('durationTurns'), 'effects': data.get('buffs', {})}
    return {'type': short_type(data.get('pokemonType')), 'power': data.get('power'),
            'energyDelta': data.get('energyDelta'), 'durationMs': data.get('durationMs'),
            'damageWindowStartMs': data.get('damageWindowStartMs'),
            'damageWindowEndMs': data.get('damageWindowEndMs'),
            'isLocked': data.get('isLocked', False)}


def build(sources, fallback_path=FALLBACK_FILE):
    fallbacks, fallback_sha = load_fallbacks(fallback_path)
    templates = json.loads(sources['latest.json'])
    require(isinstance(templates, list) and bool(templates), 'Unexpected Game Master root')
    index_unique(((x['templateId'], x) for x in templates), 'template')
    apk = parse_localization(sources['french-apk.txt'])
    remote = parse_localization(sources['french-remote.txt'])
    local = apk | remote
    english_apk = parse_localization(sources['english-apk.txt']) if 'english-apk.txt' in sources else {}
    english_remote = parse_localization(sources['english-remote.txt']) if 'english-remote.txt' in sources else {}
    source_meta = {name: hashlib.sha256(sources[name]).hexdigest() for name in (*FILES, *OPTIONAL_FILES) if name in sources}
    source_meta['french-fallbacks.json'] = fallback_sha
    timestamp = int(sources['timestamp.txt'].strip())
    require(timestamp > 0, 'Invalid source timestamp')
    moves = {}
    aliases = {}
    for mode, field, id_field in [('pvp', 'combatMove', 'uniqueId'), ('pve', 'moveSettings', 'movementId')]:
        for template, data in records(templates, field):
            raw_id = str(data[id_field])
            key = stable_move_key(template, raw_id)
            require(raw_id not in aliases or aliases[raw_id] == key, f'Ambiguous move identifier: {raw_id}')
            aliases[raw_id] = key
            m = moves.setdefault(key, {'id': key, 'sourceIds': [], 'nameFr': None, 'nameKey': None, 'nameOrigin': None,
                                       'pvp': None, 'pve': None, 'templates': {}})
            require(m[mode] is None, f'Duplicate {mode} move: {key}')
            m['sourceIds'] = sorted(set(m['sourceIds']) | {raw_id})
            if key.startswith('move:'):
                m['nameKey'] = f'move_name_{int(key.split(":")[1]):04d}'
                number = key.split(':')[1]
                template_name = template.split('_MOVE_', 1)[1]
                name, origin = resolve_name(m['nameKey'], apk, remote, fallbacks['moves'].get(number), template_name, 'templateName')
                require(m['nameFr'] is None or m['nameFr'] == name, f'Conflicting move names: {key}')
                m['nameFr'], m['nameOrigin'] = name, origin
            m[mode] = move_stats(data, mode)
            m['templates'][mode] = template
    require(bool(moves), 'No moves extracted')

    form_metadata = {}
    for _, data in records(templates, 'formSettings'):
        for form in data.get('forms', []):
            if 'form' in form:
                key = (str(data['pokemon']), str(form['form']))
                require(key not in form_metadata, f'Duplicate form metadata: {key}')
                form_metadata[key] = form

    def resolve(values):
        result = []
        for value in values:
            raw_id = str(value)
            require(raw_id in aliases, f'Unresolved move reference: {raw_id}')
            result.append(aliases[raw_id])
        return sorted(set(result))

    pokemon = []
    for template, data in records(templates, 'pokemonSettings'):
        match = POKEMON_PATTERN.match(template)
        require(match is not None, f'Unrecognized Pokemon template: {template}')
        number = int(match[1])
        species = str(data['pokemonId'])
        form = data.get('form')
        form_key = f'form_{form.lower()}' if form else None
        meta = form_metadata.get((species, form), {})
        name_key = f'pokemon_name_{number:04d}'
        shadow = data.get('shadow', {})
        name, origin = resolve_name(name_key, apk, remote, fallbacks['species'].get(str(number)), species, 'speciesId')
        entry = {'id': template, 'speciesId': species, 'pokedexNumber': number,
                 'nameFr': name, 'nameKey': name_key, 'nameOrigin': origin,
                 'formId': form, 'formLabelCandidateFr': (local.get(form_key) or None) if form_key else None,
                 'formLabelKey': form_key, 'isCostume': meta.get('isCostume'),
                 'familyId': data.get('familyId'), 'types': [short_type(data[k]) for k in ('type', 'type2') if data.get(k)],
                 'baseStats': stat_block(data['stats']),
                 'moves': {k: resolve(data.get(v, [])) for k, v in MOVE_FIELDS.items()},
                 'shadowMoves': resolve([shadow['shadowChargeMove']]) if shadow.get('shadowChargeMove') else [],
                 'purifiedMoves': resolve([shadow['purifiedChargeMove']]) if shadow.get('purifiedChargeMove') else [],
                 'evolutions': sorted([{'speciesId': b['evolution'], 'formId': b.get('form')}
                                       for b in data.get('evolutionBranch', []) if b.get('evolution')],
                                      key=lambda b: (str(b['speciesId']), str(b['formId']))),
                 'temporaryEvolutionsRaw': data.get('tempEvoOverrides', [])}
        if not name:
            entry['nameEn'], entry['nameEnOrigin'] = resolve_english_name(name_key, english_apk, english_remote, species)
        require(len(entry['types']) in (1, 2) and len(set(entry['types'])) == len(entry['types']), f'Invalid types: {template}')
        entry['formReview'] = review_form(entry, fallbacks)
        pokemon.append(entry)
    require(bool(pokemon), 'No Pokemon extracted')
    pokemon.sort(key=lambda p: (p['pokedexNumber'], p['id']))
    move_list = sorted(moves.values(), key=lambda m: m['id'])
    # Keep effect-only records for auditing but exclude them from ordinary move selectors later.
    referenced = {ref for p in pokemon for group in [*p['moves'].values(), p['shadowMoves'], p['purifiedMoves']] for ref in group}
    for m in move_list:
        modes = [m[k] for k in ('pvp', 'pve') if m[k] is not None]
        effect_only = (m['id'] not in referenced and bool(modes) and
                       all(v['power'] is None and v['energyDelta'] is None for v in modes) and
                       bool(m['pvp'] and m['pvp']['effects']))
        # Unknown new effect records need explicit review, not automatic promotion.
        expected_effect = m['id'] in ('move:594', 'move:595') and any(
            t.endswith(('_GULP_MISSILE_GULPING', '_GULP_MISSILE_GORGING')) for t in m['templates'].values())
        m['reviewCategory'] = ('effect-only' if effect_only and expected_effect else
                               'special-template' if m['nameKey'] is None else 'standard-template')
    combat_rows = records(templates, 'combatSettings')
    require(len(combat_rows) == 1, 'Expected one combatSettings record')
    settings = combat_settings(combat_rows[0][1])
    for m in move_list:
        m['category'] = move_category(m)
        m['normalized'] = {mode: normalize_mode(m, mode, settings) for mode in ('pvp', 'pve')}
    # Confirm role compatibility without claiming each record is obtainable.
    move_role_groups = {'fast': 'fast', 'eliteFast': 'fast', 'charged': 'charged',
                        'eliteCharged': 'charged', 'nonTmCharged': 'charged'}
    nonordinary_refs = set()
    for p in pokemon:
        groups = [(move_role_groups[key], refs) for key, refs in p['moves'].items()]
        groups += [('charged', p['shadowMoves']), ('charged', p['purifiedMoves'])]
        for role, refs in groups:
            for ref in refs:
                normalized = moves[ref]['normalized']
                for mode, value in normalized.items():
                    if value is not None:
                        require(value['role'] == role, f'Move role mismatch: {p["id"]} {ref} {mode}')
                    if value is None or value['status'] != 'ordinary':
                        nonordinary_refs.add((ref, mode))
    type_chart = {}
    for _, row in records(templates, 'typeEffective'):
        attacker = short_type(row['attackType'])
        values = row['attackScalar']
        require(len(values) == len(TYPES) and all(isinstance(v, (int, float)) and v > 0 for v in values), f'Invalid type row: {attacker}')
        require(attacker not in type_chart, f'Duplicate type row: {attacker}')
        type_chart[attacker] = dict(zip(TYPES, values))
    require(set(type_chart) == set(TYPES), 'Incomplete type chart')
    require(type_chart['FIRE']['GRASS'] == 1.6 and type_chart['NORMAL']['GHOST'] == 0.390625 and type_chart['ELECTRIC']['GROUND'] == 0.390625, 'Type ordering sanity check failed')

    species_index = index_unique(((str(p['pokedexNumber']), p) for p in pokemon if p['formId'] is None), 'base species number')
    missing_species = [{'pokedexNumber': p['pokedexNumber'], 'speciesId': p['speciesId'], 'nameKey': p['nameKey'], 'nameEn': p['nameEn'], 'nameEnOrigin': p['nameEnOrigin']}
                       for p in species_index.values() if not p['nameFr']]
    missing_moves = [{'id': m['id'], 'sourceIds': m['sourceIds'], 'nameKey': m['nameKey']}
                     for m in move_list if m['nameKey'] and not m['nameFr']]
    normal_pairs = []
    base_by_species = {p['speciesId']: p for p in pokemon if p['formId'] is None}
    combat_fields = ('types', 'baseStats', 'moves', 'shadowMoves', 'purifiedMoves')
    other_fields = ('familyId', 'evolutions', 'temporaryEvolutionsRaw')
    for p in pokemon:
        if p['formReview']['category'] != 'normal' or p['speciesId'] not in base_by_species:
            continue
        base = base_by_species[p['speciesId']]
        combat_diff = [key for key in combat_fields if p[key] != base[key]]
        other_diff = [key for key in other_fields if p[key] != base[key]]
        normal_pairs.append({'baseId': base['id'], 'normalId': p['id'],
                             'combatDifferences': combat_diff, 'otherDifferences': other_diff})
    conflicts = [pair for pair in normal_pairs if pair['combatDifferences']]
    missing_ordinary = [m for m in missing_moves if moves[m['id']]['reviewCategory'] != 'effect-only']
    catalog, unresolved_evolutions = build_catalog(pokemon)
    temporary, temp_report = build_temporary_catalog(pokemon, records(templates, 'temporaryEvolutionSettings'),
                                                    move_list, apk, remote, short_type, stat_block)
    default_profiles = {catalog['formLinks'][p['id']]['profileId'] for p in pokemon if p['formReview']['category'] in ('base', 'normal')}
    distinct_costumes = [p['id'] for p in pokemon if p['isCostume'] is True and catalog['formLinks'][p['id']]['profileId'] not in default_profiles]
    report = {'status': 'review-only', 'templateCount': len(templates), 'pokemonRecords': len(pokemon),
              'baseSpeciesRecords': len(species_index), 'moveRecords': len(move_list),
              'pvpRecords': sum(m['pvp'] is not None for m in move_list),
              'pveRecords': sum(m['pve'] is not None for m in move_list),
              'standardMoveRecords': sum(m['nameKey'] is not None for m in move_list),
              'apkLocalizationEntries': len(apk), 'remoteLocalizationEntries': len(remote),
              'mergedLocalizationEntries': len(local), 'missingSpeciesNames': missing_species,
              'missingStandardMoveNames': missing_moves,
              'missingOrdinaryMoveNames': missing_ordinary,
              'speciesFallbackNames': sum(p['nameOrigin'] == 'reviewed-fallback' for p in species_index.values()),
              'moveFallbackNames': sum(m['nameOrigin'] == 'reviewed-fallback' for m in move_list),
              'effectOnlyRecords': [m['id'] for m in move_list if m['reviewCategory'] == 'effect-only'],
              'formReviewCategories': dict(Counter(p['formReview']['category'] for p in pokemon)),
              'formRecordsWithReviewedLabel': sum(p['formReview']['labelFr'] is not None for p in pokemon),
              'baseNormalPairCount': len(normal_pairs),
              'baseNormalCombatMatchCount': len(normal_pairs) - len(conflicts),
              'baseNormalCombatConflicts': conflicts,
              'baseNormalPairsWithDifferences': [pair for pair in normal_pairs if pair['combatDifferences'] or pair['otherDifferences']],
              'baseNormalOtherDifferenceCount': sum(bool(pair['otherDifferences']) for pair in normal_pairs),
              'baseNormalExactMatches': sum(not pair['combatDifferences'] and not pair['otherDifferences'] for pair in normal_pairs),
              'formsWithoutDirectLabel': sum(p['formId'] is not None and not p['formLabelCandidateFr'] for p in pokemon),
              'specialMoveRecords': sum(m['nameKey'] is None for m in move_list),
              'pokemonWithoutOrdinaryMoveLists': [p['id'] for p in pokemon if not p['moves']['fast'] or not p['moves']['charged']],
              'moveCategories': dict(Counter(m['category'] for m in move_list)),
              'normalizedModeStatuses': {mode: dict(Counter(m['normalized'][mode]['status'] if m['normalized'][mode] is not None else 'absent' for m in move_list)) for mode in ('pvp', 'pve')},
              'pvpFastDurationCounts': dict(Counter(str(m['normalized']['pvp']['durationTurns']) for m in move_list if m['normalized']['pvp'] and m['normalized']['pvp']['role'] == 'fast')),
              'nonOrdinaryReferencedMoves': [{'id': ref, 'mode': mode} for ref, mode in sorted(nonordinary_refs)],
              'catalogSpeciesCount': len(catalog['species']),
              'catalogCombatProfileCount': len(catalog['profiles']),
              'catalogAdditionalFormRecords': len(pokemon) - len(catalog['profiles']),
              'catalogFamilyCount': len(catalog['families']),
              'catalogUnresolvedEvolutions': unresolved_evolutions,
              'costumeRecordsWithDistinctCombatProfile': distinct_costumes,
              **temp_report,
              'publicationReady': False,
              'pendingReview': ['Review remaining form labels and validate GO-specific translations', 'Review conflicting source profiles and choose default display policy; form identities retained',
                                'Obtainability and special move policy', 'Review temporary evolution availability and generated French names']}
    database = {'schemaVersion': 0, 'status': 'review-only', 'gameMasterTimestampMs': timestamp,
                'sourceSha256': source_meta, 'pokemon': pokemon, 'moves': move_list,
                'typeChart': type_chart, 'combatSettings': settings, 'pokemonCatalog': catalog,
                'temporaryEvolutionCatalog': temporary}
    return database, report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sources', type=Path, required=True, help='Source ZIP or directory containing four required source files and optional English localization files')
    parser.add_argument('--fallbacks', type=Path, default=FALLBACK_FILE, help='Reviewed French fallback mapping (default: bundled JSON)')
    parser.add_argument('--output', type=Path, required=True, help='Directory for generated local review files')
    args = parser.parse_args()
    try:
        database, report = build(load_sources(args.sources), args.fallbacks)
        app_database = build_app_database(database)
        app_manifest = build_manifest(database, app_database)
    except (ValueError, KeyError, TypeError, OSError, zipfile.BadZipFile) as exc:
        print(f'Extraction failed: {exc}', file=sys.stderr)
        return 1
    args.output.mkdir(parents=True, exist_ok=True)
    for name, value in [('candidate-database.json', database), ('audit-report.json', report)]:
        path = args.output / name
        path.write_text(json.dumps(value, ensure_ascii=False, sort_keys=True, indent=2) + '\n', encoding='utf-8')
    (args.output / 'app-database.json').write_bytes(canonical_bytes(app_database))
    (args.output / 'app-database-manifest.json').write_text(json.dumps(app_manifest, ensure_ascii=False, sort_keys=True, indent=2) + '\n', encoding='utf-8')
    print(f"App database preview: {app_manifest['sizeBytes']} bytes; {app_manifest['counts']['moves']} catalog moves.")
    print(f"Content SHA-256: {app_manifest['contentSha256']}")
    print(f"Extracted {report['pokemonRecords']} Pokemon records and {report['moveRecords']} moves.")
    print(f"Unresolved references: none. Missing species names: {len(report['missingSpeciesNames'])}; missing standard move names: {len(report['missingStandardMoveNames'])}.")
    print(f"French fallback names: {report['speciesFallbackNames']} species, {report['moveFallbackNames']} moves. Missing ordinary move names: {len(report['missingOrdinaryMoveNames'])}.")
    print(f"Base/normal pairs: {report['baseNormalPairCount']}; combat matches: {report['baseNormalCombatMatchCount']}; conflicts: {len(report['baseNormalCombatConflicts'])}.")
    print(f"PvP move status counts: {report['normalizedModeStatuses']['pvp']}")
    print(f"PvP fast durations (turns): {report['pvpFastDurationCounts']}")
    print(f"Catalog: {report['catalogSpeciesCount']} species, {report['catalogCombatProfileCount']} combat profiles, {report['catalogFamilyCount']} families.")
    print(f"Unresolved evolution links: {len(report['catalogUnresolvedEvolutions'])}; distinct costume records: {len(report['costumeRecordsWithDistinctCombatProfile'])}.")
    print(f"Temporary evolutions: {report['temporaryEvolutionVariants']} variants, {report['temporaryEvolutionInstances']} source overrides; {len(report['temporaryNonCombatOverrides'])} noncombat overrides.")
    print('Review-only output. Not ready for app distribution.')
    print(f'Output: {args.output}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
