# Podcasts

The app was called Murmur until 0.4, and the code still says so. The package name has to stay, or updates stop working.

A small Android podcast app. Kotlin, Jetpack Compose, Media3, Room and WorkManager. Android 8 and later.

## Build

    ./gradlew :app:assembleRelease      # app/build/outputs/apk/release/app-release.apk
    ./gradlew :app:testDebugUnitTest

Release builds are signed with `signing/murmur.jks`. Keep that folder: Android only installs an update over the
existing app when it is signed with the same key. The folder is not in git. Without it the build produces an unsigned APK.

## Release

Raise `versionCode` and `versionName` in `app/build.gradle.kts` in a commit called `Version 1.2.3: what is new`. When that
commit reaches `main`, `.github/workflows/release.yml` builds it, signs it and publishes it as a GitHub release. The commit
message becomes the release notes. Commits after it wait for the next version.

The workflow needs two repository secrets: `SIGNING_KEY` (`signing/murmur.jks` in base64) and `SIGNING_PASSWORD`.

## How it fits together

- `playback/PlaybackService.kt` plays audio and owns the media session. The database is the truth for the playing list
  and positions, and the player follows it.
- **Resuming from a headset.** Android moves a paused player out of the foreground after 10 minutes and may then stop the
  app. A later press on the play button goes to `ResumeReceiver`, which starts the service, and `onPlaybackResumption`
  loads the stored list, episode and position. This has no time limit while Murmur is the last app that played audio.
- **Play direction.** Each show remembers its own; New and Downloads play downwards. Going up the list uses a reversed ExoPlayer shuffle order (`ReverseOrder.kt`), so preloading and
  next and previous keep working. `data/Queue.kt` has the list rules.
- `playback/Streams.kt` makes streams seekable when a host doesn't state the length. `StreamTest.kt` plays from such hosts.
- `net/Directory.kt` searches Apple, Podcast Index, fyyd and gpodder.net and folds duplicates by feed address.
- **Moving from Podcast Addict.** `data/PodcastAddict.kt` reads its backup file and marks episodes played by id, audio
  address, or title and date. Nothing played in Murmur is undone.
- **Episode numbers** come from the feed, else from the titles. A show with neither is counted from its oldest episode.
- `Episode.isNew` marks what came out after subscribing, or was added to New by hand. Database changes need a migration in `MurmurDb` and a test in
  `UpgradeTest.kt`.
- `download/Downloads.kt` downloads with WorkManager. `data/LocalFiles.kt` adds files and folders from the phone.
- `update/Updates.kt` compares the newest GitHub release with the app, checks the download against GitHub's SHA-256 and hands
  it to Android's installer. `UpdateWork.kt` does so every night when nothing is playing. Android asks before installing when it
  has a reason to, and then the app shows a notice. `BuildInfo.VERSION` must match `versionName`, or it updates forever.
