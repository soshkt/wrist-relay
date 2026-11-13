# WristRelay artwork

The mark combines a watch outline, two notification lines, and a small coral alert dot. The artwork uses a dark blue background and a mint glyph to stay legible at launcher size.

- `wristrelay.svg`: square design source for the iOS icon and documentation.
- The Wear OS adaptive icon uses the same shapes as Android vector paths in `app/src/main/res/drawable/ic_launcher_foreground.xml`, scaled to fit a circular launcher mask.
- The iOS asset catalog contains an opaque 1024×1024 PNG. To regenerate it on a Mac from the repository root:

```sh
icon_tmp="$(mktemp -d)"
qlmanage -t -s 1024 -o "$icon_tmp" "$PWD/artwork/wristrelay.svg"
swift artwork/opaque-png.swift "$icon_tmp/wristrelay.svg.png" \
  ios/WristRelaySetup/WristRelaySetup/Assets.xcassets/AppIcon.appiconset/WristRelay.png
```
