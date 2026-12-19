#!/usr/bin/env python3
"""Compare two validated app database previews by persistent identities.

This produces language-neutral structured changes, not an Android UI or a
publication decision. Both the installed and candidate snapshot are required;
comparing consecutive releases alone would miss skipped updates.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from app_database import canonical_bytes, digest, validate_app_database
from catalog import COMBAT_FIELDS, pokemon_display_name

DIFF_VERSION = 1
SECTIONS = ('species', 'forms', 'moves', 'temporaryEvolutions', 'combatSettings', 'typeChart')
SET_FIELDS = {'familyIds', 'evolvesTo', 'shadowMoves', 'purifiedMoves', 'fast', 'charged',
              'eliteFast', 'eliteCharged', 'nonTmCharged', 'parentFormIds'}


def project(db):
    """Resolve shared profiles to original forms, ignore derived indexes."""
    c = db['pokemonCatalog']
    species = {s['pokedexNumber']: s for s in c['species']}
    profiles = {p['id']: p for p in c['profiles']}
    links = c['formLinks']
    values = {section: {} for section in SECTIONS}
    labels = {section: {} for section in SECTIONS}
    for number, s in species.items():
        key = str(number)
        values['species'][key] = {k: s[k] for k in ('speciesId', 'nameFr', 'familyIds')}
        # Stage 6 previews may lack the English display field. Compare the
        # old stored value as absent rather than claiming it was localized.
        values['species'][key]['nameEn'] = s.get('nameEn')
        labels['species'][key] = pokemon_display_name(s)
    for f in db['pokemonForms']:
        key = f['id']
        link = links[key]
        profile = profiles[link['profileId']]
        # Reverse evolution links and derived profile identifiers are redundant.
        values['forms'][key] = {**{k: f[k] for k in ('pokedexNumber', 'formId', 'familyId', 'isCostume', 'formReview')},
                                **{k: profile[k] for k in COMBAT_FIELDS},
                                'evolvesTo': link['evolvesTo']}
        name = pokemon_display_name(species[f['pokedexNumber']])
        label = f['formReview']['labelFr']
        labels['forms'][key] = f'{name} — {label}' if label else name
    for m in db['moves']:
        key = m['id']
        values['moves'][key] = {k: m[k] for k in ('nameFr', 'category', 'pvp', 'pve')}
        labels['moves'][key] = m['nameFr']
    temporary = db['temporaryEvolutionCatalog']
    instances = {i['id']: i for i in temporary['instances']}
    for v in temporary['variants']:
        key = v['id']
        # Aggregate and per-parent stats are both preserved, including cases
        # with conflicting overrides. Derived indexes are not compared.
        values['temporaryEvolutions'][key] = {k: v[k] for k in ('speciesId', 'pokedexNumber', 'kind', 'nameFr',
                                                                         'baseStats', 'types', 'availability', 'parentFormIds')}
        values['temporaryEvolutions'][key]['parentOverrides'] = {
            instances[i]['parentFormId']: {k: instances[i][k] for k in ('baseStats', 'types')}
            for i in v['instanceIds']}
        labels['temporaryEvolutions'][key] = v['nameFr']
    values['combatSettings']['global'] = db['combatSettings']
    values['typeChart'] = db['typeChart']
    labels['combatSettings']['global'] = None
    labels['typeChart'] = {k: None for k in db['typeChart']}
    return values, labels


def diff_fields(old, new, path=()):
    """Preserve exact old/new values; record set membership changes separately."""
    if old == new:
        return []
    if isinstance(old, dict) and isinstance(new, dict):
        result = []
        for key in sorted(old.keys() | new.keys()):
            child = (*path, key)
            if key not in old:
                result.append({'path': list(child), 'kind': 'added', 'after': new[key]})
            elif key not in new:
                result.append({'path': list(child), 'kind': 'removed', 'before': old[key]})
            else:
                result.extend(diff_fields(old[key], new[key], child))
        return result
    if (path and path[-1] in SET_FIELDS and isinstance(old, list) and isinstance(new, list)
            and all(isinstance(x, str) for x in old + new)):
        added, removed = sorted(set(new) - set(old)), sorted(set(old) - set(new))
        if not added and not removed:
            return []
        return [{'path': list(path), 'kind': 'membership', 'added': added, 'removed': removed,
                 'before': sorted(set(old)), 'after': sorted(set(new))}]
    return [{'path': list(path), 'kind': 'changed', 'before': old, 'after': new}]


def compare_databases(old, new):
    validate_app_database(old)
    validate_app_database(new)
    old_values, old_labels = project(old)
    new_values, new_labels = project(new)
    sections = {}
    totals = {'added': 0, 'removed': 0, 'modified': 0}
    for section in SECTIONS:
        before, after = old_values[section], new_values[section]
        b_labels, a_labels = old_labels[section], new_labels[section]
        # Sort species numerically; all other source IDs have stable strings.
        sort_key = int if section == 'species' else str
        added = [{'id': key, 'name': a_labels[key], 'after': after[key]}
                 for key in sorted(after.keys() - before.keys(), key=sort_key)]
        removed = [{'id': key, 'name': b_labels[key], 'before': before[key]}
                   for key in sorted(before.keys() - after.keys(), key=sort_key)]
        modified = []
        for key in sorted(before.keys() & after.keys(), key=sort_key):
            changes = diff_fields(before[key], after[key])
            if changes:
                modified.append({'id': key, 'nameBefore': b_labels[key], 'nameAfter': a_labels[key],
                                 'changes': changes})
        sections[section] = {'added': added, 'removed': removed, 'modified': modified}
        for kind in totals:
            totals[kind] += len(sections[section][kind])
    old_hash, new_hash = digest(old), digest(new)
    meaningful = any(totals.values())
    return {'diffVersion': DIFF_VERSION, 'schemaVersion': new['schemaVersion'],
            'beforeSha256': old_hash, 'afterSha256': new_hash,
            'contentChanged': old_hash != new_hash, 'hasMeaningfulChanges': meaningful,
            # Fail closed when publishing: unexplained representation changes
            # require review, rather than being silently published or ignored.
            'unclassifiedContentChange': old_hash != new_hash and not meaningful,
            'totals': totals, 'sections': sections}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--old', type=Path, required=True, help='Previously installed app-database.json')
    parser.add_argument('--new', type=Path, required=True, help='New candidate app-database.json')
    parser.add_argument('--output', type=Path, required=True, help='Path for structured JSON changelog')
    args = parser.parse_args(argv)
    try:
        old, new = (json.loads(p.read_bytes()) for p in (args.old, args.new))
        report = compare_databases(old, new)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_bytes(canonical_bytes(report))
    except (ValueError, KeyError, TypeError, OSError) as exc:
        print(f'Comparison failed: {exc}', file=sys.stderr)
        return 1
    print('Database comparison:', ', '.join(f'{v} {k}' for k, v in report['totals'].items()))
    print('Content changed:', report['contentChanged'])
    if report['unclassifiedContentChange']:
        print('Unclassified content change: review required before publication.')
    print(f'Output: {args.output}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
