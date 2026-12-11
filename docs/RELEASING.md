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

## Test builds

Every push to `main` runs **Build APK**. It puts a signed APK on the
`latest-build` release, with one fixed link:

https://github.com/PrideLafon/Rothy/releases/download/latest-build/Rothy-latest.apk

The release page shows the build id (the GitHub run number), the version and
the commit. Each build has a higher version code, so Android installs it as an
update. The codes are:

| Build | Version code |
|---|---|
| Release 1.0.2 | `10002 * 100000` = 1,000,200,000 |
| Test build 27 on 1.0.2 | `10002 * 100000 + 27` = 1,000,200,027 |
| Next release 1.0.3 | `10003 * 100000` = 1,000,300,000 |

`app/build.gradle` keeps the short code (10002): F-Droid reads it. CI adds
the scale before it builds.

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
