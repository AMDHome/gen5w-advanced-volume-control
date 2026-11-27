# Advanced Volume Control for Android Based Gen5w Systems

A NEMESIS app for Hyundai / Kia / Genesis Gen5W head units that lets you set the volume of any audio stream: radio, Bluetooth, Android Auto, CarPlay, navigation, phone, beeps and more. The change happens immediately, without having to switch to that source first.

Stock Settings only shows a few volumes, and on newer firmware several sources share one slider. This app shows every stream your car actually has, each with its own **+** / **−** control.

No HMG-API needed. It's an ordinary Android app that talks to the head unit's own audio service, the same one the stock Sound Settings app uses.

> **Provided as is.** This is a personal project. I've tested it on my own car (see [Tested on](#tested-on)) and I'm sharing it in case it helps others. Use at your own risk.

## Features

- **Every stream your car has.** The app asks the head unit which streams exist, so it adapts to each model, region and firmware, including Korean and Chinese units.
- **Set volumes without playing them.** If a stream is playing, its change takes effect immediately. Otherwise the new level is saved and used the next time that stream plays.
- **Autodetect.** On first start, the app selects the streams that make sense for your car (for example, Android Auto streams only if the car supports Android Auto). Any stream that plays while the app is open is added automatically.
- **Select streams.** Choose exactly which streams appear. Unchecking and re-checking a stream moves it to the end of its page, which is how you reorder them. **Autodetect** resets the selection.
- **Pages.** Media, Android Auto, CarPlay, Phone / Nav, System, Other. Empty pages are hidden.
- **Now playing.** The stream playing right now is highlighted.
- **Beep on/off.** Setting Beep to **0** turns button beeps off. **+** turns them back on.
- **Always current.** Levels are re-read twice a second, so changes made with the volume knob or in Settings show up right away.

## Screenshots

<table>
  <tr>
    <td align="center" width="50%">
      <img src="https://github.com/user-attachments/assets/e95ae231-36a2-4227-ad58-ff022be37271" alt="Media page"><br>
      <sub>Media</sub>
    </td>
    <td align="center" width="50%">
      <img src="https://github.com/user-attachments/assets/f18cfa5d-5c1c-4271-9a72-7a39d70cc2aa" alt="Android Auto page"><br>
      <sub>Android Auto</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="https://github.com/user-attachments/assets/85b72749-d2cf-4d47-9654-d16b25d42811" alt="CarPlay page"><br>
      <sub>CarPlay</sub>
    </td>
    <td align="center" width="50%">
      <img src="https://github.com/user-attachments/assets/1ddc3c5e-7519-40ef-bf06-f732a85720c5" alt="System page"><br>
      <sub>System</sub>
    </td>
  </tr>
  <tr>
    <td align="center" colspan="2">
      <img src="https://github.com/user-attachments/assets/a88fc41b-1303-4611-bbf5-54b6e81a6bd8" alt="Select streams" width="50%"><br>
      <sub>Select streams</sub>
    </td>
  </tr>
</table>

## Install

You need [NEMESIS](https://github.com/xwtk/hmg_nemesis) on the head unit.

### USB

1. Download `advanced-volume-control-<version>-usb.zip` from [Releases](../../releases).
2. Extract it to the root of a FAT32 or exFAT USB drive. You should see `NEMESIS.data` and a `packages` folder at the top level. Leave `packages/advanced-volume-control.zip` zipped.
3. Plug the drive into the car and accept the NEMESIS install prompt.
4. Open it from **NEMESIS Manager → My Packages → Advanced Volume Control → Launch**.

### ADB

```
adb push advanced-volume-control-<version>.zip /data/local/tmp/
adb shell nemesis install --update /data/local/tmp/advanced-volume-control-<version>.zip
```

### Uninstall

**NEMESIS Manager → My Packages → Advanced Volume Control → Uninstall.** Volume levels you set stay as they are, because they're the head unit's own settings.

## Things to know

- **Linked volumes.** Some streams share one volume on some cars, because Hyundai/Kia groups them. Changing one changes the others, and the numbers update to show it. On firmware that links all media sources together, my [per-source volume](https://github.com/AMDHome/hmgapi-per-source-volume) HMG-API mod separates them.
- **Keyboard tone** isn't selected automatically. It shares the amp's beep channel with Beep, so changing either level can change how loud the next beep is, until the other kind plays. You can still add it in Select streams.
- **Safety audio isn't offered.** Emergency call / SOS and similar streams are never shown. Seatbelt, parking sensor and other warning chimes come from the car's other modules, not the head unit, so this app can't affect them.
- **Home screen icon.** The Gen5W home screen only shows apps it already knows about, so the app opens from NEMESIS Manager.

## Tested on

| Car | Head unit | Firmware |
|---|---|---|
| 2022 Kia Niro EV (US) | Gen5W | 260507 |

If you try it on another car, an issue saying how it went (car, region, firmware) is welcome.

## Customizing

Which streams are hidden, selected automatically, put on each page, labeled and ordered is all set in [`assets/streams.json`](assets/streams.json). Patterns are stream names with `*` as a wildcard. For each list, the first match wins.

| Key | What it does |
|---|---|
| `deny` | Streams never offered |
| `autodetect.core` | Selected on every car |
| `autodetect.feature` | Selected only if the car has a matching feature flag (`pm list features`) |
| `autodetect.hide_if_feature` | Not selected if the car has this feature (Kia's own "hide this setting" flags) |
| `autodetect.manual_only` | Never selected automatically, only by hand |
| `pages`, `page_rules`, `default_page` | Which page each stream goes on |
| `labels` | Display names |
| `default_order` | Order within a page when autodetect selects streams |
| `beep` | The stream that gets the 0 = off behavior |

## Building

Needs Java 17+ and the Android SDK (a platform and build-tools). No Gradle.

```
./build.sh 1.0.0
```

The build writes the NEMESIS package, the USB zip, the APK and `SHA256SUMS` to `dist/`.

Signing settings are at the top of `build.sh`: `ADVVOL_KEYSTORE`, `ADVVOL_KEY_ALIAS`, and `ADVVOL_KEY_PASS` (or `pass.txt` next to the keystore). The build stops if the APK isn't signed with the expected certificate. If you fork, put your own certificate's SHA-256 in `SIGNING_CERT_SHA256`. Every release must use the same key, or installing over an older version fails.

## Logs

```
adb logcat -s advVolCtrl
```

## License

[AGPL-3.0](LICENSE)
