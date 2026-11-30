# CardLAB

CardLAB is an independent Android companion for personal Yoto Make Your Own playlists. Connect a Yoto account to browse and search your playlists, or copy a link from your own linked MYO card without signing in. The app supports read-only NFC inspection, guarded writing to compatible 48-byte MIFARE Ultralight EV1 cards, batch copies, and local write history.

Direct writing is experimental and requires a blank generic card. A verified write confirms the card's memory. Test playback separately on your Yoto.

## Build and test

Use JDK 17 and Android SDK 35 with Build Tools 35.0.0.

```sh
tests/run.sh
./gradlew :app:assembleDebug :app:assembleRelease :app:lintDebug :app:lintRelease :app:testDebugUnitTest
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Distribution builds must retain the same signing key across releases. See [UPDATES.md](UPDATES.md) for release setup. NFC memory policy incorporates `TagMemory.java` and its tests from [Dovie Weinstock's Yoto Card Copier](https://github.com/DovieW/yoto-card-copier/tree/43c67bb36b58670d39301bc91b23842991fd1141) under the [MIT license](app/src/main/assets/licenses/nfc-mit.txt).

## Device acceptance

- Sign into a live Yoto account, verify playlist artwork and duration, relaunch, test refresh and offline access, then verify sign-out clears saved playlists. The OAuth registration must allow `user:content:view` and `offline_access` for `com.cardlab.android://callback`.
- On a Samsung NFC device, copy a linked personal MYO card to a separate generic MF0UL11 and verify playback on the Yoto Mini. Exercise source protection, explicit overwrite, removal during writing, same-card recovery, and batch rearming. A generic blank card is initialized by permanently setting its NFC format bits during the first verified write.
- Test experimental direct writing on a separate blank card. Even a successful byte-for-byte read-back leaves playback unconfirmed.
- Install a signed build and upgrade through CardLAB to a higher version code with the same signer. Exercise offline checks, interrupted downloads, Android's installation permission, cancellation, activity recreation, and preservation of sign-in, settings, and history.
