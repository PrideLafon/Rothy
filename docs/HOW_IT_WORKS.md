# How Rothy works

Rothy clones an app by **rewriting its APK**, not by running it inside a
virtual container. Each clone is a normal, separately installed app. The
whole engine is about 3,000 lines of Java and runs on the phone itself.

```mermaid
flowchart LR
    A["Installed app<br/>base.apk + split APKs"] --> B["Manifest patcher"]
    B --> C["Dex patcher"]
    C --> D["+ Spoof runtime<br/>+ per-clone Cfg"]
    D --> E["Sign v2/v3<br/>zip-align"]
    E --> F["Install as<br/>com.app.clone1"]
```

## 1. Manifest patching

`AndroidManifest.xml` inside an APK is **binary XML (AXML)**: a string pool,
a resource-ID map and a stream of element chunks. Rothy has its own AXML
reader/writer ([`axml/`](../cloner-core/src/main/java/dev/rothy/cloner/axml)).
Parsing a real manifest and writing it back gives byte-identical output,
and the tests check this.

[`ManifestPatcher`](../cloner-core/src/main/java/dev/rothy/cloner/axml/ManifestPatcher.java)
then makes the clone installable next to the original:

| What | Why |
|---|---|
| `package` → `com.app.clone1` | Android treats it as a different app, with separate data. |
| `.MainActivity` → `com.app.MainActivity` | The code keeps its class names, so relative names must be expanded against the **old** package. |
| Provider authorities renamed | Two apps cannot own the same authority, or the second install fails. |
| App-defined `<permission>`s renamed | Same reason (`INSTALL_FAILED_DUPLICATE_PERMISSION`). |
| `taskAffinity`, global `process` names follow the package | Keeps clones in their own tasks and processes. |
| `sharedUserId` removed | Clones cannot share a user ID with anything. |
| `<queries>` left alone | It describes *other* apps. |
| Label replaced (app + launcher activities) | Every copy keeps the app's own name. The coloured icon tells copies apart. The number only lives in the package name (`com.app.clone2`). |

Attributes are matched by their **Android resource ID** (for example
`0x01010003` for `android:name`), not their text, so manifests with
obfuscated attribute names still work. When a new attribute name has to be
added, it is inserted into the resource-map range of the string pool, and
every string reference in the document is shifted to match.

## 2. Dex patching: identity spoofing

Rothy uses [dexlib2](https://github.com/google/smali) to rewrite the app's
bytecode. Every place the app reads a device identifier is redirected to a
small runtime that Rothy adds to the clone. This is real `dexdump` output
from the test suite.

**Before**: the app reads `Build.MODEL` directly:

```smali
0000: sget-object v0, Landroid/os/Build;.MODEL:Ljava/lang/String;
0002: invoke-virtual {v0}, Ljava/lang/String;.toUpperCase:()Ljava/lang/String;
```

**After**: the static field read becomes a call plus `move-result`:

```smali
0000: invoke-static {}, Ldev/rothy/rt/Spoof;.buildModel:()Ljava/lang/String;
0003: move-result-object v0
0004: invoke-virtual {v0}, Ljava/lang/String;.toUpperCase:()Ljava/lang/String;
```

Instance calls become static calls with the receiver as the first argument,
so the registers stay the same:

```smali
# before
invoke-virtual {v3}, Landroid/location/Location;.getLatitude:()D
# after
invoke-static {v3}, Ldev/rothy/rt/Spoof;.locGetLatitude:(Landroid/location/Location;)D
```

Branch offsets, try/catch ranges and switch payloads are fixed up by
dexlib2's `MutableMethodImplementation`. Hard-coded provider authorities
(`"com.app.files"`, `"content://com.app.files/..."`) are replaced in
`const-string` instructions so they match the renamed manifest.

Some apps take an authority from a string resource
(`android:authorities="@string/provider_authority"`) and read the same
resource in code. Rothy renames that string in `resources.arsc`, so the
manifest and the code agree. Others assemble the name while running
(`"com.app" + ".provider"`), which no build-time rename can see. For those,
`Uri.parse`, `Uri.Builder.authority`,
`ContentResolver.acquire(Unstable)ContentProviderClient` and
`PackageManager.resolveContentProvider` go through the runtime, which swaps
in the clone's name. Only authorities the clone itself renamed are
translated, so other apps' providers stay reachable. A **safe clone**
(`--safe`) skips this and all spoofing, which helps tell cloning problems
from spoofing problems.

Only the hook groups a clone needs are applied. A clone that only spoofs
its Android ID leaves every `Build.*` read untouched.

### What is redirected

| API | Runtime method |
|---|---|
| `Settings.Secure/Global/System.getString` (`android_id`, `device_name`, `bluetooth_*`) | `secureGetString`, `globalGetString`, `systemGetString` |
| `Build.MODEL`, `MANUFACTURER`, `BRAND`, `DEVICE`, `PRODUCT`, `FINGERPRINT`, `HARDWARE`, `BOARD` | `buildModel()` and similar |
| `Build.SERIAL`, `Build.getSerial()` | `buildSerial`, `buildGetSerial` |
| `WifiInfo.getMacAddress/getSSID/getBSSID`, `NetworkInterface.getHardwareAddress` | `wifi*`, `nifGetHardwareAddress` |
| `BluetoothAdapter.getAddress/getName` | `btGetAddress`, `btGetName` |
| `Location.getLatitude/getLongitude` | `locGetLatitude`, `locGetLongitude` |
| `AdvertisingIdClient.Info.getId` (Play services) | `adIdGetId` |
| `Uri.parse`, `Uri.Builder.authority`, `acquire(Unstable)ContentProviderClient`, `resolveContentProvider` | `uriParse`, `uriBuilderAuthority`, `crAcquire*Client`, `pmResolveContentProvider` |

## 3. The runtime and per-clone config

[`Spoof`](../cloner-runtime/src/main/java/dev/rothy/rt/Spoof.java) is
compiled to Java 8 bytecode and converted to dex with D8 at build time.
For each clone, Rothy **generates** a `dev.rothy.rt.Cfg` class directly
as dex, with the clone's values as `static final` constants. There is no
file I/O and no `Context` at runtime. A `null` value means "pass the real
value through", so behaviour is unchanged for anything not spoofed.

A small content provider (`dev.rothy.rt.CrashCatcher`) is added as the
first provider of the clone. Android creates providers before the app's own
code runs, so it is where the crash handler is installed and where a
clone's time zone (`TimeZone.setDefault`) and language are set. On Android
13+ the language goes through `LocaleManager.setApplicationLocales`, the
same per-app setting the system offers. On older versions each activity's
resources are switched as it is created.

The runtime is added as the next `classesN.dex` and picked up by Android's
native multidex.

## 4. Signing

The rebuilt APK keeps every entry's compression method, because
`resources.arsc` and native libraries must stay uncompressed. It drops the
old signature files and is signed with
[apksig](https://android.googlesource.com/platform/tools/apksig) using
v1/v2/v3 schemes. apksig also zip-aligns the APK, putting native libraries
on 16 KB page boundaries. The key is created once and reused, so a clone can
be updated in place and keep its data.

## How it is tested

- **Behavioural test**: a probe "app" that reads every identifier is
  compiled, converted to dex with D8, patched, converted back to JVM
  bytecode with dex2jar, and **executed** against Android test doubles.
  The test checks that spoofed values come through and non-spoofed values
  pass through.
- **Real APKs**: AndroidX APKs from Google's Maven repository are cloned in
  CI. The checks cover signature validity, manifest consistency, byte-exact
  AXML round trips, and `resources.arsc` and `.so` alignment.
- **Google's tools**: clones pass `apksigner verify`, `aapt2 dump badging`
  and `dexdump`.

## Known limits

- Apps that verify their own signature, or use Play Integrity, can detect
  a clone. Bypassing that is deliberately out of scope.
- Identifiers read through reflection, JNI or WebView are not redirected.
- Google sign-in and Firebase push are bound to the original package and
  signature.
- Android allows one active VPN per user profile, so cloned VPN apps can't
  all be connected at once.
