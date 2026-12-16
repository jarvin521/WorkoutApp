# Press On

Press On is a local-first Android workout tracker with a phone app and a Wear OS companion. Workout history stays on the phone unless you choose to back it up to a document provider such as Google Drive.

## Features

- Track Strength, Ride, Run, Walk, and Cardio workouts from the watch. Starting from the phone opens the selected workout on the watch.
- Record heart rate during workouts. Runs and walks can also record a GPS route when location permission and GPS are enabled.
- Sync completed watch workouts to the phone over the Wear OS Data Layer.
- View workout history, heart-rate charts and zones, and maps for workouts with route samples.
- Browse a Sunday-first monthly calendar, streaks, and achievements. Deleting a workout also removes its samples and updates calendar, streak, and achievement calculations.
- Create a JSON backup containing workouts, heart-rate samples, and route points, and restore from a backup file.

## Build the APKs

Open the project in Android Studio with Android SDK 35 and a Java 17 JDK. From the project root, build both debug APKs with:

```powershell
.\gradlew.bat :app:assembleDebug :wear:assembleDebug
```

The APKs are written to:

- Phone: `app/build/outputs/apk/debug/app-debug.apk`
- Watch: `wear/build/outputs/apk/debug/wear-debug.apk`

In Android Studio, you can also build an APK from the selected module using **Build > Build Bundle(s) / APK(s) > Build APK(s)**. For direct development installs, select the phone or watch in the device menu and click **Run**.

Install the phone APK on the phone and the Wear APK on the watch. The watch can be connected over USB when supported or through **Settings > Developer options > Wireless debugging**. For wireless ADB, pair using the pairing address and code shown by the watch, connect using its Wireless debugging address and port, then install the APK:

```powershell
adb pair <WATCH_IP>:<PAIRING_PORT>
adb connect <WATCH_IP>:<DEBUG_PORT>
adb -s <WATCH_IP>:<DEBUG_PORT> install -r .\wear\build\outputs\apk\debug\wear-debug.apk
```

## Set up Drive backups

On the phone, open **History** and scroll to **Backup**:

1. Tap **Choose Drive backup file**. In Android's file picker, choose Google Drive, open the folder for backups, and create the suggested `PressOn-backup.json` file.
2. Press On saves access to that file and queues an initial backup.
3. Press On schedules a full backup about once per day when an unmetered network is available, usually Wi-Fi. Android may defer background work, so use **Back up now** when you want an immediate attempt. The card shows the last successful backup time and any backup issue.
4. To restore, tap **Restore from backup** and choose a Press On JSON backup. Restore adds workouts not already present and keeps existing workouts.

The backup file includes workout summaries, heart-rate samples, and GPS route points. It is readable JSON; keep its Drive permissions private. Each scheduled backup replaces the selected file with the current workout history, so workouts deleted before a later backup won't be present in that newer snapshot. Android's own Auto Backup is also enabled as a separate, system-managed fallback, but its timing and destination are controlled by Android.

If the backup file is moved or deleted, choose a new backup file in the History screen. Automatic backups can be stopped there as well.

## Watch notes

The Wear OS app requests heart-rate and activity permissions. Run and Walk also request location permission and require GPS to be enabled. Route and heart-rate samples sync to the phone when the watch and phone reconnect. Viewing map tiles requires an internet connection.

The phone and watch builds are separate APKs and should be installed on their corresponding devices. Both apps use the same application ID and should be built with the same signing key so the Wear OS Data Layer can connect them. Debug APKs built on the same development setup use Android Studio's debug signing key.
