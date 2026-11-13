# WristRelay

**Get iPhone notifications on your Pixel Watch while it stays paired with your Android phone.** For example, if you carry an iPhone for work and use a Pixel Watch with your Android phone, WristRelay lets you see those iPhone alerts on the watch too.

<img src="artwork/wristrelay.svg" alt="WristRelay icon" width="128">

English · [简体中文](README.zh-CN.md)

WristRelay transfers notifications directly over Bluetooth. The Wear OS app runs on the watch; the iPhone Setup app is used only to authorize the connection and can be closed afterward. No WristRelay account or cloud service is required. This does not replace the watch's Android phone pairing or let you reply to iPhone notifications from the watch.

**Start here:** [Install and pair manually](#build-and-install) or [use the installation skill](skills/wristrelay-install/SKILL.md). Both apps support English and Simplified Chinese. Tested on Pixel Watch 3 and iPhone; other Wear OS watches are unverified.

## Install with an agent

Open the cloned repository in Codex or another coding agent that can run local commands. Ask:

> Read `skills/wristrelay-install/SKILL.md` and help me install WristRelay, pair my Pixel Watch with my iPhone, and verify a real notification.

The skill guides the agent through the builds and device checks, then tells you which system prompts to confirm on each device. You can also read it as a manual checklist. You don't need to install an agent plugin to use the [manual instructions](#build-and-install).

## Requirements

- A Wear OS watch with BLE peripheral advertising support, running Android API 31 or later. Pixel Watch 3 is the tested watch; other models are unverified.
- An iPhone running iOS 17 or later.
- JDK 17, Android SDK Platform 36, Android Build Tools 35.0.0, and Platform Tools (ADB).
- A Mac with a version of [Xcode that supports your iPhone](https://developer.apple.com/xcode/system-requirements).

This is a source release. Install the Wear OS APK with ADB and build the iPhone app with Xcode.

## Build and install

Clone the source:

```sh
git clone https://github.com/soshkt/wrist-relay.git
cd wrist-relay
```

### Wear OS

From the repository root:

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
adb devices -l
adb -s WATCH_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
```

Replace `WATCH_SERIAL` with the watch serial shown by ADB. Follow [Wear OS wireless debugging](https://developer.android.com/training/wearables/get-started/debug-wifi) to pair and connect using the separate ports displayed on the watch. You can turn wireless debugging off after installation. An update must use the same signing key as the installed APK.

### iPhone

1. Open [WristRelaySetup.xcodeproj](ios/WristRelaySetup/WristRelaySetup.xcodeproj) in Xcode.
2. In the **WristRelaySetup** target's **Signing & Capabilities** tab, select your team and use a bundle identifier unique to you. If updating an existing install, use its original team and bundle identifier.
3. Connect and unlock your iPhone. Select it as the run destination and click **Run**.
4. On the iPhone, enable Developer Mode or trust your development certificate if prompted. If organization management blocks trust, ask the administrator about permitted installation methods.

A free Apple Account works for [personal device testing](https://developer.apple.com/support/compare-memberships/). Its development profile expires after seven days. Run again from Xcode if you need to reopen Setup after expiration; everyday relaying uses the established Bluetooth pairing.

## Pair the watch and iPhone

1. Keep the watch's Android phone pairing in place. Turn on Bluetooth on the watch and iPhone.
2. On the watch, open **WristRelay**, grant nearby device and notification permissions, then tap **Pair iPhone (5 min)**.
3. On the iPhone, open **WristRelay Setup**, allow Bluetooth, and tap **Find and connect**.
4. Confirm the pairing prompts on both devices and allow the watch to access iPhone notifications.
5. Keep Setup open until the iPhone says **Setup complete** and the watch says **ANCS ready**. Then close Setup, lock the iPhone, and check that a new notification appears on the watch.

To switch iPhones, select **Forget saved iPhone** in the watch app, remove only the old iPhone's Bluetooth pairing if present, and repeat setup with the new iPhone. Leave the Android phone pairing alone.

## How notifications work

The watch advertises a WristRelay pairing service and solicits ANCS. The iPhone app locates that service and requests notification authorization. After bonding, the watch subscribes directly to ANCS and posts Wear OS notifications. See the [ANCS specification](https://developer.apple.com/library/archive/documentation/CoreBluetooth/Reference/AppleNotificationCenterServiceSpecification/Specification/Specification.html) for the protocol.

WristRelay updates an already relayed notification silently within the same ANCS session. New notification IDs still alert, even when the title is identical. An iPhone removal event clears the matching watch notification. WristRelay does not mark reminders complete or dismiss notifications on the iPhone.

The watch keeps a low-priority connection notification while the background service is running. Its channel is separate from iPhone alerts. If a link drops, WristRelay retries with a low-power backoff. After reconnecting, it only replays notifications whose timestamps fall in a known short offline window; it does not replay the full notification center.

## Privacy and support

Notification titles and bodies travel directly to the watch over the bonded BLE link. The iPhone Setup app does not read them. New persistent logs in Wear OS 0.10.3 and later omit notification titles, bodies, and raw ANCS attribute payloads. Earlier diagnostic files are left on the watch and excluded from new exports.

The watch excludes its pairing preferences and diagnostic files from Android backup and device transfer. Manually copied diagnostics can still include device names, Bluetooth addresses, app identifiers, notification IDs, and timestamps. Review and redact them before sharing. For a relay bug, report both device models and OS versions, the WristRelay version, and whether it happened after reconnecting. The [device test checklist](docs/TESTING.md) covers pairing, delivery, removal, and repeat alerts.

Source layout: [Wear OS app](app/), [iPhone setup app](ios/WristRelaySetup/), and [icon artwork](artwork/). Licensed under [Apache 2.0](LICENSE).
