# ORVO VPN

Android VPN application using Kotlin, Jetpack Compose, Material 3, and an actual OpenVPN 3 Android `VpnService`. The application ID is `com.orvo.vpn`.

## Download

[Download the latest APK](https://github.com/mbghnoo1-byte/orvo-vpn/releases/latest/download/ORVO-VPN.apk)

## Architecture

- `data/providers`: modular VPN Gate CSV, optional remote JSON, and local `.ovpn` providers.
- `data/cache`: DataStore preferences and a locally cached server list for offline startup.
- `domain`: server/config models, OpenVPN config sanitation, and Auto-Best scoring.
- `vpn`: the Maven Central `io.github.tim06:openvpn:1.1.3` OpenVPN 3 Android engine, `VpnService.prepare()` flow, connection lifecycle, notification, and bounded Auto-Failover.
- `ui`: Arabic RTL Compose home, country/server picker, and settings screens.

The verified OpenVPN AAR bundles `libovpn3.so` for `arm64-v8a` and `armeabi-v7a` (also x86/x86_64). The app uses the engine's real connection callbacks; it does not simulate a connected state. Live byte rates are read from Android's per-UID `TrafficStats`.

## Remote JSON feed

The feed URL is optional and disabled by default. It may return a JSON array of objects with these fields:

```json
[
  {
    "id": "tr-vps-01",
    "name": "Istanbul VPS",
    "country": "Turkey",
    "countryCode": "TR",
    "protocol": "UDP",
    "host": "203.0.113.10",
    "port": 1194,
    "sourceLabel": "Private VPS",
    "tier": "free",
    "enabled": true,
    "username": "vpn",
    "password": "vpn",
    "ovpnBase64": "Y2xpZW50Li4u"
  }
]
```

Use either `ovpnBase64` (UTF-8 `.ovpn` contents encoded as Base64) or `ovpnUrl` (URL serving a `.ovpn` file). Disabled entries are skipped. Keep feed endpoints under your control and use HTTPS.

VPN Gate data is fetched from `https://www.vpngate.net/api/iphone/`; additional mirror URLs can be set in the app. Imported profiles are copied into private app storage with their local settings. Custom usernames/passwords and profiles are stored locally and are not uploaded by the app.

## Build

Requirements: JDK 17 and Android SDK Platform 35.

```sh
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions builds it and updates the rolling `latest` release.

## Privacy

VPN Gate relays are public servers operated by third-party volunteers. Their operators may observe traffic that traverses those relays; avoid sending sensitive information through untrusted servers. ORVO-VPN does not collect user data. Saved credentials, imported profiles, and the cached server list are encrypted locally with Android Keystore-backed AES-GCM. Clearing the server cache also clears its last-updated timestamp.

## Limitations

The current OpenVPN engine AAR does not apply per-application exclusions to its internal `VpnService.Builder`; split tunneling is therefore not exposed as a working setting. Per-UID traffic counters report bytes attributed to the app, not server-side tunnel payload totals.
