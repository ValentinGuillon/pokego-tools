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
final UI and combat formulas are later stages. No internet permission or
credential has been added. Re-run the generator to refresh the local debug APK.
