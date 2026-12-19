"""Lossless form catalog and a reference French evolutionary-family search.

Profiles are equivalence classes for the current tool inputs, not assertions
that their member forms are interchangeable in Pokemon GO. A form ID, not a
profile ID, is the persistent identity used for selections and changelogs.
"""
from __future__ import annotations

from collections import defaultdict
import json
import re
import unicodedata
from translations import resolve_english_name

COMBAT_FIELDS = ('types', 'baseStats', 'moves', 'shadowMoves', 'purifiedMoves')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def combat_signature(form):
    return json.dumps({key: form[key] for key in COMBAT_FIELDS},
                      ensure_ascii=False, sort_keys=True, separators=(',', ':'))


def representative_rank(form):
    # Prefer the normal source record for display when there is a normal form
    # with exactly the same profile; never choose between conflicting profiles.
    category = form['formReview']['category']
    rank = {'normal': 0, 'base': 1, 'regional': 2, 'reviewed-form': 3,
            'localized-form': 3, 'descriptive-form': 4, 'costume': 5,
            'unreviewed': 6}.get(category, 6)
    return rank, form['id']


def build_catalog(pokemon):
    """Group combat-identical records by species, preserve every form/evolution."""
    by_dex = defaultdict(list)
    by_identity = {}
    by_id = {}
    for form in pokemon:
        form_id = form['id']
        identity = (form['speciesId'], form['formId'])
        require(form_id not in by_id, f'Duplicate form ID: {form_id}')
        require(identity not in by_identity, f'Ambiguous species/form: {identity}')
        by_id[form_id] = form
        by_identity[identity] = form_id
        by_dex[form['pokedexNumber']].append(form)

    profiles, species, families = [], [], defaultdict(set)
    form_links = {}
    unresolved = []
    for form in pokemon:
        form_links[form['id']] = {'profileId': None, 'evolvesTo': [], 'evolvesFrom': []}
    for form in pokemon:
        origin = form['id']
        targets = set()
        for edge in form['evolutions']:
            identity = (edge['speciesId'], edge['formId'])
            target = by_identity.get(identity)
            if target is None:
                unresolved.append({'fromId': origin, **edge})
            else:
                targets.add(target)
        form_links[origin]['evolvesTo'] = sorted(targets)
        for target in targets:
            form_links[target]['evolvesFrom'].append(origin)

    for number, forms in sorted(by_dex.items()):
        names = {f['nameFr'] for f in forms}
        require(len(names) == 1, f'Conflicting French species names: {number}')
        ids = {f['speciesId'] for f in forms}
        require(len(ids) == 1, f'Conflicting species identifiers: {number}')
        family_ids = sorted({f['familyId'] for f in forms if f['familyId']})
        for family in family_ids:
            families[family].add(number)
        equivalent = defaultdict(list)
        for form in forms:
            equivalent[combat_signature(form)].append(form)
        dex_profiles = []
        for members in equivalent.values():
            members.sort(key=representative_rank)
            representative = members[0]
            # This derived ID may change when a source member is added or
            # removed. Persistent references must use the original form ID.
            profile_id = 'profile:' + representative['id']
            profile = {'id': profile_id, 'pokedexNumber': number,
                       'representativeFormId': representative['id'],
                       'memberFormIds': sorted(f['id'] for f in members),
                       **{k: representative[k] for k in COMBAT_FIELDS}}
            profiles.append(profile)
            dex_profiles.append(profile_id)
            for f in members:
                form_links[f['id']]['profileId'] = profile_id
        # All form IDs are searchable through their species; actual forms,
        # temporary evolution data, and evolution edges remain independent.
        row = {'pokedexNumber': number, 'speciesId': next(iter(ids)),
               'nameFr': next(iter(names)), 'familyIds': family_ids,
               'profileIds': sorted(dex_profiles), 'formIds': sorted(f['id'] for f in forms)}
        if not row['nameFr']:
            en_names = {f.get('nameEn') or resolve_english_name('', {}, {}, row['speciesId'])[0] for f in forms}
            require(len(en_names) == 1, f'Conflicting fallback species names: {number}')
            row['nameEn'] = next(iter(en_names))
        species.append(row)
    for link in form_links.values():
        link['evolvesFrom'] = sorted(link['evolvesFrom'])
        require(link['profileId'] is not None, 'Form without a combat profile')
    catalog = {'species': species, 'profiles': sorted(profiles, key=lambda x: (x['pokedexNumber'], x['id'])),
               'formLinks': form_links,
               'families': {key: sorted(values) for key, values in sorted(families.items())}}
    require(sum(len(x['memberFormIds']) for x in profiles) == len(pokemon), 'Lost a source form')
    return catalog, sorted(unresolved, key=lambda e: (e['fromId'], e['speciesId'], str(e['formId'])))


def pokemon_display_name(species):
    """French name first; number and English fallback only if missing."""
    if species['nameFr']:
        return species['nameFr']
    # Also supports schema-1 local previews from stage 6 without nameEn.
    english = species.get('nameEn') or resolve_english_name('', {}, {}, species['speciesId'])[0]
    return f'N°{species["pokedexNumber"]:03d} {english}'


def fold_search(value):
    """French search without case, accents, or curly apostrophe differences."""
    value = value.casefold().replace('œ', 'oe').replace('æ', 'ae').replace('’', "'")
    return ' '.join(''.join(c for c in unicodedata.normalize('NFKD', value)
                            if not unicodedata.combining(c)).split())


def search_species(catalog, pokemon, query, temporary_catalog=None):
    """Return direct species matches first, then their family members.

    Search French names, fallback English names of untranslated species, and
    approved form labels, or an exact Pokedex number (digits only).
    Results point to all profiles/forms so the UI can expand relevant variants.
    An empty query returns all species in Pokedex order, including unnamed ones.
    """
    q = fold_search(query)
    numeric = re.fullmatch(r'([0-9]+)', q)
    # No int conversion needed for arbitrarily long pasted numeric input.
    dex = (numeric[1].lstrip('0') or '0') if numeric else None
    by_number = {s['pokedexNumber']: s for s in catalog['species']}
    by_id = {f['id']: f for f in pokemon}
    direct = {}
    temp_by_dex = defaultdict(list)
    if temporary_catalog:
        for variant in temporary_catalog['variants']:
            temp_by_dex[variant['pokedexNumber']].append(variant)
    for number, s in by_number.items():
        search_name = s['nameFr'] or s.get('nameEn') or resolve_english_name('', {}, {}, s['speciesId'])[0]
        name = fold_search(search_name)
        form_matches = []
        temporary_matches = []
        if dex is not None:
            if str(number) != dex:
                continue
            score = 0
        elif not q or (name and q == name):
            score = 0
        elif name.startswith(q):
            score = 1
        elif q in name:
            score = 2
        else:
            score = 3
        if q and dex is None and name:
            for form_id in s['formIds']:
                label = by_id[form_id]['formReview']['labelFr']
                if label:
                    combined = fold_search(search_name + ' ' + label)
                    if q in combined or all(token in combined for token in q.split()):
                        form_matches.append(form_id)
        if q and dex is None:
            for variant in temp_by_dex[number]:
                if variant['nameFr']:
                    label = fold_search(variant['nameFr'])
                    # Treat the French prefix hyphen as a word separator.
                    if q.replace('-', ' ') in label.replace('-', ' '):
                        temporary_matches.append(variant['id'])
        if score < 3 or form_matches or temporary_matches:
            direct[number] = (score, sorted(form_matches), sorted(temporary_matches))
    family_matches = set()
    for number in direct:
        for family in by_number[number]['familyIds']:
            family_matches.update(catalog['families'][family])
    result = []
    for number in sorted(direct, key=lambda n: (direct[n][0], n)):
        result.append({**by_number[number], 'match': 'direct', 'matchingFormIds': direct[number][1],
                       'matchingTemporaryEvolutionIds': direct[number][2]})
    for number in sorted(family_matches - set(direct)):
        result.append({**by_number[number], 'match': 'family', 'matchingFormIds': [], 'matchingTemporaryEvolutionIds': []})
    return result
