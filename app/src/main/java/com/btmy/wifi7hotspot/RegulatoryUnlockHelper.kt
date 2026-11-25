package com.btmy.wifi7hotspot

import androidx.compose.runtime.Immutable

/** Real kernel/framework Wi-Fi regulatory domain & concurrency-bypass snapshot, plus Root scripts.
 * Allows Rooted Android devices to silently unlock 6 GHz Band 4 scanning and optionally bypass
 * Qualcomm driver Force-SCC (`gWlanMccToSccSwitchMode=0` + `enable_sbs=1` + `g11dSupportEnabled=0`)
 * in memory without modifying persistent system/vendor flash partitions.
 */
@Immutable
data class RegulatoryDomainState(
    val countryCode: String?,
    val sixGhzReadyChannels: Int,
    val forcedActive: Boolean,
    val busy: Boolean = false,
    val concurrencyBypassActive: Boolean = false,
) {
    val isSixGhzUnlocked: Boolean
        get() = sixGhzReadyChannels > 0
}

internal object RegulatoryUnlockHelper {
    private const val CLIENT_UNLOCK_MARKER = "/dev/.hu6g_reg_client_unlocked"
    private const val KIWI_DRIVER_READY_MARKER = "/dev/.hu6g_kiwi_driver_ready"
    private const val CONCURRENCY_BYPASS_READY_MARKER = "/dev/.hu6g_concurrency_bypass_ready"
    private const val CONCURRENCY_BYPASS_PREF_MARKER = "/dev/.hu6g_bypass_sta_ap"
    private const val RESULT_PREFIX = "REGDOM|"

    private val READBACK_SNIPPET = """
        CC=${'$'}(cmd wifi get-country-code 2>/dev/null | awk '{print ${'$'}NF; exit}' | tr -cd 'A-Za-z0-9')
        [ -z "${'$'}CC" ] && CC=${'$'}(iw reg get 2>/dev/null | awk '/country /{print ${'$'}2; exit}' | tr -cd 'A-Za-z0-9')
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

    private val DISCOVER_DRIVER_AND_INI_SNIPPET = """
        L1=/vendor/lib/modules; L2=/vendor_dlkm/lib/modules; L3=/odm_dlkm/lib/modules; N=''; MP=''
        for n in ${'$'}(awk '${'$'}1~/^(qca_cld3_[A-Za-z0-9_]+|wlan)${'$'}/{print ${'$'}1}' /proc/modules 2>/dev/null); do
          for d in ${'$'}L1 ${'$'}L2 ${'$'}L3; do
            if [ -f "${'$'}d/${'$'}n.ko" ]; then N="${'$'}n"; MP="${'$'}d/${'$'}n.ko"; break 2; fi
            found_ko=${'$'}(find "${'$'}d" -maxdepth 3 -name "${'$'}n.ko" 2>/dev/null | head -n 1)
            if [ -n "${'$'}found_ko" ] && [ -f "${'$'}found_ko" ]; then N="${'$'}n"; MP="${'$'}found_ko"; break 2; fi
          done
        done
        if [ -z "${'$'}MP" ]; then
          for f in "${'$'}L1"/qca_cld3_*.ko "${'$'}L2"/qca_cld3_*.ko "${'$'}L3"/qca_cld3_*.ko "${'$'}L1/wlan.ko" "${'$'}L2/wlan.ko"; do
            [ -f "${'$'}f" ] && MP="${'$'}f" && n="${'$'}{f##*/}" && N="${'$'}{n%.ko}" && break
          done
        fi
        if [ -z "${'$'}MP" ]; then
          f=${'$'}(find "${'$'}L1" "${'$'}L2" "${'$'}L3" -maxdepth 3 \( -name 'qca_cld3_*.ko' -o -name 'wlan.ko' \) 2>/dev/null | head -n 1)
          [ -n "${'$'}f" ] && [ -f "${'$'}f" ] && MP="${'$'}f" && n="${'$'}{f##*/}" && N="${'$'}{n%.ko}"
        fi
        C="${'$'}{N#qca_cld3_}"; F=WCNSS_qcom_cfg.ini; Q=wlan/qca_cld
        rl() { readlink -f "${'$'}1" 2>/dev/null || echo "${'$'}1"; }
        VF=/vendor/firmware; FM=/vendor/firmware_mnt/image; OF=/odm/firmware
        P=/mnt/vendor/persist/wlan; E=/vendor/etc/wifi; O=/odm/etc/wifi; D=/data/vendor/wifi; INI=''
        [ -f "${'$'}P/${'$'}F" ] && INI=${'$'}(rl "${'$'}P/${'$'}F")
        if [ -z "${'$'}INI" ]; then
          for d in ${'$'}(tr , ' ' </sys/module/firmware_class/parameters/path 2>/dev/null); do
            for p in "${'$'}d/wlan/${'$'}F" "${'$'}d/${'$'}Q/${'$'}C/${'$'}F" "${'$'}d/${'$'}F"; do
              [ -f "${'$'}p" ] && INI=${'$'}(rl "${'$'}p") && break 2
            done
          done
        fi
        if [ -z "${'$'}INI" ]; then
          for p in "${'$'}VF/${'$'}Q/${'$'}C/${'$'}F" "${'$'}FM/${'$'}Q/${'$'}C/${'$'}F" "${'$'}OF/${'$'}Q/${'$'}C/${'$'}F" "${'$'}VF/${'$'}Q/${'$'}F" "${'$'}FM/${'$'}Q/${'$'}F" "${'$'}E/${'$'}C/${'$'}F" "${'$'}E/${'$'}F" "${'$'}O/${'$'}C/${'$'}F" "${'$'}O/${'$'}F" "${'$'}D/${'$'}F"; do
            [ -f "${'$'}p" ] && INI=${'$'}(rl "${'$'}p") && break
          done
        fi
        [ -z "${'$'}INI" ] && p=${'$'}(find "${'$'}VF/wlan" "${'$'}FM/wlan" "${'$'}OF/wlan" "${'$'}P" "${'$'}E" "${'$'}O" "${'$'}D" -maxdepth 4 -name "${'$'}F" 2>/dev/null | head -n 1) && [ -n "${'$'}p" ] && INI=${'$'}(rl "${'$'}p")
    """.trimIndent()

    /** Read-only Root probe for current country code, usable 6 GHz scan channels, and bypass state. */
    fun buildProbeCommand(): String = READBACK_SNIPPET

    /** Root command that silently unlocks 6 GHz Band 4 scanning & STA association in memory.
     * Skips driver reload completely whenever Band 4 is already present in `iw phy` (zero Wi-Fi drop);
     * falls back to in-memory tmpfs WCNSS_qcom_cfg.ini bind-mount reload only on OEM ROMs whose
     * stock INI hides Band 4 (`BandCapability=3`).
     */
    fun buildUnlockClientCommand(): String = """
        set -e
        if [ "${'$'}(id -u)" != "0" ]; then echo "ERR_ROOT_REQUIRED" >&2; exit 1; fi
        HAS_B4=${'$'}(iw phy 2>/dev/null | grep -cE '\* (59[5-9][0-9]|6[0-9]{3}|70[0-9]{2}|71[01][0-9])(\.[0-9]+)? MHz' || true)
        if [ "${'$'}{HAS_B4:-0}" -eq 0 ] && [ ! -f "$KIWI_DRIVER_READY_MARKER" ]; then
          $DISCOVER_DRIVER_AND_INI_SNIPPET
          if [ -n "${'$'}MP" ] && [ -n "${'$'}INI" ]; then
            if ! (grep -Eq '^BandCapability=7[[:space:]]*${'$'}' "${'$'}INI" && grep -Eq '^gindoor_channel_support=1[[:space:]]*${'$'}' "${'$'}INI"); then
              STAGE="/dev/hu6g_ini_stage"
              I="${'$'}STAGE/WCNSS_qcom_cfg.ini"
              cleanup_mount() {
                while grep -Fq " ${'$'}INI " /proc/mounts 2>/dev/null; do umount "${'$'}INI" 2>/dev/null || umount -l "${'$'}INI" 2>/dev/null || break; done
                if grep -Fq " ${'$'}STAGE " /proc/mounts 2>/dev/null; then umount "${'$'}STAGE" 2>/dev/null || umount -l "${'$'}STAGE" 2>/dev/null || true; fi
                rm -rf "${'$'}STAGE" 2>/dev/null || true
              }
              trap cleanup_mount EXIT HUP INT TERM
              cleanup_mount
              mkdir -m 0755 -p "${'$'}STAGE"
              mount -t tmpfs -o size=64k,mode=0755 tmpfs "${'$'}STAGE"
              awk '/^BandCapability[[:space:]]*=/{print "BandCapability=7";b=1;next}/^gindoor_channel_support[[:space:]]*=/{print "gindoor_channel_support=1";i=1;next}/^gSapAllowAllChannel[[:space:]]*=/{print "gSapAllowAllChannel=1";s=1;next}/^END[[:space:]]*${'$'}/{if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1";print "END";e=1;next}{print}END{if(!e){if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1"}}' "${'$'}INI" > "${'$'}I"
              chown system:wifi "${'$'}I" 2>/dev/null || true
              chmod 0644 "${'$'}I"
              CTX=${'$'}(ls -Z "${'$'}INI" 2>/dev/null | awk '{print ${'$'}1}')
              case "${'$'}CTX" in u:object_r:*) ;; *) CTX=u:object_r:mnt_vendor_file:s0 ;; esac
              chcon "${'$'}CTX" "${'$'}STAGE" "${'$'}I" 2>/dev/null || true
              mount -o remount,ro "${'$'}STAGE"
              mount --bind "${'$'}I" "${'$'}INI"
              ip link set wlan0 down 2>/dev/null || true
              if grep -q "^${'$'}N " /proc/modules 2>/dev/null; then
                if ! rmmod "${'$'}N" 2>/dev/null; then
                  cmd wifi set-wifi-enabled disabled >/dev/null 2>&1 || true
                  sleep 1
                  ip link set wlan0 down 2>/dev/null || true
                  rmmod "${'$'}N"
                fi
              fi
              insmod "${'$'}MP"
              for _ in ${'$'}(seq 1 40); do
                if [ -e /sys/class/net/wlan0/ifindex ] || [ -n "${'$'}(ls -1 /sys/class/ieee80211 2>/dev/null | head -n 1)" ]; then break; fi
                sleep 0.2
              done
              cleanup_mount
              trap - EXIT HUP INT TERM
              touch "$KIWI_DRIVER_READY_MARKER"
            fi
          fi
        fi
        cmd wifi set-wifi-enabled enabled >/dev/null 2>&1 || svc wifi enable >/dev/null 2>&1 || true
        for _ in 1 2 3 4 5 6 7 8 9 10; do
          [ -e /sys/class/net/wlan0/ifindex ] && break
          sleep 0.3
        done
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

    /** Restores Android framework's automatic Wi-Fi regulatory country code. */
    fun buildRestoreDefaultCommand(): String = """
        cmd wifi force-country-code disabled >/dev/null 2>&1 || true
        rm -f "$CLIENT_UNLOCK_MARKER" /dev/.hu6g_country_forced 2>/dev/null || true
        sleep 0.4
        cmd wifi start-scan >/dev/null 2>&1 || true
        $READBACK_SNIPPET
    """.trimIndent()

    /** Core in-memory reload snippet that applies or reverts STA+AP concurrency bypass
     * (`gWlanMccToSccSwitchMode=0`, `enable_sbs=1`, `g11dSupportEnabled=0`) without touching flash.
     */
    private fun buildConcurrencyBypassCoreBody(enable: Boolean): String = if (enable) {
        """
        if [ "${'$'}(id -u)" != "0" ]; then echo "ERR_ROOT_REQUIRED" >&2; exit 1; fi
        touch "$CONCURRENCY_BYPASS_PREF_MARKER" 2>/dev/null || true
        if [ ! -f "$CONCURRENCY_BYPASS_READY_MARKER" ]; then
          $DISCOVER_DRIVER_AND_INI_SNIPPET
          if [ -z "${'$'}MP" ] || [ -z "${'$'}INI" ]; then echo "ERR_DRIVER_INI_NOT_FOUND" >&2; exit 1; fi
          WIFI_WAS_ON=0
          cmd wifi status 2>/dev/null | grep -q '^Wifi is enabled' && WIFI_WAS_ON=1
          REG_WAS_FORCED=0
          if [ -f "$CLIENT_UNLOCK_MARKER" ] || [ -f /dev/.hu6g_country_forced ]; then REG_WAS_FORCED=1; fi
          cmd wifi stop-softap >/dev/null 2>&1 || true
          pkill -f hu6g_forwarding_daemon.sh 2>/dev/null || true
          pkill -f 'wifi7core dhcp-server' 2>/dev/null || true
          for pid in ${'$'}(pidof hostapd 2>/dev/null); do kill -9 "${'$'}pid" 2>/dev/null || true; done
          iw dev swlan0 del 2>/dev/null || true
          STAGE="/dev/hu6g_ini_stage"
          I="${'$'}STAGE/WCNSS_qcom_cfg.ini"
          cleanup_mount() {
            while grep -Fq " ${'$'}INI " /proc/mounts 2>/dev/null; do umount "${'$'}INI" 2>/dev/null || umount -l "${'$'}INI" 2>/dev/null || break; done
            if grep -Fq " ${'$'}STAGE " /proc/mounts 2>/dev/null; then umount "${'$'}STAGE" 2>/dev/null || umount -l "${'$'}STAGE" 2>/dev/null || true; fi
            rm -rf "${'$'}STAGE" 2>/dev/null || true
          }
          trap cleanup_mount EXIT HUP INT TERM
          cleanup_mount
          mkdir -m 0755 -p "${'$'}STAGE"
          mount -t tmpfs -o size=64k,mode=0755 tmpfs "${'$'}STAGE"
          awk '/^BandCapability[[:space:]]*=/{print "BandCapability=7";b=1;next}/^gindoor_channel_support[[:space:]]*=/{print "gindoor_channel_support=1";i=1;next}/^gSapAllowAllChannel[[:space:]]*=/{print "gSapAllowAllChannel=1";s=1;next}/^gWlanMccToSccSwitchMode[[:space:]]*=/{print "gWlanMccToSccSwitchMode=0";m=1;next}/^enable_sbs[[:space:]]*=/{print "enable_sbs=1";eb=1;next}/^g11dSupportEnabled[[:space:]]*=/{print "g11dSupportEnabled=0";d11=1;next}/^END[[:space:]]*${'$'}/{if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1";if(!m)print "gWlanMccToSccSwitchMode=0";if(!eb)print "enable_sbs=1";if(!d11)print "g11dSupportEnabled=0";print "END";e=1;next}{print}END{if(!e){if(!b)print "BandCapability=7";if(!i)print "gindoor_channel_support=1";if(!s)print "gSapAllowAllChannel=1";if(!m)print "gWlanMccToSccSwitchMode=0";if(!eb)print "enable_sbs=1";if(!d11)print "g11dSupportEnabled=0"}}' "${'$'}INI" > "${'$'}I"
          chown system:wifi "${'$'}I" 2>/dev/null || true
          chmod 0644 "${'$'}I"
          CTX=${'$'}(ls -Z "${'$'}INI" 2>/dev/null | awk '{print ${'$'}1}')
          case "${'$'}CTX" in u:object_r:*) ;; *) CTX=u:object_r:mnt_vendor_file:s0 ;; esac
          chcon "${'$'}CTX" "${'$'}STAGE" "${'$'}I" 2>/dev/null || true
          mount -o remount,ro "${'$'}STAGE"
          mount --bind "${'$'}I" "${'$'}INI"
          ip link set wlan0 down 2>/dev/null || true
          if grep -q "^${'$'}N " /proc/modules 2>/dev/null; then
            if ! rmmod "${'$'}N" 2>/dev/null; then
              cmd wifi set-wifi-enabled disabled >/dev/null 2>&1 || true
              for _ in 1 2 3 4 5 6 7 8 9 10; do
                ip link set wlan0 down 2>/dev/null || true
                rmmod "${'$'}N" 2>/dev/null && break
                sleep 0.4
              done
            fi
            grep -q "^${'$'}N " /proc/modules 2>/dev/null && rmmod "${'$'}N"
          fi
          insmod "${'$'}MP"
          for _ in ${'$'}(seq 1 40); do
            if [ -e /sys/class/net/wlan0/ifindex ] || [ -n "${'$'}(ls -1 /sys/class/ieee80211 2>/dev/null | head -n 1)" ]; then break; fi
            sleep 0.2
          done
          cleanup_mount
          trap - EXIT HUP INT TERM
          touch "$KIWI_DRIVER_READY_MARKER" "$CONCURRENCY_BYPASS_READY_MARKER"
          if [ "${'$'}WIFI_WAS_ON" -eq 1 ]; then
            for _ in 1 2; do
              cmd wifi set-wifi-enabled enabled >/dev/null 2>&1 || svc wifi enable >/dev/null 2>&1 || true
              for _w in 1 2 3 4 5 6 7 8 9 10 11 12; do
                cmd wifi status 2>/dev/null | grep -q '^Wifi is enabled' && break 2
                sleep 0.4
              done
            done
            for _c in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16; do
              cmd wifi status 2>/dev/null | grep -q 'Wifi is connected' && break
              sleep 0.25
            done
          fi
          if [ "${'$'}REG_WAS_FORCED" -eq 1 ]; then
            ip link set wlan0 up 2>/dev/null || true
            cmd wifi force-country-code enabled US >/dev/null 2>&1 || true
            iw reg set US >/dev/null 2>&1 || true
          fi
        fi
        """.trimIndent()
    } else {
        """
        if [ "${'$'}(id -u)" != "0" ]; then echo "ERR_ROOT_REQUIRED" >&2; exit 1; fi
        rm -f "$CONCURRENCY_BYPASS_PREF_MARKER" 2>/dev/null || true
        if [ -f "$CONCURRENCY_BYPASS_READY_MARKER" ]; then
          $DISCOVER_DRIVER_AND_INI_SNIPPET
          if [ -n "${'$'}MP" ] && [ -n "${'$'}INI" ]; then
            WIFI_WAS_ON=0
            cmd wifi status 2>/dev/null | grep -q '^Wifi is enabled' && WIFI_WAS_ON=1
            REG_WAS_FORCED=0
            [ -f "$CLIENT_UNLOCK_MARKER" ] && REG_WAS_FORCED=1
            while grep -Fq " ${'$'}INI " /proc/mounts 2>/dev/null; do umount "${'$'}INI" 2>/dev/null || umount -l "${'$'}INI" 2>/dev/null || break; done
            cmd wifi stop-softap >/dev/null 2>&1 || true
            pkill -f hu6g_forwarding_daemon.sh 2>/dev/null || true
            pkill -f 'wifi7core dhcp-server' 2>/dev/null || true
            for pid in ${'$'}(pidof hostapd 2>/dev/null); do kill -9 "${'$'}pid" 2>/dev/null || true; done
            iw dev swlan0 del 2>/dev/null || true
            ip link set wlan0 down 2>/dev/null || true
            if grep -q "^${'$'}N " /proc/modules 2>/dev/null; then
              if ! rmmod "${'$'}N" 2>/dev/null; then
                cmd wifi set-wifi-enabled disabled >/dev/null 2>&1 || true
                for _ in 1 2 3 4 5 6 7 8 9 10; do
                  ip link set wlan0 down 2>/dev/null || true
                  rmmod "${'$'}N" 2>/dev/null && break
                  sleep 0.4
                done
              fi
              grep -q "^${'$'}N " /proc/modules 2>/dev/null && rmmod "${'$'}N"
            fi
            insmod "${'$'}MP"
            for _ in ${'$'}(seq 1 40); do
              if [ -e /sys/class/net/wlan0/ifindex ] || [ -n "${'$'}(ls -1 /sys/class/ieee80211 2>/dev/null | head -n 1)" ]; then break; fi
              sleep 0.2
            done
            rm -f "$CONCURRENCY_BYPASS_READY_MARKER" "$KIWI_DRIVER_READY_MARKER" 2>/dev/null || true
            if [ "${'$'}WIFI_WAS_ON" -eq 1 ]; then
              for _ in 1 2; do
                cmd wifi set-wifi-enabled enabled >/dev/null 2>&1 || svc wifi enable >/dev/null 2>&1 || true
                for _w in 1 2 3 4 5 6 7 8 9 10 11 12; do
                  cmd wifi status 2>/dev/null | grep -q '^Wifi is enabled' && break 2
                  sleep 0.4
                done
              done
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

    /** Interactive Settings toggle command that applies or reverts STA+AP concurrency bypass and reads back state. */
    fun buildSetConcurrencyBypassCommand(enable: Boolean): String = """
        set -e
        ${buildConcurrencyBypassCoreBody(enable)}
        $READBACK_SNIPPET
    """.trimIndent()

    /** Fast pre-apply guard (<2ms no-op when already loaded; auto-loads after a phone reboot). */
    fun buildEnsureConcurrencyBypassBeforeApplyCommand(): String =
        "( set -e\n${buildConcurrencyBypassCoreBody(enable = true)}\n)"

    /** Extracts the last `REGDOM|<cc>|<ready_count>|<forced>[|<bypass>]` line from command stdout. */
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
