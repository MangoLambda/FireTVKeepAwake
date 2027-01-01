# Silk Display for Fire TV

This standalone TV app is experimental. It needs Android 8 (API 26) or newer, Amazon Silk, usage access and permission to display over other apps. It has no network permission and needs no phone or ADB connection after setup. The page loads in Silk.

## One-time setup

1. Open Silk on the TV and complete any first-run prompts. Use a trusted network and [enable ADB debugging on Fire TV](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device).
2. On a computer with Android platform tools, replace TV_IP with the TV’s local address. Approve the connection on the TV. Use the supplied APK or build it with `./gradlew :tv:assembleDebug` and rename `tv/build/outputs/apk/debug/tv-debug.apk` to `SilkDisplay.apk`.

```sh
adb connect TV_IP:5555
adb -s TV_IP:5555 install -r SilkDisplay.apk
adb -s TV_IP:5555 shell am start -n ca.awake.display/.Setup
```

3. Allow usage access and display over other apps. These are broad permissions. This app uses usage events to determine which app is in front and draws a small noninteractive dot while Silk is active. If Fire OS hides the permission screens, these commands request the same two permissions. If the TV refuses, the app cannot run on that firmware.

```sh
adb -s TV_IP:5555 shell appops set ca.awake.display GET_USAGE_STATS allow
adb -s TV_IP:5555 shell appops set ca.awake.display SYSTEM_ALERT_WINDOW allow
adb -s TV_IP:5555 shell am start -n ca.awake.display/.Setup
```

4. Enter the page to reopen or leave it blank to open Silk without specifying a page. The address is stored in private app preferences on the TV. Avoid credentials and secret links. Select **Start display**. Disconnect ADB and turn off debugging. Stop the phone app’s continuous mode if it is running.

## Operation

The dot requests that Android keep the display on. While the TV is awake and unlocked, the service checks app changes every two seconds. On Home it waits ten seconds before reopening Silk. This includes intentional Home presses. Opening another app cancels the pending return. If Home stays visible through three launch attempts, the service stops. Open **Silk Display** from the apps list and choose **Stop display** to disable recovery and startup after reboot. The saved address is retained. Uninstalling Silk Display removes the service, its permissions and its saved address.

Fire OS may restrict overlays, usage events, background launches or startup after reboot. A firmware restriction or browser crash can still interrupt the page. Check that the dot appears, press Home and wait for recovery, then test beyond the usual idle period with the phone disconnected. Test a reboot separately. The app does not wake a sleeping TV, change system timeout settings or suppress system dialogs.
