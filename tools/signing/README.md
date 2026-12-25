# Signing FOT with the owner's key

Android installs an update only when it is signed with the same key as the app on the phone. The debug builds
of CI use a new throwaway key on every run, so each of them needs the old app to be removed first, and removing
it deletes its data. One key that stays the same ends this.

The key belongs to the owner. It is made on the owner's device, it is not in this repository, and nobody needs
it to work on the code.

## Once

1. Run `tools/signing/make_key.sh` on your computer, or on the phone in Termux after `pkg install openjdk-17`.
   It makes the key and says what to keep and which two secrets to save on GitHub.
2. Keep the key file and its password in two safe places. If they are lost, the app can only be installed anew.

## Every version

1. GitHub > Actions > **Signed app** > *Run workflow*, on `main`.
2. Download `fot-signed-apk` when it is done and open the APK on the phone.
3. The summary of the run shows the fingerprint of the key. It must be the same every time.

## The first change to the signed app

The app that is on the phone now has another key, so Android refuses the signed one as an update.

- When the app on the phone has **Settings > Storage and integrity > Backup**: save a backup, remove the app,
  install the signed one, restore the file. The AI key is not in the backup and has to be entered again.
- When it is older than that: its data cannot be taken along, because a build with the backup would have to be
  installed over it.

From then on every signed version installs over the last one and the data stays. Save a backup before an update
anyway.

## On a computer, without GitHub

Put `keystore.properties` into the root folder of the project. Git ignores it.

```
FOT_KEYSTORE_FILE=/full/path/fot-release.p12
FOT_KEYSTORE_PASSWORD=...
```

Then `./gradlew :app:assembleRelease`. Without a key the release build still works, and its APK is unsigned.
