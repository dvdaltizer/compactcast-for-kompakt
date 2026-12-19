# CompactCast for the Mudita Kompakt

A quiet podcast player, with optional AI that runs on your own keys. Made for E Ink, in black and white.

Made by Slow Pixels, not by Mudita.

## Get the app

It's in InkApps, Mudita's app store on the Kompakt, and at [slowpixels.com/compactcast](https://www.slowpixels.com/compactcast/). It's free.

## Build it

It's written in Kotlin with Jetpack Compose. You need JDK 17 and the Android SDK. Then run:

```
./gradlew assembleKompaktRelease
```

Without a key of your own, the build is signed with Android's debug key. An app you build yourself can't install over the one from InkApps or slowpixels.com, because the keys are different.

This is the code of version 1.0.68. I work on the apps privately and share the code here, so a few comments mention notes that aren't included.

## License

My code is under the [MIT license](LICENSE), © 2026 David Altizer. Other people's work in the app keeps its own license:

- **Speech recognition:** Vosk and its small English model, by Alpha Cephei, under Apache-2.0.
- **Libraries and fonts** are listed in [NOTICES.txt](app/src/main/assets/licenses/NOTICES.txt).

The license covers the code. It doesn't cover the Slow Pixels name, the app's name or its icon. If you publish your own version, give it a name and icon of its own.
