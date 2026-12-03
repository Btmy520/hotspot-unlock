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
 * Enforces UID 0 check (`[S1]`), `dm-verity` `.ko`/`.ini` whitelist + read-only `tmpfs` bind-mount (`[S4]`),
 * and symmetric `wait_wifi_off` / `ensure_wifi_on` / `trap cleanup_mount` recovery (`[S7]`).
 * 中文：Root 专属的 6 GHz 监管域解锁与高通 Force-SCC 绕过命令生成器，严格遵循 `[S1]`、`[S4]`、`[S7]` 安全红线。
 */
internal object RegulatoryUnlockHelper {
    private const val CLIENT_UNLOCK_MARKER = "/dev/.hu6g_reg_client_unlocked"
    private const val KIWI_DRIVER_READY_MARKER = "/dev/.hu6g_kiwi_driver_ready"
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
        [ -f "$CONCURRENCY_BYPASS_READY_MARKER" ] && BYPASS=1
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

    /** Discovers active QCA CLD3 module & WCNSS INI strictly on verified vendor/odm/persist paths. */
    private val DISCOVER_DRIVER_AND_INI_SNIPPET = """
        rl() { readlink -f "${'$'}1" 2>/dev/null || echo "${'$'}1"; }
        L1=/vendor/lib/modules; L2=/vendor_dlkm/lib/modules; L3=/odm_dlkm/lib/modules; N=''; MP=''
        for n in ${'$'}(awk '{print ${'$'}1}' /proc/modules 2>/dev/null); do
          case "${'$'}n" in cnss*|rmnet*|qmi*|cfg80211|mac80211|wlan_firmware_service) continue;; esac
          for d in ${'$'}L1 ${'$'}L2 ${'$'}L3; do
            if [ -f "${'$'}d/qca_cld3_${'$'}n.ko" ]; then N="${'$'}n"; MP=${'$'}(rl "${'$'}d/qca_cld3_${'$'}n.ko"); break 2; fi
            case "${'$'}n" in
              qca_cld3_*|wlan)
                if [ -f "${'$'}d/${'$'}n.ko" ]; then N="${'$'}n"; MP=${'$'}(rl "${'$'}d/${'$'}n.ko"); break 2; fi
                found_ko=${'$'}(find "${'$'}d" -maxdepth 3 -name "${'$'}n.ko" 2>/dev/null | head -n 1)
                if [ -n "${'$'}found_ko" ] && [ -f "${'$'}found_ko" ]; then N="${'$'}n"; MP=${'$'}(rl "${'$'}found_ko"); break 2; fi
                ;;
            esac
          done
        done
        if [ -z "${'$'}MP" ]; then
          for f in "${'$'}L2/qca_cld3_peach_v2.ko" "${'$'}L2/qca_cld3_kiwi_v2.ko" "${'$'}L1/qca_cld3_peach_v2.ko" "${'$'}L1/qca_cld3_kiwi_v2.ko" "${'$'}L1"/qca_cld3_*.ko "${'$'}L2"/qca_cld3_*.ko "${'$'}L3"/qca_cld3_*.ko "${'$'}L1/wlan.ko" "${'$'}L2/wlan.ko"; do
            [ -f "${'$'}f" ] && MP=${'$'}(rl "${'$'}f") && n="${'$'}{f##*/}" && N="${'$'}{n%.ko}" && break
          done
        fi
        if [ -z "${'$'}MP" ]; then
          f=${'$'}(find "${'$'}L1" "${'$'}L2" "${'$'}L3" -maxdepth 3 \( -name 'qca_cld3_*.ko' -o -name 'wlan.ko' \) 2>/dev/null | head -n 1)
          [ -n "${'$'}f" ] && [ -f "${'$'}f" ] && MP=${'$'}(rl "${'$'}f") && n="${'$'}{f##*/}" && N="${'$'}{n%.ko}"
        fi
        printf '%s\n' "${'$'}MP" | grep -Eq '^/(vendor|vendor_dlkm|odm|odm_dlkm)/lib/modules/[A-Za-z0-9_./-]+\.ko${'$'}' || MP=''
        C="${'$'}{N#qca_cld3_}"; F=WCNSS_qcom_cfg.ini; Q=wlan/qca_cld
        VF=/vendor/firmware; FM=/vendor/firmware_mnt/image; OF=/odm/firmware
        P=/mnt/vendor/persist/wlan; E=/vendor/etc/wifi; O=/odm/etc/wifi; INI=''
        [ -f "${'$'}P/${'$'}F" ] && INI=${'$'}(rl "${'$'}P/${'$'}F")
        if [ -z "${'$'}INI" ]; then
          for d in ${'$'}(tr , ' ' </sys/module/firmware_class/parameters/path 2>/dev/null); do
            for p in "${'$'}d/wlan/${'$'}F" "${'$'}d/${'$'}Q/${'$'}C/${'$'}F" "${'$'}d/${'$'}F"; do
              [ -f "${'$'}p" ] && INI=${'$'}(rl "${'$'}p") && break 2
            done
          done
        fi
        if [ -z "${'$'}INI" ]; then
          for p in "${'$'}VF/${'$'}Q/${'$'}C/${'$'}F" "${'$'}FM/${'$'}Q/${'$'}C/${'$'}F" "${'$'}OF/${'$'}Q/${'$'}C/${'$'}F" "${'$'}VF/${'$'}Q/${'$'}F" "${'$'}FM/${'$'}Q/${'$'}F" "${'$'}E/${'$'}C/${'$'}F" "${'$'}E/${'$'}F" "${'$'}O/${'$'}C/${'$'}F" "${'$'}O/${'$'}F"; do
            [ -f "${'$'}p" ] && INI=${'$'}(rl "${'$'}p") && break
          done
        fi
        [ -z "${'$'}INI" ] && p=${'$'}(find "${'$'}VF/wlan" "${'$'}FM/wlan" "${'$'}OF/wlan" "${'$'}P" "${'$'}E" "${'$'}O" -maxdepth 4 -name "${'$'}F" 2>/dev/null | head -n 1) && [ -n "${'$'}p" ] && INI=${'$'}(rl "${'$'}p")
        printf '%s\n' "${'$'}INI" | grep -Eq '^/(mnt/vendor/persist|vendor|odm)/[A-Za-z0-9_./-]+\.ini${'$'}' || INI=''
    """.trimIndent()

    /**
     * Read-only Root probe for current country code, usable 6 GHz scan channels, and bypass markers (`[S6]`).
     * 中文：只读 Root 探测脚本，采集真实监管国家码、可用 6 GHz Band 4 信道数及内存绕过标记（`[S6]`）。
     */
    fun buildProbeCommand(): String = READBACK_SNIPPET

    /**
     * Root command unlocking 6 GHz Band 4 scanning and STA association strictly in memory (`[S1]`, `[S4]`, `[S7]`).
     * Uses `tmpfs` read-only bind-mount for `WCNSS_qcom_cfg.ini`, reloads verified `.ko`, and cleans mounts on exit.
     * 中文：仅在内存中解锁 6 GHz Band 4 扫描与关联的 Root 命令；经路径白名单校验并以只读 `tmpfs` 覆盖重载驱动（`[S1]`/`[S4]`/`[S7]`）。
     */
    fun buildUnlockClientCommand(): String = """
        set -e
        if [ "${'$'}(id -u)" != "0" ]; then echo "ERR_ROOT_REQUIRED" >&2; exit 1; fi
        $ENSURE_WIFI_ON_FN
        READY_NOW=0
        HAS_B4=${'$'}(iw phy 2>/dev/null | grep -cE '\* (59[5-9][0-9]|6[0-9]{3}|70[0-9]{2}|71[01][0-9])(\.[0-9]+)? MHz' || true)
        if [ "${'$'}{HAS_B4:-0}" -gt 0 ]; then
          ensure_wifi_on
          ip link set wlan0 up 2>/dev/null || true
          cmd wifi force-country-code enabled US >/dev/null 2>&1 || true
          iw reg set US >/dev/null 2>&1 || true
          for _ in 1 2 3 4 5 6; do
            READY_NOW=${'$'}(iw phy 2>/dev/null | awk '/^\tBand 4:/{b=1;next}/^\tBand [0-9]+:/{b=0}/^Wiphy /{b=0}b&&/\* 6135(\.0)? MHz/&&!/disabled/{c++}END{print c+0}')
            [ "${'$'}{READY_NOW:-0}" -gt 0 ] && break
            sleep 0.4
          done
        fi
        if [ "${'$'}{READY_NOW:-0}" -eq 0 ] && [ ! -f "$KIWI_DRIVER_READY_MARKER" ]; then
          $DISCOVER_DRIVER_AND_INI_SNIPPET
          if [ -n "${'$'}MP" ] && [ -n "${'$'}INI" ]; then
            if ! (grep -Eq '^BandCapability[[:space:]]*=[[:space:]]*7[[:space:]]*${'$'}' "${'$'}INI" && grep -Eq '^gindoor_channel_support[[:space:]]*=[[:space:]]*1[[:space:]]*${'$'}' "${'$'}INI" && grep -Eq '^gSapAllowAllChannel[[:space:]]*=[[:space:]]*1[[:space:]]*${'$'}' "${'$'}INI" && ! grep -Eq '^g11dSupportEnabled[[:space:]]*=[[:space:]]*1[[:space:]]*${'$'}' "${'$'}INI"); then
              STAGE="/dev/hu6g_ini_stage"
              I="${'$'}STAGE/WCNSS_qcom_cfg.ini"
              cleanup_mount() {
                while grep -Fq " ${'$'}INI " /proc/mounts 2>/dev/null; do umount "${'$'}INI" 2>/dev/null || umount -l "${'$'}INI" 2>/dev/null || break; done
                if grep -Fq " ${'$'}STAGE " /proc/mounts 2>/dev/null; then umount "${'$'}STAGE" 2>/dev/null || umount -l "${'$'}STAGE" 2>/dev/null || true; fi
                rm -rf "${'$'}STAGE" 2>/dev/null || true
              }
              trap cleanup_mount EXIT HUP INT TERM
              cleanup_mount
              mkdir -m 0700 -p "${'$'}STAGE"
              mount -t tmpfs -o size=64k,mode=0755 tmpfs "${'$'}STAGE"
              awk '/^BandCapability[[:space:]]*=/{print "BandCapability=7";b=1;next}/^gindoor_channel_support[[:space:]]*=/{print "gindoor_channel_support=1";i=1;next}/^gSapAllowAllChannel[[:space:]]*=/{print "gSapAllowAllChannel=1";s=1;next}/^g11dSupportEnabled[[:space:]]*=/{print "g11dSupportEnabled=0";d11=1;next}/^END[[:space:]]*${'$'}/{if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1";if(!d11)print "g11dSupportEnabled=0";print "END";e=1;next}{print}END{if(!e){if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1";if(!d11)print "g11dSupportEnabled=0"}}' "${'$'}INI" > "${'$'}I"
              chown system:wifi "${'$'}I" 2>/dev/null || true
              chmod 0644 "${'$'}I"
              CTX=${'$'}(ls -Z "${'$'}INI" 2>/dev/null | awk '{print ${'$'}1}')
              case "${'$'}CTX" in u:object_r:*) ;; *) CTX=u:object_r:mnt_vendor_file:s0 ;; esac
              chcon "${'$'}CTX" "${'$'}STAGE" "${'$'}I" 2>/dev/null || true
              mount -o remount,ro "${'$'}STAGE"
              mount --bind "${'$'}I" "${'$'}INI"
              wait_wifi_off
              ip link set wlan0 down 2>/dev/null || true
              RM="${'$'}N"
              grep -q "^${'$'}RM " /proc/modules 2>/dev/null || RM="${'$'}{N#qca_cld3_}"
              if grep -q "^${'$'}RM " /proc/modules 2>/dev/null; then
                for _ in 1 2 3 4 5 6 7 8 9 10; do
                  ip link set wlan0 down 2>/dev/null || true
                  rmmod "${'$'}RM" 2>/dev/null && break
                  sleep 0.4
                done
                grep -q "^${'$'}RM " /proc/modules 2>/dev/null && rmmod "${'$'}RM"
              fi
              insmod "${'$'}MP"
              for _ in ${'$'}(seq 1 40); do
                if [ -e /sys/class/net/wlan0/ifindex ] || [ -n "${'$'}(ls -1 /sys/class/ieee80211 2>/dev/null | head -n 1)" ]; then break; fi
                sleep 0.2
              done
              ensure_wifi_on
              cleanup_mount
              trap - EXIT HUP INT TERM
              touch "$KIWI_DRIVER_READY_MARKER"
            fi
          fi
        fi
        ensure_wifi_on
        ip link set wlan0 up 2>/dev/null || true
        cmd wifi force-country-code enabled US >/dev/null 2>&1 || true
        iw reg set US >/dev/null 2>&1 || true
        touch "$CLIENT_UNLOCK_MARKER" 2>/dev/null || true
        for _ in 1 2 3 4 5 6; do
          READY_NOW=${'$'}(iw phy 2>/dev/null | awk '/^\tBand 4:/{b=1;next}/^\tBand [0-9]+:/{b=0}/^Wiphy /{b=0}b&&/\* 6135(\.0)? MHz/&&!/disabled/{c++}END{print c+0}')
          [ "${'$'}{READY_NOW:-0}" -gt 0 ] && break
          sleep 0.4
        done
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

    /** Core in-memory reload snippet that applies or reverts STA+AP concurrency bypass
     * (`gWlanMccToSccSwitchMode=0`, `enable_sbs=1`, `g11dSupportEnabled=0`) without touching flash.
     * Waits cleanly for ActiveModeWarden `disabled` before `rmmod`, then reliably turns Wi-Fi ON.
     */
    private fun buildConcurrencyBypassCoreBody(enable: Boolean, turnWifiOnAfter: Boolean = true): String = if (enable) {
        """
        if [ "${'$'}(id -u)" != "0" ]; then echo "ERR_ROOT_REQUIRED" >&2; exit 1; fi
        $ENSURE_WIFI_ON_FN
        touch "$CONCURRENCY_BYPASS_PREF_MARKER" 2>/dev/null || true
        if [ ! -f "$CONCURRENCY_BYPASS_READY_MARKER" ]; then
          $DISCOVER_DRIVER_AND_INI_SNIPPET
          if [ -z "${'$'}MP" ] || [ -z "${'$'}INI" ]; then echo "ERR_DRIVER_INI_NOT_FOUND" >&2; exit 1; fi
          REG_WAS_FORCED=0
          if [ -f "$CLIENT_UNLOCK_MARKER" ] || [ -f /dev/.hu6g_country_forced ]; then REG_WAS_FORCED=1; fi
          cmd wifi stop-softap >/dev/null 2>&1 || true
          pkill -f hu6g_forwarding_daemon.sh 2>/dev/null || true
          pkill -f 'wifi7core dhcp-server' 2>/dev/null || true
          for pid in ${'$'}(pidof hostapd 2>/dev/null); do kill -9 "${'$'}pid" 2>/dev/null || true; done
          for _if in swlan0 swlan1; do ip link set "${'$'}_if" nomaster 2>/dev/null || true; ip link set "${'$'}_if" down 2>/dev/null || true; iw dev "${'$'}_if" del 2>/dev/null || true; done
          ip link set hu_br0 down 2>/dev/null || true; ip link del hu_br0 2>/dev/null || true
          STAGE="/dev/hu6g_ini_stage"
          I="${'$'}STAGE/WCNSS_qcom_cfg.ini"
          cleanup_mount() {
            while grep -Fq " ${'$'}INI " /proc/mounts 2>/dev/null; do umount "${'$'}INI" 2>/dev/null || umount -l "${'$'}INI" 2>/dev/null || break; done
            if grep -Fq " ${'$'}STAGE " /proc/mounts 2>/dev/null; then umount "${'$'}STAGE" 2>/dev/null || umount -l "${'$'}STAGE" 2>/dev/null || true; fi
            rm -rf "${'$'}STAGE" 2>/dev/null || true
          }
          trap cleanup_mount EXIT HUP INT TERM
          cleanup_mount
          mkdir -m 0700 -p "${'$'}STAGE"
          mount -t tmpfs -o size=64k,mode=0755 tmpfs "${'$'}STAGE"
          awk '/^BandCapability[[:space:]]*=/{print "BandCapability=7";b=1;next}/^gindoor_channel_support[[:space:]]*=/{print "gindoor_channel_support=1";i=1;next}/^gSapAllowAllChannel[[:space:]]*=/{print "gSapAllowAllChannel=1";s=1;next}/^gWlanMccToSccSwitchMode[[:space:]]*=/{print "gWlanMccToSccSwitchMode=0";m=1;next}/^enable_sbs[[:space:]]*=/{print "enable_sbs=1";eb=1;next}/^g11dSupportEnabled[[:space:]]*=/{print "g11dSupportEnabled=0";d11=1;next}/^END[[:space:]]*${'$'}/{if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1";if(!m)print "gWlanMccToSccSwitchMode=0";if(!eb)print "enable_sbs=1";if(!d11)print "g11dSupportEnabled=0";print "END";e=1;next}{print}END{if(!e){if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1";if(!m)print "gWlanMccToSccSwitchMode=0";if(!eb)print "enable_sbs=1";if(!d11)print "g11dSupportEnabled=0"}}' "${'$'}INI" > "${'$'}I"
          chown system:wifi "${'$'}I" 2>/dev/null || true
          chmod 0644 "${'$'}I"
          CTX=${'$'}(ls -Z "${'$'}INI" 2>/dev/null | awk '{print ${'$'}1}')
          case "${'$'}CTX" in u:object_r:*) ;; *) CTX=u:object_r:mnt_vendor_file:s0 ;; esac
          chcon "${'$'}CTX" "${'$'}STAGE" "${'$'}I" 2>/dev/null || true
          mount -o remount,ro "${'$'}STAGE"
          mount --bind "${'$'}I" "${'$'}INI"
          wait_wifi_off
          ip link set wlan0 down 2>/dev/null || true
          RM="${'$'}N"
          grep -q "^${'$'}RM " /proc/modules 2>/dev/null || RM="${'$'}{N#qca_cld3_}"
          if grep -q "^${'$'}RM " /proc/modules 2>/dev/null; then
            for _ in 1 2 3 4 5 6 7 8 9 10; do
              ip link set wlan0 down 2>/dev/null || true
              rmmod "${'$'}RM" 2>/dev/null && break
              sleep 0.4
            done
            grep -q "^${'$'}RM " /proc/modules 2>/dev/null && rmmod "${'$'}RM"
          fi
          insmod "${'$'}MP"
          for _ in ${'$'}(seq 1 40); do
            if [ -e /sys/class/net/wlan0/ifindex ] || [ -n "${'$'}(ls -1 /sys/class/ieee80211 2>/dev/null | head -n 1)" ]; then break; fi
            sleep 0.2
          done
          ensure_wifi_on
          cleanup_mount
          trap - EXIT HUP INT TERM
          touch "$KIWI_DRIVER_READY_MARKER" "$CONCURRENCY_BYPASS_READY_MARKER"
          if [ "${if (turnWifiOnAfter) "1" else "0"}" -eq 1 ]; then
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
        if [ -f "$CONCURRENCY_BYPASS_READY_MARKER" ]; then
          $DISCOVER_DRIVER_AND_INI_SNIPPET
          if [ -n "${'$'}MP" ] && [ -n "${'$'}INI" ]; then
            WIFI_WAS_ON=0
            WIFI_SETTING=${'$'}(settings get global wifi_on 2>/dev/null | tr -cd '0-9')
            if [ "${'$'}WIFI_SETTING" = "1" ] || [ "${'$'}WIFI_SETTING" = "2" ] || [ "${'$'}WIFI_SETTING" = "3" ] || cmd wifi status 2>/dev/null | grep -qi '^Wifi is enabled'; then
              WIFI_WAS_ON=1
            fi
            REG_WAS_FORCED=0
            [ -f "$CLIENT_UNLOCK_MARKER" ] && REG_WAS_FORCED=1
            while grep -Fq " ${'$'}INI " /proc/mounts 2>/dev/null; do umount "${'$'}INI" 2>/dev/null || umount -l "${'$'}INI" 2>/dev/null || break; done
            cmd wifi stop-softap >/dev/null 2>&1 || true
            pkill -f hu6g_forwarding_daemon.sh 2>/dev/null || true
            pkill -f 'wifi7core dhcp-server' 2>/dev/null || true
            for pid in ${'$'}(pidof hostapd 2>/dev/null); do kill -9 "${'$'}pid" 2>/dev/null || true; done
            iw dev swlan0 del 2>/dev/null || true
            wait_wifi_off
            ip link set wlan0 down 2>/dev/null || true
            RM="${'$'}N"
            grep -q "^${'$'}RM " /proc/modules 2>/dev/null || RM="${'$'}{N#qca_cld3_}"
            if grep -q "^${'$'}RM " /proc/modules 2>/dev/null; then
              for _ in 1 2 3 4 5 6 7 8 9 10; do
                ip link set wlan0 down 2>/dev/null || true
                rmmod "${'$'}RM" 2>/dev/null && break
                sleep 0.4
              done
              grep -q "^${'$'}RM " /proc/modules 2>/dev/null && rmmod "${'$'}RM"
            fi
            insmod "${'$'}MP"
            for _ in ${'$'}(seq 1 40); do
              if [ -e /sys/class/net/wlan0/ifindex ] || [ -n "${'$'}(ls -1 /sys/class/ieee80211 2>/dev/null | head -n 1)" ]; then break; fi
              sleep 0.2
            done
            rm -f "$CONCURRENCY_BYPASS_READY_MARKER" "$KIWI_DRIVER_READY_MARKER" 2>/dev/null || true
            if [ "${'$'}WIFI_WAS_ON" -eq 1 ]; then
              ensure_wifi_on
            fi
            if [ "${'$'}REG_WAS_FORCED" -eq 1 ]; then
              ip link set wlan0 up 2>/dev/null || true
              cmd wifi force-country-code enabled US >/dev/null 2>&1 || true
              iw reg set US >/dev/null 2>&1 || true
            fi
          else
            rm -f "$CONCURRENCY_BYPASS_READY_MARKER" 2>/dev/null || true
          fi
        fi
        """.trimIndent()
    }

    /**
     * Ensures `SCC=0 · SBS=1 · 11d=0 · BandCapability=7` is loaded in memory for dual-band AP without
     * mutating the user's persistent STA+AP concurrency-bypass preference marker (`[S4]`, `[S7]`).
     * 中文：为双频并发热点在内存中加载并发驱动参数（`tmpfs` 只读挂载），不改动用户持久绕过开关标记（`[S4]`、`[S7]`）。
     */
    fun buildEnsureMultiBandDriverBody(): String = """
        if [ ! -f "$CONCURRENCY_BYPASS_READY_MARKER" ]; then
          ${DISCOVER_DRIVER_AND_INI_SNIPPET}
          if [ -n "${'$'}MP" ] && [ -n "${'$'}INI" ]; then
            STAGE="/dev/hu6g_ini_stage"
            I="${'$'}STAGE/WCNSS_qcom_cfg.ini"
            cleanup_mount() {
              while grep -Fq " ${'$'}INI " /proc/mounts 2>/dev/null; do umount "${'$'}INI" 2>/dev/null || umount -l "${'$'}INI" 2>/dev/null || break; done
              if grep -Fq " ${'$'}STAGE " /proc/mounts 2>/dev/null; then umount "${'$'}STAGE" 2>/dev/null || umount -l "${'$'}STAGE" 2>/dev/null || true; fi
              rm -rf "${'$'}STAGE" 2>/dev/null || true
            }
            trap cleanup_mount EXIT HUP INT TERM
            cleanup_mount
            mkdir -m 0700 -p "${'$'}STAGE"
            mount -t tmpfs -o size=64k,mode=0755 tmpfs "${'$'}STAGE"
            awk '/^BandCapability[[:space:]]*=/{print "BandCapability=7";b=1;next}/^gindoor_channel_support[[:space:]]*=/{print "gindoor_channel_support=1";i=1;next}/^gSapAllowAllChannel[[:space:]]*=/{print "gSapAllowAllChannel=1";s=1;next}/^gWlanMccToSccSwitchMode[[:space:]]*=/{print "gWlanMccToSccSwitchMode=0";m=1;next}/^enable_sbs[[:space:]]*=/{print "enable_sbs=1";eb=1;next}/^g11dSupportEnabled[[:space:]]*=/{print "g11dSupportEnabled=0";d11=1;next}/^END[[:space:]]*${'$'}/{if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1";if(!m)print "gWlanMccToSccSwitchMode=0";if(!eb)print "enable_sbs=1";if(!d11)print "g11dSupportEnabled=0";print "END";e=1;next}{print}END{if(!e){if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1";if(!m)print "gWlanMccToSccSwitchMode=0";if(!eb)print "enable_sbs=1";if(!d11)print "g11dSupportEnabled=0"}}' "${'$'}INI" > "${'$'}I"
            chown system:wifi "${'$'}I" 2>/dev/null || true
            chmod 0644 "${'$'}I"
            CTX=${'$'}(ls -Z "${'$'}INI" 2>/dev/null | awk '{print ${'$'}1}')
            case "${'$'}CTX" in u:object_r:*) ;; *) CTX=u:object_r:mnt_vendor_file:s0 ;; esac
            chcon "${'$'}CTX" "${'$'}STAGE" "${'$'}I" 2>/dev/null || true
            mount -o remount,ro "${'$'}STAGE"
            mount --bind "${'$'}I" "${'$'}INI"
            wait_wifi_off
            ip link set wlan0 down 2>/dev/null || true
            RM="${'$'}N"
            grep -q "^${'$'}RM " /proc/modules 2>/dev/null || RM="${'$'}{N#qca_cld3_}"
            if grep -q "^${'$'}RM " /proc/modules 2>/dev/null; then
              for _ in 1 2 3 4 5 6 7 8 9 10; do
                ip link set wlan0 down 2>/dev/null || true
                rmmod "${'$'}RM" 2>/dev/null && break
                sleep 0.4
              done
              grep -q "^${'$'}RM " /proc/modules 2>/dev/null && rmmod "${'$'}RM"
            fi
            insmod "${'$'}MP"
            for _ in ${'$'}(seq 1 40); do
              if [ -e /sys/class/net/wlan0/ifindex ] || [ -n "${'$'}(ls -1 /sys/class/ieee80211 2>/dev/null | head -n 1)" ]; then break; fi
              sleep 0.2
            done
            ensure_wifi_on
            cleanup_mount
            trap - EXIT HUP INT TERM
            touch "$KIWI_DRIVER_READY_MARKER" "$CONCURRENCY_BYPASS_READY_MARKER"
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
