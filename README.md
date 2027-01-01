# Fire TV Keep Awake

See [Silk Display](tv/README.md) for the experimental standalone TV app. It runs separately from the phone remote.

An Android remote for reviewing, changing and restoring TV inactivity settings and opening Amazon Silk. English and Canadian French. For Android 8.0 or newer, including phones without Google Play Services.

[Download the signed APK](https://github.com/MangoLambda/FireTVKeepAwake/releases/latest/download/FireTVKeepAwake-1.0.3.apk) · [Release files and checksum](https://github.com/MangoLambda/FireTVKeepAwake/releases/latest) · [Test plan](TESTING.md)

<img src="docs/discovery-fr.png" width="240" alt="Discovery in Canadian French"> <img src="docs/review-fr.png" width="240" alt="Read-only preview with simulated values">

*Android emulator with simulated TV settings, Canadian French.*

## First connection

1. Download the APK on the phone. Compare its SHA-256 checksum with the release file. Allow installs from the app opening the APK if prompted, then remove that permission afterward.
2. Use a network you trust. Connect the phone to Wi-Fi and the TV to the same LAN by Wi-Fi or Ethernet. Allow Network access on GrapheneOS.
3. On Fire TV open Settings → My Fire TV (or Device and Software) → About. If Developer Options is hidden, select the device name seven times. Enable ADB Debugging in Developer Options. See [Amazon’s instructions](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device.html).
4. Open Fire TV Keep Awake. It looks for local ADB advertisements and SSDP media devices. Names are hints. Select only your own TV. If missing, tap **Check nearby addresses** on a network you manage. This makes short TCP connections to port 5555 on up to 253 addresses, ten at a time. No ADB login is sent during discovery. Alternatively, enter the IP shown in About → Network.
5. Accept the debugging request on your TV only when you initiated it. Choosing always allow lets this installation reconnect. If a saved address changes, select the new discovery result or enter it manually. The app matches the authorized device to its saved identity. You can rename it under Advanced.

Only directly connected IPv4 subnets on the default Wi-Fi or Ethernet network are supported. On a larger subnet, the optional address check covers nearby hosts in the phone’s /24. Try manual entry for other hosts on the same subnet. Guest networks, VPNs and client isolation can block connections. A port being open does not establish device type. Legacy TCP ADB differs from pairing-code wireless debugging.

## Diagnosing a failed ADB connection

Tap **Copy connection log** directly under the error before you reconnect. **Show full log** lets you review it first. A new connection clears the previous attempt. No need to apply settings, reset the key or uninstall.

This in-memory trace records elapsed milliseconds, app and Android API versions, TCP port, ADB packet types, numeric header arguments, byte counts, operation categories and the failed check. TX means sent by the phone and RX means received. For a shell reply, a is the daemon’s stream ID and b is the phone’s. Longer traces keep the opening handshake and the latest events. The connection log excludes raw commands, payloads, device identifiers, URLs, IP addresses and key material. It is separate from the broader Diagnostics report. Nothing is uploaded automatically.

## Before making changes

Connecting reads information. Tap **Keep TV Awake** to review the TV name, address, existing values and proposed changes. **Take a screenshot before continuing.** Cancel to leave the settings untouched. Keep Awake now preselects the screensaver and Ambient Experience for disabling when they report that they are on. Deselect either under **Also disable** before review to leave it unchanged.

| Android setting | Requested value | Intended effect |
| --- | --- | --- |
| secure sleep_timeout | 0 | Disable the sleep timeout |
| system screen_off_timeout | 2147460000 | About 24.9 days in milliseconds |
| secure screensaver_enabled | 0, optional | Disable the screensaver |
| secure amazon_ambient_enabled | 0, optional | Disable Ambient Experience |

The two standard timeouts can have no stored override. The optional switches are selectable only when an existing value is 1. The app skips unreadable values. A successful readback confirms storage only. Fire OS, power management, input inactivity, advertising behavior and Silk may operate independently. There is no guarantee of indefinite display. Account for electricity use, heat and potential image retention with long static displays.

The app checks the TV identity and re-reads the preview values before writing. A local recovery record is committed before writes. Reapplying retains the original for each changed key. There is no atomic transaction across TV settings. If a connection drops, reconnect and inspect the values. Use **Restore original settings** on the same TV. Restoring an originally absent value deletes that specific entry. Each verified restore removes its recovery entry. A failed restore keeps the outstanding entries. Changing a setting yourself after applying can cause Restore to replace that newer value.

Keep this app installed and its data intact until you no longer need the backup. Forgetting a TV retains its recovery record. Resetting ADB identity requires authorization again. Clearing app storage, a factory reset or a new Android user may prevent recovery. Diagnostics shows original → current values. Save a separate copy. If necessary, an authorized Android platform-tools client can restore individual entries using the recorded numeric values via `adb shell settings put TABLE KEY VALUE`. For an original shown as `null`, use `adb shell settings delete TABLE KEY`. Use only the exact table and key above for that TV. Never write a question mark or a guessed value.

## Silk and optional continuous mode

Expand Amazon Silk to launch the resolved activity, paste an HTTP(S) URL or save a preferred page. The app sends the URL to Silk directly. Silk and the website handle their own network traffic. Avoid URLs containing sensitive tokens. Enabling automatic opening also opens the page after a successful configuration.

**Prevent the four-hour return to Home.** On the TV, open Settings → Preferences → Data Usage Monitoring and turn off **Still Watching** if available. [Amazon documents this inactivity check](https://www.developer.amazon.com/docs/fire-tv/multimedia-app-requirements) separately from sleep. An unanswered prompt can send an awake TV back to Home. The phone app cannot verify this switch. If using only the TV settings, test past the usual idle period with the phone disconnected and turn off debugging when finished.

**Recover if Silk exits.** Save your page under Amazon Silk, then start Continuous Keep Alive. **Reopen Silk on Fire TV Home** defaults to on. When an awake TV shows the Amazon launcher, the next check opens the saved URL or launches Silk without a URL if none is saved. This also applies if someone pressed Home intentionally. Stop the service from the notification before using Home. Other apps and sleeping TVs are left alone. Home can remain visible between checks.

Continuous mode is experimental. Explicitly starting it uses a foreground service and a notification with Stop. Every 1 (default), 5 or 10 minutes it checks the network, authenticates without requesting a new prompt, verifies identity, and checks power and focused window. Only if awake and focused on Silk does it send the unassigned Android key code 0. A successful command does not establish that Fire OS counts the event as activity. Android may delay background work. The service retries transient failures, stops after three failures or a network change, and stops on explicit disconnect. It needs the phone nearby with debugging enabled. It does not write TV settings.

## Patrouille Orford ADB bridge

This optional mode gives the server’s ADB CLI full access to the **currently connected device**. Use only on a trusted LAN with a server you control. Anyone able to use the server’s local ADB daemon can issue commands, including installing packages, reading accessible data and changing settings. There is no web control or command filter. Only one bridge can run on the server at a time.

1. Connect normally in the app. Open **Patrouille Orford ADB bridge** and tap **Copy bridge public key**. This key is separate from the phone’s ADB key.
2. On first use, SSH to `deploy@patrouilleorford.ca`. Run `tdg-adb-enroll` and paste the entire public key at the prompt. Only enroll a key copied from your own phone.
3. Tap **Start ADB bridge**, grant notification permission and wait for the listening message. The app uses the selected IP and port. It checks the saved device identity again when the server connects.
4. In the server shell run `adb connect 127.0.0.1:15555`. Check the server key fingerprint before accepting debugging on the TV. To calculate the legacy fingerprint on the server run `adb pubkey ~/.android/adbkey | cut -d' ' -f1 | base64 -d | md5sum`. Ignore case and colons. If approval takes time, check `adb devices` and reconnect as needed.
5. Verify with `adb -s 127.0.0.1:15555 shell getprop ro.product.model`. Use that serial for subsequent commands.
6. Run `adb disconnect 127.0.0.1:15555` and tap **Stop ADB bridge** in the app or notification. Disconnecting in the app or leaving the network also stops the bridge. If you leave the bridge running it can accept another connection. A network or SSH failure may require a manual restart.

The Android service makes an outbound SSH connection on port 22 with a pinned server host key. No router changes are needed. The restricted server command opens only 127.0.0.1:15555, then relays one ADB transport over SSH. The last hop to the TV uses ordinary LAN ADB. Keep the TV address stable. Legacy ADB cannot prove the peer’s identity. To revoke enrollment, stop the service and remove the line ending in `tdg-adb-bridge` from the deploy account’s `~/.ssh/authorized_keys`. Revoke debugging authorizations on the TV separately if needed.

For a fresh server installation, install Android platform-tools, Python 3 and OpenSSH. Install [listen.py](bridge/listen.py) and [enroll.py](bridge/enroll.py) as executable files `~/.local/bin/tdg-adb-listen` and `~/.local/bin/tdg-adb-enroll` under the deploy account. Verify any replacement host key independently before updating [BridgeSsh.kt](app/src/main/java/ca/awake/BridgeSsh.kt). The SSH transport uses JSch 2.28.10 ([licenses](THIRD-PARTY-JSCH.txt)).

## Security and privacy

Legacy ADB grants broad shell access and does not encrypt traffic or authenticate the TV to the phone. Stored identifiers reduce accidental mix-ups, but a malicious endpoint could lie. Use trusted networks and turn off debugging afterward. The local remote provides fixed commands. Enabling the separate bridge gives the server unrestricted ADB commands. Review [Television.kt](app/src/main/java/ca/awake/Television.kt), [Pulse.kt](app/src/main/java/ca/awake/Pulse.kt) and [Adb.kt](app/src/main/java/ca/awake/Adb.kt).

Android Keystore holds the non-exportable ADB signing key. Local private preferences store backups, device records and opted-in URLs. Backup is disabled in the manifest. No analytics or ads. Only the opt-in bridge forwards ADB traffic to Patrouille Orford. Diagnostic copies omit credentials, addresses, unique IDs and URLs but include model and firmware. Review before sharing. No inbound ADB server. Discovery receives temporary multicast responses.

Internet and network state enable local connections, Wi-Fi multicast supports discovery, and connected-device foreground service and notification permissions support opt-in continuous mode. The project targets API 35. Review [Android local network permissions](https://developer.android.com/privacy-and-security/local-network-permission) before raising the target to API 37.

## Build

Install JDK 17, Android SDK platform 35 and build tools 35.0.0. Set ANDROID_HOME or use Android Studio. The Gradle 8.9 wrapper downloads build dependencies.

```sh
./gradlew testReleaseUnitTest assembleRelease
./gradlew assembleDebug
```

The installable development build is in app/build/outputs/apk/debug. Use Android Studio Generate Signed App Bundle or APK or zipalign and apksigner with your own key for the unsigned release APK. The publisher key is private. A differently signed build cannot update the published APK. Restore settings before uninstalling or switching signing keys.

### Dependencies

Kotlin 2.0.21, Android Gradle Plugin 8.7.3, Jetpack Compose BOM 2024.12.01, Material 3, Activity 1.10.0, Lifecycle 2.8.7, AndroidX and coroutines use Apache 2.0 licensing. JUnit 4.13.2 (EPL 1.0) is test-only. The emulator script uses Python cryptography (Apache 2.0 or BSD). See [the Apache license for these dependencies](THIRD-PARTY-APACHE-2.0.txt) and run `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` for transitive dependencies.

Reviewed [libadb-android 3.1.1](https://github.com/MuntashirAkon/libadb-android) and its AbsAdbConnectionManager API. Its broader pairing and TLS stack includes Bouncy Castle and SPAKE2 and recommends Conscrypt for remote use. This app instead implements the legacy authenticated ADB shell subset with platform sockets and Android Keystore. No external adb binary is used on the phone.
