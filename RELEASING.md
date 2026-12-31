# Releasing FingersOnFire

Adapted from openfilebot/haven-mobile's RELEASING.md. Releases are a signed
tag plus a GitHub release; the `android` workflow builds the APKs and uploads
them. Order matters — follow it exactly.

## Steps

1. Land the change on `main` and wait for the `android` run to go fully green
   (the `build` job: unit tests, debug + release builds for every ABI). A tag
   should never point at code whose `main` build is red.
2. Tag the commit — **signed, before anything else**:
   ```bash
   SHA=$(git rev-parse --short HEAD)
   git tag -s "v1.0.N-$SHA" -m "v1.0.N-$SHA — <one-line description>" HEAD
   git push origin "v1.0.N-$SHA"
   ```
   Tag scheme is `v1.0.<next>-<short-sha>` (see existing releases). Bump the
   last number by one from the latest release; it becomes `versionName`
   (`1.0.N`). `versionCode` is the workflow run number, set by CI, so it
   increases monotonically on its own. First release is `v1.0.0-<sha>`.
3. Create the release **immediately after pushing the tag** (use the full SHA
   — short SHAs are rejected as `target_commitish`). This repo's workflow
   also creates the release itself if it doesn't exist yet, so this step is
   belt-and-braces for notes/title, not a race:
   ```bash
   FULL=$(git rev-parse HEAD)
   gh release create "v1.0.N-$SHA" \
     --title "v1.0.N-$SHA — <one-line description>" \
     --notes "<what changed>" \
     --target "$FULL"
   ```
4. Watch the tag run and confirm every APK lands on the release:
   ```bash
   gh run watch <run-id> --exit-status
   gh release view "v1.0.N-$SHA" --json assets --jq '.assets[] | .name'
   ```
   Expect `fingersonfire-app-release.apk`, `…-arm64-v8a-release.apk`,
   `…-x86_64-release.apk`, and `fingersonfire-app-debug.apk`.

## Signing

Release builds are debug-signed until the owner adds a real keystore as CI
secrets — at which point no code change is needed: the workflow decodes the
keystore and `app/build.gradle.kts` picks it up from `FOF_KEYSTORE_*`
environment variables (local builds use `release.*` in `app/local.properties`
instead, as before).

To enable (one-time, owner-held):

```bash
keytool -genkeypair -v -keystore release.keystore -alias fingersonfire \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.keystore   # → secret FOF_KEYSTORE_BASE64
```

Add four repository secrets: `FOF_KEYSTORE_BASE64` (the base64 above),
`FOF_KEYSTORE_PASSWORD`, `FOF_KEY_PASSWORD`, `FOF_KEY_ALIAS`
(`fingersonfire` above). Back the keystore up offline outside CI/GitHub:
whoever holds it can update every installed copy, and losing it means
existing installs can never upgrade in place (they'd need to uninstall).
Until the secrets exist, "Decode release keystore" is a no-op log line and
artifacts stay debug-signed (installable, not Play-submittable). Note the
debug-signed first release still installs over later debug-signed releases,
but **not** over a future properly-signed one — owners who care should add
the keystore before wide distribution.

`git tag -s` needs a GPG/SSH signing key configured (`user.signingkey`);
without one, use an annotated tag (`git tag -a`) and say so in the release
notes — never let a missing key silently mint an unsigned tag.

## APK variants

The `android` workflow builds and (on tags) attaches four APKs:

| Name | What |
|---|---|
| `fingersonfire-app-release.apk` | Universal **release** APK (R8-minified, debug-signed pending a real keystore): every ABI in one file. The primary artifact. |
| `fingersonfire-app-arm64-v8a-release.apk` | arm64-only twin of the universal release APK — the one most phones should download. Same signing/minification. |
| `fingersonfire-app-x86_64-release.apk` | x86_64-only release APK, for a Googlebook/ChromeOS device or an emulator. |
| `fingersonfire-app-debug.apk` | Universal debug APK, attached alongside as a fallback. |

Split builds use `./gradlew -p app assembleRelease -Pabi=arm64-v8a` (or
`-Pabi=x86_64`; comma-separate for several). Without `-Pabi` the APK stays
universal. Each CI step stages its APK into `release-apks/` immediately,
because a later `-Pabi` invocation replaces, not adds to, the
`apk/release` output directory. All four share one `versionCode`/
`versionName`, passed by the workflow's "Determine APK version" step.

There is no emulator `startup-smoke` job in this repo (unlike haven-mobile);
the minified x86_64 build is at least compile- and unit-test-gated by the
`build` job. Consider adding one before trusting R8 output on a device.

## Why this order

- `gh release create` mints its own **unsigned** tag if the name doesn't
  exist yet. Creating the release first therefore blocks the signed tag
  (`Updates were rejected because the tag already exists`). Signed tag first
  avoids it.
- Haven-mobile's workflow only *uploads* to an existing release, so there
  the release must exist before the tag run finishes. This repo's `release`
  job creates-or-uploads (`gh release view … || gh release create …;
  --clobber`), so the race doesn't apply — but creating the release by hand
  right after the tag push still wins on notes and title.
