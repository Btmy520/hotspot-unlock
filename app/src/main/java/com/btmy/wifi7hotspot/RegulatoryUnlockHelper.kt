package com.btmy.wifi7hotspot

import androidx.compose.runtime.Immutable

/**
 * Real kernel/framework Wi-Fi regulatory domain and STA+AP concurrency-bypass readback snapshot.
 * Reflects in-memory state only without touching persistent system/vendor flash partitions (`[S4]`, `[S6]`).
 * 中文：内核与框架实测 Wi-Fi 监管域及并发绕过状态快照；所有高通驱动调优仅驻留内存，绝不写入持久分区（`[S4]`、`[S6]`）。
 */
@Immutable
data class RegulatoryDomainState(
    val countryCode: String?,
    val sixGhzReadyChannels: Int,
    val forcedActive: Boolean,
    val busy: Boolean = false,
    val concurrencyBypassActive: Boolean = false,
) {
    /** Whether at least one 6 GHz Band 4 channel is enabled in `iw phy`. 中文：当前是否有可用 6 GHz Band 4 信道。 */
    val isSixGhzUnlocked: Boolean
        get() = sixGhzReadyChannels > 0
}

/**
 * Root-only POSIX shell command builder for in-memory 6 GHz regulatory unlock and Qualcomm Force-SCC bypass.
 * Delegates Qualcomm driver discovery, read-only `tmpfs` minimal INI overlay, safe `rmmod`/`insmod` reload,
 * and self-healing rollback to the unified native `/data/local/tmp/wifi7core driver-inject` engine
 * (`[S1]`, `[S4]`, `[S7]`).
 * 中文：Root 专属的 6 GHz 监管域解锁与高通 Force-SCC 绕过命令生成器；统一委托给原生 `wifi7core driver-inject`
 * 事务引擎执行动态驱动探测、只读 `tmpfs` 覆盖与失败自愈回滚，彻底消除硬编码与重复脚本（`[S1]`/`[S4]`/`[S7]`）。
 */
internal object RegulatoryUnlockHelper {
    internal const val CORE_BIN: String = "/data/local/tmp/wifi7core"
    private const val CLIENT_UNLOCK_MARKER = "/dev/.hu6g_reg_client_unlocked"
    private const val INJECT_STATE_MARKER = "/dev/.hu6g_inject_state"
    private const val CONCURRENCY_BYPASS_READY_MARKER = "/dev/.hu6g_concurrency_bypass_ready"
    private const val CONCURRENCY_BYPASS_PREF_MARKER = "/dev/.hu6g_bypass_sta_ap"
    private const val RESULT_PREFIX = "REGDOM|"

    private val READBACK_SNIPPET = """
        CC=${'$'}(cmd wifi get-country-code 2>/dev/null | awk '{print ${'$'}NF; exit}' | tr -cd 'A-Za-z0-9')
        [ -z "${'$'}CC" ] && CC=${'$'}(iw reg get 2>/dev/null | awk '/country /{c=${'$'}2}END{print c}' | tr -cd 'A-Za-z0-9')
        [ -z "${'$'}CC" ] && CC="UNKNOWN"
        READY6G=${'$'}(iw phy 2>/dev/null | awk '
          /^\tBand 4:/ { in_b4=1; next }
          /^\tBand [0-9]+:/ { in_b4=0 }
          /^Wiphy / { in_b4=0 }
          in_b4 && /\* [567][0-9]{3}(\.[0-9]+)? MHz/ && !/disabled/ { c++ }
          END { print c+0 }
        ')
        FORCED=0
        [ -f "$CLIENT_UNLOCK_MARKER" ] && FORCED=1
        BYPASS=0
        if [ -f "$CONCURRENCY_BYPASS_READY_MARKER" ] || grep -q 'enable_sbs=1' "$INJECT_STATE_MARKER" 2>/dev/null; then BYPASS=1; fi
        echo "${RESULT_PREFIX}${'$'}CC|${'$'}READY6G|${'$'}FORCED|${'$'}BYPASS"
    """.trimIndent()

    /**
     * Reusable POSIX shell functions (`ensure_wifi_on`, `wait_wifi_off`) guarding against Android
     * `ActiveModeWarden` async disable/HAL rebind races via 1-second stability re-sampling (`[S7]`).
     * 中文：可复用的 Wi-Fi 启停保护函数片段，通过 1 秒二次复检避免 `ActiveModeWarden` 异步竞态假死（`[S7]`）。
     */
    internal val ENSURE_WIFI_ON_SNIPPET: String
        get() = ENSURE_WIFI_ON_FN

    private val ENSURE_WIFI_ON_FN = """
        ensure_wifi_on() {
          for _att in 1 2 3; do
            cmd wifi set-wifi-enabled enabled >/dev/null 2>&1 || svc wifi enable >/dev/null 2>&1 || true
            for _w in 1 2 3 4 5 6 7 8 9 10 11 12; do
              if cmd wifi status 2>/dev/null | grep -qi '^Wifi is enabled'; then
                sleep 1
                if cmd wifi status 2>/dev/null | grep -qi '^Wifi is enabled'; then
                  cmd wifi start-scan >/dev/null 2>&1 || true
                  return 0
                fi
                break
              fi
              sleep 0.4
            done
          done
          return 0
        }
        wait_wifi_off() {
          cmd wifi set-wifi-enabled disabled >/dev/null 2>&1 || svc wifi disable >/dev/null 2>&1 || true
          for _d in 1 2 3 4 5 6 7 8 9 10 11 12 13 14; do
            cmd wifi status 2>/dev/null | grep -qi '^Wifi is enabled' || return 0
            sleep 0.35
          done
          return 0
        }
    """.trimIndent()

    /**
     * Read-only Root probe for current country code, usable 6 GHz scan channels, and bypass markers (`[S6]`).
     * 中文：只读 Root 探测脚本，采集真实监管国家码、可用 6 GHz Band 4 信道数及内存绕过标记（`[S6]`）。
     */
    fun buildProbeCommand(): String = READBACK_SNIPPET

    /**
     * Root command unlocking 6 GHz Band 4 scanning and STA association strictly in memory (`[S1]`, `[S4]`, `[S7]`).
     * Delegates Qualcomm driver inspection and optional read-only `tmpfs` INI overlay reload to
     * `wifi7core driver-inject`, then ensures Wi-Fi is enabled and triggers a fresh 6 GHz scan.
     * 中文：仅在内存中解锁 6 GHz Band 4 扫描与关联的 Root 命令；统一委托给 `wifi7core driver-inject`
     * 完成探测、监管域切换或只读 `tmpfs` INI 注入重载（`[S1]`/`[S4]`/`[S7]`）。
     */
    fun buildUnlockClientCommand(): String = """
        set -e
        if [ "${'$'}(id -u)" != "0" ]; then echo "ERR_ROOT_REQUIRED" >&2; exit 1; fi
        $ENSURE_WIFI_ON_FN
        if [ -x "$CORE_BIN" ]; then
          "$CORE_BIN" driver-inject --json || true
        fi
        ensure_wifi_on
        ip link set wlan0 up 2>/dev/null || true
        cmd wifi force-country-code enabled US >/dev/null 2>&1 || true
        iw reg set US >/dev/null 2>&1 || true
        touch "$CLIENT_UNLOCK_MARKER" 2>/dev/null || true
        cmd wifi start-scan >/dev/null 2>&1 || true
        $READBACK_SNIPPET
    """.trimIndent()

    /**
     * Restores Android framework's automatic Wi-Fi regulatory country code and clears unlock markers (`[S7]`).
     * 中文：取消强制国家码并清理客户端解锁标记，恢复 Android 框架自动监管域判定（`[S7]`）。
     */
    fun buildRestoreDefaultCommand(): String = """
        cmd wifi force-country-code disabled >/dev/null 2>&1 || true
        rm -f "$CLIENT_UNLOCK_MARKER" /dev/.hu6g_country_forced 2>/dev/null || true
        sleep 0.4
        cmd wifi start-scan >/dev/null 2>&1 || true
        $READBACK_SNIPPET
    """.trimIndent()

    /**
     * Core in-memory reload snippet delegating STA+AP concurrency bypass (`SCC=0`, `SBS=1`, `11d=0`)
     * or stock driver revert to `wifi7core driver-inject [--concurrency-bypass | --revert]`.
     * 中文：通过原生 `wifi7core driver-inject` 在内存中启用或恢复 STA+AP 并发绕过参数。
     */
    private fun buildConcurrencyBypassCoreBody(enable: Boolean, turnWifiOnAfter: Boolean = true): String = if (enable) {
        """
        if [ "${'$'}(id -u)" != "0" ]; then echo "ERR_ROOT_REQUIRED" >&2; exit 1; fi
        $ENSURE_WIFI_ON_FN
        touch "$CONCURRENCY_BYPASS_PREF_MARKER" 2>/dev/null || true
        if [ ! -f "$CONCURRENCY_BYPASS_READY_MARKER" ] || ! grep -q 'enable_sbs=1' "$INJECT_STATE_MARKER" 2>/dev/null; then
          if [ ! -x "$CORE_BIN" ]; then echo "ERR_CORE_NOT_DEPLOYED" >&2; exit 1; fi
          REG_WAS_FORCED=0
          if [ -f "$CLIENT_UNLOCK_MARKER" ] || [ -f /dev/.hu6g_country_forced ]; then REG_WAS_FORCED=1; fi
          cmd wifi stop-softap >/dev/null 2>&1 || true
          "$CORE_BIN" stop >/dev/null 2>&1 || true
          "$CORE_BIN" driver-inject --concurrency-bypass --json
          touch "$CONCURRENCY_BYPASS_READY_MARKER"
          if [ "${if (turnWifiOnAfter) "1" else "0"}" -eq 1 ]; then
            ensure_wifi_on
            for _c in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16; do
              cmd wifi status 2>/dev/null | grep -qi 'Wifi is connected' && break
              sleep 0.25
            done
          fi
          if [ "${'$'}REG_WAS_FORCED" -eq 1 ]; then
            ip link set wlan0 up 2>/dev/null || true
            cmd wifi force-country-code enabled US >/dev/null 2>&1 || true
            iw reg set US >/dev/null 2>&1 || true
          fi
        elif [ "${if (turnWifiOnAfter) "1" else "0"}" -eq 1 ]; then
          ensure_wifi_on
        fi
        """.trimIndent()
    } else {
        """
        if [ "${'$'}(id -u)" != "0" ]; then echo "ERR_ROOT_REQUIRED" >&2; exit 1; fi
        $ENSURE_WIFI_ON_FN
        rm -f "$CONCURRENCY_BYPASS_PREF_MARKER" 2>/dev/null || true
        if [ -f "$CONCURRENCY_BYPASS_READY_MARKER" ] || [ -f "$INJECT_STATE_MARKER" ]; then
          REG_WAS_FORCED=0
          [ -f "$CLIENT_UNLOCK_MARKER" ] && REG_WAS_FORCED=1
          cmd wifi stop-softap >/dev/null 2>&1 || true
          if [ -x "$CORE_BIN" ]; then
            "$CORE_BIN" stop >/dev/null 2>&1 || true
            "$CORE_BIN" driver-inject --revert --json
          fi
          rm -f "$CONCURRENCY_BYPASS_READY_MARKER" 2>/dev/null || true
          if [ "${'$'}REG_WAS_FORCED" -eq 1 ]; then
            ip link set wlan0 up 2>/dev/null || true
            cmd wifi force-country-code enabled US >/dev/null 2>&1 || true
            iw reg set US >/dev/null 2>&1 || true
          fi
        fi
        """.trimIndent()
    }

    /**
     * Ensures `SCC=0 · SBS=1 · 11d=0 · BandCapability=7` is loaded in memory for dual-band AP without
     * mutating the user's persistent STA+AP concurrency-bypass preference marker (`[S4]`, `[S7]`).
     * 中文：为双频并发热点在内存中加载并发驱动参数（统一走 `wifi7core driver-inject`），不改动用户持久绕过开关标记（`[S4]`、`[S7]`）。
     */
    fun buildEnsureMultiBandDriverBody(): String = """
        if [ ! -f "$CONCURRENCY_BYPASS_READY_MARKER" ] || ! grep -q 'enable_sbs=1' "$INJECT_STATE_MARKER" 2>/dev/null; then
          if [ -x "$CORE_BIN" ]; then
            "$CORE_BIN" driver-inject --concurrency-bypass --json && touch "$CONCURRENCY_BYPASS_READY_MARKER"
          fi
        fi
    """.trimIndent()

    /**
     * Interactive Settings toggle command applying or reverting STA+AP concurrency bypass in memory
     * (`[S1]`, `[S4]`, `[S7]`).
     * 中文：设置页交互开关命令，在内存中启用或恢复高通 STA+AP 并发绕过参数并回读真实状态（`[S1]`/`[S4]`/`[S7]`）。
     */
    fun buildSetConcurrencyBypassCommand(enable: Boolean): String = """
        set -e
        ${buildConcurrencyBypassCoreBody(enable = enable, turnWifiOnAfter = true)}
        $READBACK_SNIPPET
    """.trimIndent()

    /**
     * Wraps a hotspot RF [applyCommand] when STA+AP concurrency bypass is armed (`[S4]`, `[S7]`):
     * ensures in-memory `SCC=0 · SBS=1 · 11d=0`, runs [applyCommand] with a brief STA-pause fallback,
     * and restores phone Wi-Fi (`ensure_wifi_on`) after the AP comes up.
     * 中文：启用 STA+AP 并发绕过时包装热点启动流水线：加载内存驱动参数、必要时短暂避让 STA 后重连手机 Wi-Fi（`[S4]`、`[S7]`）。
     */
    fun buildConcurrencyBypassApplyPipeline(applyCommand: String, isSixGhz: Boolean): String {
        val reassertSixGhz = if (isSixGhz) {
            "ip link set wlan0 up 2>/dev/null || true; cmd wifi force-country-code enabled US >/dev/null 2>&1 || true; iw reg set US >/dev/null 2>&1 || true"
        } else {
            "true"
        }
        return """
            ( set -e
            ${buildConcurrencyBypassCoreBody(enable = true, turnWifiOnAfter = false)}
            ) && {
              $applyCommand || {
                if cmd wifi status 2>/dev/null | grep -qi 'Wifi is connected'; then
                  ( $ENSURE_WIFI_ON_FN; wait_wifi_off )
                  sleep 0.4
                  $applyCommand
                else
                  false
                fi
              }
            } && (
              $ENSURE_WIFI_ON_FN
              ensure_wifi_on
              $reassertSixGhz
            )
        """.trimIndent()
    }

    /**
     * Extracts the last `REGDOM|<cc>|<ready_count>|<forced>[|<bypass>]` record from command stdout.
     * 中文：从命令标准输出中解析末条 `REGDOM|...` 回读行，构造 [RegulatoryDomainState] 快照。
     */
    fun parseOutput(raw: String?): RegulatoryDomainState? {
        if (raw.isNullOrBlank()) return null
        val line = raw.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith(RESULT_PREFIX) }
            ?: return null
        val parts = line.removePrefix(RESULT_PREFIX).split('|')
        if (parts.size != 3 && parts.size != 4) return null
        val cc = parts[0].trim().takeIf { it.isNotEmpty() && !it.equals("UNKNOWN", ignoreCase = true) }
        val readyCount = parts[1].trim().toIntOrNull()?.coerceAtLeast(0) ?: return null
        val forced = parts[2].trim() == "1"
        val bypass = parts.getOrNull(3)?.trim() == "1"
        return RegulatoryDomainState(
            countryCode = cc,
            sixGhzReadyChannels = readyCount,
            forcedActive = forced,
            busy = false,
            concurrencyBypassActive = bypass,
        )
    }
}
