# Stage 14: Offline Android catalog

The schema-1 reader uses Android's built-in JSON API and the existing Python
compressed delivery contract. It preserves species, individual forms, shared
combat profiles, evolution edges, families, move groups, PvP/PvE move stats,
effects, type relations, and temporary variants. Search follows the Python
catalog's French-name, number, reviewed-form and family rules. English is a
fallback for untranslated species only. Unknown availability is not inferred.

## Local developer preview

From the Git checkout root, with the local source ZIP already available:

```sh
python3 tools/android/prepare_preview.py --sources "$HOME/pokego-sources.zip"
./gradlew :app:assembleDebug :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
```

The generator uses the existing extraction, 169-test validation suite, and
delivery verification. It requires the Git ignore rule before writing. It
writes only `app/src/debug/assets/pokego-db/`, which is excluded from Git and
release APKs. Do not distribute the generated debug APK or the extracted files.
Do not enable the publication gate. No source ZIP or real database is included
in Stage 14. The generated preview is optional for building from a clean clone;
without it, the temporary Home screen reports that the database is missing.
The debug app loads it on an IO dispatcher, then displays aggregate counts.
Release builds have no preview assets and reject `preview-only` manifests.
Stop any simultaneous Android build before regenerating local assets.

Android asset packaging treats filenames ending in `.gz` specially. Keep the
canonical delivery filename in `manifest.json`, but append `.bin` to the actual
snapshot filename in Android assets (both debug preview and test fixture).
The loader maps the validated delivery path to the packaged asset path only
when reading from AssetManager. The gzip bytes and hashes remain unchanged.
The preview generator migrates the matching legacy local `.gz` file after
verifying the replacement. Do not copy raw delivery `.gz` files into assets.

Instrumentation tests use a small synthetic schema-1 fixture under androidTest
assets (not included in the app APK). The additional real preview test checks
actual assets if generated locally and confirms the missing state otherwise.
The app checks both SHA-256 fingerprints, both size limits, gzip decoding,
manifest status/path/version, required fields and catalog relationships.
These checks ensure consistency/integrity, not authenticity from an untrusted
server. Network checks, atomic installation into private app storage, updates,
final UI are later stages. No internet permission or
credential has been added. Re-run the generator to refresh the local debug APK.

## Stage 15: Shared calculation engines

The `calculation` package is independent of Android UI and uses the loaded
catalog. No new dependency or database schema is needed.

- `TypeConfiguration.of` canonicalizes distinct dual types, so order never
  creates duplicate combinations. `TypeRelations` multiplies incoming type
  factors per configuration, gives outgoing factors per distinct attack type,
  and computes defensive (minimum) / offensive (maximum) coverage. Empty
  selections produce no results. Attack coverage targets single defending types.
- `Charging` follows `tools/game-master/mechanics.py` for ordinary PvP moves:
  exact integer fast-move uses and time in milliseconds, energy cap and
  leftover energy, from zero or a specified starting energy. The sequence
  returns null if the requested sequence cannot be reached. Zero gain is
  supported, including when enough energy is already stored. No charged move
  animation, opponent action, Rocket stun, switching, shield or buff simulation
  is included. Only Name Giver rounds the initial charge up to whole seconds.
- `ChargePairs` builds distinct compatible fast/charged pairs from explicit
  move groups, or accepts an independent custom pair from the selectable PvP
  library. The caller chooses groups; no availability is inferred.
- `CombatStats` adds IVs to base stats and applies the catalog's Shadow attack
  and defense factors without intermediate rounding. It exposes the legacy
  whole attack and average defense/stamina values (not level-scaled HP) and
  circled IV symbols. STAB-adjusted move power is separate from actual damage.
  The final nickname format and UI remain for later stages.

Run `./gradlew :app:testDebugUnitTest` for the calculation regression tests.

## Stage 16: Home, themes and navigation

The Home layout adapts the supplied reference screenshot to five tools. The
light palette remains yellow/blue; the navy/yellow dark palette is provisional.
Both app preferences are stored in private SharedPreferences, using the device
language and theme as defaults (unsupported languages default to English).
Language changes are immediate and limited to app UI labels. Use `appString`
inside the `AppStrings` scope for future translated UI text; catalog names and
system locale are unchanged. No extra dependencies are needed.

The shared overflow menu provides Home (from tools), theme, language and
read-only database information. The Home spinner indicates local loading only;
network updates, publication/install/check dates and changelog arrive later.
Route history survives activity recreation; Back pops one route and Return to
Home clears the stack. Tool-specific state and cross-tool links are not yet
implemented. The five tool bodies remain placeholders. No new database assets
or graphical resources are included.
