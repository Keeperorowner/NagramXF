# GitHub releases updater

Builds can update themselves from the GitHub releases of a repository instead of the Telegram update channel. The
feature is off unless the build sets `GITHUB_UPDATE_REPO`; builds without it behave exactly as before.

When enabled, the app checks `https://api.github.com/repos/<repo>/releases/latest` once a day (can be turned off in
**About → Updates**) and on demand (**Check for updates**), downloads the APK that fits the device, verifies it and
installs it with `PackageInstaller`. The Telegram channel updater is not used in such builds.

## Build properties

| Property | Required | Meaning |
| --- | --- | --- |
| `GITHUB_UPDATE_REPO` | yes | `owner/repo` whose releases are checked. Empty disables the updater. |
| `GITHUB_UPDATE_ASSET_FILTER` | if the repository publishes (or may ever publish) more than one runtime flavor, and for APK names without an ABI | Case-insensitive part of the APK name that this build must pick, e.g. `-lite` / `-full` or `-normal-` / `-plugin-`. |
| `GITHUB_RELEASE_TAG` | no | Tag the build is published under, shown as the installed version in the update dialog (defaults to the version name). |

Each property is taken from the first of these sources that defines it, even with a blank value (so
`-PGITHUB_UPDATE_REPO=` turns the updater off whatever the other sources say):

1. a Gradle property: `./gradlew -PGITHUB_UPDATE_REPO=owner/repo ...`;
2. `local.properties`, or the base64 `LOCAL_PROPERTIES` environment variable, which replaces `local.properties`
   entirely when set;
3. an environment variable of the same name.

`GITHUB_UPDATE_REPO` is validated at configuration time. The updater is never active in debug builds.

## What a release must contain

The updater only looks at the release GitHub reports as **latest** (drafts and prereleases are ignored), through the
public API without a token, so the repository must be public.

- **APK assets.** Per flavor, either one APK per ABI with the ABI in its name (`...-arm64-v8a.apk`,
  `...-armeabi-v7a.apk`, `...-x86.apk`, `...-x86_64.apk`), and/or a `...-universal.apk`. The device's primary ABI is
  preferred, then the universal APK, then its other ABIs. An APK without an ABI in its name (such as canary's
  `-lite.apk` / `-full.apk`) is only picked when `GITHUB_UPDATE_ASSET_FILTER` leaves exactly that one APK. If several
  APKs fit equally, nothing is installed.

  The package name and signing key are the same for every flavor, so they cannot tell flavors apart: if the repository
  publishes, or may ever publish, more than one runtime flavor (even in separate releases), every build must set
  `GITHUB_UPDATE_ASSET_FILTER` to its own flavor.
- **`SHA256SUMS`.** An asset with that exact name, in `sha256sum` format, listing the APK under its asset name.
- **`versionCode N`.** A line with exactly this form in the release notes, equal to the `versionCode` of the APKs in the
  release. An update is offered only when it is higher than the installed version code.
- **The same signing key** as the installed app.

Before installing, the app checks the download size, the SHA-256 digest, and the APK's package name, version code and
signing certificates against the installed app.

GitHub rewrites some characters in asset names (the parentheses in `NagramXF-v13.4.4-abc1234(1255)-lite.apk`, for
example). Rename the APKs to `[A-Za-z0-9._-]` names first, then hash and upload those same files.

## Example: GitHub Actions

The job needs `permissions: contents: write` to create the release.

```yaml
      - name: Build
        env:
          LOCAL_PROPERTIES: ${{ secrets.LOCAL_PROPERTIES }}
        run: |
          ./gradlew :TMessagesProj:assembleNormalRelease \
            -PGITHUB_UPDATE_REPO="$GITHUB_REPOSITORY" \
            -PGITHUB_RELEASE_TAG="$GITHUB_REF_NAME"

      - name: Release
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          set -euo pipefail
          OUT=$RUNNER_TEMP/release
          mkdir -p "$OUT"
          CODE=
          for apk in TMessagesProj/build/outputs/apk/normal/release/*.apk; do
            badging=$("$ANDROID_HOME/build-tools/36.0.0/aapt2" dump badging "$apk")
            c=$(printf '%s\n' "$badging" | sed -n "s/^package: .* versionCode='\([0-9]*\)'.*/\1/p")
            [ -n "$c" ] && [ "$c" -gt 0 ] || { echo "no versionCode in $apk"; exit 1; }
            [ -z "$CODE" ] || [ "$CODE" = "$c" ] || { echo "APKs with different version codes"; exit 1; }
            CODE=$c
            # Safe asset name: keep the flavor/ABI suffix, drop the parentheses.
            name=$(basename "$apk" | tr '()' '..' | tr -c 'A-Za-z0-9._\n-' '_')
            cp "$apk" "$OUT/$name"
          done
          [ -n "$CODE" ] || { echo "no APK built"; exit 1; }
          (cd "$OUT" && sha256sum *.apk > SHA256SUMS)
          gh release create "$GITHUB_REF_NAME" "$OUT"/*.apk "$OUT/SHA256SUMS" --latest --title "$GITHUB_REF_NAME" \
            --notes "Release notes

          versionCode $CODE"
```

The version code has to grow with every release: it comes from `verCode` in `TMessagesProj/build.gradle`.
