# Device testing

[简体中文详细清单](REAL_DEVICE_TEST.md)

Use a Pixel Watch with WristRelay installed and an iPhone with WristRelay Setup. Keep the watch's existing Android phone pairing. Simulators can test the setup UI and protocol helpers; end-to-end notification delivery requires physical devices.

1. Follow [the pairing instructions](../README.md#pair-the-watch-and-iphone). Verify **Setup complete** on the iPhone and **ANCS ready** on the watch.
2. Leave both apps in the background, lock the iPhone, and send a new message. Verify it appears on the watch with the correct title, body, and iPhone source.
3. Clear that notification on the iPhone. Its matching watch notification should disappear.
4. For repeat alerts, compare updates to the same ANCS notification ID with newly posted IDs. An already posted ID should update silently within its session, even if its watch notification was dismissed. A new ID should still alert. Identical wording does not establish that the IDs are the same.
5. Turn Bluetooth off and back on in iPhone Settings. With the phone and watch nearby, verify they reconnect without opening Setup. Check that a new notification is delivered and old ones are not replayed in bulk.
6. Check both supported languages on both devices: pairing controls, authorization guidance, diagnostics, watch notification channel names, and the launcher icons.

If something fails, record the approximate time and the final status on each device. Use **Copy diagnostic logs** on the watch or the session log in Setup. Review and redact logs before posting; identifiers and device information can be sensitive. Keep wireless debugging off outside installation or targeted diagnostics.
