# Auto Caller

Auto Caller schedules calls to selected contacts and rings your phone when each alarm is due.

## Features

- One-time alarms and weekly repeats on selected days.
- Automatic background calling when Android allows it, with a notification action as a fallback.
- A 2-minute snooze/retry interval, for up to three retries.
- A blurred lock-screen ringing screen with slide controls to snooze or stop.
- A silent notification showing the next upcoming alarm.

## Permissions

Grant Contacts, Phone, and Notifications permissions when prompted. For reliable scheduling and background behavior, also enable Exact Alarms, Display over other apps, Full-screen notifications (Android 14+), and the battery-optimization exemption in the in-app Permissions screen. Android may restrict background call launches; the call notification provides a **Call Now** action when needed.

The app also declares boot-receiver, wake-lock, vibration, and media-playback foreground-service permissions for alarm delivery and ringing.

## Install from GitHub Releases

1. Open the project's **Releases** page on GitHub and download `app-debug.apk` from the latest release.
2. Open the downloaded APK on your Android device. If prompted, allow your browser or file manager to install unknown apps.
3. Confirm installation, open Auto Caller, and grant the required permissions.

## Build

Use Android Studio with Android SDK Platform 36 and JDK 17 or newer, or run:

```bat
gradlew.bat assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. This build does not require a release signing keystore.
