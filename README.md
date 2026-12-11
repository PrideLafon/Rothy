<p align="center">
  <img src="docs/assets/banner.svg" alt="Rothy: clone any Android app, give every copy its own identity" width="100%">
</p>

<p align="center">
  <a href="https://github.com/PrideLafon/Rothy/actions/workflows/build.yml"><img src="https://github.com/PrideLafon/Rothy/actions/workflows/build.yml/badge.svg" alt="Build"></a>
  <a href="https://github.com/PrideLafon/Rothy/releases/latest"><img src="https://img.shields.io/github/v/release/PrideLafon/Rothy?color=5B3FD9&label=download&include_prereleases" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/root-not%20needed-FFB938" alt="No root needed">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue" alt="MIT license"></a>
  <a href="https://github.com/PrideLafon/Rothy/stargazers"><img src="https://img.shields.io/github/stars/PrideLafon/Rothy?style=flat&color=FFB938" alt="Stars"></a>
</p>

<h3 align="center">Run two WhatsApps. Three game accounts. A work and a personal copy of anything.<br>Each one thinks it's on its own phone.</h3>

<p align="center">
  <a href="https://github.com/PrideLafon/Rothy/releases/latest"><b>⬇️ Download the APK</b></a> ·
  <a href="#-quick-start">Quick start</a> ·
  <a href="docs/HOW_IT_WORKS.md">How it works</a> ·
  <a href="#-faq">FAQ</a>
</p>

---

**Rothy** is a free, open-source Android app cloner. Pick any installed app,
tap **Clone & install**, and you get an independent copy with its own data,
its own launcher name, and, if you want, its own **device identity**: a
different Android ID, phone model, serial number, MAC addresses, advertising
ID and GPS location.

No root, no virtual container, no ads, no subscription. Clones are real apps,
so they start fast and run at full speed.

<p align="center">
  <img src="docs/assets/demo.svg" alt="Rothy making three clones, each reporting a different phone" width="88%">
</p>

## ✨ Features

<table>
<tr>
<td width="50%" valign="top">

### 📱 Unlimited clones
Make as many copies of an app as you like: `com.app.clone1`, `clone2`, … Each
one has separate storage, logins and notifications, and its own icon colour so
you can tell them apart.

### 🎭 A new identity per clone
Android ID · device model and fingerprint · serial · Wi-Fi and Bluetooth MAC
· device name · advertising ID · GPS location · language · time zone. Pick
values or let Rothy roll random ones.

### 🧠 Remembers who each clone is
Identities are saved. **My clones** shows every clone and flags the ones whose
original app has updated; **Update all** rebuilds them, keeping their data
**and** making them look like the same phone.

</td>
<td width="50%" valign="top">

### 🧩 Works with modern Play Store apps
Handles split APKs (base + `split_config.*`), `.apks` and `.xapk` bundles,
multidex and native libraries.

### 📲 Runs on your phone
Cloning happens on the device, with no PC needed. There's also a command-line tool
for PCs, CI or Termux.

### 🩺 Crash reports and backups
Clone crashes land in Rothy with a one-tap GitHub report. Back up the signing
key and identities as one encrypted file.

### 🔍 Open and inspectable
About 3,000 lines of Java, with tests that **execute** the patched bytecode.
No telemetry, no network access.

</td>
</tr>
</table>

### Device presets

`Pixel 8` · `Galaxy S24` · `Galaxy A54` · `Xiaomi 13` · `OnePlus 12` · `TECNO CAMON 20` · `Infinix NOTE 30`

## 🚀 Quick start

### On your phone

1. Download **`Rothy-vX.Y.Z.apk`** from [Releases](https://github.com/PrideLafon/Rothy/releases/latest) and install it.
2. Open Rothy and tap the app you want to clone.
3. Choose a clone number, a name and an identity (or keep the random one).
4. Tap **Clone & install**. The first time, Android asks you to allow Rothy to install apps.

Want the newest build from `main` instead? Every push builds one automatically:
[download `Rothy-latest.apk`](https://github.com/PrideLafon/Rothy/releases/download/latest-build/Rothy-latest.apk).

To **update a clone**, tap it in Rothy's list (it has a `CLONE` badge). Rothy
rebuilds it from the current original with the same identity and key, and
its data is kept.

### On a computer

You need Java 17 or newer and the APKs from your phone (`adb shell pm path <package>`, then `adb pull`).

```bash
java -jar rothy.jar clone base.apk split_*.apk --count 3 --label "Chat" --random-identity
```

```bash
adb install-multiple clones/com.example.chat.clone1*.apk
```

<details>
<summary><b>All command-line options</b></summary>

```text
rothy clone <base.apk> [split.apk...] [options]
  -o, --out DIR          output folder (default: clones)
  -n, --number N         clone number (default 1)
  -c, --count K          make K clones numbered N, N+1, ...
  -p, --package NAME     explicit package name (single clone only)
  -l, --label TEXT       launcher name (number appended with --count)
  --random-identity      random Android ID, serial, MACs, ad ID, device model
  --reset-identity       ignore the saved identity
  --no-crash-reporter    don't add the crash catcher
  --allow-backup         keep Android backup on (off by default, see FAQ)
  --icon-color C         auto (a colour per clone), none or #RRGGBB
  --safe                 fewest changes: no spoofing, no runtime renaming
  --android-id HEX|random
  --device PRESET        pixel8, galaxy-s24, tecno-camon20, ... (rothy presets)
  --model / --manufacturer / --brand / --fingerprint TEXT
  --serial TEXT|random
  --wifi-mac MAC|random  --wifi-ssid NAME  --wifi-bssid MAC
  --bt-mac MAC|random    --bt-name NAME    --device-name NAME
  --ad-id UUID|random
  --location LAT,LNG
  --language TAG         app language: fr, en-GB, pt-BR, ...
  --time-zone ID         Europe/Paris, America/New_York, ...
rothy info <app.apk>      what a clone would change
rothy presets             list device presets
```

</details>

## ⚙️ How it works

Rothy rewrites the APK itself. It doesn't run apps inside a sandbox.

```mermaid
flowchart LR
    A["📦 Installed app<br/>base + split APKs"] --> B["📝 Manifest patcher<br/>new package, providers,<br/>permissions, label"]
    B --> C["🔧 Dex patcher<br/>redirect identity APIs"]
    C --> D["🎭 Spoof runtime<br/>+ per-clone config"]
    D --> E["🔏 Sign v2/v3<br/>+ zip-align"]
    E --> F["✅ Installed as<br/>com.app.clone1"]
```

For example, a read of `Build.MODEL` in the app's code becomes a call into
Rothy's runtime. This is real `dexdump` output:

```smali
# before
sget-object v0, Landroid/os/Build;.MODEL:Ljava/lang/String;
# after
invoke-static {}, Ldev/rothy/rt/Spoof;.buildModel:()Ljava/lang/String;
move-result-object v0
```

👉 **[Read the full technical write-up](docs/HOW_IT_WORKS.md)**: binary XML
patching, bytecode rewriting, the generated config class, and how it's tested.

### Repackaging vs. virtual-space cloners

| | Rothy (repackaging) | Virtual-space cloners |
|---|---|---|
| Speed | Native: each clone is a real app | Extra layer between the app and Android |
| Survives Android updates | Yes, it uses only public APIs | Often breaks on new Android versions |
| Separate notifications, permissions, battery stats | ✅ | Shared with the host app |
| Apps that check their own signature | ❌ Detected | Usually work |

## ❓ FAQ

<details>
<summary><b>Does it need root?</b></summary>
No. Clones are installed like any app you download.
</details>

<details>
<summary><b>Can I clone VPN apps?</b></summary>
Yes, and each clone can keep its own servers and settings. But Android allows
only <b>one connected VPN per user profile</b>, so starting one disconnects the
other. To run two at once, put one in a work profile (for example with Shelter
or Island). Open-source VPNs (WireGuard, OpenVPN for Android, v2rayNG) are the
best candidates.
</details>

<details>
<summary><b>Which apps won't work?</b></summary>
Apps that check their own signature or use Play Integrity, such as many
banking apps and some games, will notice they've been cloned. Google sign-in
and push notifications may also fail in clones, because they're tied to the
original package and signature. Please
<a href="https://github.com/PrideLafon/Rothy/issues/new?template=app-compatibility.yml">report what works and what doesn't</a>.
</details>

<details>
<summary><b>Play Protect warns me. Is it safe?</b></summary>
Play Protect warns about any app installed from outside the Play Store. Rothy
is open source, with no network access and no trackers. The release APKs are
built from this repository by
<a href=".github/workflows/release.yml">GitHub Actions</a>.
</details>

<details>
<summary><b>I uninstalled Rothy and now can't update my clones</b></summary>
Clones are signed with a key that lives inside Rothy. If Rothy is uninstalled
the key is gone, and Android only accepts updates signed with the same key.
Back up before that happens: <b>⋮ → Back up key &amp; identities</b> saves the
key and every clone's identity in one password-encrypted file (AES-256-GCM).
Restore it in a fresh Rothy install and your clones update as before. Without a
backup, uninstall the old clones and make new ones.
</details>

<details>
<summary><b>How do I get a completely fresh clone?</b></summary>
Make a new clone: Rothy picks a clone number that was never used, so the app
is brand new to Android and to the app's servers. If you re-make a number you
uninstalled, Rothy gives it a new identity by default (untick <b>Forget saved
identity</b> to bring the old one back). Clones also have Android backup turned
off, so a re-made clone never gets the old clone's data or logins restored.
Some apps keep you signed in on their servers or through your Google account;
use the app's own <b>Log out</b> before uninstalling to end that.
</details>

<details>
<summary><b>A clone keeps crashing. What do I do?</b></summary>
First try a <b>Safe clone</b> (a switch on the clone screen, or <code>--safe</code>).
It keeps changes to the minimum: no fake identity. If the safe clone works,
spoofing is the cause, so please say so when you report it. Clones carry a small crash catcher. When one crashes, the stack trace shows up
in Rothy under <b>⋮ → Crash reports</b>, with a button that opens a ready-filled
GitHub issue. Nothing is sent anywhere unless you tap it. Some apps refuse to
run when re-signed (banking apps, some games and social apps check their
signature); Rothy does not bypass those checks.
</details>

## 🗺️ Roadmap

- [x] Clone engine: manifest + dex patching, split APKs, signing
- [x] Per-clone identity: Android ID, Build, serial, MACs, ad ID, location
- [x] Android app with on-device cloning and installs
- [x] Command-line tool and CI
- [x] Emulator device tests on Android 10 and 14
- [x] Crash reports from clones
- [x] Encrypted backup of the signing key and identities
- [x] Provider names the app builds while it runs are renamed too
- [x] Safe clone mode for troubleshooting
- [x] Language and time zone per clone
- [x] Clone manager with "Update all"
- [x] A different icon colour for each clone
- [ ] Install through Shizuku (no confirmation dialogs)
- [ ] Per-clone storage redirection for shared-storage folders
- [ ] F-Droid release (ready to submit: see [docs/FDROID.md](docs/FDROID.md))
- [x] French translation 🇫🇷
- [ ] More translations (contributions welcome)

## 🤝 Contributing

Bug reports, compatibility reports and pull requests are welcome. See
**[CONTRIBUTING.md](CONTRIBUTING.md)**. If Rothy saved you from buying a second
phone, **a ⭐ helps other people find it.**

## ⚖️ Responsible use

Rothy is for running your own accounts side by side and for protecting your
privacy from apps that fingerprint your device. Cloning an app may break its
terms of service, and using fake identities to commit fraud or evade bans is
on you. Rothy deliberately does **not** bypass signature checks, Play
Integrity or other anti-tamper protections.

## 📄 License

Rothy is released under the [MIT License](LICENSE).

---

<p align="center">
  <img src="docs/assets/logo.svg" width="48" alt=""><br>
  Made by <a href="https://github.com/PrideLafon">@PrideLafon</a>
</p>
