package com.btmy.wifi7hotspot.ui.screens.profiles

import android.content.Context
import com.btmy.wifi7hotspot.PrivilegeState
import com.btmy.wifi7hotspot.RadioConfig
import com.btmy.wifi7hotspot.ui.theme.UiDockStyle
import com.btmy.wifi7hotspot.ui.theme.UiLayoutMode
import com.btmy.wifi7hotspot.ui.theme.UiThemeMode

/**
 * Persists user radio configuration drafts and UI/runtime preferences in private `SharedPreferences`.
 * Always normalizes restored drafts through [RadioDraftPolicy] so invalid combinations never load.
 * 中文：通过私有 `SharedPreferences` 持久化用户射频配置草稿及界面/高级开关偏好，加载时经 [RadioDraftPolicy] 归一化防非法组合。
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
    private const val KEY_UI_THEME_MODE = "ui_theme_mode"
    private const val KEY_AUTO_UNLOCK_6G_REGDOM = "auto_unlock_6g_regdom"
    private const val KEY_BYPASS_STA_AP_CONCURRENCY = "bypass_sta_ap_concurrency"

    /**
     * Loads the saved [RadioDraftState], normalizing every field against [RadioDraftPolicy].
     * 中文：读取本地保存的射频草稿并通过 [RadioDraftPolicy] 校验归一化，无记录时返回默认草稿。
     */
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

    /** Persists all radio fields of [draft] asynchronously. 中文：异步持久化保存射频草稿 [draft] 的全部核心字段。 */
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

    /** Loads whether saving config changes should restart the hotspot (defaults to `true`). 中文：读取保存配置后是否自动重启热点偏好。 */
    fun loadRestartOnSave(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RESTART_ON_SAVE, true)

    /** Saves whether config changes should restart the hotspot. 中文：保存修改配置后是否自动重启热点的偏好设置。 */
    fun saveRestartOnSave(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RESTART_ON_SAVE, enabled)
            .apply()
    }

    /**
     * Loads the user's preferred privilege backend, or `null` if never explicitly chosen.
     * 中文：读取用户首选的特权通道（未设置时返回 `null`）。
     */
    fun loadPreferredPrivilegeBackend(context: Context): PrivilegeState.Backend? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PRIVILEGE_BACKEND, null)
            ?: return null
        return PrivilegeState.Backend.entries.firstOrNull { it.name == raw }
    }

    /** Persists the user's preferred privilege backend ([PrivilegeState.Backend]). 中文：持久化用户选择的特权通道后端。 */
    fun savePreferredPrivilegeBackend(context: Context, backend: PrivilegeState.Backend) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRIVILEGE_BACKEND, backend.name)
            .apply()
    }

    /** Loads the saved responsive [UiLayoutMode] preset. 中文：读取已保存的界面布局模式偏好。 */
    fun loadUiLayoutMode(context: Context): UiLayoutMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_UI_LAYOUT_MODE, null)
        return UiLayoutMode.fromKey(raw)
    }

    /** Persists the selected [UiLayoutMode] preset. 中文：持久化用户选择的界面布局模式。 */
    fun saveUiLayoutMode(context: Context, mode: UiLayoutMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UI_LAYOUT_MODE, mode.key)
            .apply()
    }

    /** Loads the saved navigation [UiDockStyle]. 中文：读取已保存的导航栏样式偏好。 */
    fun loadUiDockStyle(context: Context): UiDockStyle {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_UI_DOCK_STYLE, null)
        return UiDockStyle.fromKey(raw)
    }

    /** Persists the selected navigation [UiDockStyle]. 中文：持久化用户选择的导航栏样式。 */
    fun saveUiDockStyle(context: Context, style: UiDockStyle) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UI_DOCK_STYLE, style.key)
            .apply()
    }

    /** Loads the saved [UiThemeMode] (System / Light / Dark / OLED). 中文：读取已保存的色彩主题模式（跟随系统/浅色/深色/OLED 纯黑）。 */
    fun loadUiThemeMode(context: Context): UiThemeMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_UI_THEME_MODE, null)
        return UiThemeMode.fromKey(raw)
    }

    /** Persists the selected [UiThemeMode]. 中文：持久化用户选择的色彩主题模式。 */
    fun saveUiThemeMode(context: Context, mode: UiThemeMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UI_THEME_MODE, mode.key)
            .apply()
    }

    /** Loads whether 6 GHz client regulatory unlock should run automatically on launch. 中文：读取启动时是否自动解锁 6 GHz 客户端监管域。 */
    fun loadAutoUnlock6gRegdom(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_UNLOCK_6G_REGDOM, false)

    /** Persists the auto-unlock 6 GHz regulatory domain on launch preference. 中文：保存启动时自动解锁 6 GHz 监管域开关状态。 */
    fun saveAutoUnlock6gRegdom(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_UNLOCK_6G_REGDOM, enabled)
            .apply()
    }

    /** Loads whether Root STA+AP concurrency Force-SCC bypass is enabled. 中文：读取是否启用 Root STA+AP 并发 Force-SCC 绕过开关。 */
    fun loadBypassStaApConcurrency(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BYPASS_STA_AP_CONCURRENCY, false)

    /** Persists the Root STA+AP concurrency Force-SCC bypass toggle. 中文：保存 Root STA+AP 并发 Force-SCC 绕过开关状态。 */
    fun saveBypassStaApConcurrency(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BYPASS_STA_AP_CONCURRENCY, enabled)
            .apply()
    }
}
