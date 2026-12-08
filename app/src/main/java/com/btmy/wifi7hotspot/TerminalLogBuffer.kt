package com.btmy.wifi7hotspot

import androidx.compose.runtime.Immutable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Semantic severity level of a single line rendered in the Compose Real-time Kernel Console.
 * 中文：Compose 实时内核控制台单行日志的语义级别枚举。
 */
@Immutable
enum class TerminalLogLevel {
    INFO,
    COMMAND,
    SUCCESS,
    WARN,
    ERROR,
}

/**
 * Supported file formats for exporting sanitized Real-time Kernel Console transcripts.
 * Uses `application/octet-stream` for `.log` so Android `MediaProvider` does not append `.txt`.
 * 中文：实时内核控制台脱敏日志支持的导出文件格式（`.log` 使用 `application/octet-stream` 防止系统自动追加 `.txt` 后缀）。
 */
@Immutable
enum class TerminalExportFormat(
    val extension: String,
    val mimeType: String,
) {
    LOG(extension = "log", mimeType = "application/octet-stream"),
    TXT(extension = "txt", mimeType = "text/plain"),
}

/**
 * Immutable entry stored inside [TerminalLogBuffer] and displayed by `TerminalConsoleCard`.
 * 中文：存储在 [TerminalLogBuffer] 中并供终端日志组件渲染的不可变单行日志记录。
 */
@Immutable
data class TerminalLogEntry(
    val id: Long,
    val timestamp: String,
    val level: TerminalLogLevel,
    val message: String,
) {
    /**
     * Formats this entry as a single plain-text line suitable for clipboard export.
     * 中文：将该条日志格式化为适合剪贴板导出的纯文本单行。
     */
    fun toPlainLine(): String = if (timestamp.isNotEmpty()) "[$timestamp] $message" else message
}

/**
 * Parsed user input action from the interactive terminal command bar.
 * 中文：交互式终端命令输入框解析后的执行动作。
 */
internal sealed interface ResolvedTerminalCommand {
    data object Empty : ResolvedTerminalCommand
    data object Clear : ResolvedTerminalCommand
    data class Execute(
        val shellCommand: String,
        val displayLabel: String? = null,
        val requiresRoot: Boolean = false,
    ) : ResolvedTerminalCommand
}

/**
 * Thread-safe bounded ring buffer capturing sanitized shell commands, stdout/stderr, and runtime
 * status events for the Compose Real-time Kernel Console (`[S8]` credential redaction enforced).
 * 中文：线程安全的有界环形日志缓冲区，为 Compose 实时内核控制台记录脱敏后的特权指令、实时回显与状态事件（强制遵循 `[S8]` 凭据脱敏）。
 */
internal class TerminalLogBuffer(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> String = ::defaultTerminalTimestamp,
) {
    private val entries = ArrayDeque<TerminalLogEntry>(maxEntries.coerceAtLeast(1))
    private var nextId: Long = 1L

    /**
     * Appends one or more newline-delimited lines after `[S8]` credential redaction and returns an
     * immutable snapshot list suitable for Compose state updates.
     * 中文：对输入文本按行切分并执行 `[S8]` 凭据脱敏后写入环形缓冲区，返回可供 Compose 状态直接消费的不可变列表快照。
     */
    @Synchronized
    fun append(rawText: String?, level: TerminalLogLevel? = null): List<TerminalLogEntry> {
        if (rawText.isNullOrEmpty()) return entries.toList()
        val normalized = rawText.replace("\r\n", "\n").replace('\r', '\n')
        val stamp = clock()
        for (rawLine in normalized.split('\n')) {
            val cleaned = redactTerminalLine(rawLine)
            if (cleaned.isEmpty()) continue
            val resolvedLevel = level ?: classifyTerminalLogLevel(cleaned)
            entries.addLast(
                TerminalLogEntry(
                    id = nextId++,
                    timestamp = stamp,
                    level = resolvedLevel,
                    message = cleaned,
                ),
            )
            while (entries.size > maxEntries) {
                entries.removeFirst()
            }
        }
        return entries.toList()
    }

    /**
     * Clears all stored entries and optionally seeds a fresh ready notice line.
     * 中文：清空缓冲区中所有日志记录，并可选写入一条新的就绪提示行。
     */
    @Synchronized
    fun clear(resetMessage: String? = null): List<TerminalLogEntry> {
        entries.clear()
        if (!resetMessage.isNullOrBlank()) {
            return append(resetMessage, TerminalLogLevel.SUCCESS)
        }
        return emptyList()
    }

    /** Returns an immutable snapshot of all buffered entries. 中文：返回当前缓冲日志的不可变快照。 */
    @Synchronized
    fun snapshot(): List<TerminalLogEntry> = entries.toList()

    companion object {
        internal const val DEFAULT_MAX_ENTRIES: Int = 1000
        internal const val EXPORT_SUBDIR: String = "HotspotUnlock"
        private const val MAX_LINE_LENGTH: Int = 512
        private const val REDACTED_TOKEN: String = "[REDACTED]"

        private val ANSI_ESCAPE_REGEX = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")

        // Matches CLI credential flags such as: --passphrase 'secret', --password="secret", --psk value
        private val CLI_SECRET_FLAG_REGEX = Regex(
            pattern = """(--(?:passphrase|sae-password|password|psk|pre-shared-key))(\s*=\s*|\s+)('(?:\\.|[^'])*'|"(?:\\.|[^"])*"|\S+)""",
            option = RegexOption.IGNORE_CASE,
        )

        // Matches JSON credential fields such as: "passphrase": "secret", "preSharedKey":"..."
        private val JSON_SECRET_FIELD_REGEX = Regex(
            pattern = """("(?:wpa_passphrase|sae_password|passphrase|password|pre_shared_key|presharedkey|psk)"\s*:\s*)"(?:\\.|[^"])*"""",
            option = RegexOption.IGNORE_CASE,
        )

        // Matches config / key-value credential lines such as: wpa_passphrase=secret, sae_password=secret
        private val KV_SECRET_REGEX = Regex(
            pattern = """\b(wpa_passphrase|sae_password|passphrase|password|pre_shared_key|presharedkey|psk)(\s*[=:]\s*)('(?:\\.|[^'])*'|"(?:\\.|[^"])*"|\S+)""",
            option = RegexOption.IGNORE_CASE,
        )

        /**
         * Strips ANSI control codes, redacts Wi-Fi passphrases/passwords/PSKs (`[S8]`), and bounds
         * single-line length so arbitrary shell output never leaks credentials or stalls text layout.
         * 中文：清除 ANSI 控制符、严格脱敏任何 Wi-Fi 密码/PSK 凭据（`[S8]`），并限制单行长度防止异常输出阻塞排版。
         */
        fun redactTerminalLine(rawLine: String?): String {
            if (rawLine.isNullOrBlank()) return ""
            var text = ANSI_ESCAPE_REGEX.replace(rawLine, "").trimEnd()
            if (text.isBlank()) return ""
            text = CLI_SECRET_FLAG_REGEX.replace(text) { match ->
                "${match.groupValues[1]}${match.groupValues[2]}$REDACTED_TOKEN"
            }
            text = JSON_SECRET_FIELD_REGEX.replace(text) { match ->
                "${match.groupValues[1]}\"$REDACTED_TOKEN\""
            }
            text = KV_SECRET_REGEX.replace(text) { match ->
                "${match.groupValues[1]}${match.groupValues[2]}$REDACTED_TOKEN"
            }
            return if (text.length <= MAX_LINE_LENGTH) {
                text
            } else {
                text.take(MAX_LINE_LENGTH - 1) + "…"
            }
        }

        /**
         * Infers semantic severity for an unlabelled terminal output line.
         * 中文：根据常见核心前缀与错误关键词自动推断单行终端日志的语义级别。
         */
        fun classifyTerminalLogLevel(line: String): TerminalLogLevel {
            val trimmed = line.trimStart()
            return when {
                trimmed.startsWith("$ ") -> TerminalLogLevel.COMMAND
                trimmed.startsWith("[OK]") || trimmed.startsWith("[Ready]") -> TerminalLogLevel.SUCCESS
                trimmed.startsWith("[!]") ||
                    trimmed.startsWith("ERR_") ||
                    trimmed.contains("Exception", ignoreCase = true) ||
                    trimmed.contains("error:", ignoreCase = true) ||
                    trimmed.contains("failed", ignoreCase = true) ||
                    trimmed.contains("失败") -> TerminalLogLevel.ERROR
                trimmed.startsWith("[WARN]") ||
                    trimmed.contains("warning", ignoreCase = true) ||
                    trimmed.contains("警告") -> TerminalLogLevel.WARN
                else -> TerminalLogLevel.INFO
            }
        }

        /**
         * Formats an executed shell command into a concise single-line `$ ...` terminal summary.
         * Multi-line scripts are summarized around their primary `wifi7core` invocation so console
         * history remains readable without dumping raw boilerplate scripts.
         * 中文：将待执行命令格式化为单行 `$ ...` 终端摘要；多行脚本会自动提取核心指令或折叠行数，避免刷屏。
         */
        fun formatCommandLine(command: String, displayLabel: String? = null): String {
            if (!displayLabel.isNullOrBlank()) {
                return "$ ${redactTerminalLine(displayLabel)}"
            }
            val lines = command.replace("\r\n", "\n")
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (lines.isEmpty()) return "$ (empty)"
            if (lines.size == 1) {
                val single = redactTerminalLine(lines[0])
                return if (single.length <= 240) "$ $single" else "$ ${single.take(239)}…"
            }
            val coreInvocation = lines.lastOrNull { it.contains("/data/local/tmp/wifi7core") }
            val headline = redactTerminalLine(coreInvocation ?: lines.first())
            val clipped = if (headline.length <= 180) headline else headline.take(179) + "…"
            return "$ $clipped (+${lines.size - 1} lines)"
        }

        /**
         * Exports buffered entries as newline-delimited plain text with defensive re-redaction (`[S8]`).
         * 中文：将日志快照导出为换行分隔的纯文本，并在导出前再次执行防漏脱敏（`[S8]`）。
         */
        fun exportPlainText(entries: List<TerminalLogEntry>): String =
            entries.joinToString("\n") { entry ->
                val safeMessage = redactTerminalLine(entry.message)
                if (entry.timestamp.isNotEmpty()) "[${entry.timestamp}] $safeMessage" else safeMessage
            }

        /**
         * Builds a deterministic, filesystem-safe ASCII export file name (`hotspot-console-YYYYMMDD-HHmmss.ext`).
         * 中文：生成跨区域安全的 ASCII 导出文件名（`hotspot-console-YYYYMMDD-HHmmss.log/.txt`）。
         */
        fun buildExportFileName(
            format: TerminalExportFormat,
            timestampMs: Long = System.currentTimeMillis(),
        ): String {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(timestampMs))
            return "hotspot-console-$stamp.${format.extension}"
        }

        /**
         * Renders a complete UTF-8 `.log`/`.txt` export document with metadata header and `[S8]`-redacted lines.
         * 中文：生成包含设备与时间戳摘要头的完整 UTF-8 `.log`/`.txt` 导出文本，并对每行强制执行 `[S8]` 凭据防漏脱敏。
         */
        fun buildExportDocument(
            entries: List<TerminalLogEntry>,
            deviceModel: String = "",
            sdkInt: Int = 0,
            exportedAt: String = defaultExportHeaderTimestamp(),
        ): String {
            val body = exportPlainText(entries)
            val sb = StringBuilder(body.length + 256)
            sb.append("# Hotspot Unlock Console Export\n")
            sb.append("# Exported: ").append(exportedAt).append('\n')
            val cleanModel = deviceModel.replace('\r', ' ').replace('\n', ' ').trim()
            if (cleanModel.isNotEmpty() || sdkInt > 0) {
                sb.append("# Device: ")
                if (cleanModel.isNotEmpty()) sb.append(cleanModel) else sb.append("unknown")
                if (sdkInt > 0) sb.append(" (API ").append(sdkInt).append(')')
                sb.append('\n')
            }
            sb.append("# Lines: ").append(entries.size).append('\n')
            sb.append("------------------------------------------------------------\n")
            if (body.isNotEmpty()) {
                sb.append(body).append('\n')
            }
            return sb.toString()
        }

        private fun defaultTerminalTimestamp(): String =
            SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())

        private fun defaultExportHeaderTimestamp(): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())

        /** Built-in read-only 5 GHz / cross-OEM diagnostic shortcut (Shizuku & Root). 中文：内置 5 GHz 跨机型只读排障快捷指令（Shizuku 与 Root 均可用）。 */
        internal const val CMD_DIAG_5G: String = "diag-5g"

        /** Built-in read-only 6 GHz driver & Band 4 adaptation probe shortcut (Root only). 中文：内置 6 GHz 驱动与 Band 4 适配只读探测快捷指令（仅 Root）。 */
        internal const val CMD_DIAG_6G: String = "diag-6g"

        /** Built-in read-only WCNSS_qcom_cfg.ini 6 GHz & concurrency key reader (Root only). 中文：内置 WCNSS_qcom_cfg.ini 关键射频参数只读检查快捷指令（仅 Root）。 */
        internal const val CMD_DIAG_INI: String = "diag-ini"

        private val DIAG_5G_SHELL_SCRIPT: String =
            """echo "MODEL=${'$'}(getprop ro.product.model) HWC=${'$'}(getprop ro.boot.hwc) SDK=${'$'}(getprop ro.build.version.sdk) UID=${'$'}(id -u)"; """ +
                """if [ -x /data/local/tmp/wifi7core ]; then /data/local/tmp/wifi7core status; /data/local/tmp/wifi7core channels --device --band 5g --width 160; else echo "wifi7core: not deployed yet"; fi; """ +
                """echo "COUNTRY=${'$'}(cmd wifi get-country-code 2>/dev/null | tr '\n' ' ')"; """ +
                """echo "--- SoftAp/Wifi (latest) ---"; """ +
                """dumpsys wifi 2>/dev/null | grep -v "^Resource Name:" | grep -iE "SoftApManager|SoftApStateMachine|ActiveModeWarden|mCurrentSoftAp|11be|StartFailure|Failure|Error" | grep -viE "passphrase|password|preSharedKey" | tail -n 25 || true; """ +
                """echo "--- Tethering (latest) ---"; """ +
                """dumpsys tethering 2>/dev/null | grep -iE "SoftAp|Wifi|Tether|Error|Failed|Upstream" | grep -viE "passphrase|password|preSharedKey" | tail -n 15 || true; """ +
                """echo "--- Logcat (Tethering/SoftAp) ---"; """ +
                """logcat -d -t 200 -s Tethering:I TetheringService:I WifiService:I SoftApManager:I WifiApConfigStore:I ActiveModeWarden:I 2>/dev/null | grep -viE "passphrase|password|preSharedKey" | tail -n 20 || true"""

        private val DIAG_6G_SHELL_SCRIPT: String =
            """echo "MODEL=${'$'}(getprop ro.product.model) HWC=${'$'}(getprop ro.boot.hwc) SDK=${'$'}(getprop ro.build.version.sdk) UID=${'$'}(id -u) SELINUX=${'$'}(getenforce 2>/dev/null)"; """ +
                """if [ -x /data/local/tmp/wifi7core ]; then """ +
                """/data/local/tmp/wifi7core probe-6g; """ +
                """else """ +
                """lsmod 2>/dev/null | grep -iE "qca|wlan|cnss|cfg80211" || true; """ +
                """echo "FW_PATH=${'$'}(cat /sys/module/firmware_class/parameters/path 2>/dev/null)"; """ +
                """find /mnt/vendor/persist /vendor /odm /vendor_dlkm /odm_dlkm /system/bin -maxdepth 5 \( -name "WCNSS_qcom_cfg.ini" -o -name "qca_cld3_*.ko" -o -name "wlan*.ko" -o -name "hostapd" -o -name "hostapd_cli" \) 2>/dev/null || true; """ +
                """echo "--- BDF ---"; """ +
                """find /vendor/firmware /vendor/firmware_mnt /odm/firmware -maxdepth 5 -name "bdwlan*" 2>/dev/null | head -n 20 || true; """ +
                """fi; """ +
                """iw reg get 2>/dev/null || true; """ +
                """iw phy 2>/dev/null | grep -E "Wiphy|Band [0-9]:|5955|6135|6455|6775|7095" || true"""

        private val DIAG_INI_SHELL_SCRIPT: String =
            """FOUND=0; for f in ${'$'}(find /mnt/vendor/persist /vendor /odm -maxdepth 5 -name "WCNSS_qcom_cfg.ini" 2>/dev/null); do """ +
                """FOUND=1; echo "=== ${'$'}f ==="; grep -iE "BandCapability|gindoor|gSapAllowAllChannel|MccToScc|enable_sbs|g11dSupportEnabled|gChannelBondingMode24GHz|override_ht20_40_24g|gEnableApOBSSProt" "${'$'}f" || echo "(no matching keys)"; """ +
                """done; [ "${'$'}FOUND" -eq 0 ] && echo "WCNSS_qcom_cfg.ini not found" || true"""

        /**
         * Curated read-only & control commands supported by this project's `wifi7core` engine and
         * Android RF diagnostics, surfaced as quick-fill capsule chips in the terminal console.
         * 中文：本项目 `wifi7core` 核心引擎与 Android 射频诊断常用命令预设列表，供终端快捷填入。
         */
        val COMMON_TERMINAL_COMMANDS: List<String> = listOf(
            "wifi7core status",
            "wifi7core probe-6g",
            "wifi7core channels --device --band 5g --width 160",
            "wifi7core clients --json",
            "iw dev",
            "iw reg get",
            "cmd wifi status",
            "wifi7core stop",
            "id",
        )

        /**
         * Returns curated quick-fill commands filtered for the current privilege capability so
         * non-Root (Shizuku/ADB) users are not shown Root-only telemetry commands.
         * 中文：按当前权限等级过滤终端常用快捷命令，非 Root（Shizuku/ADB）模式下隐藏仅 Root 可用的命令。
         */
        fun commonCommandsForPrivilege(canUseRoot: Boolean): List<String> =
            if (canUseRoot) {
                COMMON_TERMINAL_COMMANDS
            } else {
                COMMON_TERMINAL_COMMANDS.filterNot {
                    it == "wifi7core clients --json" || it == "wifi7core probe-6g"
                }
            }

        /**
         * Normalizes user-entered terminal input: `clear` resets the console, `diag-5g` / `diag-6g`
         * / `diag-ini` expand to curated read-only compatibility probes, bare `wifi7core` expands
         * to `/data/local/tmp/wifi7core`, and blank input is ignored.
         * 中文：规范化终端输入：`clear` 清空日志，`diag-5g`/`diag-6g`/`diag-ini` 展开为内置只读适配探测脚本，
         * `wifi7core` 简写补全为 `/data/local/tmp/wifi7core`，空白输入忽略。
         */
        fun resolveTerminalCommand(rawInput: String?): ResolvedTerminalCommand {
            val trimmed = rawInput?.trim().orEmpty()
            if (trimmed.isEmpty()) return ResolvedTerminalCommand.Empty
            if (trimmed.equals("clear", ignoreCase = true)) return ResolvedTerminalCommand.Clear
            if (trimmed.equals(CMD_DIAG_5G, ignoreCase = true)) {
                return ResolvedTerminalCommand.Execute(
                    shellCommand = DIAG_5G_SHELL_SCRIPT,
                    displayLabel = "diag-5g (5 GHz compatibility probe)",
                    requiresRoot = false,
                )
            }
            if (trimmed.equals(CMD_DIAG_6G, ignoreCase = true)) {
                return ResolvedTerminalCommand.Execute(
                    shellCommand = DIAG_6G_SHELL_SCRIPT,
                    displayLabel = "diag-6g (6 GHz driver & Band 4 probe)",
                    requiresRoot = true,
                )
            }
            if (trimmed.equals(CMD_DIAG_INI, ignoreCase = true)) {
                return ResolvedTerminalCommand.Execute(
                    shellCommand = DIAG_INI_SHELL_SCRIPT,
                    displayLabel = "diag-ini (WCNSS_qcom_cfg.ini RF keys)",
                    requiresRoot = true,
                )
            }
            val expanded = when {
                trimmed == "wifi7core" -> "/data/local/tmp/wifi7core"
                trimmed.startsWith("wifi7core ") -> "/data/local/tmp/wifi7core " + trimmed.removePrefix("wifi7core ")
                else -> trimmed
            }
            return ResolvedTerminalCommand.Execute(shellCommand = expanded)
        }
    }
}
