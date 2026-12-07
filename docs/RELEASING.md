# Releasing Rothy

Releases are built by GitHub Actions when you push a tag such as `v1.0.0`.

## One-time setup: the release signing key

Android only installs an update if it is signed with the **same key** as the
installed app. Create the key once, keep it safe, and never commit it.

1. Create the key:

   ```bash
   keytool -genkeypair -v -keystore rothy-release.jks -alias rothy -keyalg RSA -keysize 4096 -validity 36500
   ```

2. Back up `rothy-release.jks` and its passwords somewhere safe, outside the
   repository. If you lose it, users must uninstall Rothy to get updates.

3. In the repository, open **Settings → Secrets and variables → Actions** and
   add these secrets:

   | Secret | Value |
   |---|---|
   | `ROTHY_KEYSTORE_BASE64` | output of `base64 -w0 rothy-release.jks` |
   | `ROTHY_KEYSTORE_PASSWORD` | the keystore password |
   | `ROTHY_KEY_ALIAS` | `rothy` |
   | `ROTHY_KEY_PASSWORD` | the key password |

## Publishing a release

From the GitHub website or app: open the **Actions** tab, pick **Release**,
tap **Run workflow**, enter a version such as `v1.0.0` and run it.

Or from a computer, push a tag:

```bash
git tag v1.0.0
```

```bash
git push origin v1.0.0
```

The workflow writes the version into `app/build.gradle` (and commits that
to `main`), runs the tests, builds a signed `Rothy-v1.0.0.apk` and
`rothy-v1.0.0.jar`, and attaches them to a new GitHub Release with
generated release notes.
