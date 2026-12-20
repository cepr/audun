# Audun — home solar & battery status app (plan)

## 1. Hardware found (surveyed 2026-12-20)

Network: `192.168.0.0/24`, router `192.168.0.1`. Phone: moto g power 2025, Android 16.

| Device | IP | How it talks | Status |
|---|---|---|---|
| **Zendure SolarFlow 2400 Pro** (SN `EEB4AEP1P032861`, 1 battery pack, 4 PV inputs) | 192.168.0.34 | Plain HTTP on port 80, announced over mDNS as `Zendure-solarFlow2400Pro-<SN>._http._tcp` | **Readable today, no login.** `GET /properties/report` returns JSON in ~40 ms |
| **SPD-800 Micro Inverter** (Tuya, "SPD-800 Micro Inverter 2") | 192.168.0.74 (probable) | Tuya LAN protocol **v3.4**, TCP 6668, AES-encrypted. Device ID `bf6beb78e45bfeb0607ue7` | Needs the device's *local key* |
| **Smart Switch** (Tuya DIN-rail on/off switch) | 192.168.0.238 (probable) | Tuya LAN protocol **v3.3**, TCP 6668. Device ID `bfe3f6c553e90be95bmoaf` | Needs local key. On/off only in the Tuya app — no power metering seen |

| **Zendure 1CT-S smart meter** (device ID `TS3Pa0u6`) | 192.168.0.44 | Plain HTTP on port 80, same style of API as the battery | **Readable today, no login.** `GET /properties/report` returns `total_power` (1708 W at survey time) and per-phase `a/b/c_aprt_power`; the clamp is on phase C |

The IP-to-device mapping of the two Tuya devices is inferred from product keys, not confirmed; the local keys will settle it.

So there are two independent PV paths:

1. Four panels → Zendure 2400 Pro (MPPT ×4 + battery + grid inverter) → house.
2. Panel(s) → SPD-800 micro inverter → house AC directly.

Sample Zendure reading at survey time: solar 146 W (34/36/38/37 W per input), battery 31 %, output to home 146 W, pack idle, min SoC 33 %, output limit 1647 W, inverter max 2400 W. The Tuya app showed the micro inverter at 72 W DC in / 68 W AC out, 50 Hz, 298.3 kWh lifetime.

The Smart Switch controls the water heater.

The app runs at home only, on the home WiFi, on an always-on Android tablet. No cloud access at run time.

## 2. Data sources

### Zendure (ready)
- Discover via mDNS (`NsdManager`, `_http._tcp`, name prefix `Zendure-`), fall back to a saved IP.
- Poll `GET http://<ip>/properties/report` every 5 s while the app is in the foreground.
- Fields to use: `solarInputPower`, `solarPower1..4`, `electricLevel`, `packInputPower` (charging), `outputPackPower` (discharging), `outputHomePower`, `gridInputPower`, `remainOutTime`, `minSoc`, `socSet`, `hyperTmp`, `packData[]` (per-pack SoC, voltage, temperature), `faultLevel`/`is_error`, `rssi`.
- Units to convert: temperatures are in 0.1 K (`2961` → 23.0 °C), `BatVolt`/`totalVol` in 0.01 V, `minSoc`/`socSet` in 0.1 %.
- Read-only, permanently. The same API accepts writes (`POST /properties/write`); the app will not use it.

### Zendure 1CT-S meter (ready)
- Poll `GET http://<ip>/properties/report` every 5 s alongside the battery. Announces `_http._tcp` over mDNS without a readable name, so identify it by probing that endpoint for a `total_power` field; fall back to a saved IP.
- `total_power` is grid power at the clamp. To confirm in milestone 1: the sign convention (import positive, export negative assumed) and where the clamp sits relative to the micro inverter.
- House consumption = grid power + Zendure `outputHomePower` − Zendure `gridInputPower` + micro inverter AC power, assuming the clamp is at the grid connection with everything else downstream. Until the micro inverter is connected (milestone 3) the consumption figure is understated by its output and is labelled as such.

### Tuya micro inverter (blocked on one step)
- The LAN protocol needs a 16-character local key per device. It lives in the Tuya cloud; the phone is not rooted so it cannot be pulled from the app.
- One-time step: create a free Tuya IoT Platform project, link the Tuya app account to it, read the keys and the data-point (DP) schema with `tinytuya wizard` on the laptop. Keys stay valid until the device is re-paired.
- Then the app talks to the inverter directly on the LAN: implement the Tuya v3.4 client in Kotlin (session-key handshake, AES-ECB, HMAC-SHA256 framing), send a DP query, and keep the socket open for pushed updates.
- DP numbers for DC power, AC power, daily and lifetime energy, frequency and state get confirmed from the schema in that step.
- Fallback if LAN proves unreliable: Tuya cloud OpenAPI with the same project credentials (works away from home, but depends on Tuya's servers and trial quota).

### Smart Switch (water heater)
- The only device the app controls. Same key retrieval step as the inverter; protocol v3.3 (no session handshake, simpler than v3.4).
- Show on/off state, and switch it with a set command on the switch DP (expected DP 1, confirmed from the schema).
- Control is manual in v1: a toggle with a confirmation of the new state read back from the device. Possible later: automatic "heat water on solar surplus" using the meter reading.

## 3. App

- Target device: **Samsung Galaxy Tab 4, Android 5.0 (API 21)**, 1280×800, 1.5 GB RAM. The phone (Android 16) is the development test device.
- Kotlin, classic Android Views with custom Canvas drawing, single activity, **no external libraries** (no Jetpack Compose, no AndroidX): current Compose needs Android 6+, and it would be slow on this tablet. min SDK 21, target SDK 36. Built with JDK 21, Gradle 8.14.3, Android Gradle Plugin 8.13.
- Platform APIs only: `HttpURLConnection` + `org.json` for Zendure, raw sockets + `javax.crypto` for Tuya, `SQLiteOpenHelper` for history, `SharedPreferences` for settings, a single background polling thread.
- Layers: `data/zendure`, `data/tuya`, `model` (one `PlantState` combining all sources, each with its own freshness timestamp), `ui`.
- Tablet kiosk behaviour: landscape-first layout for 1280×800 that also works on the phone, `FLAG_KEEP_SCREEN_ON`, continuous polling while visible, automatic reconnect after WiFi drops, dimmed night mode and slight periodic layout shift against burn-in.
- Because the tablet is always on, the app itself samples continuously into SQLite; no background service needed.
- Settings: device IPs, Tuya device IDs and local keys, poll interval. Keys are kept in app-private storage; hardware-backed key encryption is not available on Android 5.
- Device discovery: mDNS on Android 5 is unreliable, so the app finds devices by probing the local /24 for `/properties/report` and remembers the addresses.
- Manifest: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`; cleartext HTTP enabled (the devices offer no HTTPS).

### Screens
1. **Dashboard** — total solar now (Zendure + micro inverter), battery % with charge/discharge power and time remaining, house consumption, grid import/export, flow diagram (panels / battery / grid → house), water heater on/off toggle, per-source "updated n s ago" and an offline state for each device.
2. **Details** — per-PV-input watts, battery pack voltage/temperature/cell min-max, micro inverter DC/AC/frequency/energy, switch state, signal strength, fault flags.
3. **History** — today's production, consumption, grid import/export and battery SoC curve from samples stored in SQLite, plus daily totals and self-sufficiency %.
4. **Settings** — discovery, manual IPs, Tuya keys, poll interval.

## 4. Milestones

1. **(built 2026-12-20; verified on the phone including discovery; not yet run on Android 5)** **Project skeleton + Zendure live dashboard** (battery and 1CT-S meter): solar, battery, grid, house consumption. Verified on the phone via adb against the real units. No dependency on Tuya.
2. **(done 2026-12-20)** **Tuya key retrieval.** Done without a developer account: Tuya app User Code + QR login through the `tuya-device-sharing-sdk`. The two keys are in `tuya-keys.local.json` (git-ignored); `tools/provision_tuya.sh` sends them to the app over adb. Inverter data points, matched against the Tuya app: PV1 volts/amps = DP 114/115, PV2 = DP 117/118, AC volts/amps = DP 104/105 (all in hundredths), frequency = DP 116. The switch is DP 1. The inverter reports no energy counters locally; totals will come from the app's own history.
3. **(done 2026-12-20; water heater switching confirmed on the real device by the owner)** **Tuya Kotlin client** (v3.3 and v3.4): micro inverter on the dashboard with combined totals, water heater state and toggle. Tested against `tools/fake_tuya_device.py` and read-only against the real devices.
4. **(built 2026-12-20)** **History**: one SQLite row per minute (kept 60 days) plus per-day energy totals (kept for good), recorded while the app is on screen. History tab with day selector, totals (solar, house, imported, exported, self-supplied %), a power chart and a battery chart; it returns to Live after two minutes without touch.
5. **(built 2026-12-20)** **Tablet polish**: from 22:00 to 07:00 the backlight drops to minimum and the picture is darkened, with a touch restoring full brightness for 30 s; the whole picture shifts a few pixels every three minutes against burn-in; a red notice appears when neither the battery unit nor the meter answers; the app opens by itself after the tablet boots (Android 5; later Android versions block this).

Still open: first run on the Galaxy Tab 4 itself. Not built: an in-app settings screen (device keys are sent with `tools/provision_tuya.sh`; night hours are fixed in `WallDisplay.kt`).

## 5. Decisions

- 1CT-S clamp is at the grid connection; battery and micro inverter are downstream of it.
- Home WiFi only, always-on Galaxy Tab 4 on Android 5.
- Read-only except the water heater switch.
