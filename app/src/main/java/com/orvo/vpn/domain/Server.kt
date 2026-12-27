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

data class AppSettings(
    val useVpnGate: Boolean = true,
    val useRemoteFeed: Boolean = false,
    val mirrorUrls: List<String> = emptyList(),
    val remoteFeedUrl: String = "",
    val autoBest: Boolean = true,
    val preferredProtocol: PreferredProtocol = PreferredProtocol.AUTO,
    val defaultUsername: String = "",
    val defaultPassword: String = "",
    val disallowedApplications: List<String> = emptyList(),
    val localImports: List<OvpnImport> = emptyList()
)

fun Server.autoRankScore(preferredProtocol: PreferredProtocol): Double {
    val protocolBoost = when {
        preferredProtocol == PreferredProtocol.AUTO -> if (protocol == "UDP") 4.0 else 0.0
        preferredProtocol.name == protocol -> 6.0
        else -> 0.0
    }
    return kotlin.math.ln(speedMbps + 1.0) * 18.0 -
        pingMs.coerceAtLeast(0) * 0.025 -
        sessions.coerceAtLeast(0) * 0.18 +
        uptimeHours.coerceAtMost(24.0 * 30) * 0.025 +
        protocolBoost + (score.coerceAtLeast(0) / 1_000_000.0).coerceAtMost(2.0)
}

fun String.asEnglishDigits(): String = map { char ->
    if (char in '٠'..'٩') '0' + (char - '٠')
    else if (char in '۰'..'۹') '0' + (char - '۰')
    else char
}.joinToString("")

fun countryNameArabic(code: String, fallback: String): String = when (code.uppercase()) {
    "TR" -> "تركيا"
    "US" -> "الولايات المتحدة"
    "GB" -> "المملكة المتحدة"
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
    else -> fallback
}
