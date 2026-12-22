# NightDream NINI

A fork of [NightDream](https://github.com/firebirdberlin/nightdream) focused on radio alarms,
Wi-Fi management and everyday use. The `noGms` build runs without Google Play Services and
installs alongside the original app.

[![Download APK](https://img.shields.io/badge/Download-NightDream_NINI_APK-238636)](https://github.com/NINI1988/nightdream/releases/latest/download/app-noGms-release.apk)
[Release notes](https://github.com/NINI1988/nightdream/releases/latest)

## What's different?

- **Wi-Fi** can turn on before a radio alarm and stay connected while you switch stations.
  After the alarm, you can restore the previous Wi-Fi state, leave it on or turn it off.
- **Radio alarms** switch to a local alarm tone if playback fails. The Antenne Münster
  playlist adds local news and returns to live radio after snoozing.
- **Alarm controls** include a dark analog time picker and tap-to-toggle alarm rows.
  Changing an alarm shows how long you can sleep. Power naps snap to five-minute steps.
- **Web radio** has larger controls and shows connection status. Swiping to adjust the
  volume stops the radio from fading in further.
- **Display** options include Wi-Fi status, date on tap, a second-tap brightness boost
  and customizable menu buttons. The clock and date also render more sharply when enlarged.
- **Development** includes automated builds, APK releases and extra tests for alarms and Wi-Fi.

## Original NightDream

Open-source clock, screensaver & radio with dynamic brightness & custom features. Trusted and actively developed since 2013.

<div align="center" style="display: flex; gap: 12px; justify-content: center; align-items: center;">
  <a href="https://play.google.com/store/apps/details?id=com.firebirdberlin.nightdream">
    <img src="docs/google-play-badge.png" height="75" alt="Google Play">
  </a>
</div>

[![Digital Clock & Night Clock Downloads](https://www.appbrain.com/shield/com.firebirdberlin.nightdream.svg)](https://www.appbrain.com/app/digital-clock-night-clock/com.firebirdberlin.nightdream)

![image](docs/demoxl.png)

An open-source desk clock and screensaver, perfect for day and night. Actively maintained and refined since 2013, it shows a digital clock with auto-brightness, battery level, date, and notifications. Night mode offers a dark display (pure black on AMOLED). Adjust font size with a two-finger zoom.

## Customizable Design
Adapt colors, fonts, and analog watch faces. Resize the clock with a two-finger zoom.

## Widgets
Add a clock widget to your home screen.

## Screensaver (Daydream)
Use as a screensaver on Android 4.2+. The screen can turn off at night and reactivate based on light or sound.

## Alarms & Radio
Set quick alarms with a swipe. Listen to internet radio stations and use them for your alarm. The app can manage Wi-Fi for uninterrupted streaming.

## Smart Home Integration
Connect to your AVM smart home environment.

## Battery Status
See the estimated time until fully charged.

## Notifications
Display notifications from your favorite apps (requires Notification Access).

## Weather
Show current weather and a 5-day forecast from providers like OpenWeatherMap, Bright Sky, and Met.no.

## Extra Features
* Built-in flashlight.

## In-App Backup & Restore
Settings and alarms can also be exported and imported directly within the app via .ndb files in **Settings > Backup & Restore**.

## Open Source & Donations
Nightdream is free, open-source software. The source code is available for review. Support development through donations.

<div style="text-align: center;">
<a href="https://www.buymeacoffee.com/firebirdberlin"><img alt="Buy Me A Coffee" src="https://img.shields.io/badge/Buy%20Me%20A%20Coffee-firebirdberlin-orange?style=for-the-badge&logo=buymeacoffee" height="30"></a>
<a href="https://github.com/sponsors/firebirdberlin"><img alt="GitHub Sponsors" src="https://img.shields.io/badge/GitHub%20Sponsors-firebirdberlin-purple?style=for-the-badge&logo=github" height="30"></a>
</div>

## Permissions Explained
* **FOREGROUND_SERVICE:** Play radio in the background.
* **READ_CALENDAR:** Access calendar events to highlight them on the clock.
* **MODIFY_AUDIO_SETTINGS:** Silence device in night mode.
* **WAKE_LOCK:** Keep screen on or wake device for alarms.
* **READ_EXTERNAL_STORAGE:** Use custom background images.
* **INTERNET & ACCESS_NETWORK_STATE:** For weather, radio, and crash reports.
* **RECEIVE_BOOT_COMPLETED:** Reschedule alarms after reboot.
* **VIBRATE:** Vibrate for alarms.
* **SET_ALARM, USE_EXACT_ALARM, & SCHEDULE_EXACT_ALARM:** Set alarms.
* **ACCESS_COARSE_LOCATION:** Get weather for your location.
* **POST_NOTIFICATIONS:** Show alarm notifications.
* **READ_MEDIA_AUDIO:** Use custom alarm sounds.
* **SYSTEM_ALERT_WINDOW:** Display clock over other apps.
* **FLASHLIGHT:** Use the flashlight.
* **ACCESS_NOTIFICATION_POLICY:** Control Do Not Disturb.
