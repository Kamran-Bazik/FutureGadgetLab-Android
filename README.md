# Future Gadget Lab for Android

The phone version of Future Gadget Lab. It keeps a list of our own builds and tells you, for each program, one of these:

- **Up to date**
- **Our new build is ready**
- **Developer is ahead, we need to build**
- **Could not check** (with the reason)

Our Android builds can be installed and updated from the app. Windows and Linux builds are shown with links, and can be saved to the phone's Downloads.

Needs Android 14 or newer.

## First start

1. Install the APK. Android asks once whether the app you opened it with may install apps. On a Samsung, Auto Blocker (Settings, Security and privacy) stops this until you switch it off.
2. Choose whether the app should check once a day. "No" is fine: pull the list down whenever you want to check.
3. Open the menu, **Import a list**, and pick a file. You see a preview first; nothing changes until you tap **Apply**.
4. For private repositories, add a token in **Settings** (below).

## Import and export

**Import** reads three kinds of files and recognises them by itself:

- `tracker.json` of the Windows program, as it is
- an export of this app
- an Obtainium export. Programs from GitHub and GitLab are taken over. Everything else, and every setting that has no place here, is listed for you.

**Merge** adds new programs and updates known ones; everything else stays. **Replace** makes the list equal to the file. In both cases you can untick single changes, and Settings can undo the last import.

**Export to a file** and **Share the export** write a file such as `FutureGadgetLab_2026-12-27_1630.json`. It holds the list only, never a token.

`tracker.json` does not say which Android app belongs to a program. For that, an entry needs our repository, and the package name (filled in by itself when you install from this app).

## GitHub token

Public repositories work without one, but then GitHub allows only 60 questions an hour, and each program takes one or two. Private repositories always need one.

1. On GitHub, signed in as the account that owns the repositories: Settings, Developer settings, Personal access tokens, Fine-grained tokens, Generate new token.
2. Repository access: all, or only the build repositories.
3. Repository permissions: **Contents: Read-only**. Nothing else.
4. Copy it, and paste it in the app's Settings with the name of the account.

A token covers one account. If the builds are spread over two accounts, make one in each.

The token is encrypted with a key that stays in the phone's Keystore, and is sent to `api.github.com` only.

## Installing one of our builds

The app downloads the APK, then checks its SHA-256, its package name, and that its signature fits the installed app. If one of these is wrong, it stops and says why. Then Android asks you, as always.

If the installed app is signed with another key (the original from the store, for example), Android cannot update it. You would have to uninstall it first, and that deletes its data.

Keep the app open during a large download. The screen stays on by itself.

## What it does not do

- No statistics, no ads. It talks to GitHub only, and to a GitLab server only if you allow that in Settings.
- It does not install anything by itself.
- It cannot see what is installed on the PC. After updating there, tap **I have this one now**.

## Building

`Build` in the Actions tab runs the tests and makes an unsigned APK. Signing happens in the private repository that has the key: `packaging/sign-future-gadget-lab.yml` goes there. A release needs the signed APK and its `SHA256SUMS.txt`.

The package name `io.github.kamran_bazik.gadgetlab` and the signing key must stay the same, or Android treats it as a different app. Raise `versionCode` in `app/build.gradle.kts` for every release.
