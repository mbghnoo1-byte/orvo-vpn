package com.orvo.vpn.domain

data class Server(
    val id: String,
    val name: String,
    val country: String,
    val countryCode: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val sourceLabel: String,
    val tier: String = "free",
    val enabled: Boolean = true,
    val username: String = "vpn",
    val password: String = "vpn",
    val config: String,
    val speedMbps: Double = 0.0,
    val pingMs: Long = 0,
    val sessions: Int = 0,
    val uptimeHours: Double = 0.0,
    val score: Long = 0
)

data class OvpnImport(
    val id: String,
    val name: String,
    val config: String,
    val username: String = "",
    val password: String = ""
)

enum class PreferredProtocol { AUTO, UDP, TCP }

enum class DnsOption(val label: String, val primary: String, val secondary: String) {
    AUTO("تلقائي", "1.1.1.1", "8.8.8.8"),
    CLOUDFLARE("Cloudflare (1.1.1.1)", "1.1.1.1", "1.0.0.1"),
    GOOGLE("Google (8.8.8.8)", "8.8.8.8", "8.8.4.4"),
    ADGUARD("AdGuard", "94.140.14.14", "94.140.15.15")
}

enum class MtuOption(val label: String, val mtu: Int) {
    AUTO("تلقائي", 1400),
    MTU_1400("1400", 1400),
    MTU_1360("1360", 1360),
    MTU_1280("1280", 1280)
}

data class AppSettings(
    val useVpnGate: Boolean = true,
    val useRemoteFeed: Boolean = false,
    val mirrorUrls: List<String> = emptyList(),
    val remoteFeedUrl: String = "",
    val autoBest: Boolean = true,
    val autoConnectOnLaunch: Boolean = false,
    val autoReconnect: Boolean = true,
    val preferredProtocol: PreferredProtocol = PreferredProtocol.AUTO,
    val dnsOption: DnsOption = DnsOption.AUTO,
    val ipv6LeakProtection: Boolean = true,
    val mtuOption: MtuOption = MtuOption.AUTO,
    val compatibilityMode: Boolean = false,
    val defaultUsername: String = "",
    val defaultPassword: String = "",
    val disallowedApplications: List<String> = emptyList(),
    val localImports: List<OvpnImport> = emptyList()
)

fun Server.autoRankScore(preferredProtocol: PreferredProtocol): Double {
    val protocolBoost = when {
        preferredProtocol == PreferredProtocol.AUTO -> if (protocol == "TCP") 6.0 else 0.0
        preferredProtocol.name == protocol -> 6.0
        else -> 0.0
    }
    val portBoost = if (port == 443) 35.0 else 0.0
    return kotlin.math.ln(speedMbps + 1.0) * 18.0 -
        pingMs.coerceAtLeast(0) * 0.025 -
        sessions.coerceAtLeast(0) * 0.18 +
        uptimeHours.coerceAtMost(24.0 * 30) * 0.025 +
        protocolBoost + portBoost + (score.coerceAtLeast(0) / 1_000_000.0).coerceAtMost(2.0)
}

fun String.sanitizeDisplayText(): String = filterNot { ch ->
    ch.isISOControl() || ch in '\u202A'..'\u202E' || ch in '\u2066'..'\u2069'
}.trim()

fun String.asEnglishDigits(): String = map { char ->
    if (char in '٠'..'٩') '0' + (char - '٠')
    else if (char in '۰'..'۹') '0' + (char - '۰')
    else char
}.joinToString("")

fun countryNameArabic(code: String, fallback: String): String {
    val normalized = code.trim().uppercase()
    val explicit = when (normalized) {
        "TR" -> "تركيا"
        "US" -> "الولايات المتحدة"
        "GB", "UK" -> "المملكة المتحدة"
        "DE" -> "ألمانيا"
        "FR" -> "فرنسا"
        "NL" -> "هولندا"
        "JP" -> "اليابان"
        "CA" -> "كندا"
        "CH" -> "سويسرا"
        "SE" -> "السويد"
        "ES" -> "إسبانيا"
        "IT" -> "إيطاليا"
        "PL" -> "بولندا"
        "RO" -> "رومانيا"
        "UA" -> "أوكرانيا"
        "CZ" -> "التشيك"
        "RU" -> "روسيا"
        "KR" -> "كوريا الجنوبية"
        "SG" -> "سنغافورة"
        "AU" -> "أستراليا"
        "TH" -> "تايلاند"
        "VN" -> "فيتنام"
        "ID" -> "إندونيسيا"
        "MY" -> "ماليزيا"
        "PH" -> "الفلبين"
        "IN" -> "الهند"
        "HK" -> "هونغ كونغ"
        "TW" -> "تايوان"
        "BR" -> "البرازيل"
        "MX" -> "المكسيك"
        "AR" -> "الأرجنتين"
        "AE" -> "الإمارات"
        "SA" -> "السعودية"
        "IQ" -> "العراق"
        "EG" -> "مصر"
        "JO" -> "الأردن"
        "FI" -> "فنلندا"
        "NO" -> "النرويج"
        "DK" -> "الدنمارك"
        "AT" -> "النمسا"
        "BE" -> "بلجيكا"
        "IE" -> "أيرلندا"
        "PT" -> "البرتغال"
        "GR" -> "اليونان"
        "BG" -> "بلغاريا"
        "HU" -> "المجر"
        else -> null
    }
    if (explicit != null) return explicit
    if (normalized.length == 2) {
        val localized = java.util.Locale("", normalized).getDisplayCountry(java.util.Locale("ar"))
        if (localized.isNotBlank() && !localized.equals(normalized, ignoreCase = true)) {
            return localized
        }
    }
    return fallback
}
