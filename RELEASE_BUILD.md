# Android release builds

Run commands from the repository root on the intended release branch. Set
`versions.code` and `versions.name` in `dependencies.gradle`. The version code
must be higher than the version already published in the target store. Both
stores use application ID `org.stepic.droid`.

## Google Play

Build the signed Android App Bundle using the `release` build type,
`signingConfigs.release`, and `IS_GOOGLE_PLAY=true`:

```bash
./gradlew bundleRelease
```

Artifact: `app/build/outputs/bundle/release/app-release.aab`.

Upload to the Google Play alpha track when deployment is authorized:

```bash
fastlane alpha
```

The lane in `fastlane/Fastfile` uploads the AAB to Google Play and sends Slack
notifications. It requires valid Google Play API credentials and access to the
application. Production rollout is handled separately in Play Console.

## RuStore

Build the signed APK with `releaseOldKeys`, which uses `signingConfigs.stage`
(the original production key) and sets `IS_GOOGLE_PLAY=false`:

```bash
./gradlew :app:assembleReleaseOldKeys
```

Artifact: `app/build/outputs/apk/releaseOldKeys/app-releaseOldKeys.apk`.
Upload manually through RuStore Console when authorized.

## Signing and troubleshooting

- Signing configurations are in `app/build.gradle`, with local signing inputs
  in `buildsystem/secret.gradle` and the existing keystore under
  `buildsystem/cert/`. Run `./gradlew :app:signingReport` to check the configured
  certificates. Share only public certificate fingerprints and keep passwords,
  private keys, API credentials, and webhook URLs out of logs and reports.
- If a release key, password, or alias is missing or invalid, obtain the approved
  existing signing materials from the project maintainers. Do not generate a
  replacement key or modify signing configurations without explicit approval.
- If the RuStore certificate differs, check that `releaseOldKeys` uses
  `signingConfigs.stage` and compare against the published APK. An incompatible
  signature prevents an in-place update. Recover the original signing key
  before submitting the release.
- Google Play may use separate upload and app signing keys. If Play rejects an
  AAB signature, compare the local `release` certificate with the upload key
  certificate in Play Console. APKs distributed by Google Play may carry a
  different app signing certificate. Confirm the actual store certificates
  before assessing compatibility across stores.
- For a version code conflict, check the latest published version in the
  target store, then update `dependencies.gradle` and rebuild.
- If Gradle cannot resolve dependencies, check the configured SDK/JDK versions,
  repository access, and private GitHub Packages credentials. Use `--offline`
  only when all required dependencies are already cached.
