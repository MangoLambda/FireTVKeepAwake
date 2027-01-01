# Patrouille Orford TV

The dashboard schedules daily standby at 20:00 and wake at 07:00 using the TV's local clock. These are independent events. A manual wake after closing time lasts until the next standby event. The TV must remain connected to power. Scheduling runs on the TV and does not require the phone bridge.

Launch the app after installation. Allow display over other apps for automatic dashboard launch and enable **Orford – Mise en veille** in accessibility settings for standby. This service requests no events or window content. On Android 12 or newer allow exact alarms for precise timing. Force-stopping the app may cancel alarms and disable accessibility access.

The hours are set in Schedule.install. Boot, clock changes, package updates and app launch restore the schedule. Check the TV with these read-only commands.

```sh
adb shell dumpsys alarm | grep -A3 'RTC_WAKEUP.*ca.orford.dashboard'
adb shell dumpsys accessibility | grep 'Bound services'
adb logcat -d -s OrfordSchedule OrfordWake OrfordCamera
```

For a short test on a development build, set both events to fixed local times a few minutes ahead. Verify the camera is playing, the panel goes to OFF, then ON, the dashboard resumes and the camera logs a new first frame. Restore the daily hours and verify the two pending alarms before leaving the TV unattended.

## Dashboard and SOS

The server selects the weekday layout Monday through Friday in Québec time. The weekend uses the configured A, B or C duty layout. In the weekday view, Up and Down move through the trail list and pause automatic scrolling for eight seconds. Left and Right change messages. Play/Pause toggles the camera in full screen.

The list matches the resort's downhill sections against the map catalog by sector and name. Open, progressively opening, closed and unconfirmed runs are grouped separately. Unmatched runs are never assumed to be open. The server checks the dated report on demand and caches it for three minutes. The additional **Ouverture progressive** notice can be enabled in /tvconfig with **Enregistrer les annonces** and expires at local midnight.

Pair TVs only in patrol areas. When location sharing is enabled, every paired TV can read active SOS positions. A new request replaces the dashboard even during full-screen camera playback and triggers a five-second two-tone alert through the TV media output. Keep the TV unmuted. Reopening the map and switching reports are silent. Back returns to the dashboard locally. OK reopens the active SOS list when the dashboard has focus. Left and Right switch between requests. Only the patrol map can close a request. No TV action confirms dispatch. Network loss can interrupt alerts and alerts do not wake a sleeping TV.
