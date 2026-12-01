# Recall for Android

An Android port of Recall, the flashcard app with no due dates. A memory model
predicts how likely you are to remember every card right now, and Recall always
shows the one you are closest to forgetting.

The desktop app's Rust core (`recall-core`) runs unchanged on the phone over
JNI: the RWKV-Instant and FSRS-6 memory models, the collection database, Anki
import, backups, and WebDAV sync. Predictions match the desktop's, and both
apps can share one sync folder. The interface is Jetpack Compose.

## Features

- **No due dates:** studied cards below your target recall (default 90%) are
  *in progress*; new cards come in only while fewer than a set number are in
  progress (default 8). Otherwise the card with the lowest predicted recall is
  shown.
- **Deck list:** a yellow badge shows how many cards in each deck are in
  progress. Leave decks out of **Study All Decks** from their menu.
- **Studying:** tap the card or **Show Answer**, then Again, Hard, Good, or
  Easy. Undo an answer, or suspend a card. With a hardware keyboard: Space,
  1–4, Ctrl+Z, and @, as on the desktop.
- **Native cards:** text formatting, images, sounds (played automatically),
  tables, hints, and clozes, without a web view.
- **Anki import:** `.apkg` and `.colpkg` files, with media and review history.
- **RWKV-Instant:** downloaded on request (checksums verified), never bundled.
  Without it, Recall uses FSRS-6.
- **Sync:** connect a WebDAV server in Settings. Sync runs every couple of
  minutes, when you return to the app, and after studying. The password is
  encrypted with a key kept in the Android Keystore.
- **Backups:** save a zip of the database and media.

## Build and install

Requires JDK 17 or later, the Android SDK (platform 37) and NDK
(29.0.14206865), Rust with the `aarch64-linux-android` target, and
[cargo-ndk](https://github.com/bbqsrc/cargo-ndk). The
[Recall](https://github.com/carterprince/recall) repository must be checked out
next to this one (`../recall`). Point `local.properties` at the SDK, then:

```sh
rustup target add aarch64-linux-android
cargo install cargo-ndk
./gradlew assembleRelease
adb install app/build/outputs/apk/release/app-release.apk
```

Gradle builds the Rust library (`native/`) with cargo-ndk before each build.

## License

Apache-2.0. The RWKV-Instant weights are not covered: see the model package's
`WEIGHTS-NOTICE.md` (personal and research use only).
