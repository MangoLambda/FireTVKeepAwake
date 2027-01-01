# Verification and hardware checklist

## Local tests

Run `./gradlew testReleaseUnitTest assembleRelease`. The JVM suite exercises ADB authentication and rejection with loopback fixtures, signed challenges, reconnect, error mapping, network bounds and deduplication, readback, backup and restoration, validation, shell quoting, activity guards and resource parity.

Run the UI smoke test on a fresh Android emulator, in English or Canadian French, using the default emulator network. Install the release APK first. The test requires host Python 3, the Python cryptography package and Android SDK platform-tools. Close any other host service using loopback port 5555. Substitute your emulator serial.

```sh
python3 tests/emulator.py emulator-5582
```

The test server binds only to host loopback. The emulator reaches it through 10.0.2.2. The fixture simulates ADB messages, validates the Android Keystore signature, and holds fake settings in memory. It never forwards commands to a TV. The script drives the installed application with UI Automator, checks that preview leaves the settings unchanged, applies the two timeouts and disables the enabled screensaver, force-stops and reopens the app, reconnects and restores. Run on a disposable emulator with no prior app data. The fixture does not implement a real Fire OS authorization dialog, vendor power policies or the Silk browser.

## Physical device checklist

Record phone OS, TV model, firmware and observed behavior. These checks require hardware.

- [ ] Discover a TV via Wi-Fi and Ethernet on the same router. Check a manual address when multicast is disabled. Verify that no authorization request appears until selection.
- [ ] Reject the first request, retry, then approve it. Reconnect with the same key. Compare model, firmware and settings with the TV.
- [ ] Save the preview and cancel once. Verify no setting changed. Check the proposed screensaver and Ambient Experience changes. Deselect both and apply only the two primary timeouts. Reconnect and verify again.
- [ ] Launch Silk and open a saved local URL. Observe beyond the original idle interval with the phone disconnected. Repeat with debugging disabled and after restarting the TV.
- [ ] Check a changed DHCP address and an address reassigned to a different TV. Verify that backups follow the original TV.
- [ ] Test optional settings individually when available. Check actual behavior separately from readback.
- [ ] Enable experimental continuous mode. Check notification, stop, temporary network loss, focus changes and manual standby. Confirm that it does not disturb normal use. Measure whether inactivity behavior actually changes.
- [ ] With Still Watching disabled, leave Silk open on the saved page for over four hours. Record any prompt, exit time and foreground app. Repeat with continuous mode active.
- [ ] With recovery enabled, press Home and leave the TV awake. Verify Silk opens the saved URL on the next check. Repeat without a saved URL. Check that another app, standby, disabling recovery and stopping the service each prevent reopening.
- [ ] Restore, including deletion of formerly absent values. Compare to the screenshot. Turn off debugging.
- [ ] Verify both languages, large text, TalkBack, dark mode and GrapheneOS network permission behavior.

## Version 1.0.0 results

- Release compilation and release vital lint passed. All 15 JVM tests passed, with no skips.
- The signed APK passed apksigner v2 and v3 verification and zipalign verification. It installed on an API 36 x86_64 Android emulator.
- The first UI run was interrupted during manual entry. A fresh run in Canadian French passed the complete smoke test. The fixture verified both signatures, observed no writes before confirmation and confirmed the exact original map after restoration, including removal of the initially absent sleep timeout.
- No physical TCL TV, GrapheneOS device, Amazon authorization prompt, actual Silk installation, LAN discovery on home hardware or prolonged idle behavior was tested. Continuous mode is experimental.

## Version 1.0.1 connection regression

The original client failed on the second model read in three consecutive runs against an API 36 emulator’s real adbd over TCP. The trace showed a duplicate CLSE for the finished stream after the client acknowledged the final WRTE. The previous fixture waited for that acknowledgement before closing and missed this ordering.

The new sequentialShellReplies test reproduced the error on 1.0.0. On the updated client all 17 JVM tests passed, including rejection of a close from a different peer. A host harness using the release client completed 25 consecutive model reads on the same connection to the emulator daemon, then 25 on the authenticated Python fixture with duplicate closes. The daemon test used a disposable emulator without an authorization prompt. The full APK UI flow was last exercised on 1.0.0. Physical Fire TV behavior remains unverified.

## Version 1.0.2 connection diagnostics

All 20 JVM tests passed. Loopback tests exercised a wrong peer ID and a zero checksum during authentication and checked for the expected failure reasons. They also checked exclusion of test payloads, a private URL, an address and exception text. A bounded-buffer test verified that the first events and terminal failure survive truncation. The new clipboard UI and a physical TV have not been exercised.

## Version 1.0.3 repeated close regression

The new test replays five streams with synthetic data, including the 4,096 and 3,339 byte package list chunks and two late close messages for the same stream. It reproduced `WRONG_STREAM expectedB=5 peer=0 lastPeer=0` on 1.0.2. All 21 JVM tests passed with the fix, including the check that a mismatched peer still fails.

A host harness using the release client and the authenticated Python fixture also read device information, detected Silk and read all four settings on both the first connection and a reconnect. No settings changed. The test did not exercise the physical TV or the APK UI.

## Patrouille Orford bridge

Run `python3 tests/bridge.py` with loopback port 15555 free. The tests cover cancellation before a client arrives, binary traffic both ways and teardown when the bridge goes away.

For a live check, use a trusted test TV and follow the README enrollment steps. Verify the service cannot be started from the picker. On the connected dashboard compare the bridge address with the selected TV. On the server, check that `ss -lnt` shows 127.0.0.1:15555 only while waiting. Run `adb connect 127.0.0.1:15555`, approve the server fingerprint, and compare `adb -s 127.0.0.1:15555 shell getprop ro.product.model` with the app. Test notification Stop during a connection and dashboard Stop while waiting. Repeat with Wi-Fi disconnected and with an unenrolled key. Each stop should end access. Clear any offline entry with `adb disconnect 127.0.0.1:15555`.
