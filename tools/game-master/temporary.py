"""Normalize declared Mega/Primal overrides without claiming availability.

Temporary forms are not ordinary Pokemon records. Keep per-parent combat data,
source identities and special move references separate from regular move pools.
"""
from __future__ import annotations

from collections import defaultdict

from translations import resolve_name

# The localization keys below are verified against the supplied French source.
# Generated fallback labels use the same French naming pattern, but are not
# claimed to be official GO strings or evidence of release.
KINDS = {
    'TEMP_EVOLUTION_MEGA': (1, 'Méga-', ''),
    'TEMP_EVOLUTION_MEGA_X': (2, 'Méga-', ' X'),
    'TEMP_EVOLUTION_MEGA_Y': (3, 'Méga-', ' Y'),
    'TEMP_EVOLUTION_PRIMAL': (4, 'Primo-', ''),
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def temporary_name(number, kind, species_name, apk, remote):
    suffix, prefix, ending = KINDS[kind]
    key = f'pokemon_name_{number:04d}_{suffix:04d}'
    generated = prefix + species_name + ending if species_name else None
    name, origin = resolve_name(key, apk, remote, None, None, None)
    # Match the reviewed French naming pattern. Do not silently use a new
    # English/placeholder string just because the resource is in French.txt.
    if name and name == generated:
        return name, origin, key, None
    return generated, 'generated-fr-label' if generated else None, key, name


def build_temporary_catalog(pokemon, declarations, moves, apk, remote,
                            normalize_type, normalize_stats):
    declared = {}
    inconsistent_templates = []
    duplicate_declarations = []
    species_numbers = {p['speciesId']: p['pokedexNumber'] for p in pokemon}
    for template, row in declarations:
        species = str(row['pokemonId'])
        require(species in species_numbers, f'Unknown temporary evolution species: {species}')
        expected = f'TEMPORARY_EVOLUTION_V{species_numbers[species]:04d}_POKEMON_{species}'
        if template != expected:
            inconsistent_templates.append({'templateId': template, 'expectedTemplateId': expected})
        for entry in row['temporaryEvolutions']:
            kind = entry['temporaryEvolutionId']
            require(kind in KINDS, f'Unknown temporary evolution kind: {kind}')
            key = (species, kind)
            asset = entry.get('assetBundleValue')
            if key in declared:
                require(declared[key]['assetBundleValue'] == asset, f'Conflicting temporary evolution declarations: {key}')
                duplicate_declarations.append({'speciesId': species, 'kind': kind, 'templateId': template})
                declared[key]['templateIds'].append(template)
                declared[key]['templateIds'].sort()
            else:
                declared[key] = {'templateIds': [template], 'assetBundleValue': asset}

    special_by_template = {}
    for move in moves:
        if move['category'] == 'temporary-evolution':
            for template in move['templates'].values():
                key = template.removeprefix('COMBAT_')
                require(key not in special_by_template or special_by_template[key] == move['id'],
                        f'Conflicting temporary move templates: {template}')
                special_by_template[key] = move['id']

    grouped = defaultdict(list)
    instances = []
    noncombat = []
    by_form = {p['id']: [] for p in pokemon}
    for p in pokemon:
        seen = set()
        for i, raw in enumerate(p['temporaryEvolutionsRaw']):
            kind = raw.get('tempEvoId')
            if not kind:
                # Some records only change visual/camera data. Never invent
                # combat stats or a temporary form for these anonymous rows.
                require(not any(k in raw for k in ('stats', 'typeOverride1', 'typeOverride2')),
                        f'Anonymous combat override: {p["id"]} index {i}')
                noncombat.append({'formId': p['id'], 'overrideIndex': i})
                continue
            key = (p['speciesId'], kind)
            require(key in declared, f'Undeclared temporary evolution: {p["id"]} {kind}')
            require(kind not in seen, f'Duplicate temporary evolution override: {p["id"]} {kind}')
            seen.add(kind)
            # Overrides explicitly replace the types. Missing typeOverride2
            # means monotype, not the parent's second type.
            types = [normalize_type(raw['typeOverride1'])]
            if raw.get('typeOverride2'):
                types.append(normalize_type(raw['typeOverride2']))
            require(all(types) and len(types) == len(set(types)), f'Invalid temporary types: {p["id"]} {kind}')
            instance = {'id': f'temporary:{p["id"]}:{kind}',
                        'parentFormId': p['id'], 'kind': kind,
                        'baseStats': normalize_stats(raw['stats']), 'types': types,
                        'overrideIndex': i}
            instances.append(instance)
            grouped[key].append((p, instance))
            by_form[p['id']].append(instance['id'])

    variants = []
    differences = []
    by_species = defaultdict(list)
    unused_special = set(special_by_template)
    for (species, kind), declaration in sorted(declared.items()):
        members = grouped.get((species, kind), [])
        if not members:
            continue
        number = species_numbers[species]
        species_name = members[0][0]['nameFr']
        name, origin, name_key, unexpected = temporary_name(number, kind, species_name, apk, remote)
        id_ = f'temporary-variant:{species}:{kind}'
        template = f'VM_MOVE_{kind}_V{number:04d}_POKEMON_{species}'
        special = special_by_template.get(template)
        if special:
            unused_special.discard(template)
        # Do not choose an arbitrary parent's stats if source records disagree.
        first = members[0][1]
        identical = all(m['types'] == first['types'] and m['baseStats'] == first['baseStats'] for _, m in members)
        if not identical:
            differences.append(id_)
        variants.append({'id': id_, 'speciesId': species, 'pokedexNumber': number, 'kind': kind,
                         'nameFr': name, 'nameOrigin': origin, 'nameKey': name_key,
                         'unreviewedNameCandidate': unexpected,
                         'declaration': declaration, 'instanceIds': sorted(m['id'] for _, m in members),
                         'parentFormIds': sorted(p['id'] for p, _ in members),
                         'baseStats': first['baseStats'] if identical else None,
                         'types': first['types'] if identical else None,
                         'specialMoveIds': [special] if special else [],
                         'availability': 'unknown'})
        by_species[number].append(id_)
    variants.sort(key=lambda v: (v['pokedexNumber'], v['kind']))
    catalog = {'variants': variants, 'instances': sorted(instances, key=lambda x: x['id']),
               'byParentFormId': {k: sorted(v) for k, v in sorted(by_form.items()) if v},
               'byPokedexNumber': {str(k): sorted(v) for k, v in sorted(by_species.items())}}
    report = {'temporaryEvolutionDeclarations': len(declared),
              'temporaryEvolutionDuplicateDeclarations': duplicate_declarations,
              'temporaryEvolutionInconsistentTemplates': inconsistent_templates,
              'temporaryEvolutionVariants': len(variants),
              'temporaryEvolutionInstances': len(instances),
              'temporaryNonCombatOverrides': noncombat,
              'temporaryEvolutionWithoutCombatOverride': [{'speciesId': s, 'kind': k} for s, k in sorted(set(declared) - set(grouped))],
              'temporaryEvolutionConflicts': differences,
              'temporaryEvolutionGeneratedNames': [v['id'] for v in variants if v['nameOrigin'] == 'generated-fr-label'],
              'temporaryEvolutionMissingNames': [v['id'] for v in variants if not v['nameFr']],
              'temporaryEvolutionUnreviewedNameCandidates': [v['id'] for v in variants if v['unreviewedNameCandidate']],
              'temporaryEvolutionUnlinkedSpecialMoveTemplates': sorted(unused_special)}
    return catalog, report
