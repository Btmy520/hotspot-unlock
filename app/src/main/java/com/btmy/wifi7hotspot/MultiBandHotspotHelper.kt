package com.btmy.wifi7hotspot

import com.btmy.wifi7hotspot.ui.screens.profiles.MultiBandMode
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftState
import com.btmy.wifi7hotspot.ui.screens.profiles.WifiGeneration

/**
 * Root-only Multi-Band Concurrent AP orchestrator (`2.4G+5G`, `2.4G+6G`, `5G+6G`), fail-closed behind [ENABLED].
 * Brings up two routed AP vdevs (`swlan0` `192.168.60.1/24` + `swlan1` `192.168.61.1/24`, `mld_ap=0`) inside a
 * restricted `/data/vendor/wifi/hostapd/hu_mb` session (`[S1]`, `[S2]`, `[S5]`, `[S7]`), avoiding Linux bridge
 * `rx_handler` EAPOL hijacks while running `wifi7core dhcp-server` and NAT forwarding across `192.168.60.0/23`.
 * 中文：Root 专属双频并发热点编排器（受 [ENABLED] 门禁失败即闭合保护），以双独立路由子网与 `hostapd`
 * 会话替代桥接，严格遵循特权校验、最小权限隔离与失败对称回滚红线（`[S1]`/`[S2]`/`[S5]`/`[S7]`）。
 */
internal object MultiBandHotspotHelper {
    /**
     * Master fail-closed runtime gate synchronized with [RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED] (`[S5]`).
     * 中文：与 [RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED] 同步的双频并发总开关（关闭时硬阻断，`[S5]`）。
     */
    const val ENABLED: Boolean = RadioDraftPolicy.MULTI_RADIO_FEATURE_ENABLED

    private const val PRIMARY_IFACE = "swlan0"
    private const val COMPANION_IFACE = "swlan1"
    private const val SESSION_DIR = "/data/vendor/wifi/hostapd/hu_mb"
    private const val CONF_A = "$SESSION_DIR/a.conf"
    private const val CONF_B = "$SESSION_DIR/b.conf"
    private const val CTRL_A = "$SESSION_DIR/a"
    private const val CTRL_B = "$SESSION_DIR/b"
    private const val RT_DIR = "/dev/hu6g_rt"
    private const val ENV_FILE = "$RT_DIR/multiband.env"

    /**
     * Computed IEEE 802.11ax/be 6 GHz operating class and HE/EHT center frequency segment indices.
     * 中文：6 GHz 频段对应的 IEEE 802.11 工作类别及 HE/EHT 中心频点段索引参数。
     */
    internal data class Layout6G(
        val opClass: Int,
        val heOperChwidth: Int,
        val heCenterSeg0: Int,
        val ehtOperChwidth: Int,
        val ehtCenterSeg0: Int,
    )

    /**
     * Computed 5 GHz `hostapd` HT40 direction, VHT/HE/EHT channel width, center segment, and DFS flag.
     * 中文：5 GHz 频段 `hostapd` 配置所需的 HT40 方向、操作频宽、中心频点段索引及 DFS 标志。
     */
    internal data class Layout5G(
        val htCapabLine: String,
        val operChwidth: Int,
        val centerSeg0: Int?,
        val needsDfs: Boolean,
    )

    /**
     * Computes 6 GHz `op_class` and HE/EHT `centr_freq_seg0_idx` parameters for [primary] and [widthMhz].
     * 中文：按 6 GHz 主信道与目标频宽计算 IEEE 802.11 工作类别及 HE/EHT 中心频点索引。
     */
    internal fun layout6g(primary: Int, widthMhz: Int): Layout6G = when {
        widthMhz <= 20 -> Layout6G(
            opClass = if (primary == 2) 136 else 131,
            heOperChwidth = 0,
            heCenterSeg0 = primary,
            ehtOperChwidth = 0,
            ehtCenterSeg0 = primary,
        )
        widthMhz <= 40 -> {
            val center = ((primary - 1).coerceAtLeast(0) / 8) * 8 + 3
            Layout6G(132, 1, center, 1, center)
        }
        widthMhz <= 80 -> {
            val center = ((primary - 1).coerceAtLeast(0) / 16) * 16 + 7
            Layout6G(133, 1, center, 1, center)
        }
        widthMhz <= 160 -> {
            val center = ((primary - 1).coerceAtLeast(0) / 32) * 32 + 15
            Layout6G(134, 2, center, 2, center)
        }
        else -> {
            val center160 = ((primary - 1).coerceAtLeast(0) / 32) * 32 + 15
            val center320 = when {
                primary <= 29 -> 31
                primary <= 61 -> 63
                primary <= 93 -> 95
                primary <= 125 -> 127
                primary <= 157 -> 159
                else -> 191
            }
            Layout6G(137, 2, center160, 4, center320)
        }
    }

    private val HT40_PLUS_5G = setOf(36, 44, 52, 60, 100, 108, 116, 124, 132, 140, 149, 157)

    /**
     * Computes 5 GHz HT40/VHT/HE/EHT channel layout and DFS requirement for [primary] and [widthMhz].
     * 中文：按 5 GHz 主信道与目标频宽计算 HT40/VHT/HE/EHT 中心频点与 DFS 雷达检测需求。
     */
    internal fun layout5g(primary: Int, widthMhz: Int): Layout5G {
        val htCapabLine = when {
            widthMhz <= 20 || primary == 165 -> ""
            primary in HT40_PLUS_5G -> "ht_capab=[HT40+]\n"
            else -> "ht_capab=[HT40-]\n"
        }
        val (operChwidth, centerSeg0) = when {
            widthMhz <= 40 || primary == 165 -> 0 to primary
            widthMhz <= 80 -> {
                val seg0 = when (primary) {
                    in 36..48 -> 42
                    in 52..64 -> 58
                    in 100..112 -> 106
                    in 116..128 -> 122
                    in 132..144 -> 138
                    else -> 155
                }
                1 to seg0
            }
            else -> {
                val seg0 = if (primary <= 64) 50 else 114
                2 to seg0
            }
        }
        val needsDfs = widthMhz >= 160 || primary in 52..144
        return Layout5G(htCapabLine, operChwidth, centerSeg0, needsDfs)
    }

    /**
     * Resolves a concrete primary channel for [draft], replacing Auto (0) with a verified per-band default.
     * 中文：解析草稿的实际主信道编号，在自动信道或非法值时回退到各频段默认安全主信道。
     */
    internal fun resolvePrimaryChannel(draft: RadioDraftState): Int {
        val valid = RadioConfig.getDefaultChannels(draft.band, draft.bandwidthMhz)
        if (draft.primaryChannel > 0 && draft.primaryChannel in valid) {
            return draft.primaryChannel
        }
        return when (draft.band) {
            RadioConfig.Band.BAND_6G -> 37
            RadioConfig.Band.BAND_5G -> if (draft.bandwidthMhz >= 160) 36 else 149
            RadioConfig.Band.BAND_24G -> 6
        }
    }

    private data class LinkConfSpec(
        val headerBlock: String,
        val bodyBlock: String,
        val passKey: String,
    )

    private fun buildLinkConfSpec(
        iface: String,
        ctrlDir: String,
        band: RadioConfig.Band,
        channel: Int,
        widthMhz: Int,
        generation: WifiGeneration,
        ssidBroadcast: Boolean,
        security: RadioConfig.Security,
        useLegacyMixedFor24gCompanion: Boolean,
    ): LinkConfSpec {
        val effectiveSec = when {
            band == RadioConfig.Band.BAND_6G -> RadioConfig.Security.WPA3_SAE
            useLegacyMixedFor24gCompanion -> RadioConfig.Security.WPA2_WPA3_MIXED
            else -> security
        }
        // IEEE 802.11be (hostapd_config_check_bss) rejects WPA-PSK AKM when ieee80211be=1.
        // Enable 802.11be strictly when pure SAE is active; step down cleanly to 802.11ax on WPA-PSK/Mixed.
        val axFlag = if (generation != WifiGeneration.WIFI_5) 1 else 0
        val beFlag = if (generation == WifiGeneration.WIFI_7 && effectiveSec == RadioConfig.Security.WPA3_SAE) 1 else 0
        val hiddenFlag = if (ssidBroadcast) 0 else 1

        val (secBlock, passKey) = when {
            band == RadioConfig.Band.BAND_6G -> (
                """
                wpa=2
                wpa_key_mgmt=SAE SAE-EXT-KEY
                rsn_pairwise=CCMP
                ieee80211w=2
                sae_require_mfp=2
                sae_pwe=2
                """.trimIndent()
            ) to "sae_password"
            effectiveSec == RadioConfig.Security.WPA3_SAE -> (
                """
                wpa=2
                wpa_key_mgmt=SAE SAE-EXT-KEY
                rsn_pairwise=CCMP
                ieee80211w=2
                sae_pwe=2
                """.trimIndent()
            ) to "wpa_passphrase"
            effectiveSec == RadioConfig.Security.WPA2_WPA3_MIXED -> (
                """
                wpa=2
                wpa_key_mgmt=WPA-PSK SAE
                rsn_pairwise=CCMP
                ieee80211w=1
                sae_pwe=2
                """.trimIndent()
            ) to "wpa_passphrase"
            else -> (
                """
                wpa=2
                wpa_key_mgmt=WPA-PSK
                rsn_pairwise=CCMP
                ieee80211w=0
                """.trimIndent()
            ) to "wpa_passphrase"
        }

        val rfBody = when (band) {
            RadioConfig.Band.BAND_6G -> {
                val l = layout6g(channel, widthMhz)
                val ehtLines = if (beFlag == 1) {
                    "eht_oper_chwidth=${l.ehtOperChwidth}\neht_oper_centr_freq_seg0_idx=${l.ehtCenterSeg0}\n"
                } else ""
                """
                country_code=US
                ieee80211d=1
                ieee80211h=0
                hw_mode=a
                op_class=${l.opClass}
                channel=$channel
                ieee80211n=1
                ieee80211ac=1
                ieee80211ax=1
                ieee80211be=$beFlag
                he_oper_chwidth=${l.heOperChwidth}
                he_oper_centr_freq_seg0_idx=${l.heCenterSeg0}
                ${ehtLines}mld_ap=0
                $secBlock
                dtim_period=1
                beacon_prot=0
                ocv=0
                """.trimIndent().trim()
            }
            RadioConfig.Band.BAND_5G -> {
                val l = layout5g(channel, widthMhz)
                val dfsHeader = if (l.needsDfs) "country_code=US\nieee80211d=1\nieee80211h=1\n" else ""
                val vhtSeg = l.centerSeg0?.let { "vht_oper_centr_freq_seg0_idx=$it\n" }.orEmpty()
                val heLines = if (axFlag == 1) {
                    "he_oper_chwidth=${l.operChwidth}\n" +
                        (l.centerSeg0?.let { "he_oper_centr_freq_seg0_idx=$it\n" }.orEmpty())
                } else ""
                val ehtLines = if (beFlag == 1) {
                    "eht_oper_chwidth=${l.operChwidth}\n" +
                        (l.centerSeg0?.let { "eht_oper_centr_freq_seg0_idx=$it\n" }.orEmpty())
                } else ""
                buildString {
                    append(dfsHeader)
                    append("hw_mode=a\n")
                    append("channel=$channel\n")
                    append("ieee80211n=1\n")
                    append(l.htCapabLine)
                    append("ieee80211ac=1\n")
                    append("vht_oper_chwidth=${l.operChwidth}\n")
                    append(vhtSeg)
                    append("ieee80211ax=$axFlag\n")
                    append(heLines)
                    append("ieee80211be=$beFlag\n")
                    append(ehtLines)
                    append("mld_ap=0\n")
                    append(secBlock)
                }.trim()
            }
            RadioConfig.Band.BAND_24G -> {
                val htLine = if (widthMhz >= 40) {
                    if (channel > 7) "ht_capab=[HT40-]\n" else "ht_capab=[HT40+]\n"
                } else ""
                buildString {
                    append("hw_mode=g\n")
                    append("channel=$channel\n")
                    append("ieee80211n=1\n")
                    append(htLine)
                    append("ieee80211ax=$axFlag\n")
                    append("ieee80211be=$beFlag\n")
                    append("mld_ap=0\n")
                    append(secBlock)
                }.trim()
            }
        }
        val header = """
            interface=$iface
            driver=nl80211
            ctrl_interface=$ctrlDir
            ignore_broadcast_ssid=$hiddenFlag
        """.trimIndent()
        return LinkConfSpec(header, rfBody, passKey)
    }

    private fun heredocWrite(sentinel: String, targetExpr: String, content: String): String =
        "cat <<'$sentinel' > $targetExpr\n${content.trimEnd()}\n$sentinel"

    private fun heredocAppend(sentinel: String, targetExpr: String, content: String): String =
        "cat <<'$sentinel' >> $targetExpr\n${content.trimEnd()}\n$sentinel"

    private fun bandFreqRangeGuard(band: RadioConfig.Band, varName: String): String = when (band) {
        RadioConfig.Band.BAND_24G -> "[ \"${'$'}$varName\" -ge 2400 ] && [ \"${'$'}$varName\" -le 2500 ]"
        RadioConfig.Band.BAND_5G -> "[ \"${'$'}$varName\" -ge 4900 ] && [ \"${'$'}$varName\" -le 5895 ]"
        RadioConfig.Band.BAND_6G -> "[ \"${'$'}$varName\" -ge 5935 ] && [ \"${'$'}$varName\" -le 7125 ]"
    }

    /**
     * Idempotent symmetric teardown snippet for any active multi-band AP session (`[S7]`):
     * stops `hostapd`, `dhcp-server`, and forwarding daemon, deletes `swlan0`/`swlan1`, rules, and wake lock.
     * 中文：幂等的多频并发热点对称清理片段，彻底回收虚拟接口、进程、路由规则、会话目录与唤醒锁（`[S7]`）。
     */
    fun buildStopSnippet(): String = """
        if [ -e /sys/class/net/$COMPANION_IFACE ] || [ -d "$SESSION_DIR" ] || [ -f "$ENV_FILE" ] || [ -e /sys/class/net/hu_br0 ]; then
          HAPD_CLI=""
          for _hc in /vendor/bin/hostapd_cli /system/bin/hostapd_cli /vendor/bin/hw/hostapd_cli; do
            if [ -x "${'$'}_hc" ]; then HAPD_CLI="${'$'}_hc"; break; fi
          done
          if [ -n "${'$'}HAPD_CLI" ]; then
            "${'$'}HAPD_CLI" -p "$SESSION_DIR" -i global raw REMOVE $COMPANION_IFACE 2>/dev/null || true
            "${'$'}HAPD_CLI" -p "$SESSION_DIR" -i global raw REMOVE $PRIMARY_IFACE 2>/dev/null || true
          fi
          pkill -f hu6g_forwarding_daemon.sh 2>/dev/null || true
          pkill -f 'wifi7core dhcp-server' 2>/dev/null || true
          pkill -f 'udhcpd.*192.168.60.1' 2>/dev/null || true
          stop hostapd 2>/dev/null || true
          for _pid in ${'$'}(pidof hostapd 2>/dev/null); do kill -9 "${'$'}_pid" 2>/dev/null || true; done
          for _if in $PRIMARY_IFACE $COMPANION_IFACE; do
            ip link set "${'$'}_if" nomaster 2>/dev/null || true
            ip link set "${'$'}_if" down 2>/dev/null || true
            iw dev "${'$'}_if" del 2>/dev/null || true
          done
          ip link set hu_br0 down 2>/dev/null || true
          ip link del hu_br0 2>/dev/null || true
          ip rule del to 192.168.60.0/23 2>/dev/null || true
          ip rule del from 192.168.60.0/23 2>/dev/null || true
          ip rule del to 192.168.60.0/24 2>/dev/null || true
          ip rule del from 192.168.60.0/24 2>/dev/null || true
          rm -rf "$SESSION_DIR" "$RT_DIR" 2>/dev/null || true
          echo hu6g_hotspot > /sys/power/wake_unlock 2>/dev/null || true
          if [ -f /dev/.hu6g_country_forced ] && [ ! -f /dev/.hu6g_reg_client_unlocked ]; then
            cmd wifi force-country-code disabled 2>/dev/null || true
            rm -f /dev/.hu6g_country_forced 2>/dev/null || true
          fi
        fi
    """.trimIndent()

    /**
     * Prepends [buildStopSnippet] to [coreStopCommand] when [ENABLED] is true (`[S5]`, `[S7]`).
     * 中文：功能开关启用时在核心停止命令前附加双频会话清理片段，关闭时原样透传（`[S5]`、`[S7]`）。
     */
    fun wrapStopCommand(coreStopCommand: String): String =
        if (!ENABLED) coreStopCommand else "{ ${buildStopSnippet()}; }; $coreStopCommand"

    /**
     * Builds the Root POSIX shell script to launch a dual-band concurrent hotspot (`[S1]`..`[S7]`).
     * Fail-closed while [ENABLED] is `false` (unless [allowWhenDisabledForTest] is set in unit tests);
     * enforces UID 0, `0700`/`0600` isolation, 6 GHz WPA3-SAE+PMF, real frequency verification, and rollback.
     * 中文：构建双频并发热点 Root 启动脚本（`[S1]`–`[S7]`），受 [ENABLED] 失败闭合保护，并强制 UID 0 校验、
     * 最小权限隔离、6 GHz WPA3-SAE+PMF 加密、实测频点核验与中途失败自动回滚。
     */
    fun buildStartCommand(
        draft: RadioDraftState,
        languageCode: String,
        allowWhenDisabledForTest: Boolean = false,
    ): String {
        check(ENABLED || allowWhenDisabledForTest) {
            "MultiBandHotspotHelper is currently disabled (MULTI_RADIO_FEATURE_ENABLED=false)"
        }
        val mode = draft.multiBandMode
        require(mode.isDualBand) { "buildStartCommand requires a dual-band MultiBandMode" }
        val companionBand = requireNotNull(mode.companionBand)
        val primaryCh = resolvePrimaryChannel(draft)
        val primaryFreq = draft.band.frequencyMhz(primaryCh)
        val companionCh = mode.companionChannel
        val companionWidth = mode.companionBandwidthMhz
        val useLegacyMixed24g = mode == MultiBandMode.DUAL_24G_6G
        val specA = buildLinkConfSpec(
            iface = PRIMARY_IFACE,
            ctrlDir = CTRL_A,
            band = draft.band,
            channel = primaryCh,
            widthMhz = draft.bandwidthMhz,
            generation = draft.wifiGeneration,
            ssidBroadcast = draft.ssidBroadcast,
            security = draft.security,
            useLegacyMixedFor24gCompanion = false,
        )
        val specB = buildLinkConfSpec(
            iface = COMPANION_IFACE,
            ctrlDir = CTRL_B,
            band = companionBand,
            channel = companionCh,
            widthMhz = companionWidth,
            generation = draft.wifiGeneration,
            ssidBroadcast = draft.ssidBroadcast,
            security = draft.security,
            useLegacyMixedFor24gCompanion = useLegacyMixed24g,
        )
        val primaryDfs = draft.band == RadioConfig.Band.BAND_5G &&
            (draft.bandwidthMhz >= 160 || primaryCh in 52..144)
        val primaryPollTicks = if (primaryDfs) 220 else 60
        val wifi6Flag = draft.wifiGeneration != WifiGeneration.WIFI_5
        val wifi7Flag = draft.wifiGeneration == WifiGeneration.WIFI_7
        val hiddenFlag = !draft.ssidBroadcast
        val stdInt = when (draft.wifiGeneration) {
            WifiGeneration.WIFI_7 -> 8
            WifiGeneration.WIFI_6, WifiGeneration.WIFI_6E -> 6
            WifiGeneration.WIFI_5 -> 5
        }
        val combinedRate = RadioDraftPolicy.totalPhyRateMbps(
            generation = draft.wifiGeneration,
            multiBandMode = mode,
            band = draft.band,
            primaryBandwidthMhz = draft.bandwidthMhz,
        )
        val sixGhzRegdomCheck = if (draft.usesSixGhz) {
            """
            ip link set wlan0 up 2>/dev/null || true
            sleep 0.3
            B4_OK=${'$'}(iw phy 2>/dev/null | awk '/^\tBand 4:/{b=1;next}/^\tBand [0-9]+:/{b=0}/^Wiphy /{b=0}b&&/ ${primaryFreq}(\.0)? MHz/&&!/disabled|no ir/{c++}END{print c+0}')
            if [ "${'$'}{B4_OK:-0}" -eq 0 ]; then
              echo "[*] Applying US regulatory domain for 6 GHz... | 正在切换至 6 GHz 射频监管域（US）..."
              cmd wifi force-country-code enabled US 2>/dev/null || true
              iw reg set US 2>/dev/null || true
              touch /dev/.hu6g_country_forced 2>/dev/null || true
              for _r in 1 2 3 4 5 6 7 8 9 10; do
                sleep 0.4
                B4_OK=${'$'}(iw phy 2>/dev/null | awk '/^\tBand 4:/{b=1;next}/^\tBand [0-9]+:/{b=0}/^Wiphy /{b=0}b&&/ ${primaryFreq}(\.0)? MHz/&&!/disabled|no ir/{c++}END{print c+0}')
                [ "${'$'}{B4_OK:-0}" -gt 0 ] && break
              done
            fi
            if [ "${'$'}{B4_OK:-0}" -eq 0 ]; then
              echo "[!] 6 GHz channel $primaryCh ($primaryFreq MHz) is blocked by driver regdom. | 驱动监管域禁用了 6 GHz 信道 $primaryCh（$primaryFreq MHz），建议先解锁监管区或重试。"
              exit 1
            fi
            """.trimIndent()
        } else {
            val paRoutine = if (draft.band == RadioConfig.Band.BAND_5G && draft.bandwidthMhz >= 160) 101 else 102
            "settings put secure wifi_cap_center_debug_routine $paRoutine >/dev/null 2>&1 || true"
        }

        val forwardingScript = """
            #!/system/bin/sh
            echo hu6g_hotspot > /sys/power/wake_lock 2>/dev/null
            S=192.168.60.0/23
            LAST_KEY=""
            TICK=0
            ins() { t=${'$'}1; shift; iptables -t "${'$'}t" -C "${'$'}@" 2>/dev/null || iptables -t "${'$'}t" -I "${'$'}@"; }
            while true; do
              [ -d /sys/class/net/$PRIMARY_IFACE ] && [ -d /sys/class/net/$COMPANION_IFACE ] || exit 0
              read -r FWD < /proc/sys/net/ipv4/ip_forward 2>/dev/null || FWD=""
              [ "${'$'}FWD" = "1" ] || echo 1 > /proc/sys/net/ipv4/ip_forward
              RT=${'$'}({ ip route get 223.5.5.5; ip route show table all; } 2>/dev/null | awk '!/$PRIMARY_IFACE|$COMPANION_IFACE| dev lo/&&(/^223\.5\.5\.5 /||/^default via /){d="";t="";for(i=1;i<NF;i++){if(${'$'}i=="dev")d=${'$'}(i+1);if(${'$'}i=="table")t=${'$'}(i+1)}if(d&&t){print d" "t;exit}if(d&&!fd)fd=d}END{if(fd)print fd" main"}')
              UPSTREAM=${'$'}{RT%% *}; TABLE=${'$'}{RT#* }
              [ "${'$'}TABLE" = "${'$'}RT" ] && TABLE=""
              [ -n "${'$'}UPSTREAM" ] || UPSTREAM="rmnet_data3"
              [ -n "${'$'}TABLE" ] || TABLE="1030"
              KEY="${'$'}UPSTREAM|${'$'}TABLE"
              if [ "${'$'}KEY" != "${'$'}LAST_KEY" ] || [ "${'$'}TICK" -eq 0 ]; then
                if [ "${'$'}KEY" != "${'$'}LAST_KEY" ]; then
                  while ip rule del from ${'$'}S pref 101 2>/dev/null; do :; done
                fi
                ins nat POSTROUTING -s ${'$'}S -o "${'$'}UPSTREAM" -j MASQUERADE
                for _lan in $PRIMARY_IFACE $COMPANION_IFACE; do
                  ins filter FORWARD -i "${'$'}_lan" -o "${'$'}UPSTREAM" -j ACCEPT
                  ins filter FORWARD -i "${'$'}UPSTREAM" -o "${'$'}_lan" -m state --state RELATED,ESTABLISHED -j ACCEPT
                  iptables -C INPUT -i "${'$'}_lan" -j ACCEPT 2>/dev/null || iptables -I INPUT 1 -i "${'$'}_lan" -j ACCEPT
                  iptables -C OUTPUT -o "${'$'}_lan" -j ACCEPT 2>/dev/null || iptables -I OUTPUT 1 -o "${'$'}_lan" -j ACCEPT
                done
                ins filter FORWARD -i $PRIMARY_IFACE -o $COMPANION_IFACE -j ACCEPT
                ins filter FORWARD -i $COMPANION_IFACE -o $PRIMARY_IFACE -j ACCEPT
                ins mangle FORWARD -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu
                RULES=${'$'}(ip rule show 2>/dev/null)
                case "${'$'}RULES" in *"from ${'$'}S lookup ${'$'}TABLE"*) ;; *) ip rule add from ${'$'}S lookup "${'$'}TABLE" pref 101 2>/dev/null ;; esac
                case "${'$'}RULES" in *"to ${'$'}S lookup main"*) ;; *) ip rule add to ${'$'}S lookup main pref 90 2>/dev/null ;; esac
                LAST_KEY="${'$'}KEY"
              fi
              for _if in $PRIMARY_IFACE $COMPANION_IFACE; do
                if ! pgrep -f "wifi7core dhcp-server --iface ${'$'}_if" >/dev/null 2>&1; then
                  setsid /data/local/tmp/wifi7core dhcp-server --iface "${'$'}_if" >"$RT_DIR/dhcp_${'$'}_if.log" 2>&1 < /dev/null &
                fi
              done
              TICK=${'$'}(( (TICK + 1) % 6 ))
              [ "${'$'}TICK" -eq 0 ] && ping -I "${'$'}UPSTREAM" -c 1 -W 1 223.5.5.5 >/dev/null 2>&1
              sleep 5
            done
        """.trimIndent()

        val envContent = """
            MODE=${mode.key}
            SEC=${draft.security.key}
            WIFI6=$wifi6Flag
            WIFI7=$wifi7Flag
            HIDDEN=$hiddenFlag
            STD=$stdInt
            RATE_MBPS=$combinedRate
        """.trimIndent()

        // Write header -> ssid2 -> RF & security body -> passphrase so ssid2 precedes wpa_passphrase.
        val writeConfBlock = buildString {
            appendLine("(")
            appendLine("umask 0077")
            appendLine(heredocWrite("HUMB_HDR_A_EOF", "\"\$CONF_A\"", specA.headerBlock))
            appendLine(heredocWrite("HUMB_HDR_B_EOF", "\"\$CONF_B\"", specB.headerBlock))
            appendLine(
                """
                XML_FILE="/data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml"
                [ -f "${'$'}XML_FILE" ] || XML_FILE="/data/misc/wifi/WifiConfigStoreSoftAp.xml"
                awk -v ca="$CONF_A" -v cb="$CONF_B" -v pa="$RT_DIR/.pa" -v pb="$RT_DIR/.pb" -v pka="${specA.passKey}" -v pkb="${specB.passKey}" '
                  function unesc(s) {
                    gsub(/&quot;/, "\"", s); gsub(/&apos;/, "\x27", s)
                    gsub(/&lt;/, "<", s); gsub(/&gt;/, ">", s); gsub(/&amp;/, "\\&", s)
                    return s
                  }
                  BEGIN { ssid="WiFi7-Hotspot"; pass="88888888" }
                  /WifiSsid/ && match(${'$'}0, />[^<]+</) {
                    v = unesc(substr(${'$'}0, RSTART+1, RLENGTH-2))
                    gsub(/["\r\n\\]/, "", v)
                    gsub(/^[[:space:]]+|[[:space:]]+${'$'}/, "", v)
                    if (length(v) > 0) ssid = v
                  }
                  /Passphrase/ && match(${'$'}0, />[^<]+</) {
                    p = unesc(substr(${'$'}0, RSTART+1, RLENGTH-2))
                    gsub(/[\r\n]/, "", p)
                    gsub(/^[[:space:]]+|[[:space:]]+${'$'}/, "", p)
                    if (length(p) >= 8) pass = p
                  }
                  END {
                    printf "ssid2=\"%s\"\n", ssid >> ca
                    printf "ssid2=\"%s\"\n", ssid >> cb
                    printf "%s=%s\n", pka, pass > pa
                    printf "%s=%s\n", pkb, pass > pb
                  }
                ' "${'$'}XML_FILE" 2>/dev/null || {
                  printf 'ssid2="WiFi7-Hotspot"\n' >> "$CONF_A"
                  printf 'ssid2="WiFi7-Hotspot"\n' >> "$CONF_B"
                  printf '%s=88888888\n' "${specA.passKey}" > "$RT_DIR/.pa"
                  printf '%s=88888888\n' "${specB.passKey}" > "$RT_DIR/.pb"
                }
                """.trimIndent(),
            )
            appendLine(heredocAppend("HUMB_BODY_A_EOF", "\"\$CONF_A\"", specA.bodyBlock))
            appendLine(heredocAppend("HUMB_BODY_B_EOF", "\"\$CONF_B\"", specB.bodyBlock))
            appendLine("cat \"$RT_DIR/.pa\" >> \"\$CONF_A\" && cat \"$RT_DIR/.pb\" >> \"\$CONF_B\"")
            appendLine("rm -f \"$RT_DIR/.pa\" \"$RT_DIR/.pb\"")
            append(")")
        }

        val writeRuntimeBlock = buildString {
            appendLine("(")
            appendLine("umask 0077")
            appendLine(heredocWrite("HUMB_ENV_EOF", "\"$ENV_FILE\"", envContent))
            appendLine(heredocWrite("HUMB_FWD_EOF", "\"$RT_DIR/hu6g_forwarding_daemon.sh\"", forwardingScript))
            appendLine("chmod 0700 \"$RT_DIR/hu6g_forwarding_daemon.sh\"")
            append(")")
        }

        val preConfScript = """
            (
            set -e
            if [ "${'$'}(id -u)" != "0" ]; then
              echo "[!] Root (UID 0) is required for multi-band concurrent hotspot. | 多频并发热点需要 Root（UID 0）权限。"
              exit 1
            fi
            ${RegulatoryUnlockHelper.ENSURE_WIFI_ON_SNIPPET}
            WIFI_WAS_ON=0
            if cmd wifi status 2>/dev/null | grep -qi '^Wifi is enabled'; then WIFI_WAS_ON=1; fi

            cmd wifi stop-softap >/dev/null 2>&1 || true
            /data/local/tmp/wifi7core --lang $languageCode stop >/dev/null 2>&1 || true
            ${buildStopSnippet()}

            echo "[*] Preparing dual-band concurrency driver (SCC=0 · SBS=1)... | 正在配置双频并发驱动策略（SCC=0 · SBS=1）..."
            ${RegulatoryUnlockHelper.buildEnsureMultiBandDriverBody()}
            $sixGhzRegdomCheck

            rollback_mb() {
              R=${'$'}?
              trap - EXIT HUP INT TERM
              if [ "${'$'}R" -ne 0 ]; then
                ${buildStopSnippet()}
                if [ "${'$'}WIFI_WAS_ON" -eq 1 ] || [ -f /dev/.hu6g_bypass_sta_ap ]; then
                  ensure_wifi_on
                fi
              fi
              exit "${'$'}R"
            }
            trap rollback_mb EXIT HUP INT TERM

            PHY=${'$'}(iw dev wlan0 info 2>/dev/null | awk '/wiphy/{print "phy"${'$'}2; exit}')
            [ -z "${'$'}PHY" ] && PHY=${'$'}(ls -1 /sys/class/ieee80211 2>/dev/null | head -n 1)
            if [ -z "${'$'}PHY" ]; then
              echo "[!] No active Wi-Fi wiphy found to create dual-AP interfaces. | 未找到可用的无线射频设备（wiphy），无法创建双频热点接口。"
              exit 1
            fi

            echo "[*] Creating dual-band AP interfaces ($PRIMARY_IFACE + $COMPANION_IFACE)... | 正在创建双频并发热点接口（$PRIMARY_IFACE + $COMPANION_IFACE）..."
            mkdir -m 0700 -p "$RT_DIR" && chown 0:0 "$RT_DIR"
            mkdir -p "$CTRL_A" "$CTRL_B"
            chmod 0770 "$SESSION_DIR" "$CTRL_A" "$CTRL_B"
            chown wifi:wifi "$SESSION_DIR" "$CTRL_A" "$CTRL_B"
            # Leave interfaces DOWN so hostapd can install per-vdev MACs cleanly.
            iw phy "${'$'}PHY" interface add $PRIMARY_IFACE type __ap
            iw phy "${'$'}PHY" interface add $COMPANION_IFACE type __ap
            CONF_A="$CONF_A"
            CONF_B="$CONF_B"
        """.trimIndent()

        val staAlignSnippet = buildString {
            appendLine("STA_F=\$(iw dev wlan0 link 2>/dev/null | awk '/Connected to/{c=1} c&&/freq:/{print int(\$2); exit}')")
            if (companionBand == RadioConfig.Band.BAND_24G) {
                appendLine(
                    """
                    if [ -n "${'$'}STA_F" ] && [ "${'$'}STA_F" -ge 2412 ] && [ "${'$'}STA_F" -le 2472 ]; then
                      STA_CH24=${'$'}(( (STA_F - 2407) / 5 ))
                      sed -i "s/^channel=.*/channel=${'$'}STA_CH24/" "$CONF_B"
                      if [ "${'$'}STA_CH24" -gt 7 ]; then
                        sed -i 's/^ht_capab=\[HT40+\]/ht_capab=[HT40-]/' "$CONF_B"
                      else
                        sed -i 's/^ht_capab=\[HT40-\]/ht_capab=[HT40+]/' "$CONF_B"
                      fi
                    fi
                    """.trimIndent(),
                )
            } else if (companionBand == RadioConfig.Band.BAND_5G) {
                appendLine(
                    """
                    if [ -n "${'$'}STA_F" ] && [ "${'$'}STA_F" -ge 5180 ] && [ "${'$'}STA_F" -le 5805 ]; then
                      STA_CH5=${'$'}(( (STA_F - 5000) / 5 ))
                      if [ "${'$'}STA_CH5" -ge 36 ] && [ "${'$'}STA_CH5" -le 48 ]; then
                        sed -i "s/^channel=.*/channel=${'$'}STA_CH5/; s/_centr_freq_seg0_idx=.*/_centr_freq_seg0_idx=42/" "$CONF_B"
                      elif [ "${'$'}STA_CH5" -ge 149 ] && [ "${'$'}STA_CH5" -le 161 ]; then
                        sed -i "s/^channel=.*/channel=${'$'}STA_CH5/; s/_centr_freq_seg0_idx=.*/_centr_freq_seg0_idx=155/" "$CONF_B"
                      fi
                    fi
                    """.trimIndent(),
                )
            }
            if (draft.band == RadioConfig.Band.BAND_5G && draft.primaryChannel == RadioDraftPolicy.AUTO_CHANNEL && draft.bandwidthMhz <= 80) {
                appendLine(
                    """
                    if [ -n "${'$'}STA_F" ] && [ "${'$'}STA_F" -ge 5180 ] && [ "${'$'}STA_F" -le 5240 ]; then
                      STA_CH5P=${'$'}(( (STA_F - 5000) / 5 ))
                      sed -i "s/^channel=.*/channel=${'$'}STA_CH5P/; s/_centr_freq_seg0_idx=.*/_centr_freq_seg0_idx=42/" "$CONF_A"
                    fi
                    """.trimIndent(),
                )
            }
        }.trimEnd()

        val midHostapdScript = """
            $staAlignSnippet
            chown wifi:wifi "$CONF_A" "$CONF_B"
            chmod 0600 "$CONF_A" "$CONF_B"
            restorecon -R "$SESSION_DIR" 2>/dev/null || true

            echo "[*] Starting ${mode.displayLabel} dual-band hostapd (${draft.band.displayName} ch $primaryCh/${draft.bandwidthMhz}M + ${companionBand.displayName} ch $companionCh/${companionWidth}M)... | 正在启动 ${mode.displayLabel} 双频并发热点（${draft.band.displayName} 信道 $primaryCh/${draft.bandwidthMhz}M + ${companionBand.displayName} 信道 $companionCh/${companionWidth}M）..."
            HAPD_CLI=""
            for _hc in /vendor/bin/hostapd_cli /system/bin/hostapd_cli /vendor/bin/hw/hostapd_cli; do
              if [ -x "${'$'}_hc" ]; then HAPD_CLI="${'$'}_hc"; break; fi
            done
            if [ -z "${'$'}HAPD_CLI" ]; then
              echo "[!] Vendor ROM does not include hostapd_cli required for dual-band global control. | 当前系统固件缺少双频全局控制所需的 hostapd_cli 组件。"
              exit 1
            fi
            rm -f "$SESSION_DIR/global" "$RT_DIR/hostapd.log"
            setsid /vendor/bin/hw/hostapd -dd -g "$SESSION_DIR/global" > "$RT_DIR/hostapd.log" 2>&1 < /dev/null &

            G_OK=0
            HAPD_PID=""
            for _g in ${'$'}(seq 1 40); do
              HAPD_PID=${'$'}(pidof hostapd 2>/dev/null | awk '{print ${'$'}1}')
              if [ -S "$SESSION_DIR/global" ] && [ "${'$'}("${'$'}HAPD_CLI" -p "$SESSION_DIR" -i global ping 2>/dev/null)" = "PONG" ]; then
                G_OK=1; break
              fi
              sleep 0.2
            done
            if [ "${'$'}G_OK" -ne 1 ]; then
              echo "[!] hostapd global socket failed to start. | hostapd 全局控制接口启动失败。"
              exit 1
            fi

            recreate_ap_netdev() {
              _rif=${'$'}1
              "${'$'}HAPD_CLI" -p "$SESSION_DIR" -i global raw REMOVE "${'$'}_rif" >/dev/null 2>&1 || true
              ip link set "${'$'}_rif" down 2>/dev/null || true
              iw dev "${'$'}_rif" del 2>/dev/null || true
              sleep 0.2
              iw phy "${'$'}PHY" interface add "${'$'}_rif" type __ap
            }

            try_add_enable() {
              _if=${'$'}1; _conf=${'$'}2; _ctrl=${'$'}3; _ticks=${'$'}4; _label=${'$'}5
              _add=${'$'}("${'$'}HAPD_CLI" -p "$SESSION_DIR" -i global raw ADD "${'$'}_if" "config=${'$'}_conf" 2>&1 || true)
              if [ "${'$'}_add" != "OK" ]; then
                LAST_MB_ERR="ADD=${'$'}_add"
                return 1
              fi
              sleep 0.2
              _en=${'$'}("${'$'}HAPD_CLI" -p "${'$'}_ctrl" -i "${'$'}_if" enable 2>&1 || true)
              _dfs_noted=0
              for _t in ${'$'}(seq 1 "${'$'}_ticks"); do
                _st=${'$'}("${'$'}HAPD_CLI" -p "${'$'}_ctrl" -i "${'$'}_if" status 2>/dev/null | awk -F= '${'$'}1=="state"{print ${'$'}2; exit}')
                if [ "${'$'}_st" = "ENABLED" ]; then return 0; fi
                if [ "${'$'}_st" = "DFS" ] && [ "${'$'}_dfs_noted" -eq 0 ]; then
                  echo "[*] ${'$'}_label is running DFS radar check (~60s)... | ${'$'}_label 正在进行 DFS 雷达信道检测（约 60 秒）..."
                  _dfs_noted=1
                fi
                if [ "${'$'}_t" -ge 6 ] && { [ "${'$'}_st" = "DISABLED" ] || [ "${'$'}_st" = "UNINITIALIZED" ]; }; then
                  LAST_MB_ERR="state=${'$'}_st"
                  break
                fi
                sleep 0.35
              done
              iw dev "${'$'}_if" info 2>/dev/null | grep -q 'channel ' && return 0
              return 1
            }

            start_mb_link() {
              _if=${'$'}1; _conf=${'$'}2; _ctrl=${'$'}3; _ticks=${'$'}4; _label=${'$'}5; _allow_strip_mld=${'$'}6
              LAST_MB_ERR=""
              if try_add_enable "${'$'}_if" "${'$'}_conf" "${'$'}_ctrl" "${'$'}_ticks" "${'$'}_label"; then
                return 0
              fi
              if [ "${'$'}_allow_strip_mld" = "1" ] && grep -q '^mld_ap=0' "${'$'}_conf" 2>/dev/null; then
                recreate_ap_netdev "${'$'}_if"
                sed -i '/^mld_ap=/d' "${'$'}_conf"
                chown wifi:wifi "${'$'}_conf"
                chmod 0600 "${'$'}_conf"
                restorecon "${'$'}_conf" 2>/dev/null || true
                if try_add_enable "${'$'}_if" "${'$'}_conf" "${'$'}_ctrl" "${'$'}_ticks" "${'$'}_label"; then
                  return 0
                fi
              fi
              _lc=""
              if [ -n "${'$'}HAPD_PID" ]; then
                _lc=${'$'}(logcat -d --pid="${'$'}HAPD_PID" -v brief -t 200 2>/dev/null | grep -viE 'passphrase|password|ssid' | grep -iE 'could not|failed|invalid|denied|busy|rejected|unknown|unsupported|disabled' | tail -n 1 | tr -s ' ' || true)
              fi
              [ -n "${'$'}_lc" ] || _lc=${'$'}(dmesg 2>/dev/null | grep -viE 'passphrase|password|ssid' | grep -iE 'start_ap|start_bss|Invalid freq|Invalid channel|mlo|sap_' | tail -n 1 | tr -s ' ' || true)
              _reason=${'$'}{_lc:-${'$'}{LAST_MB_ERR:-not ENABLED}}
              echo "[!] Dual-band link ${'$'}_label (${'$'}_if) failed: ${'$'}_reason | 双频链路 ${'$'}_label（${'$'}_if）启动失败：${'$'}_reason"
              return 1
            }

            if ! start_mb_link "$PRIMARY_IFACE" "$CONF_A" "$CTRL_A" $primaryPollTicks "${draft.band.displayName}" "1"; then
              if cmd wifi status 2>/dev/null | grep -qi 'Wifi is connected'; then
                echo "[*] Retrying dual-band bring-up with STA briefly paused... | 正在短暂避让 STA 连接后重试双频并发启动..."
                wait_wifi_off
                ip link set wlan0 up 2>/dev/null || true
                ${if (draft.usesSixGhz) "cmd wifi force-country-code enabled US >/dev/null 2>&1 || true; iw reg set US >/dev/null 2>&1 || true; sleep 0.4" else "sleep 0.3"}
                WIFI_WAS_ON=1
                recreate_ap_netdev "$PRIMARY_IFACE"
                start_mb_link "$PRIMARY_IFACE" "$CONF_A" "$CTRL_A" $primaryPollTicks "${draft.band.displayName}" "1"
              else
                exit 1
              fi
            fi

            if ! start_mb_link "$COMPANION_IFACE" "$CONF_B" "$CTRL_B" 60 "${companionBand.displayName}" "0"; then
              if cmd wifi status 2>/dev/null | grep -qi 'Wifi is connected'; then
                echo "[*] Retrying companion link with STA briefly paused... | 正在短暂避让 STA 连接后重试副链路启动..."
                wait_wifi_off
                ip link set wlan0 up 2>/dev/null || true
                WIFI_WAS_ON=1
                recreate_ap_netdev "$COMPANION_IFACE"
                start_mb_link "$COMPANION_IFACE" "$CONF_B" "$CTRL_B" 60 "${companionBand.displayName}" "0"
              else
                exit 1
              fi
            fi

            F0=${'$'}(iw dev $PRIMARY_IFACE info 2>/dev/null | awk '/channel /{gsub(/[^0-9]/,"",${'$'}3); print ${'$'}3+0; exit}')
            F1=${'$'}(iw dev $COMPANION_IFACE info 2>/dev/null | awk '/channel /{gsub(/[^0-9]/,"",${'$'}3); print ${'$'}3+0; exit}')
            if ! (${bandFreqRangeGuard(draft.band, "F0")}); then
              echo "[!] Primary link ($PRIMARY_IFACE) settled on unexpected frequency ${'$'}{F0:-0} MHz instead of ${draft.band.displayName}. | 主链路（$PRIMARY_IFACE）实际频率为 ${'$'}{F0:-0} MHz，未进入 ${draft.band.displayName} 频段。"
              exit 1
            fi
            if ! (${bandFreqRangeGuard(companionBand, "F1")}); then
              echo "[!] Companion link ($COMPANION_IFACE) settled on unexpected frequency ${'$'}{F1:-0} MHz instead of ${companionBand.displayName}. | 副链路（$COMPANION_IFACE）实际频率为 ${'$'}{F1:-0} MHz，未进入 ${companionBand.displayName} 频段。"
              exit 1
            fi

            ip addr flush dev $PRIMARY_IFACE 2>/dev/null || true
            ip addr add 192.168.60.1/24 dev $PRIMARY_IFACE
            ip link set $PRIMARY_IFACE up
            ip addr flush dev $COMPANION_IFACE 2>/dev/null || true
            ip addr add 192.168.61.1/24 dev $COMPANION_IFACE
            ip link set $COMPANION_IFACE up
            echo 1 > /proc/sys/net/ipv4/ip_forward
            ip rule del to 192.168.60.0/23 2>/dev/null || true
            ip rule add to 192.168.60.0/23 lookup main pref 90 2>/dev/null || true
            ip rule del from 192.168.60.0/23 lookup main pref 98 2>/dev/null || true
            ip rule add from 192.168.60.0/23 lookup main pref 98 2>/dev/null || true
            for _lan in $PRIMARY_IFACE $COMPANION_IFACE; do
              iptables -I INPUT 1 -i "${'$'}_lan" -j ACCEPT 2>/dev/null || true
              iptables -I OUTPUT 1 -o "${'$'}_lan" -j ACCEPT 2>/dev/null || true
            done
            iptables -I FORWARD 1 -i $PRIMARY_IFACE -o $COMPANION_IFACE -j ACCEPT 2>/dev/null || true
            iptables -I FORWARD 1 -i $COMPANION_IFACE -o $PRIMARY_IFACE -j ACCEPT 2>/dev/null || true
        """.trimIndent()

        val postRuntimeScript = """
            pkill -f 'wifi7core dhcp-server' 2>/dev/null || true
            setsid /data/local/tmp/wifi7core dhcp-server --iface $PRIMARY_IFACE >"$RT_DIR/dhcp_$PRIMARY_IFACE.log" 2>&1 < /dev/null &
            setsid /data/local/tmp/wifi7core dhcp-server --iface $COMPANION_IFACE >"$RT_DIR/dhcp_$COMPANION_IFACE.log" 2>&1 < /dev/null &
            setsid sh "$RT_DIR/hu6g_forwarding_daemon.sh" >/dev/null 2>&1 < /dev/null &
            echo hu6g_hotspot > /sys/power/wake_lock 2>/dev/null || true

            trap - EXIT HUP INT TERM
            if [ "${'$'}WIFI_WAS_ON" -eq 1 ] || [ -f /dev/.hu6g_bypass_sta_ap ]; then
              ensure_wifi_on
              ${if (draft.usesSixGhz) "cmd wifi force-country-code enabled US >/dev/null 2>&1 || true; iw reg set US >/dev/null 2>&1 || true" else "true"}
            fi
            echo "[OK] ${mode.displayLabel} dual-band hotspot active ($PRIMARY_IFACE + $COMPANION_IFACE) | ${mode.displayLabel} 双频并发热点已启动就绪（$PRIMARY_IFACE + $COMPANION_IFACE）"
            )
        """.trimIndent()

        return listOf(preConfScript, writeConfBlock, midHostapdScript, writeRuntimeBlock, postRuntimeScript)
            .joinToString("\n")
    }

    /**
     * Wraps [coreStatusCommand] so active dual-band sessions emit live `iw dev` RF telemetry JSON (`[S6]`).
     * 中文：包装 `wifi7core status --json`，在双频并发会话活跃时以 `iw dev` 实测双链路参数回读状态（`[S6]`）。
     */
    fun buildStatusCommand(
        coreStatusCommand: String,
        allowWhenDisabledForTest: Boolean = false,
    ): String {
        if (!ENABLED && !allowWhenDisabledForTest) return coreStatusCommand
        return """
        if [ -d /sys/class/net/$PRIMARY_IFACE ] && [ -d /sys/class/net/$COMPANION_IFACE ] && [ -f "$ENV_FILE" ]; then
          IW0=${'$'}(iw dev $PRIMARY_IFACE info 2>/dev/null || true)
          IW1=${'$'}(iw dev $COMPANION_IFACE info 2>/dev/null || true)
          parse_iw() {
            printf '%s\n' "${'$'}1" | awk '
              /type AP/{ap=1}
              /channel /{
                if (!ch) {
                  ch=${'$'}2+0
                  f=${'$'}3; gsub(/[^0-9]/,"",f); freq=f+0
                  w=20
                  if (match(${'$'}0, /width: [0-9]+/)) {
                    ws=substr(${'$'}0, RSTART+7, RLENGTH-7); w=ws+0
                  }
                }
              }
              END { if (ap && ch>0 && freq>0) printf "%d|%d|%d", ch, freq, w }
            '
          }
          P0=${'$'}(parse_iw "${'$'}IW0")
          P1=${'$'}(parse_iw "${'$'}IW1")
          if [ -n "${'$'}P0" ] && [ -n "${'$'}P1" ]; then
            CH0=${'$'}{P0%%|*}; R0=${'$'}{R0#*|}
            FR0=${'$'}{R0%%|*}; WD0=${'$'}{R0#*|}
            CH1=${'$'}{P1%%|*}; R1=${'$'}{P1#*|}
            FR1=${'$'}{R1%%|*}; WD1=${'$'}{R1#*|}
            band_key() {
              if [ "${'$'}1" -ge 5935 ]; then printf "6g"
              elif [ "${'$'}1" -ge 4900 ]; then printf "5g"
              else printf "2.4g"; fi
            }
            B0=${'$'}(band_key "${'$'}FR0")
            B1=${'$'}(band_key "${'$'}FR1")
            MODE="2.4g+5g"; SEC="wpa3"; WIFI6="true"; WIFI7="true"; HIDDEN="false"; STD="8"; RATE_MBPS="3570"
            . "$ENV_FILE" 2>/dev/null || true
            SSID_ESC=${'$'}(awk '
              /^ssid2="/ {
                s = substr(${'$'}0, 8, length(${'$'}0) - 8)
                gsub(/\\/, "\\\\", s); gsub(/"/, "\\\"", s)
                print s; exit
              }
            ' "$CONF_A" 2>/dev/null)
            [ -n "${'$'}SSID_ESC" ] || SSID_ESC="Wi-Fi 7 Hotspot"
            STA_CONN="false"; STA_FREQ="0"
            STA_LINK=${'$'}(iw dev wlan0 link 2>/dev/null || true)
            if printf '%s\n' "${'$'}STA_LINK" | grep -q 'Connected to'; then
              STA_CONN="true"
              STA_FREQ=${'$'}(printf '%s\n' "${'$'}STA_LINK" | awk '/freq:/{print int(${'$'}2); exit}')
              [ -n "${'$'}STA_FREQ" ] || STA_FREQ="0"
            fi
            printf '{"is_running":true,"multi_band_mode":"%s","ssid":"%s","is_hidden":%s,"band":"%s","channel":%d,"frequency":%d,"bandwidth_mhz":%d,"secondary_band":"%s","secondary_channel":%d,"secondary_frequency":%d,"secondary_bandwidth_mhz":%d,"security":"%s","reported_standard":%d,"wifi6_requested":%s,"wifi7_requested":%s,"hostapd_11be_enabled":%s,"phy_rate_mbps":%d,"phy_rate_is_estimate":true,"sta_connected":%s,"sta_frequency":%d}\n' \
              "${'$'}MODE" "${'$'}SSID_ESC" "${'$'}HIDDEN" "${'$'}B0" "${'$'}CH0" "${'$'}FR0" "${'$'}WD0" \
              "${'$'}B1" "${'$'}CH1" "${'$'}FR1" "${'$'}WD1" "${'$'}SEC" "${'$'}STD" "${'$'}WIFI6" "${'$'}WIFI7" "${'$'}WIFI7" \
              "${'$'}RATE_MBPS" "${'$'}STA_CONN" "${'$'}STA_FREQ"
            exit 0
          fi
        fi
        $coreStatusCommand
        """.trimIndent()
    }
}
