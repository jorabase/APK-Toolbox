# Releasing this fork

This fork (`jorabase/APK-Toolbox`) builds in GitHub Actions on every push to
`main`, on pull requests, and on manual runs. Each run executes the unit tests
and uploads debug and release APKs as workflow artifacts. Pushing a `v*` tag
publishes a GitHub release, but only from signed release APKs.

## Release signing key

A release key is the identity of this fork: Android only installs an update
over an existing app when both are signed with the same key. Losing the key
means users cannot update in place and must uninstall first, losing app data.
Treat the keystore and its passwords like the keys to the project:

- Never commit a keystore, `keystore.properties`, or any password.
- Never paste a password, keystore, or API hash into chat or an issue.
- Keep an offline backup of the keystore and passwords in at least two places.

Generate a key once, on a computer you control:

```bash
keytool -genkeypair -v \
  -keystore apk-toolbox-release.jks \
  -alias apk-toolbox \
  -keyalg RSA -keysize 4096 -validity 10000
```

Then add these repository secrets in GitHub under
**Settings → Secrets and variables → Actions**:

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `base64 -w0 apk-toolbox-release.jks` |
| `ANDROID_KEYSTORE_PASSWORD` | the keystore password |
| `ANDROID_KEY_ALIAS` | `apk-toolbox` (or the alias you chose) |
| `ANDROID_KEY_PASSWORD` | the key password |

Without these secrets the workflow still builds installable debug APKs for
testing, leaves release APKs unsigned, and refuses to publish a release.

For a local signed build, create `keystore.properties` in the project root
(it is git-ignored):

```properties
storeFile=/absolute/path/to/apk-toolbox-release.jks
storePassword=...
keyAlias=apk-toolbox
keyPassword=...
```

After the first signed release, record the signing certificate SHA-256 in the
README verification section so users can verify fork builds:

```bash
apksigner verify --print-certs app-release.apk
```

## Telegram source credentials

Telegram channels as a source need the app's own Telegram API id and hash from
[my.telegram.org](https://my.telegram.org) → **API development tools**, created
with the maintainer's own Telegram account. Add them as repository secrets:

| Secret | Value |
| --- | --- |
| `TELEGRAM_API_ID` | the numeric api_id |
| `TELEGRAM_API_HASH` | the api_hash |

Without them the app builds normally and the Telegram source reports that it is
not available. For a local build, copy `telegram.properties.example` to
`telegram.properties` and fill it in; that file is git-ignored.

## Cutting a release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Push to `main` and confirm the **Android build** workflow is green.
3. Tag the release commit, for example `git tag v1.2.0 && git push origin v1.2.0`.
4. The workflow builds signed APKs and publishes them as a GitHub release.
   The app's self-update tracking points at this repository, so installed
   copies see the new release from here.
