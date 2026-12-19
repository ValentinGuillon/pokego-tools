"""French name resolution with auditable, identity-checked fallbacks."""
from __future__ import annotations

import hashlib
import json
from pathlib import Path

FALLBACK_FILE = Path(__file__).with_name('french-fallbacks.json')


def load_fallbacks(path=FALLBACK_FILE):
    raw = Path(path).read_bytes()
    data = json.loads(raw)
    data.setdefault('reviewedGoForms', {})
    if data.get('version') != 1 or not all(isinstance(data.get(k), dict) for k in ('species', 'moves', 'forms', 'regionalForms', 'reviewedGoForms')):
        raise ValueError('Invalid French fallback format')
    for key in ('species', 'moves', 'forms', 'regionalForms', 'reviewedGoForms'):
        for identifier, item in data[key].items():
            if not isinstance(item, dict) or not isinstance(item.get('nameFr'), str) or not item['nameFr'].strip() or not item.get('source'):
                raise ValueError(f'Invalid fallback entry: {key}/{identifier}')
    for identifier, item in data['reviewedGoForms'].items():
        if not isinstance(item.get('expectedGoLabel'), str) or not item['expectedGoLabel'].strip() or not item.get('speciesId'):
            raise ValueError(f'Invalid reviewed GO form: {identifier}')
    return data, hashlib.sha256(raw).hexdigest()


def resolve_name(key, apk, remote, fallback, expected_identity, identity_field):
    """Use actual GO localization first. Empty remote values do not erase valid APK text."""
    for source, mapping in [('go-remote', remote), ('go-apk', apk)]:
        if mapping.get(key, '').strip():
            return mapping[key], source
    if fallback is not None:
        if fallback.get(identity_field) != expected_identity:
            raise ValueError(f'Fallback identity mismatch for {key}: {fallback.get(identity_field)} != {expected_identity}')
        return fallback['nameFr'], 'reviewed-fallback'
    return None, None


def review_form(entry, fallbacks):
    """Never promote an unreviewed GO form string to a verified French label."""
    form = entry['formId']
    if form is None:
        return {'category': 'base', 'labelFr': None, 'labelOrigin': None}
    species = entry['speciesId']
    suffix = form[len(species)+1:] if form.startswith(species+'_') else None
    if suffix == 'NORMAL' or (form == 'NIDORAN_NORMAL' and species in ('NIDORAN_FEMALE', 'NIDORAN_MALE')):
        return {'category': 'normal', 'labelFr': 'Forme normale', 'labelOrigin': 'reviewed-general-label'}
    approved = fallbacks['reviewedGoForms'].get(form)
    if approved is not None:
        if approved.get('speciesId') != species:
            raise ValueError(f'Form localization identity mismatch: {form}')
        candidate = ' '.join((entry.get('formLabelCandidateFr') or '').split())
        if candidate == approved.get('expectedGoLabel'):
            return {'category': 'localized-form', 'labelFr': approved['nameFr'], 'labelOrigin': 'reviewed-go-localization'}
    if form in fallbacks['forms']:
        item = fallbacks['forms'][form]
        if item.get('speciesId') != species:
            raise ValueError(f'Form fallback identity mismatch: {form}')
        return {'category': 'reviewed-form', 'labelFr': item['nameFr'], 'labelOrigin': 'reviewed-fallback'}
    if suffix in fallbacks['regionalForms']:
        return {'category': 'regional', 'labelFr': fallbacks['regionalForms'][suffix]['nameFr'], 'labelOrigin': 'reviewed-general-label'}
    if entry['isCostume'] is True:
        return {'category': 'costume', 'labelFr': None, 'labelOrigin': None}
    return {'category': 'unreviewed', 'labelFr': None, 'labelOrigin': None}


def resolve_english_name(key, apk, remote, species_id):
    """Use a real English resource if supplied, else a readable source identifier.

    The latter is explicitly provisional, not verified English orthography.
    """
    for origin, mapping in [('go-en-remote', remote), ('go-en-apk', apk)]:
        value = mapping.get(key, '').strip()
        if value:
            return value, origin
    return species_id.replace('_', ' ').title(), 'source-id-fallback'
