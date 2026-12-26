# Murmur

A small Android podcast app. Kotlin, Jetpack Compose, Media3, Room and WorkManager. Android 8 and later.

## Build

    ./gradlew :app:assembleRelease      # app/build/outputs/apk/release/app-release.apk
    ./gradlew :app:testDebugUnitTest

Release builds are signed with `signing/murmur.jks`. Keep that folder: Android only installs an update over the
existing app when it is signed with the same key. The folder is not in git. Without it the build produces an unsigned APK.

## How it fits together

- `playback/PlaybackService.kt` plays audio and owns the media session. The database is the truth for the playing list
  and positions, and the player follows it.
- **Resuming from a headset.** Android moves a paused player out of the foreground after 10 minutes and may then stop the
  app. A later press on the play button goes to `ResumeReceiver`, which starts the service, and `onPlaybackResumption`
  loads the stored list, episode and position. This has no time limit while Murmur is the last app that played audio.
- **Play direction.** Going up the list uses a reversed ExoPlayer shuffle order (`ReverseOrder.kt`), so preloading and
  next and previous keep working. `data/Queue.kt` has the list rules.
- `net/Directory.kt` searches Apple, Podcast Index, fyyd and gpodder.net and folds duplicates by feed address.
- `download/Downloads.kt` downloads with WorkManager. `data/LocalFiles.kt` adds files and folders from the phone.
