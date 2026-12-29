# Privacy policy of Workout Tracker

This is the privacy policy of the Android app Workout Tracker, made by [Johboh](https://github.com/Johboh). It was last
changed on 29 December 2026.

**In short:** the app has no accounts, no ads and no analytics. What you log stays on your phone, and nothing is sent
to the maker of the app. If you run a Workout Tracker server of your own, the app sends your workouts there.

## What stays on your phone

- The workouts you log, with their sets, times and comments, your saved workouts and your own exercises.
- Your body weight, if you enter it, and your settings.
- What you import from a file. A file you export goes where you choose to save or share it.

- The diagnostics log, only if you turn it on in the settings: what you do in the app, the names and numbers in your workouts,
  the messages from a Concept2 monitor, and what the phone does with the app, such as its model, the screen and the
  connections going on and off. Comments, notes, your body weight, the chat and the address of your server are left out.

Other apps can't read this. The diagnostics log leaves the phone only when you save it as a file, share it, or send it to your
own server. It is not part of the backup, and you can delete it on the same page.

## Health Connect

Health Connect is the place on your phone where health apps share data. The app uses it only if you turn it on in the
settings. Each part has its own switch, and Android asks for your permission each time:

| What | What it is used for |
|---|---|
| Write exercise | Your workouts are saved there as exercise sessions, with the exercises, reps and rests |
| Write distance | The distance of rowing and other cardio sets goes with them |
| Write active calories | An estimate of the calories of a workout goes with it |
| Read weight | The latest weight from your scale becomes your body weight in the app |
| Read exercise | Activities that other apps saved in the last year are shown in your history |

The activities of other apps stay on this phone, are not part of the backup, and are removed from the app when you turn
the switch off. A body weight that was read is used like one you enter yourself.

Data from Health Connect is used only for these functions, which you can see in the app. It is not used for ads, not
sold, not used to judge whether you can get a loan or insurance, and not given to anyone else. Its use follows the
[Health Connect policy of Google Play](https://support.google.com/googleplay/android-developer/answer/9888170),
including the rules on limited use.

## What is sent, and where

**To your own Workout Tracker server**, only if you connect one: your workouts, saved workouts, own exercises and body
weight, what you import, and what you write in the chat. The connection is encrypted (`https://`). What happens with the
data there is up to you, as it is your own server. If you turned on the chat on your server, the server uses an AI
service that you chose there.

**To GitHub:** without a server, the app looks there about once a week for newer exercises. The version of the app that
you download from GitHub also looks there for a newer version of itself, which you can turn off in the settings. The
version from Google Play doesn't do that. As with any website, GitHub then sees your IP address
([GitHub's privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement)).
Nothing about you or your workouts is sent.

**To YouTube**, only when you tap a link to a video: it opens in the YouTube app or your browser.

Nothing is sold, and nothing is shared with anyone else.

## Other permissions

- **Bluetooth** (on Android 11 and older also **location**, which Android requires there for finding Bluetooth devices):
  only to connect to the monitor of a Concept2 machine, when you tap the button for it. The app never uses or stores
  your location.
- **Notifications:** the workout that is going on, with its timer.
- **Alarms and reminders:** so that a timer sounds on time when the screen is off.
- **Devices on your network:** only to reach your own server at home.

## Backup

If backup is turned on in Android, your settings and body weight are part of the backup of your phone in your Google
account. If you use the app without a server, your workouts, saved workouts and exercises are too. They are also copied
when you move to a new phone. The maker of the app has no access to either.

## Deleting your data

You can delete a workout in the app. Uninstall the app, or clear its storage in Android's settings, and everything it
keeps on the phone is gone. What it wrote to Health Connect stays there until you delete it in Health Connect. You can
delete the backup in the settings of your Google account. What is on your own server, you delete there.

## Children

The app is not made for children in particular, and the maker of the app gets no data from anyone who uses it.

## Questions and changes

For questions about privacy, [open an issue on GitHub](https://github.com/Johboh/workout-tracker/issues). Issues are
public, so leave out anything private. If this policy changes, the new text is on this page, and
[its history](https://github.com/Johboh/workout-tracker/commits/main/PRIVACY.md) shows what changed.
