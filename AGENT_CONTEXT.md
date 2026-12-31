# ORVO-VPN project context

- Android application: Kotlin, Jetpack Compose, Material 3; package `com.orvo.vpn`.
- `data/providers`: VPN Gate CSV, Remote JSON, and imported `.ovpn` providers.
- `data/cache`: DataStore-backed settings and parsed server cache; credentials, imported profiles, and the server cache use Android Keystore-backed AES-GCM.
- `domain`: server/settings models, ranking, and OpenVPN config sanitation.
- `vpn`: OpenVPN 3 Android engine integration, lifecycle, failover, and notification.
- `ui`: Arabic RTL Compose screens and the shared theme.
- Real engine: Maven Central AAR `io.github.tim06:openvpn:1.1.3`; it packages OpenVPN 3 `VpnService` and native libraries for arm64-v8a and armeabi-v7a.
- Build a debug APK with `./gradlew assembleDebug` (JDK 17 and Android SDK 35).
- Colors: background `#050B14`; surface `#0B172A`; modal `#0F2038`; border `#152C4A`.
- Accents: `#0EA5E9`, `#0891B2`, connected glow `#22D3EE`.
- Status: connected `#10B981`, connecting `#38BDF8`, disconnected `#64748B`, error `#F43F5E`.
- Text: primary `#F1F5F9`; secondary `#94A3B8`.
- Public VPN Gate relays are operated by third-party volunteers; the app does not collect user data.
