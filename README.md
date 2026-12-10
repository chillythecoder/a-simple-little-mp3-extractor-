# Mp3 extractor

A small Android app that converts an MP3 audio file into a standard 16-bit PCM WAV file.

## Build the APK
1. Install Android Studio (with Android SDK Platform 35) and JDK 17.
2. Open this folder in Android Studio.
3. Let Gradle sync.
4. Select **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. The debug APK will be at `app/build/outputs/apk/debug/app-debug.apk`.

You can also build from a terminal with Gradle installed:
`gradle assembleDebug`

## Use
1. Install and open **Mp3 extractor**.
2. Tap **Choose MP3** and select an audio file.
3. Wait for conversion.
4. Tap **Save WAV** and choose where to save it.

The app uses Android's built-in media decoder and the system file picker. It does not upload audio or require an account or storage permission.

Package: `com.chilly.mp3extractor`
Version: `1.0`
