package com.btmy.wifi7hotspot.ui.screens.profiles

import android.content.Context
import com.btmy.wifi7hotspot.PrivilegeState
import com.btmy.wifi7hotspot.RadioConfig
import com.btmy.wifi7hotspot.ui.theme.UiDockStyle
import com.btmy.wifi7hotspot.ui.theme.UiLayoutMode

/** Persists the user's saved radio configuration draft locally via private SharedPreferences.
 * Always normalizes restored values through RadioDraftPolicy so invalid combinations never load.
 */
object RadioDraftStore {
    private const val PREFS_NAME = "radio_draft_config"
    private const val KEY_GENERATION = "wifi_generation"
    private const val KEY_BAND = "band"
    private const val KEY_CHANNEL = "primary_channel"
    private const val KEY_WIDTH = "bandwidth_mhz"
    private const val KEY_SECURITY = "security"
    private const val KEY_SSID_BROADCAST = "ssid_broadcast"
    private const val KEY_MULTI_BAND_MODE = "multi_band_mode"
    private const val KEY_RESTART_ON_SAVE = "restart_hotspot_on_save"
    private const val KEY_PRIVILEGE_BACKEND = "preferred_privilege_backend"
    private const val KEY_UI_LAYOUT_MODE = "ui_layout_mode"
    private const val KEY_UI_DOCK_STYLE = "ui_dock_style"
    private const val KEY_AUTO_UNLOCK_6G_REGDOM = "auto_unlock_6g_regdom"
    private const val KEY_BYPASS_STA_AP_CONCURRENCY = "bypass_sta_ap_concurrency"

    fun load(context: Context): RadioDraftState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_BAND)) return RadioDraftState()
        val genKey = prefs.getString(KEY_GENERATION, null)
        val generation = WifiGeneration.entries.firstOrNull { it.key == genKey }
            ?: WifiGeneration.WIFI_7
        val rawMode = MultiBandMode.fromKey(prefs.getString(KEY_MULTI_BAND_MODE, null))
        val mode = if (rawMode in RadioDraftPolicy.allowedMultiBandModes(generation, canUse6Ghz = true)) {
            rawMode
        } else {
            MultiBandMode.SINGLE
        }
        val bandKey = prefs.getString(KEY_BAND, null)
        val requestedBand = mode.primaryBand
            ?: RadioConfig.Band.entries.firstOrNull { it.key == bandKey }
            ?: RadioConfig.Band.BAND_5G
        val band = if (requestedBand in RadioDraftPolicy.allowedBands(generation)) {
            requestedBand
        } else {
            RadioConfig.Band.BAND_5G
        }
        val storedChannel = prefs.getInt(KEY_CHANNEL, RadioDraftPolicy.AUTO_CHANNEL)
        val channel = storedChannel.takeIf { it in RadioDraftPolicy.primaryChannels(band) }
            ?: RadioDraftPolicy.AUTO_CHANNEL
        val allowedWidths = RadioDraftPolicy.allowedBandwidths(generation, band, channel, mode)
        val storedWidth = prefs.getInt(KEY_WIDTH, allowedWidths.last())
        val width = allowedWidths.lastOrNull { it <= storedWidth } ?: allowedWidths.first()
        val storedSec = RadioConfig.Security.fromKey(prefs.getString(KEY_SECURITY, null))
        val security = RadioDraftPolicy.coerceSecurity(generation, band, storedSec)
        val broadcast = prefs.getBoolean(KEY_SSID_BROADCAST, true)
        return RadioDraftState(
            wifiGeneration = generation,
            band = band,
            primaryChannel = channel,
            bandwidthMhz = width,
            security = security,
            ssidBroadcast = broadcast,
            multiBandMode = mode,
        )
    }

    fun save(context: Context, draft: RadioDraftState) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GENERATION, draft.wifiGeneration.key)
            .putString(KEY_BAND, draft.band.key)
            .putInt(KEY_CHANNEL, draft.primaryChannel)
            .putInt(KEY_WIDTH, draft.bandwidthMhz)
            .putString(KEY_SECURITY, draft.security.key)
            .putBoolean(KEY_SSID_BROADCAST, draft.ssidBroadcast)
            .putString(KEY_MULTI_BAND_MODE, draft.multiBandMode.key)
            .apply()
    }

    fun loadRestartOnSave(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RESTART_ON_SAVE, true)

    fun saveRestartOnSave(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RESTART_ON_SAVE, enabled)
            .apply()
    }

    fun loadPreferredPrivilegeBackend(context: Context): PrivilegeState.Backend? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PRIVILEGE_BACKEND, null)
            ?: return null
        return PrivilegeState.Backend.entries.firstOrNull { it.name == raw }
    }

    fun savePreferredPrivilegeBackend(context: Context, backend: PrivilegeState.Backend) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRIVILEGE_BACKEND, backend.name)
            .apply()
    }

    fun loadUiLayoutMode(context: Context): UiLayoutMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_UI_LAYOUT_MODE, null)
        return UiLayoutMode.fromKey(raw)
    }

    fun saveUiLayoutMode(context: Context, mode: UiLayoutMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UI_LAYOUT_MODE, mode.key)
            .apply()
    }

    fun loadUiDockStyle(context: Context): UiDockStyle {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_UI_DOCK_STYLE, null)
        return UiDockStyle.fromKey(raw)
    }

    fun saveUiDockStyle(context: Context, style: UiDockStyle) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UI_DOCK_STYLE, style.key)
            .apply()
    }

    fun loadAutoUnlock6gRegdom(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_UNLOCK_6G_REGDOM, false)

    fun saveAutoUnlock6gRegdom(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_UNLOCK_6G_REGDOM, enabled)
            .apply()
    }

    fun loadBypassStaApConcurrency(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BYPASS_STA_AP_CONCURRENCY, false)

    fun saveBypassStaApConcurrency(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BYPASS_STA_AP_CONCURRENCY, enabled)
            .apply()
    }
}
