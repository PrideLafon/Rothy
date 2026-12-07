# Getting Rothy into F-Droid

F-Droid builds every app itself from the source code, then signs it with
its own key. Rothy is ready for that: it is MIT-licensed, uses only free
libraries, has no trackers, and the store text is in `fastlane/`.

## 1. Publish the version F-Droid will build

Run **Actions → Release → Run workflow** with `v1.0.2`. That creates the
`v1.0.2` tag that the recipe below points to. (Releases before `v1.0.2`
kept the version outside `app/build.gradle`, so F-Droid can't build them.)

## 2. Add screenshots (recommended)

Put 2–6 PNG screenshots from your phone in
`fastlane/metadata/android/en-US/images/phoneScreenshots/` named `1.png`,
`2.png`, ... F-Droid shows them on Rothy's page.

## 3. Submit the recipe

1. Create a free account on [gitlab.com](https://gitlab.com).
2. Fork <https://gitlab.com/fdroid/fdroiddata>.
3. In your fork, add the file `metadata/dev.rothy.app.yml` with the
   contents of [`fdroid/dev.rothy.app.yml`](fdroid/dev.rothy.app.yml).
4. Open a merge request to `fdroid/fdroiddata` titled
   `New app: Rothy`. Fill in its checklist.

F-Droid's bots build the app, and volunteers review it. Answer their
questions in the merge request. Review usually takes a few weeks.

After it is merged, new versions appear in F-Droid by themselves: F-Droid
checks for new `v*` tags and reads the version from `app/build.gradle`,
which the Release workflow updates.

## Signing

F-Droid signs its build with F-Droid's key, which differs from the key of
the GitHub releases. Android won't install one over the other, so someone
switching between them must uninstall Rothy first. Clones are not affected:
they are signed with a key inside Rothy, which **⋮ → Back up key &
identities** saves and **Restore backup** brings back.

(F-Droid can ship the developer-signed APK instead, if its build matches the
GitHub one byte for byte. That is a possible later step.)
