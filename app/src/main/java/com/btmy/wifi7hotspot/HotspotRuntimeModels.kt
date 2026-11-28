package com.btmy.wifi7hotspot

import com.btmy.wifi7hotspot.ui.screens.profiles.MultiBandMode
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftState
import com.btmy.wifi7hotspot.ui.screens.profiles.WifiGeneration

/**
 * Typed live RF snapshot decoded from `wifi7core status --json` or dual-band AP readback.
 * Strictly represents observed runtime state, never filled from draft user intent.
 * 中文：由 `wifi7core status --json`（或双频热点回读）解码的运行态射频快照，仅表达实测状态而不混入草稿意图。
 */
internal data class RuntimeHotspotStatus(
    val isRunning: Boolean,
    val ssid: String?,
    val isHidden: Boolean,
    val band: RadioConfig.Band?,
    val channel: Int?,
    val frequencyMhz: Int?,
    val bandwidthMhz: Int?,
    val securityKey: String?,
    val security: RadioConfig.Security?,
    val reportedStandard: Int?,
    val wifi6Requested: Boolean? = null,
    val wifi7Requested: Boolean? = null,
    val phyRateMbps: Int?,
    val phyRateIsEstimate: Boolean,
    val staConnected: Boolean = false,
    val staFrequencyMhz: Int? = null,
    val hostapd11beEnabled: Boolean? = null,
    val multiBandMode: MultiBandMode = MultiBandMode.SINGLE,
    val secondaryBand: RadioConfig.Band? = null,
    val secondaryChannel: Int? = null,
    val secondaryFrequencyMhz: Int? = null,
    val secondaryBandwidthMhz: Int? = null,
) {
    /**
     * Returns whether this running hotspot's observed RF parameters differ from [draft],
     * indicating a restart is needed for the edited configuration to take effect.
     * 中文：判断当前运行热点的实测射频参数是否与草稿 [draft] 不一致，用于提示用户重启生效。
     */
    fun differsFromDraft(draft: RadioDraftState): Boolean {
        if (!isRunning) return false
        if (multiBandMode != draft.multiBandMode) return true
        if (band != null && band != draft.band) return true
        if (bandwidthMhz != null && bandwidthMhz != draft.bandwidthMhz) return true
        if (draft.primaryChannel != RadioDraftPolicy.AUTO_CHANNEL &&
            channel != null &&
            channel != draft.primaryChannel
        ) return true
        if (security != null && security != draft.security) return true
        if (isHidden != !draft.ssidBroadcast) return true
        val desiredWifi7 = draft.wifiGeneration == WifiGeneration.WIFI_7
        val desiredWifi6 = draft.wifiGeneration != WifiGeneration.WIFI_5
        if (wifi7Requested != null && wifi7Requested != desiredWifi7) return true
        if (hostapd11beEnabled != null && hostapd11beEnabled != desiredWifi7) return true
        if (wifi6Requested != null && wifi6Requested != desiredWifi6) return true
        return false
    }
}

/**
 * Decoded client telemetry payload from `wifi7core clients --json`.
 * 中文：由 `wifi7core clients --json` 解析出的已连接客户端遥测快照。
 */
internal data class ParsedClientSnapshot(
    val status: String,
    val sampledAtMs: Long,
    val peers: List<HotspotCardState.Peer>,
)

/**
 * Parses `wifi7core status --json` using the built-in strict JSON parser (no Android `org.json` stubs).
 * 中文：解析 `wifi7core status --json` 输出为 [RuntimeHotspotStatus]，不依赖 Android `org.json` 桩实现。
 */
internal fun parseStatusJson(raw: String?): RuntimeHotspotStatus? {
    if (raw.isNullOrBlank()) return null
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val root = parseJsonObject(raw.substring(start, end + 1)) ?: return null
    val isRunning = root["is_running"] as? Boolean ?: return null
    val rawSsid = (root["ssid"] as? String)?.trim()
    val ssid = rawSsid?.takeIf { it.isNotEmpty() && it != "--" }
    val isHidden = root["is_hidden"] as? Boolean ?: false
    val frequency = (root["frequency"] as? Long)?.toInt()?.takeIf { it > 0 }
    val bandKey = root["band"] as? String
    val band = RadioConfig.Band.entries.firstOrNull { it.key == bandKey }
        ?: frequency?.let { freq ->
            when (FrameworkChannelState.bandFromFrequency(freq)) {
                FrameworkChannelState.Band.GHZ_24 -> RadioConfig.Band.BAND_24G
                FrameworkChannelState.Band.GHZ_5 -> RadioConfig.Band.BAND_5G
                FrameworkChannelState.Band.GHZ_6 -> RadioConfig.Band.BAND_6G
                FrameworkChannelState.Band.UNKNOWN -> null
            }
        }
    val channel = (root["channel"] as? Long)?.toInt()?.takeIf { it > 0 }
    val bandwidthMhz = (root["bandwidth_mhz"] as? Long)?.toInt()?.takeIf { it > 0 }
    val securityKey = (root["security"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
    val security = securityKey?.let { RadioConfig.Security.fromKey(it) }
    val reportedStandard = (root["reported_standard"] as? Long)?.toInt()
    val wifi6Requested = root["wifi6_requested"] as? Boolean
    val wifi7Requested = root["wifi7_requested"] as? Boolean
    val phyRateMbps = (root["phy_rate_mbps"] as? Long)?.toInt()?.takeIf { it > 0 }
    val phyRateIsEstimate = root["phy_rate_is_estimate"] as? Boolean ?: true
    val staConnected = root["sta_connected"] as? Boolean ?: false
    val staFrequencyMhz = (root["sta_frequency"] as? Long)?.toInt()?.takeIf { it > 0 }
    val hostapd11beEnabled = root["hostapd_11be_enabled"] as? Boolean
    val multiBandMode = MultiBandMode.fromKey(root["multi_band_mode"] as? String)
    val secondaryFreq = (root["secondary_frequency"] as? Long)?.toInt()?.takeIf { it > 0 }
    val secondaryBandKey = root["secondary_band"] as? String
    val secondaryBand = RadioConfig.Band.entries.firstOrNull { it.key == secondaryBandKey }
        ?: secondaryFreq?.let { freq ->
            when (FrameworkChannelState.bandFromFrequency(freq)) {
                FrameworkChannelState.Band.GHZ_24 -> RadioConfig.Band.BAND_24G
                FrameworkChannelState.Band.GHZ_5 -> RadioConfig.Band.BAND_5G
                FrameworkChannelState.Band.GHZ_6 -> RadioConfig.Band.BAND_6G
                FrameworkChannelState.Band.UNKNOWN -> null
            }
        }
    val secondaryChannel = (root["secondary_channel"] as? Long)?.toInt()?.takeIf { it > 0 }
    val secondaryBandwidthMhz = (root["secondary_bandwidth_mhz"] as? Long)?.toInt()?.takeIf { it > 0 }
    return RuntimeHotspotStatus(
        isRunning = isRunning,
        ssid = ssid,
        isHidden = isHidden,
        band = band,
        channel = channel,
        frequencyMhz = frequency,
        bandwidthMhz = bandwidthMhz,
        securityKey = securityKey,
        security = security,
        reportedStandard = reportedStandard,
        wifi6Requested = wifi6Requested,
        wifi7Requested = wifi7Requested,
        phyRateMbps = phyRateMbps,
        phyRateIsEstimate = phyRateIsEstimate,
        staConnected = staConnected,
        staFrequencyMhz = staFrequencyMhz,
        hostapd11beEnabled = hostapd11beEnabled,
        multiBandMode = multiBandMode,
        secondaryBand = secondaryBand,
        secondaryChannel = secondaryChannel,
        secondaryFrequencyMhz = secondaryFreq,
        secondaryBandwidthMhz = secondaryBandwidthMhz,
    )
}

private val CONTROL_ERROR_WRAPPERS = listOf(
    "操作执行失败:",
    "operation failed:",
    "radio verification failed:",
    "vendor adaptation failed:",
    "vendor rf post-configuration failed:",
    "vendor rf pre-configuration failed:",
)

/**
 * Strips CLI status tags (`[!]`, `[*]`, `[OK]`, `->`) from a `wifi7core` output line, selects the active
 * locale when bilingual (`en | zh`), and drops any line containing credential keywords.
 * 中文：清理 `wifi7core` 输出行前缀与错误包装词，按当前语言切分双语消息，并过滤任何含密码敏感词的行。
 */
internal fun sanitizeControlOutputLine(raw: String?, preferChinese: Boolean = false): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val lower = trimmed.lowercase()
    if (lower.contains("passphrase") || lower.contains("sae_password") || lower.contains("password")) {
        return null
    }
    var cleaned = when {
        trimmed.startsWith("[!]") -> trimmed.removePrefix("[!]").trim()
        trimmed.startsWith("[*]") -> trimmed.removePrefix("[*]").trim()
        trimmed.startsWith("[OK]") -> trimmed.removePrefix("[OK]").trim()
        trimmed.startsWith("->") -> trimmed.removePrefix("->").trim()
        else -> return null
    }
    var stripped = true
    while (stripped && cleaned.isNotEmpty()) {
        stripped = false
        for (prefix in CONTROL_ERROR_WRAPPERS) {
            if (cleaned.startsWith(prefix, ignoreCase = true)) {
                cleaned = cleaned.substring(prefix.length).trim()
                stripped = true
                break
            }
        }
    }
    val separatorIdx = cleaned.indexOf(" | ")
    if (separatorIdx >= 0) {
        val enPart = cleaned.substring(0, separatorIdx).trim()
        val zhPart = cleaned.substring(separatorIdx + 3).trim()
        cleaned = when {
            preferChinese && zhPart.isNotEmpty() -> zhPart
            !preferChinese && enPart.isNotEmpty() -> enPart
            else -> enPart.ifEmpty { zhPart }
        }
    }
    if (cleaned.isEmpty()) return null
    return if (cleaned.length <= 240) cleaned else cleaned.take(237) + "..."
}

/**
 * Parses `wifi7core clients --json` enforcing strict schema v1 field types matching `MainActivity`.
 * 中文：按 schema v1 严格校验并解析 `wifi7core clients --json` 客户端 PHY 遥测负载。
 */
internal fun parseClientTelemetryJson(raw: String?): ParsedClientSnapshot? {
    if (raw.isNullOrBlank()) return null
    val root = parseJsonObject(raw.trim()) ?: return null
    val schemaVersion = (root["schema_version"] as? Long)?.toInt() ?: return null
    if (schemaVersion != 1) return null
    val status = root["status"] as? String ?: return null
    if (status != "ready") {
        return ParsedClientSnapshot(status = status, sampledAtMs = 0L, peers = emptyList())
    }
    val sampledAtMs = root["sampled_at_ms"] as? Long ?: return null
    val rawClients = root["clients"] as? List<*> ?: return null
    val peers = ArrayList<HotspotCardState.Peer>(rawClients.size)
    for (entry in rawClients) {
        val obj = entry as? Map<*, *> ?: return null
        val iface = obj["interface"] as? String ?: return null
        val mac = obj["mac"] as? String ?: return null
        val connectedSeconds = obj["connected_seconds"] as? Long ?: return null
        val txKbps = obj["tx_kbps"] as? Long ?: 0L
        val rxKbps = obj["rx_kbps"] as? Long ?: 0L
        val txPackets = obj["tx_packets"] as? Long ?: -1L
        val rxPackets = obj["rx_packets"] as? Long ?: -1L
        val protocol = obj["protocol"] as? String ?: ""
        val protocolEvidence = obj["protocol_evidence"] as? String ?: ""
        peers.add(
            HotspotCardState.Peer(
                iface,
                mac,
                connectedSeconds,
                txKbps,
                rxKbps,
                txPackets,
                rxPackets,
                protocol,
                protocolEvidence,
            ),
        )
    }
    return ParsedClientSnapshot(status = status, sampledAtMs = sampledAtMs, peers = peers)
}

/**
 * Parses and deduplicates the IEEE 802.11 channel list returned by `wifi7core channels --device --json`.
 * 中文：解析 `wifi7core channels --device --json` 返回的设备可用信道整数列表（范围 1..233 去重）。
 */
internal fun parseDeviceChannelsJson(raw: String?): List<Int>? {
    if (raw.isNullOrBlank()) return null
    val trimmed = raw.trim()
    val start = trimmed.indexOf('[')
    val end = trimmed.lastIndexOf(']')
    if (start < 0 || end <= start) return null
    val parsed = MiniJsonParser(trimmed.substring(start, end + 1)).parseValue() as? List<*> ?: return null
    val channels = LinkedHashSet<Int>(parsed.size)
    for (item in parsed) {
        val number = (item as? Long)?.toInt() ?: return null
        if (number in 1..233) {
            channels.add(number)
        }
    }
    return channels.toList()
}

/**
 * Extracts real kernel WLAN hardware identifiers (`PCI_ID`, `DRIVER`, `OF_COMPATIBLE_0`) from `uevent`.
 * 中文：从 `/sys/class/net/wlanN/device/uevent` 解析真实的内核无线网卡 PCI ID、驱动名或设备树标识。
 */
internal fun parsePrivilegedWlanChip(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    var pciId: String? = null
    var driver: String? = null
    var ofCompatible: String? = null
    for (line in raw.lineSequence()) {
        val idx = line.indexOf('=')
        if (idx <= 0) continue
        val key = line.substring(0, idx).trim()
        val value = line.substring(idx + 1).trim()
        if (value.isEmpty()) continue
        when (key) {
            "PCI_ID" -> if (pciId == null) pciId = value
            "DRIVER" -> if (driver == null) driver = value
            "OF_COMPATIBLE_0" -> if (ofCompatible == null) ofCompatible = value
        }
    }
    return when {
        pciId != null && driver != null -> "PCI $pciId ($driver)"
        pciId != null -> "PCI $pciId"
        ofCompatible != null -> ofCompatible
        driver != null -> driver
        else -> null
    }
}

/**
 * Returns whether 802.11be (Wi-Fi 7) is genuinely active on the running AP.
 * On Qualcomm/ColorOS AIDL V1 hostapd, `onApInstanceInfoChanged` may report `WIFI_STANDARD_11AX` (6)
 * even when hostapd enabled `ieee80211be=1`; if `hostapd11beEnabled` is explicitly `false`, returns `false`.
 * 中文：判定运行中热点是否真实启用 802.11be（Wi-Fi 7），兼容高通/ColorOS AIDL V1 上报偏差，
 * 且在 `hostapd` 明确关闭 `ieee80211be=0` 时绝不误报 Wi-Fi 7。
 */
internal fun isEffectiveWifi7Active(
    reportedStandard: Int?,
    wifi7Requested: Boolean? = null,
    hostapd11beEnabled: Boolean? = null,
): Boolean {
    if (reportedStandard == 8) return true
    if (hostapd11beEnabled == true) return true
    if (hostapd11beEnabled == false) return false
    return reportedStandard == 6 && wifi7Requested == true
}

/**
 * Maps observed client protocol or framework `SoftApInfo.wifiStandard` telemetry to a UI [WifiGeneration].
 * 中文：将实测客户端协议或系统 `SoftApInfo.wifiStandard` 遥测映射为界面展示用的 [WifiGeneration]。
 */
internal fun observedWifiGeneration(
    clientProtocol: String?,
    reportedStandard: Int?,
    band: RadioConfig.Band?,
    wifi7Requested: Boolean? = null,
    hostapd11beEnabled: Boolean? = null,
): WifiGeneration? = when (clientProtocol) {
    "wifi7" -> WifiGeneration.WIFI_7
    "wifi6" -> if (band == RadioConfig.Band.BAND_6G) WifiGeneration.WIFI_6E else WifiGeneration.WIFI_6
    "wifi5" -> WifiGeneration.WIFI_5
    else -> when {
        isEffectiveWifi7Active(reportedStandard, wifi7Requested, hostapd11beEnabled) -> WifiGeneration.WIFI_7
        reportedStandard == 6 -> if (band == RadioConfig.Band.BAND_6G) WifiGeneration.WIFI_6E else WifiGeneration.WIFI_6
        reportedStandard == 5 -> WifiGeneration.WIFI_5
        else -> null
    }
}

/**
 * Formats an IEEE 802.11 protocol label (`802.11be`, `802.11ax (6E)`, `802.11ax`, `802.11ac`, `802.11n`)
 * from observed client or AP telemetry.
 * 中文：依据客户端或热点实测状态生成对应的 IEEE 802.11 协议标准标签。
 */
internal fun observedProtocolLabel(
    clientProtocol: String?,
    reportedStandard: Int?,
    band: RadioConfig.Band?,
    wifi7Requested: Boolean? = null,
    hostapd11beEnabled: Boolean? = null,
): String? = when (clientProtocol) {
    "wifi7" -> "802.11be"
    "wifi6" -> if (band == RadioConfig.Band.BAND_6G) "802.11ax (6E)" else "802.11ax"
    "wifi5" -> "802.11ac"
    else -> when {
        isEffectiveWifi7Active(reportedStandard, wifi7Requested, hostapd11beEnabled) -> "802.11be"
        reportedStandard == 6 -> if (band == RadioConfig.Band.BAND_6G) "802.11ax (6E)" else "802.11ax"
        reportedStandard == 5 -> "802.11ac"
        reportedStandard == 4 -> "802.11n"
        else -> null
    }
}

/**
 * Strictly parses a top-level RFC-8259 JSON object into a string-keyed map, returning `null` on error.
 * 中文：严格解析顶层 RFC-8259 JSON 对象为字符串键值映射，格式非法或含尾随垃圾字符时返回 `null`。
 */
internal fun parseJsonObject(text: String): Map<String, Any?>? {
    return runCatching {
        val parser = MiniJsonParser(text)
        val value = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.isAtEnd()) null else value as? Map<*, *>
    }.getOrNull()?.let { rawMap ->
        // MiniJsonParser.parseObject() guarantees String keys; JVM erasure requires an unchecked cast.
        @Suppress("UNCHECKED_CAST")
        rawMap as Map<String, Any?>
    }
}

/** Minimal strict RFC-8259 JSON parser (JVM & Android compatible, zero external deps). */
private class MiniJsonParser(private val input: String) {
    private var pos: Int = 0

    fun isAtEnd(): Boolean = pos >= input.length

    fun skipWhitespace() {
        while (pos < input.length && input[pos] in charArrayOf(' ', '\t', '\r', '\n')) {
            pos++
        }
    }

    fun parseValue(): Any? {
        skipWhitespace()
        if (pos >= input.length) throw IllegalArgumentException("Unexpected end of JSON")
        return when (val ch = input[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected JSON char: $ch")
        }
    }

    private fun parseObject(): Map<String, Any?> {
        pos++ // '{'
        skipWhitespace()
        val map = LinkedHashMap<String, Any?>()
        if (pos < input.length && input[pos] == '}') {
            pos++
            return map
        }
        while (true) {
            skipWhitespace()
            if (pos >= input.length || input[pos] != '"') {
                throw IllegalArgumentException("Expected object key")
            }
            val key = parseString()
            skipWhitespace()
            if (pos >= input.length || input[pos] != ':') {
                throw IllegalArgumentException("Expected ':'")
            }
            pos++
            map[key] = parseValue()
            skipWhitespace()
            if (pos >= input.length) throw IllegalArgumentException("Unterminated object")
            when (input[pos]) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return map
                }
                else -> throw IllegalArgumentException("Expected ',' or '}'")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        pos++ // '['
        skipWhitespace()
        val list = ArrayList<Any?>()
        if (pos < input.length && input[pos] == ']') {
            pos++
            return list
        }
        while (true) {
            list.add(parseValue())
            skipWhitespace()
            if (pos >= input.length) throw IllegalArgumentException("Unterminated array")
            when (input[pos]) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return list
                }
                else -> throw IllegalArgumentException("Expected ',' or ']'")
            }
        }
    }

    private fun parseString(): String {
        pos++ // opening '"'
        val out = StringBuilder()
        while (pos < input.length) {
            val ch = input[pos++]
            when (ch) {
                '"' -> return out.toString()
                '\\' -> {
                    if (pos >= input.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = input[pos++]) {
                        '"', '\\', '/' -> out.append(esc)
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            if (pos + 4 > input.length) throw IllegalArgumentException("Invalid unicode escape")
                            val code = input.substring(pos, pos + 4).toInt(16)
                            out.append(code.toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Invalid escape: \\$esc")
                    }
                }
                else -> out.append(ch)
            }
        }
        throw IllegalArgumentException("Unterminated string")
    }

    private fun parseLiteral(literal: String, value: Any?): Any? {
        if (!input.startsWith(literal, pos)) throw IllegalArgumentException("Expected $literal")
        pos += literal.length
        return value
    }

    private fun parseNumber(): Number {
        val start = pos
        if (input[pos] == '-') pos++
        while (pos < input.length && input[pos] in '0'..'9') pos++
        var isFloat = false
        if (pos < input.length && input[pos] == '.') {
            isFloat = true
            pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
        }
        if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
            isFloat = true
            pos++
            if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
        }
        val token = input.substring(start, pos)
        return if (isFloat) token.toDouble() else token.toLong()
    }
}
