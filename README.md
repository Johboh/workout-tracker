# Workout Tracker

An Android app for logging strength and conditioning workouts. Everything is on your phone: there is no account and
no cloud. If you like, it syncs with a server of your own.

- Log sets, circuits and EMOMs, with rest timers, a plate calculator, records and suggested weights.
- Plan workouts, and take the numbers from last time along to the next.
- See your history, statistics and the muscles you worked.
- Fill in sets from a Concept2 RowErg, SkiErg or BikeErg over Bluetooth, and share workouts with Health Connect.
- A home-screen widget with what is up next.
- More than 700 exercises with instructions, and your own.
- Import and export your workouts as a CSV file.

<p>
  <img src="screenshots/home.png" width="19%" alt="The workouts, with the one that is up next">
  <img src="screenshots/workout.png" width="19%" alt="A workout with sets, the plates to put on and the rest timer">
  <img src="screenshots/progress.png" width="19%" alt="The history of an exercise: a chart, records and earlier sets">
  <img src="screenshots/muscles.png" width="19%" alt="The muscles an exercise works, and similar exercises">
  <img src="screenshots/history.png" width="19%" alt="The history, with a trophy where a record was set">
</p>

## Install

You need Android 8 or later.

1. Download the APK of the [latest release](https://github.com/Johboh/workout-tracker/releases/latest) on the
   phone and open it. Android asks once if your browser may install apps.
2. Open the app and start: it works without anything else.

The app looks for a newer version when you open it, and can install it itself (Android 9 or later). A setting
turns the check off. The app makes sure that the download is complete, newer, and signed with the same key as
the app you have.

To try new changes before they are released, choose Settings, About and updates, "GitHub, beta". You then get the
betas and the releases, whichever is newest. Android can't go back to an older version: if you choose
"GitHub, stable" again, you keep the beta until the next release.

The settings, the workouts and your exercises are part of Android's own backup, and move along to a new phone. With a
server only the settings are: the rest comes from the server.

### With a server

A [Workout Tracker server](https://github.com/Johboh/workout-tracker-backend) on a computer of your own adds a copy of
your workouts, a web page to see and edit them, exercise videos, suggestions of what to train, and a chat about your
training. You can connect it at any time: what is on the phone is sent to it.

In the app, open Settings, Server and sync, and enter the address of your server, such as
`https://workouts.example.com`. It has to be `https://`:
[how to get such an address](https://github.com/Johboh/workout-tracker-backend#an-address-for-the-app).
If the server is on your home network, Android 17 asks if the app may reach devices there. Allow it.

> [!NOTE]
> The phone has to be able to reach the server, wherever it runs. The server has no login: whoever can reach
> it can read and change everything. Read [its README](https://github.com/Johboh/workout-tracker-backend#readme) first.

### What the app connects to

- GitHub, for newer versions of the app when you open it (a setting turns that off), and without a server for newer
  exercises, about once a week. GitHub sees your IP address, as with any web page, and nothing about you or your
  workouts.
- Your server, if you have one.
- YouTube, when you tap a link to a video.

Nothing else is sent anywhere. The details are in the [privacy policy](PRIVACY.md).

## Build and test

Use JDK 21, or the one that comes with Android Studio:

```sh
./gradlew :domain:test :app:testDebugUnitTest :app:assembleDebug
```

The exercises come from [the server's repository](https://github.com/Johboh/workout-tracker-backend/tree/main/library).
The build downloads the version that is named in `gradle/exercises.properties` and checks it.

On Linux with Docker, nothing else has to be installed. This runs any Gradle command in a container, with the
Android SDK in `~/.android-build`:

```sh
tools/android-build/build.sh :domain:test :app:testDebugUnitTest :app:assembleDebug
```

| | |
|---|---|
| `domain` | The rules, in plain Kotlin: sessions, timers, records, the logged format |
| `app` | The Android app: Compose screens, Room database, sync |
| `e2e` | Tests that kill the app and start it again |

The debug build is an app of its own (`dev.johboh.workouttracker.debug`), so it never touches the data of the
real one.

### Tests on an emulator

Only on an emulator, **never on a phone you use**: Gradle's `connected…AndroidTest` tasks run on every device
that is attached and uninstall the app they tested. This script runs on one emulator only, after checking that
it is one. It reaches an emulator on another computer through an SSH tunnel to port 5038:

```sh
tools/android-build/emulator-test.sh              # the app's tests
WORKOUT_SERVER=https://workouts.example.com tools/android-build/emulator-test.sh --all    # and the e2e module
```

### Tests against a real server

These two only read. The other live tests (`LiveWorkoutTest`, `LiveTemplateTest`, `LiveChatTest`) write to the
server, so point those at one that holds nothing you need.

```sh
./gradlew :domain:test -Plive=true -PserverUrl=https://workouts.example.com
./gradlew :app:testDebugUnitTest -Plive=true -PserverUrl=https://workouts.example.com --tests '*LiveSyncTest*'
```

## Versions and releases

The version comes from git. The commit with the tag `v0.3.1` is version 0.3.1, and seven commits later it is
`0.3.1-dev.7`. A later build always counts as newer.

Every push to `main` is tested, and then signed and put in the
[pre-release `beta`](https://github.com/Johboh/workout-tracker/releases/tag/beta). That needs a change to the app,
and a line about it under `Unreleased` in [CHANGELOG.md](CHANGELOG.md). The app shows those lines when it offers the
update.

To make a release: move what is under `Unreleased` in [CHANGELOG.md](CHANGELOG.md) to the new version, commit,
and push a tag such as `v0.3.1`. GitHub then tests, builds and signs the app, and publishes the release.

### Google Play

The version for Google Play is a build of its own (`:app:bundlePlay`): Google Play updates it, so it doesn't look for
updates itself, and it asks before it uses exact alarms for the timers. A beta goes to the internal test there, and a
release to production, once Google has reviewed it. A beta is left out while Google reviews a release, because it would
end that review. The texts and pictures of the store page are in [fastlane](fastlane/metadata/android/en-US); they are
put in Play Console by hand.

### Updates from your own server

To try a build on a phone before it is on GitHub at all, choose Settings, About and updates, My server in the app, and
publish the build on your server:

```sh
WORKOUT_DATA=/path/to/the/server/data tools/publish-release.sh
```

`WORKOUT_DATA` can also be in a file `publish.env` in this folder; git ignores it.

### Signing

The signing key is not in this repository. A release build reads it from the first of these that exists; without
any of them the APK is not signed:

1. the file given with `-Pkeystore=<file>`
2. `keystore.properties` in this folder
3. `~/.android/workouttracker-release.properties`

```properties
storeFile=/path/to/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

Android only updates an app with a build signed with the same key. If you build your own version, it can't
update an app installed from the releases here, and the other way around.

On GitHub the key is in the secrets of the environment `release`, which only `main` and tags starting with `v` can
use: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. Only a step of its own gets them, which
signs the finished APK; Gradle never sees the key there. For Google Play there are also `PLAY_UPLOAD_KEYSTORE_BASE64`
and `PLAY_UPLOAD_PASSWORD`, a key that is only for uploading, and `PLAY_SERVICE_ACCOUNT`, the JSON key of a Google
service account that may publish the app. Without that one, nothing is sent to Google Play.

## Licence

[GNU Affero General Public License 3.0](LICENSE). Parts made by others are listed in
[THIRD_PARTY.md](THIRD_PARTY.md).
