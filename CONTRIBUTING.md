# Contributing to Rothy

Thanks for helping! The most valuable contributions right now are
**compatibility reports**: tell us which apps clone well and which don't,
using the "An app doesn't work as a clone" issue form.

## Building

You need JDK 21 and, for the app, the Android SDK (`ANDROID_HOME` or
`sdk.dir` in `local.properties`).

```bash
./gradlew :cloner-core:test
```

```bash
./gradlew :app:assembleDebug :cloner-core:fatJar
```

For the end-to-end tests, put a few APKs in a folder and pass it in:

```bash
./gradlew :cloner-core:test -Dfixtures=/path/to/apks
```

## Code style

- Java, standard conventions: Javadoc on public classes and methods, lines
  under 100 characters, small single-purpose methods.
- `cloner-core` must keep running on Android 8 and later, so use only
  Java 11 APIs that exist there (no `InputStream.transferTo`, for example).
- New hooks go in `Hook.ALL` plus a matching method in `Spoof`. The test
  `runtimeProvidesEveryHook` checks that they agree, and a case in
  `SpoofRuntimeTest` should prove the new hook works.

## Scope

Rothy is for running multiple copies of apps and for privacy. Pull requests
that defeat app integrity checks, anti-fraud or licensing (for example
signature-check or Play Integrity bypasses) will not be accepted.
