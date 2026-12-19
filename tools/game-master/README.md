# Game Master extraction — Stages 1–8

A review-only, standard-library Python 3.10+ extractor. It reads a source ZIP or a directory containing `latest.json`, `timestamp.txt`, `french-apk.txt` and `french-remote.txt`. Remote strings take precedence over APK strings. Optional `english-apk.txt` and `english-remote.txt` supply fallback species names. Local extraction requires no network access or packages. Stage 8 adds optional network automation using the Python standard library and Git.

From the repository root:

```bash
python3 tools/game-master/extract.py --sources "$HOME/pokego-sources.zip" --output /tmp/pokego-database-review
POKEGO_SOURCES="$HOME/pokego-sources.zip" python3 -m unittest discover -s tools/game-master/tests -v
```

## Outputs

- `candidate-database.json`: provisional schema 0. Preserves Pokemon templates and their species, form, family, types, base stats, evolution and move relationships; separate PvP/PvE move records and type chart; source SHA-256 fingerprints and source timestamp.
- `audit-report.json`: counts, untranslated names, forms lacking direct labels and special cases. Explicitly marked not ready for publication.

The review candidate is not a public release. Stage 6 additionally generates a compact app-schema preview and a local integrity manifest (see below). Stage 7 adds the separate comparison command. Keep generated files and input sources outside Git. Only commit the extractor, tests and documentation.

## Deliberate limitations

- No base/form deduplication or obtainability filtering yet. Costume and temporary evolution information is retained for review, not presented as playable entries. Form labels are unreviewed candidates and may contain English; missing translations remain null. French names remain preferred; Stage 7 permits an English fallback for an untranslated species only.
- Standard move identity is derived from the numeric Game Master template identifier, not the localized name. Special templates are separate. Missing raw values are null; normalized values use narrowly reviewed defaults only (see Stage 3). The original raw PvP duration field is preserved alongside normalized values (see Stage 3).
- Pokemon IDs are original template IDs for now. Move relationships are checked for resolution; ordinary, Elite, non-TM, Shadow and Purified references remain separate. Special mechanics (e.g. Smeargle) are not inferred from missing ordinary lists.
- The type matrix uses the Game Master type enum order and checks known interactions as a guard. It is not yet a full mechanics regression suite.
- A future publication pipeline must check translation coverage, canonical records, schema compatibility, source freshness and redistribution permissions. This was the Stage 1 limitation; Stage 8 now provides a review-only GitHub Actions workflow. Android integration and public data publication are still out of scope.

Sources: PokeMiners Game Master (`PokeMiners/game_masters`) and French APK/Remote localization (`PokeMiners/pogo_assets`).

## Stage 2: French fallback names and form audit

The default `french-fallbacks.json` provides independently reviewed French species
and move names where the two GO localization sources lack a nonempty string.
These are fallback names from French Pokédex / main-series move references, not
claims that the names are already present in the Pokémon GO client. Source links
are stored alongside the mapping. Actual GO strings always take precedence.
Species fallbacks check the species identifier; move fallbacks check the symbolic
Game Master template suffix as well as the numeric ID. Stage 2 did not introduce an English fallback; Stage 7 adds one for species only. New missing names remain visible in the report. An alternative
reviewed mapping can be supplied using `--fallbacks PATH`.

The review database records `nameOrigin` and a fingerprint of the fallback file.
`formReview` distinguishes base, normal, regional, reviewed, costume and other
unreviewed forms. `formLabelCandidateFr` retains the raw GO localization string
for inspection: it must NOT be treated as a verified French label. Regional
labels and a small set of explicit form labels have been reviewed. Most other
form labels still need a separate review, and no records are hidden or merged yet.

Known Gulp Missile effect-only templates (594 and 595) are classified separately
only when the source has no power or energy, has PvP effects, and has no ordinary
Pokémon move-pool references. They are retained for review, not treated as normal
selectable attacks. The report distinguishes all missing numeric-template names
from missing ordinary move names. Special nonnumeric templates also remain
review-only.

The report compares each base/normal pair across combat fields and separately
across family, evolution and temporary evolution fields. Equality of combat
stats alone is not sufficient justification to delete a source record. No
canonicalization, obtainability filtering, or duration conversion is performed.

The tests include snapshot-oriented regression checks in addition to general
validation. If the upstream snapshot changes, review any regression failures
before modifying expectations. The program still outputs schema 0 review data;
publication, Android integration, automated fallback retrieval and remaining
form review are explicitly out of scope for this stage.

## Stage 3: Move mechanics and charging reference

`mechanics.py` extracts the combat turn duration, energy cap, Shadow Attack and
Defense multipliers, and same-type attack bonus from `combatSettings`. Each move
retains its original `pvp` and `pve` data and gains a `normalized` object with
separate mode records (or null for an absent mode). Each mode includes role,
power, signed energy delta, energy gain/cost, duration in turns/milliseconds,
normalized effects and review status.

For PvP fast moves, the actual duration is `(durationTurnsRaw or 0) + 1` turns.
The current snapshot defines a turn as 500 ms. A missing duration on a charged
move is NOT interpreted as a one-turn fast attack. Charged move activation and
animation time are deliberately excluded from charging estimates.

A few known missing-value cases are handled explicitly: Splash and Yawn have
zero base power; Struggle has zero PvE energy cost (but 100 in PvP). Raw nulls
remain available. Transform changes the moveset and is not an ordinary charger;
its missing values are left null. Incomplete moves, reviewed unusual PvE
records, temporary-evolution moves, special battle templates and effect-only
records remain available for review without being marked ordinary. The
`ordinary` status denotes interpretable conventional combat statistics, NOT
confirmation that a move has been released or can be obtained.

PvP effects are stored as an activation probability and signed stat-stage
changes, with explicit self/opponent targets. Unknown effect fields, invalid
probabilities, contradictory energy signs and invalid fast durations cause a
validation failure instead of silently publishing potentially misleading data.

`charge_once` and `charge_sequence` are reference functions for the future
Kotlin implementation. They compute the minimum number of uninterrupted fast
moves required to reach a charged move's cost, respecting the energy cap and
carrying remaining energy into subsequent charges. Unchargeable combinations
return null (Python `None`); no actual opponent, damage formula, shields,
animations, Team GO Rocket pauses or switching are simulated. Move powers are
base powers, not the actual HP damage inflicted.

Regression examples are tied to the provided Game Master hash so future balance
changes are not mistaken for calculation bugs. The integration suite also
checks every pair of ordinary PvP fast and charged moves. This is still schema
0, review-only. Form canonicalization, release/availability policy, temporary
evolution normalization, final translation review, publication and Android
integration remain pending.

Mechanics references:
- https://pvpoke.com/articles/strategy/guide-to-fast-move-registration/
- https://db.pokemongohub.net/move/368 (Rollout: 3 turns)
- https://db.pokemongohub.net/move/231 (Splash)
- https://db.pokemongohub.net/move/287 (Yawn)
- https://db.pokemongohub.net/move/133 (Struggle)

## Stage 4: Lossless Pokemon catalog and nickname charging time

The new `pokemonCatalog` index groups records of the same Pokedex species by
exact equality of their types, base stats, regular/Elite/non-TM move pools,
Shadow moves and Purified moves. It does NOT merge or delete source identities.
Each profile points to all of its member form IDs and a representative form.
Profile IDs are derived from that representative and can change when a source
record changes; persist original form IDs, not profile IDs, in app selections
and future database changelogs. The raw `pokemon` array remains authoritative
for form-specific evolution links, temporary evolutions and other data.

This grouping reduces duplicate combat choices without pretending that two
forms have identical evolution behavior or availability. A costume with a
unique moveset or different stats retains a separate profile. Conflicting base
and normal-form profiles are kept separately for further review, not silently
resolved. The Nidoran male and female species have distinct identities despite
sharing the `NIDORAN_NORMAL` form token.

The catalog also contains a species index, family membership, a complete
form-to-profile map, and resolved forward and reverse evolution links. Missing
evolution targets are reported, not invented. `search_species` is a reference
implementation for later Android autocomplete. It supports case/accent-insensitive
French names and reviewed form labels, plain numeric Pokedex numbers (for example 133), and direct matches followed by family members. Raw English
identifiers are not search labels. An empty query returns all named species.

`french-fallbacks.json` now includes an explicit allowlist of reviewed French
form strings observed in the supplied localization snapshot. The extractor
uses a reviewed string only if its species identity and normalized source text
match; changed or unknown strings need review. The previous fallback and regional
labels remain available. No blanket assumption that French localization text
is French has been introduced. Not all forms or costumes have usable labels.

`name_giver_charge_seconds` rounds the initial zero-energy charging duration
up to a whole second using integer arithmetic, returning null for unchargeable
pairs. It does not change the precise duration used by Charged Attack Time.

The catalog is still review-only (schema 0). The default UI form-selection
policy, remaining French form labels, obtainability, temporary evolutions,
and the final public database format are not finalized. Do not publish this
candidate or interpret its profiles as a list of obtainable Pokemon.


## Stage 5: Temporary evolution catalog

The reference search accepts plain numeric Pokedex numbers, without a hash
prefix. French names, accent-insensitive matching and evolutionary family
expansion are unchanged. When the separate temporary evolution catalog is
passed to `search_species`, a French temporary-form name can also identify
its species and matching temporary variants. This does not automatically make
Mega/Primal variants selectable in every tool.

`temporaryEvolutionCatalog` includes declared Mega, Mega X, Mega Y and Primal
variants, their exact per-parent combat overrides and indexes by parent form
and Pokedex number. Original regular stats and move pools remain unchanged.
Missing secondary override types represent monotype forms; anonymous visual
or camera overrides are retained in the raw records, not promoted to combat
forms. Distinct parent identities are preserved. Conflicting stats or types
within a species/variant group are reported and its aggregate stats are null
rather than choosing an arbitrary record.

The 61 variants in the supplied snapshot have 129 combat overrides, plus seven
unidentified visual-only override rows. One duplicated Garchomp declaration
contains a mismatched template number. Its identical declaration payloads are
accepted and both source template IDs and the mismatch are audited; conflicting
asset values are rejected. The catalog matches 13 special temporary-evolution
move records using template identity (PvP and PvE template aliases are merged).
These are kept separate from ordinary attack pools; the source does not establish
whether they can be obtained or used in normal battles.

French temporary names are resolved using the GO localization keys whose suffixes
0001, 0002, 0003 and 0004 correspond to the four reviewed kinds. The current snapshot
contains 50 matching official strings. The remaining 11 names are generated from
the established French naming pattern and marked `generated-fr-label`, not claimed
as official GO localization. Unknown candidate strings are audited. No variant is
marked released or obtainable solely because its stats occur in the Game Master.
This remains schema 0 review-only. Final UI availability, form-label policy, the
publication schema and Android integration are still pending.

## Stage 6: Versioned compact app database preview

The extractor now also writes two additional files to the same output directory:

- `app-database.json`: compact UTF-8 JSON, schema version 1 (proposed app data
  contract). Contains combat settings, the type chart, species/family index,
  shared combat profiles, all original form identities and evolution links,
  normalized PvP/PvE catalog moves, and temporary-evolution variants/instances.
- `app-database-manifest.json`: local preview metadata, exact byte size and
  SHA-256 of `app-database.json`, source SHA-256 fingerprints, source timestamp,
  record counts and lists of untranslated species and moves. The status is
  `preview-only`. It is not a public release manifest.

The review database and audit remain unchanged in purpose. The app preview
removes raw localization candidates, raw combat duplicates, source template
metadata for moves and temporary overrides, and special battle / temporary
move / effect-only templates. These records remain in the review output.
Ordinary catalog moves and Transform remain in the preview, including moves
with incomplete or unusual stats. A calculator may select only named moves
with `ordinary` status in its selected mode; incomplete and transformation
moves must not be evaluated as ordinary attacks. A future referenced special
move causes validation failure rather than silent removal. Temporary variants
preserve per-parent overrides, but availability and ordinary moveset behavior
are not established. Do not treat them as currently obtainable based on this
catalog alone.

The compact catalog preserves the exact combat data for every original form
through `pokemonCatalog.formLinks[formId].profileId`. The species record's
`pokedexNumber` is a stable species identifier. Original form IDs and numeric
move IDs are stable selection/diff keys; combat profile IDs are derived and may
change. `nameFr` and `formReview.labelFr` are display fields; do not display raw
internal IDs or unreviewed labels. Search now includes unnamed species in the
library, accepts their plain Pokédex number, and includes them when their
family matches. `pokemon_display_name` now returns `N°000 English name` when no French
name exists (Stage 7). Existing verified French fallbacks are retained; missing new
species names need not block numeric selection. For unnamed
forms, the exact UI distinction is still to be decided; retain form identity,
combat data and type icons. An untranslated move is not selectable.

The content bytes use sorted object keys, compact separators, UTF-8 and a
trailing newline. The manifest hashes those exact bytes. Input fingerprints,
source timestamp and other extraction metadata are outside the payload, so
source-only changes do not cause a different content fingerprint. This is the
basis for later no-op publication detection; it does not yet execute the
GitHub Actions workflow, generate a user-facing changelog, or implement an
Android downloader. A future publication manifest will add real publication
metadata after validation and authorization to distribute the data.

The preview validator checks schema version, type chart, species/profile/form
coverage, move and family references, bidirectional evolution links, role
compatibility, ordinary move parameters and temporary parent/variant indexes.
The 68 earlier tests are supplemented by numeric fallback, projection,
serialization, integrity and source-only change tests. Generated files and
inputs should remain outside Git. Only the scripts, reviewed mapping, tests
and documentation belong in this development branch for now.


## Stage 7: Missing French names and database comparison

French species names (including reviewed French fallbacks) always take priority.
If no French name is available, `pokemon_display_name` returns a number padded
to at least three digits, followed by the English name, e.g. `N°007 Squirtle`
or `N°1025 Pecharunt`. These examples illustrate the format, not a missing name
in the supplied snapshot. Search accepts the plain number and the fallback name
only for untranslated species; the `#` search prefix is still unsupported.
No English fallback is introduced for move names or unreviewed form labels.

The optional English localization files may be added to the existing source
bundle. They use the same resource ID format as the French files. If English
remote/APK strings are not present, the last-resort name is formatted from the
species identifier and marked `source-id-fallback` in the audit. It is not a
verified official English spelling. The next publication workflow should fetch
both English files from the same localization repository and track their source
fingerprints. Optional source paths within `PokeMiners/pogo_assets` are
`Texts/Latest APK/English.txt` and `Texts/Latest Remote/English.txt`.
The original four-file ZIP remains fully supported. English fallback fields
only affect the app payload for species without a French name. All 1,024 species
in the supplied snapshot have French names after reviewed fallbacks, so the
Stage 6 and Stage 7 app payloads remain byte-identical on these inputs.

`compare.py` accepts the previous and candidate app database JSON files:

```bash
python3 tools/game-master/compare.py \
  --old /tmp/pokego-database-before.json \
  --new /tmp/pokego-database-review/app-database.json \
  --output /tmp/pokego-database-review/database-changelog.json
```

Both databases are validated first. The output is structured JSON, with separate
added, removed and modified records for species, forms, moves, temporary
evolutions, combat settings and type relationships. Changes contain field paths
and old/new values; unordered move and evolution memberships also report added
and removed IDs. Names are provided where known, and the Android layer can
resolve move IDs using the before/after catalogs. Forms are compared using
original source identities and dereferenced combat profiles rather than derived
profile IDs. Reverse evolution indexes are redundant and not compared separately.
A newly added species can also have added form records, so totals count records,
not distinct Pokemon. The UI should group repeated equivalent form changes and
localize field names. Comparing the actual installed database against a later
candidate captures the net changes across skipped versions, not every
intermediate change that was subsequently reverted.

Identical canonical content produces no changes. A content hash difference with
no classified semantic change is flagged for review instead of claiming there
was a new Pokemon or move. The report is a reference for the Kotlin comparison
engine and future publication automation, not an app update or a complete
publication authorization check. Stage 7 adds 20 tests (110 total when the
source bundle is supplied), including missing French names, changed moves and
stats, new/removed species, temporary evolutions, skipped versions and stable
form identities. All generated files remain outside Git for now.

## Stage 8: Automated upstream checks (review only)

Two workflows are included at the repository root:

- `.github/workflows/database-ci.yml`: read-only validation on pushes to
  `feat/game-master-database` and relevant pull requests. Fetches a fresh
  pinned source set and runs the entire suite. It cannot push status or data.
- `.github/workflows/update-database.yml`: weekly checks (Monday 04:17 UTC)
  and manual runs on the default branch. The `force_extraction` input bypasses
  the unchanged-source optimization, but never bypasses validation or the
  publication gate. GitHub only enables schedule/manual triggers after the
  workflow file reaches the default branch. Scheduled runs can be delayed.

`sync_database.py` queries two public upstream repositories (Game Master and
localization), pins each to a commit and lists metadata for three directories.
The six files are the Game Master JSON and timestamp, French APK and Remote
localizations, and English APK and Remote localizations. Git blob hashes are
used to identify individual changed files; unrelated upstream commits do not
cause extraction. File-specific commit dates are recorded when first seen or
changed. The extractor code, translation overrides and test source are also
fingerprinted. If all relevant fingerprints match the previous successful
check, only status is written. On an extraction run, all six pinned files are
retrieved (no permanent raw-file cache), their sizes and blob hashes verified,
and the compact database built and tested. An unchanged canonical content hash
means no database change is needed, even if source files have changed.

The full test suite is intentionally conservative about upstream changes. A
failure, missing ordinary move translation, unresolved evolution link or more
than 10% decrease in a core catalog count blocks the candidate and preserves
previous successful state. Large legitimate upstream changes or revised
regression expectations require explicit review rather than bypassing tests.
Missing species translations use the Stage 7 fallback and do not by themselves
block the pipeline. Local tests can use the original four-file source archive;
remote runs require both English localization sources as well.

`state_branch.py` saves only `status.json` to an independent branch named
`database-state`, creating it automatically on the first successful default
branch run. The state commit is made without checking out or modifying `main`;
subsequent commits are normal fast-forward updates. No force pushes, source
files, generated databases, credentials or Android APKs are written to that
branch. The workflow uses the temporary repository `GITHUB_TOKEN` with
`contents: write` for this job only; the validation job is read-only. This
status history also provides regular repository activity, though GitHub's
60-day scheduled workflow inactivity rule should still be monitored.

**Publication is deliberately disabled in Stage 8.** The state tracks the last
validated candidate, not an installed or published database. No generated
catalog or raw Game Master is uploaded (including as workflow artifacts).
Candidate changes are marked `blocked-review-only`; matching content is marked
`no-content-change`. Public redistribution permissions and the remaining
form/availability policy must be addressed before a public data endpoint and
publication workflow are enabled. Future publication must compare with the
last published manifest, not just the last validated candidate, so a candidate
already validated in Stage 8 can still be published when approved.

### Local smoke test (no network, no changes to Git)

From the repository root:

```bash
review=$(mktemp -d /tmp/pokego-sync.XXXXXX)
python3 tools/game-master/sync_database.py \
  --sources "$HOME/pokego-sources.zip" --output "$review/first"
python3 tools/game-master/sync_database.py \
  --sources "$HOME/pokego-sources.zip" \
  --state "$review/first/status.json" --output "$review/second"
```

Expected first run: all 126 tests pass, `initial-candidate` and
`blocked-review-only`. Expected second run: `sources-unchanged`, `no-action`,
no database output or repeated tests. Local state cannot be pushed by
`state_branch.py`. Run the usual `extract.py` command to generate the full
research candidate if required.

### First hosted verification

Commit the Stage 8 code and both workflow files on `feat/game-master-database`,
then push. Open GitHub's Actions tab and inspect the Database validation run.
Do not merge failing validation. After review and merge to `main`, run
Check database updates manually with `force_extraction` unchecked twice. The
first successful run should create `database-state`; if the upstream files and
pipeline have not changed, the second run should skip extraction and only
record the successful check. If GitHub blocks workflow writes, check repository
or organization Actions settings; do not create or embed a personal token.
The hosted runs require actual GitHub network access and have not yet been
executed in the offline development environment.

## Stage 9: Database delivery contract (local preview)

The future dedicated `pokego-tools-data` repository will contain a small root
`manifest.json` and immutable `snapshots/<content-sha256>.json.gz` objects. A
publication will update the root manifest and add its referenced snapshot in
one ordinary Git commit. Keeping earlier objects avoids broken downloads if a
client reads an old manifest just before a new publication. The app will verify
compressed and uncompressed lengths, SHA-256 hashes, supported schema and
catalog relationships before replacing its installed database. Publication
dates are distinct from source change dates and check dates. Identical content
does not change the manifest or publication date. A later source check can
update check metadata in the independent state branch without replacing data.

Local preview (using a newly extracted candidate from `sync_database.py`):

```sh
python3 tools/game-master/delivery.py prepare --candidate /path/to/candidate --output /tmp/pokego-delivery-preview
python3 tools/game-master/delivery.py verify --directory /tmp/pokego-delivery-preview
```

Preview manifests have `status: preview-only` and `publishedAt: null`. The
verification command with `--published-only` rejects them. The program and
both Actions workflows **do not push, upload, or publish** this data. A future
publication integration must explicitly approve distribution, use a reviewed
candidate with no outstanding review items, retrieve pinned upstream sources,
and push only to the dedicated data repository. An initial empty repository
can be prepared independently. PokeMiners' repositories describe their data
as educational-use material owned by the respective rights holders; that is
not a redistribution license. Verify permission and the catalog availability
and form-label policy before enabling actual publication. No credentials are
needed for these previews. Do not commit generated files or share secrets.

## Stage 10: Cross-repository publication smoke test

`test-database-publication.yml` is manual-only and runs on the main branch of
`ValentinGuillon/pokego-tools`. It uses a dedicated write-enabled SSH deploy key
registered only on `ValentinGuillon/pokego-tools-data`; the corresponding private
key is the `DATA_DEPLOY_KEY` Actions secret in the source repository. Never
commit, print in CI logs, or distribute the private key. Revoke and replace it
if compromised. At Stage 10, the regular validation/monitoring jobs do not use it. Stage 11 permits the monitoring job to use it only after both publication gates pass.

The smoke test writes only `publication-test/manifest.json` and
`publication-test/fixture.json.gz` in the data repository. It does not read or
copy any Game Master or extracted Pokemon records. It makes a single normal
commit and push if the fixture is new, then downloads both files without
authentication from the resulting immutable commit and verifies them. A repeat
execution verifies the same files without making another commit. The synthetic
manifest is deliberately incompatible with the application database manifest.
The root application manifest and actual distribution gate remain untouched.

## Stage 11: Gated automatic publication

The weekly/manual `Check database updates` workflow now includes the real
publication path, but it is **disabled by default**. The first gate is a
repository Actions variable named `DATA_PUBLICATION_APPROVED`, with the exact
value `true`. Do not create or enable it until redistribution permission has
been established. Independently, the extraction audit must explicitly report
`publicationReady: true` and no pending review items. The current extractor
still reports `publicationReady: false` and a list of unresolved review items.
Setting the variable alone cannot enable publication. The monitoring workflow
continues running with the gate closed; no deploy key is used in that case.

The publisher checks the actual verified root manifest of the data repository,
not the last validated candidate hash from `database-state`. If content was
already validated but never published, it can force a new pinned extraction
and validation. If the published content already matches, it verifies the
existing publication without changing it. The data checkout must be clean,
point to the expected remote and match the current main tip. A new snapshot
and root manifest are committed together, with an ordinary fast-forward push;
all previous immutable snapshots and the synthetic test fixture are retained.
Public download verification uses an immutable commit URL, without credentials.
A failed push cannot change the prior public manifest. If verification fails
after a successful push, the commit is already complete; a later workflow run
will recheck it. The source-check status is written only after a successful
workflow, including when publication is deliberately blocked. Its review-only
status fields describe extraction, not the public publication: the root
manifest of the data repository remains the authority for published versions.
The scheduled and synthetic publication workflows share a concurrency group.

Local gate check (no network or credential needed for this command):

```sh
python3 tools/game-master/publish.py gate --status /tmp/pokego-delivery-preview-candidate/status.json
```

Use a status file from a pinned GitHub-source check for the gate command;
local source status is intentionally ineligible. With the variable absent,
expect `blocked-approval` on GitHub. All publication integration tests use a
small synthetic catalog and isolated local Git repositories, not the public
repository. No actual game data is published by the current workflows. The
separate synthetic publication test remains available to verify the deploy key.
