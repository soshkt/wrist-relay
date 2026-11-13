---
name: wristrelay-install
description: Install or update WristRelay from source on a Pixel Watch and iPhone, pair the devices, or switch iPhones and verify real notification delivery. Use for the WristRelay app, not general Wear OS or Apple Watch setup.
license: Apache-2.0
---

# Install and verify WristRelay

WristRelay mirrors iPhone notifications to a Pixel Watch over Bluetooth while the watch keeps its existing Android phone pairing. The iPhone Setup app is needed only to authorize a new pairing. Follow the user's language for guidance; both app interfaces support English and Simplified Chinese.

## Prepare only what the user needs

- Locate the WristRelay clone by its `gradlew` and `ios/WristRelaySetup/WristRelaySetup.xcodeproj`. If absent, clone the [official source repository](https://github.com/soshkt/wrist-relay) into a new directory without overwriting existing work. Read its README for the checked-out revision's requirements and button names.
- Determine whether this is a fresh setup, an update, or an iPhone swap. For a swap, keep the working watch APK and prepare Setup on the new iPhone. For an update, use the signing identity of the installed app; stop on a signing mismatch rather than uninstalling or clearing app data.
- The tested watch is Pixel Watch 3. A supported build needs JDK 17 and the Android SDK packages listed in the README; the iPhone build needs a Mac, Xcode compatible with the connected iPhone, and the user's Apple development team. Check tools before changing them. Ask before major toolchain updates or unrelated configuration changes.

## Install the watch app if needed

1. From the source root, run `./gradlew testDebugUnitTest lintDebug assembleDebug`. The APK is at `app/build/outputs/apk/debug/app-debug.apk`.
2. If ADB cannot see the watch, guide the user through [Wear OS wireless debugging](https://developer.android.com/training/wearables/get-started/debug-wifi). On first connection, use `adb pair WATCH_IP:PAIRING_PORT` with the watch's current pairing code; then use `adb connect WATCH_IP:CONNECTION_PORT` with the separate address on the Wireless debugging screen. Never guess an address or use a phone or emulator as the target.
3. Check `adb devices -l` and confirm the intended watch. Use `adb -s WATCH_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk`. Verify the installed package `io.github.ancsprobe` and version. The user can turn wireless debugging off now.

## Install iPhone Setup if needed

1. Check that Xcode sees the connected and unlocked iPhone. Open the Xcode project, select the **WristRelaySetup** target, and set the user's team in **Signing & Capabilities** with automatic signing and a unique bundle identifier. Reuse the original team and bundle identifier for an in-place update. Select the intended physical iPhone and run. When using CLI tooling, distinguish building, signing, installing, and launching; an unsigned build does not verify installation.
2. Have the user handle any Apple sign-in, computer trust, Developer Mode, or developer certificate trust on their own device. If Xcode reports a missing device support image, check the specific error and [Apple's compatibility table](https://developer.apple.com/xcode/system-requirements). If installation succeeds but the phone rejects the developer and has no trust option, ask the user or administrator to check device-management policy. Do not remove management profiles or weaken device security.
3. Confirm the app opens. Personal Team profiles expire; rebuild through Xcode if Setup is needed again. An established Bluetooth pairing does not depend on the Setup app running.

## Pair and verify

1. Preserve the watch's Android phone pairing. For an iPhone swap, use **Forget saved iPhone** on the watch; if necessary, remove only the old iPhone's Bluetooth bond. Leave unrelated bonds alone.
2. Open WristRelay on the watch, grant nearby device and notification permissions, and tap **Pair iPhone (5 min)**. On the intended iPhone, open WristRelay Setup, allow Bluetooth, and tap **Find and connect**. Have the user confirm matching pairing codes and allow notification access.
3. Wait for **Setup complete** on iPhone and **ANCS ready** on the watch. Then close Setup, lock the iPhone, and have the user trigger a fresh notification. Check that it appears on the watch. If verification is incomplete, report which step succeeded and which signal is still missing.
4. If a step fails, use its specific error and the [device test checklist](../../docs/TESTING.md) rather than repeating setup blindly. Diagnose on the user's device; redact device names, Bluetooth addresses, account details, and notification data before sharing logs. Do not post logs publicly as part of installation.
