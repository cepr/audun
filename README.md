# Audun

An Android dashboard for a home solar and battery installation, made to run on an always-on wall tablet. It talks to the devices directly over the home WiFi; nothing goes through a cloud service while it runs.

It replaces looking at two vendor apps (Zendure and Tuya) with one screen:

- **Live**: solar production, battery charge, house consumption, grid import/export, power per panel input, battery details, and an on/off toggle for the water heater.
- **History**: per-day totals (solar, house, imported, exported, self-supplied share) with a power chart and a battery chart.

The interface is in English or French, following the device's system language.

## Supported hardware

| Device | Role | How the app reads it |
|---|---|---|
| Zendure SolarFlow 2400 Pro | Battery, four panel inputs, grid inverter | Local HTTP, `GET /properties/report` |
| Zendure 1CT-S smart meter | Clamp at the grid connection | Local HTTP, `GET /properties/report` |
| SPD-800 micro inverter (Tuya) | Two more panels, feeding the house directly | Tuya LAN protocol v3.4 |
| Tuya smart switch | Water heater on/off | Tuya LAN protocol v3.3 |

The app only reads, except for the water heater switch. [PLAN.md](PLAN.md) has the original survey of the installation and the milestone history.

## Requirements

- JDK 17 or newer (developed with 21) and the Android SDK with platform 36. Set `sdk.dir` in `local.properties` or `ANDROID_HOME`.
- `adb`, and a device with USB or wireless debugging enabled.
- For the Tuya tools: [`uv`](https://docs.astral.sh/uv/).
- The device must be on the same WiFi network (same /24) as the solar hardware.

The app needs Android 5.0 (API 21) or newer. It has been run on Android 11 and Android 16; it has not yet been run on Android 5.

## Build and test

```bash
./gradlew testDebugUnitTest assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Install on a device

1. Install the app:

   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

2. Open it. Within about ten seconds it finds the Zendure battery and meter by itself and shows live readings. No setup is needed for these two.

3. Give it the Tuya keys (micro inverter and water heater), with the app installed and the device connected over adb:

   ```bash
   tools/provision_tuya.sh
   ```

   With several devices connected, pass the adb serial as the first argument. The script reads `tuya-keys.local.json` from the project root; see the next section if you don't have that file.

The settings are stored on the device and survive app updates. There is no settings screen in the app.

## Getting the Tuya local keys

Each Tuya device encrypts its LAN traffic with a 16-character local key that only Tuya's cloud knows. `tools/fetch_tuya_keys.py` reads it from your Tuya account by QR login, without a Tuya developer account.

1. In the Tuya Smart app, open Me → Settings → Account and Security → User Code.
2. List your devices:

   ```bash
   uv run --with tuya-device-sharing-sdk --with cryptography --with qrcode python -I tools/fetch_tuya_keys.py USER_CODE
   ```

   Scan the QR code shown in the terminal with the Tuya app and confirm.
3. Run it again with the two device IDs from the list to write `tuya-keys.local.json`:

   ```bash
   uv run --with tuya-device-sharing-sdk --with cryptography --with qrcode python -I tools/fetch_tuya_keys.py USER_CODE --inverter INVERTER_ID --heater SWITCH_ID
   ```

`tuya-keys.local.json` is git-ignored. Keep a copy somewhere safe. A key changes only if the device is removed from the Tuya app and paired again.

## How it works

**Finding devices.** The Zendure devices are found by requesting `/properties/report` from every address of the local /24 and are then remembered. The app scans again if a device stops answering. Tuya devices announce their ID, address and protocol version in a UDP broadcast on port 6667, so only their ID and key need configuring.

**Polling.** Each source is polled every 5 seconds: the two Zendure devices on one thread, and each Tuya device on its own thread with a connection kept open. A reading older than 20 seconds counts as missing and shows as "—".

**House consumption** is not measured; it is derived. The meter clamp sits at the grid connection, so:

```
house = grid + battery unit output to house − battery unit draw from grid + micro inverter AC output
```

The micro inverter powers down without sun. When it does not answer, it counts as zero rather than making the house figure unavailable.

**History.** While the app is on screen it stores one averaged row per minute in SQLite (kept 60 days) and adds the energy to a per-day totals row (kept indefinitely). Nothing is recorded while the app is closed or the screen is off. The micro inverter reports no energy counters over the LAN, so all kWh figures come from this recording.

**Wall-display behaviour.** The screen stays on. From 22:00 to 07:00 the backlight drops to minimum and the picture is darkened; a touch restores it for 30 seconds. The picture shifts a few pixels every three minutes against burn-in. The History page returns to Live after two minutes without touch. The app opens itself after boot on Android 9 and older; newer Android versions block that.

## Project layout

```
app/src/main/java/com/audun/solar/
  MainActivity.kt        single activity: wiring, heater confirmation, night backlight
  Poller.kt              polling threads, combined PlantState, device settings
  BootReceiver.kt        start on boot
  model/PlantState.kt    readings and derived values (solar total, house consumption)
  data/                  Zendure: HTTP client, JSON parser, /24 discovery
  data/tuya/             Tuya: frame codec, connection, UDP discovery, data-point parser, worker thread
  history/               minute accumulator, SQLite store, recorder
  ui/DashboardView.kt    the whole interface, drawn on one Canvas (Live and History)
  ui/WallDisplay.kt      night hours and burn-in shift
  ui/Format.kt           number and time formatting
app/src/main/res/values/strings.xml      English texts
app/src/main/res/values-fr/strings.xml   French texts
tools/                   Tuya key retrieval, provisioning, simulated Tuya device
```

## Notes for development

**Constraints.** The app targets an old tablet, so it uses plain Android Views and platform APIs only: no Jetpack Compose, no AndroidX, no third-party libraries. Current Compose and AndroidX need Android 6 or newer. Keep min SDK at 21 and avoid APIs above it without a version check.

**Interface.** `DashboardView` draws everything with sizes proportional to the view, so one layout serves a 16:10 tablet in landscape and a phone in portrait. Touch targets are plain rectangles checked in `onTouchEvent`. Every on-screen text must exist in both `strings.xml` files.

**Zendure units.** Temperatures arrive in tenths of a kelvin (`2961` → 23.0 °C), voltages in hundredths of a volt, `minSoc`/`socSet` in tenths of a percent. `remainOutTime` of 59940 means "no estimate". `outputPackPower` is power into the battery and `packInputPower` is power out of it; this naming was not confirmed against a live charge or discharge. The meter's `total_power` is positive when importing; export has not been observed yet. The same HTTP API accepts writes at `/properties/write`; the app never uses it.

**Micro inverter data points.** All values are in hundredths: PV1 volts/amps are DP 114/115, PV2 are DP 117/118, AC volts/amps are DP 104/105. Frequency in Hz is DP 116. These were identified by matching live values against the Tuya app. The meaning of DPs 101, 107, 108 and 120 is unknown. The switch state is DP 1.

**Tuya protocol.** `TuyaCodec` and `TuyaConnection` implement the "55AA" frame format: v3.3 with a CRC32 trailer, and v3.4 with a session-key handshake and HMAC-SHA256 trailer. v3.5 is not implemented. The unit tests compare frames byte for byte with [tinytuya](https://github.com/jasonacox/tinytuya).

**Testing without the real devices.** `tools/fake_tuya_device.py` simulates a Tuya switch, so the toggle can be tested without switching the real water heater:

```bash
uv run --with tinytuya python -I tools/fake_tuya_device.py --version 3.4 --port 16834
```

Then either point the app at it by giving a device entry an `ip`, `version` and `port` in the JSON sent by `provision_tuya.sh`, or run the client test against it:

```bash
FAKE_TUYA="3.4:16834" ./gradlew testDebugUnitTest
```

Without `FAKE_TUYA` that one test is skipped.

**Emulator.** An emulator can reach the real devices through the host's network but cannot scan the LAN or hear Tuya broadcasts. Preset the addresses in the app's `devices` shared preferences (`battery_ip`, `meter_ip`) to use it.

**Logs.** Everything the app logs uses the tag `Audun`:

```bash
adb logcat -s Audun
```

## Not built yet

- An in-app settings screen (device addresses, Tuya keys, night hours, poll interval).
- Recording while the app is in the background.
- Automatic water heating on solar surplus.
- Month and year views in History.
