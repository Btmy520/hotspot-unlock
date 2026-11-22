package com.btmy.wifi7hotspot.ui.screens.profiles

import android.content.Context
import com.btmy.wifi7hotspot.RadioConfig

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
    private const val KEY_RESTART_ON_SAVE = "restart_hotspot_on_save"

    fun load(context: Context): RadioDraftState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_BAND)) return RadioDraftState()
        val genKey = prefs.getString(KEY_GENERATION, null)
        val generation = WifiGeneration.entries.firstOrNull { it.key == genKey }
            ?: WifiGeneration.WIFI_7
        val bandKey = prefs.getString(KEY_BAND, null)
        val requestedBand = RadioConfig.Band.entries.firstOrNull { it.key == bandKey }
            ?: RadioConfig.Band.BAND_5G
        val band = if (requestedBand in RadioDraftPolicy.allowedBands(generation)) {
            requestedBand
        } else {
            RadioConfig.Band.BAND_5G
        }
        val storedChannel = prefs.getInt(KEY_CHANNEL, RadioDraftPolicy.AUTO_CHANNEL)
        val channel = storedChannel.takeIf { it in RadioDraftPolicy.primaryChannels(band) }
            ?: RadioDraftPolicy.AUTO_CHANNEL
        val allowedWidths = RadioDraftPolicy.allowedBandwidths(generation, band, channel)
        val storedWidth = prefs.getInt(KEY_WIDTH, allowedWidths.last())
        val width = allowedWidths.lastOrNull { it <= storedWidth } ?: allowedWidths.first()
        val storedSec = RadioConfig.Security.fromKey(prefs.getString(KEY_SECURITY, null))
        val security = if (storedSec != null && storedSec.allowedOn(band)) {
            storedSec
        } else {
            RadioConfig.Security.WPA3_SAE
        }
        val broadcast = prefs.getBoolean(KEY_SSID_BROADCAST, true)
        return RadioDraftState(
            wifiGeneration = generation,
            band = band,
            primaryChannel = channel,
            bandwidthMhz = width,
            security = security,
            ssidBroadcast = broadcast,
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
}
