# Releasing

Pushing a tag builds, signs and publishes the APKs through `.github/workflows/release.yml`. The tag
is the only version input, so there is no version-bump commit.

| Tag | Kind | Source commit |
| --- | --- | --- |
| `vX.Y.Z` | final release | must be on `main` |
| `vX.Y.Z-rc.N` | pre-release, N 1 to 48 | any branch |
| `vX.Y.Z-beta.N` | pre-release, N 1 to 39 | any branch |

The version name is the tag without the `v`. The version code is `((X*100 + Y)*100 + Z)*100 + stage`,
with stage 99 for a final, `50 + N` for `rc.N` and `10 + N` for `beta.N`. The rules live in
`scripts/release-version.sh` and are tested by `task test:scripts`.

```bash
mise exec -- task --yes check
git tag vX.Y.Z && git push origin vX.Y.Z   # push the one tag, never --tags
```

The workflow refuses to publish unless both APKs carry the expected certificate, version name and
code, and the code is higher than the previous release's. Generated notes are only a changelog link
for work merged locally, so add notes afterwards with `gh release edit`.

## Building locally

Gradle reads `VERSION_NAME` and derives the code from it. Without it a build is `0.0.0-dev`, code 1,
which will not install over a published APK.

```bash
VERSION_NAME=1.6.0-beta.2 mise exec -- task build           # debug
VERSION_NAME=1.6.0-beta.2 mise exec -- task build:release   # signed if the key variables are set
```

Release signing uses `KEYSTORE_PATH` (set in `mise.toml`) plus `KEY_ALIAS`, `KEYSTORE_PASSWORD` and
`KEY_PASSWORD` from the git-ignored `.env.local.yaml`.

## GitHub secrets

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `base64 < meld-release-key.jks` |
| `ANDROID_KEYSTORE_PASSWORD` | the store password |
| `ANDROID_KEY_ALIAS` | the key alias |
| `ANDROID_KEY_PASSWORD` | the key password |
| `DEBUG_KEYSTORE_BASE64` | `base64 < ~/.android/debug.keystore` |

The expected certificate fingerprints are pinned in `release.yml`. If either key is replaced, update
them there; installed copies can then only update after an uninstall.
