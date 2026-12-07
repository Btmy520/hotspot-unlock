package com.btmy.wifi7hotspot

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.btmy.wifi7hotspot.ui.navigation.HotspotLiveBindings
import com.btmy.wifi7hotspot.ui.screens.home.HomeSample
import com.btmy.wifi7hotspot.ui.screens.home.SignalState
import com.btmy.wifi7hotspot.ui.screens.home.privilegeAvailabilityLabelRes
import com.btmy.wifi7hotspot.ui.screens.profiles.MultiBandMode
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftPolicy
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftState
import com.btmy.wifi7hotspot.ui.screens.profiles.RadioDraftStore
import rikka.shizuku.Shizuku
import kotlin.math.max

private data class ControlSnapshot(
    val busy: Boolean = false,
    val kind: ControlOperationState.Kind? = null,
    val phase: ControlOperationState.Phase = ControlOperationState.Phase.FINISHED,
    val outcome: ControlOperationState.Outcome = ControlOperationState.Outcome.NONE,
    val failure: ControlOperationState.Failure = ControlOperationState.Failure.NONE,
    val exitCode: Int = 0,
    val stopReadback: ControlOperationState.StopReadback = ControlOperationState.StopReadback.NONE,
)

/**
 * Lifecycle-aware controller bridging Jetpack Compose UI to `ShellUtils`, `ControlOperationState`,
 * `HotspotCardState`, and `wifi7core` while upholding every safety, privilege, and observability invariant.
 * 中文：生命周期感知的后台控制器，统一收口特权通道、异步轮询、互斥控制状态机与 `wifi7core` 遥测回读，
 * 并在退后台时立即停止轮询与失效瞬态快照。
 */
internal class HotspotBackendController(private val activity: Activity) {

    var privilegeState by mutableStateOf(ShellUtils.getPrivilegeState())
        private set
    var runtimeStatus by mutableStateOf<RuntimeHotspotStatus?>(null)
        private set
    var statusQueryFailed by mutableStateOf(false)
        private set
    var deviceChannels by mutableStateOf<List<Int>?>(null)
        private set
    var channelHint by mutableStateOf<String?>(null)
        private set
    var privilegedRfChip by mutableStateOf<String?>(null)
        private set
    var showSixGhzRootDialog by mutableStateOf(false)
        private set
    var regulatoryState by mutableStateOf<RegulatoryDomainState?>(null)
        private set
    var autoUnlockRegdomOnLaunch by mutableStateOf(RadioDraftStore.loadAutoUnlock6gRegdom(activity))
        private set
    var bypassStaApConcurrency by mutableStateOf(RadioDraftStore.loadBypassStaApConcurrency(activity))
        private set
    var concurrencyBypassBusy by mutableStateOf(false)
        private set
    var snackbarMessage by mutableStateOf<String?>(null)
        private set
    var snackbarVersion by mutableIntStateOf(0)
        private set
    var terminalLogs by mutableStateOf<List<TerminalLogEntry>>(emptyList())
        private set
    var terminalCommandRunning by mutableStateOf(false)
        private set

    private val terminalLogBuffer = TerminalLogBuffer()
    private var lastLoggedPrivilegeSignature: String? = null
    private var lastLoggedStatusSignature: String? = null
    private var lastLoggedStatusError: String? = null

    private var selectedPeer by mutableStateOf<HotspotCardState.Peer?>(null)
    private var operationInProgress by mutableStateOf(false)
    private var cancellingStartup by mutableStateOf(false)
    private var restartingActiveHotspot by mutableStateOf(false)
    private var liveCommandDetail by mutableStateOf<String?>(null)
    private var lastFailureDetail by mutableStateOf<String?>(null)
    private var inFlightApplyDraft: RadioDraftState? = null
    private var lastFailedApplyDraft by mutableStateOf<RadioDraftState?>(null)
    private var controlSnapshot by mutableStateOf(readControlSnapshot())
    private var controlClockMs by mutableLongStateOf(SystemClock.elapsedRealtime())
    private var currentDraft by mutableStateOf(RadioDraftStore.load(activity))

    private val clientCards = HotspotCardState()
    private val pollHandler = Handler(Looper.getMainLooper())

    private var isForeground = false
    private var isDeployed = false
    private var deployedForBackend: PrivilegeState.Backend? = null
    private var assetCheckInProgress = false
    private var isWatchdogStarted = false
    private var statusQueryInProgress = false
    private var statusQueryGeneration = 0L
    private var channelQueryGeneration = 0L
    private var channelProfileKey: String? = null
    private var pendingChannelProfileKey: String? = null
    private val channelCache = HashMap<String, List<Int>>()
    private var lastDraftBand = currentDraft.band
    private var lastDraftWidth = currentDraft.bandwidthMhz
    private var clientQueryInProgress = false
    private var clientQueryGeneration = 0L
    private var lastClientRequestMs = 0L
    private var displayedPrivilege: PrivilegeState? = null
    private var rfProbeIdentity: PrivilegeState? = null
    private var rfProbeInProgress = false
    private var regdomProbeIdentity: PrivilegeState? = null
    private var regdomOpInProgress = false
    private var autoRegdomAppliedInSession = false
    private var initialBackendRestored = false
    private var autoDeployAttemptedForIdentity: PrivilegeState? = null

    private val controlUiRunnable = object : Runnable {
        override fun run() {
            if (!shouldTickControlClock()) return
            controlClockMs = SystemClock.elapsedRealtime()
            if (!isBusy() && CONTROL.stopReadback() == ControlOperationState.StopReadback.PENDING) {
                queryStatus()
            }
            if (shouldTickControlClock()) {
                pollHandler.postDelayed(this, CONTROL_TICK_INTERVAL_MS)
            }
        }
    }

    private val statusPollRunnable = object : Runnable {
        override fun run() {
            if (!isForeground || activity.isDestroyed) return
            queryStatus()
            pollHandler.postDelayed(this, STATUS_POLL_INTERVAL_MS)
        }
    }

    private val clientPollRunnable = object : Runnable {
        override fun run() {
            if (!shouldPollClients()) return
            if (clientCards.expire(SystemClock.elapsedRealtime())) {
                syncClientState()
            }
            queryClients()
            if (shouldPollClients()) {
                pollHandler.postDelayed(this, CLIENT_EXPIRE_INTERVAL_MS)
            }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        val currentBinder = Shizuku.getBinder()
        // Sticky delivery on Activity recreation is not a transport restart.
        if (currentBinder !== observedShizukuBinder) {
            observedShizukuBinder = currentBinder
            ShellUtils.invalidateShizukuSession()
        }
        refreshPrivilege()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        observedShizukuBinder = null
        ShellUtils.invalidateShizukuSession()
        refreshPrivilege()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode != SHIZUKU_REQ_CODE || activity.isDestroyed) return@OnRequestPermissionResultListener
        if (ShellUtils.getPrivilegeState().backend != PrivilegeState.Backend.SHIZUKU) {
            return@OnRequestPermissionResultListener
        }
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            ShellUtils.selectBackend(PrivilegeState.Backend.SHIZUKU, ::onPrivilegeChanged)
        } else {
            ShellUtils.recordShizukuDenial()
            applyPrivilegeState(ShellUtils.getPrivilegeState())
        }
    }

    /**
     * Registers Shizuku binder/permission listeners and restores the preferred privilege channel.
     * 中文：注册 Shizuku 监听并恢复首选特权通道。
     */
    fun onCreate() {
        if (terminalLogs.isEmpty()) {
            appendTerminalLog(activity.getString(R.string.console_ready).trim(), TerminalLogLevel.SUCCESS)
        }
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        restoreOrRefreshPrivilege(isStartup = true)
    }

    /**
     * Marks the Activity foreground, refreshes privilege state, and resumes status/client polling.
     * 中文：进入前台时刷新特权状态并恢复状态与客户端轮询。
     */
    fun onResume() {
        isForeground = true
        syncControlTicker()
        restoreOrRefreshPrivilege(isStartup = false)
        pollHandler.removeCallbacks(statusPollRunnable)
        pollHandler.post(statusPollRunnable)
        syncClientPolling()
    }

    /**
     * Halts all pollers on backgrounding and invalidates transient runtime/client snapshots.
     * 中文：退后台时立即停止所有轮询并失效瞬态运行与客户端快照。
     */
    fun onPause() {
        isForeground = false
        CONTROL.backgrounded()
        syncControlSnapshot()
        pollHandler.removeCallbacks(controlUiRunnable)
        pollHandler.removeCallbacks(statusPollRunnable)
        pollHandler.removeCallbacks(clientPollRunnable)
        invalidateRuntimeSnapshot()
        clearClientTelemetry(HotspotCardState.Status.EXPIRED)
    }

    /**
     * Releases callbacks, invalidates in-flight generations, and unregisters Shizuku listeners.
     * 中文：销毁时清理定时器、失效在途查询并注销 Shizuku 监听。
     */
    fun onDestroy() {
        pollHandler.removeCallbacks(controlUiRunnable)
        pollHandler.removeCallbacks(statusPollRunnable)
        pollHandler.removeCallbacks(clientPollRunnable)
        statusQueryGeneration++
        channelQueryGeneration++
        clearClientTelemetry(HotspotCardState.Status.EXPIRED)
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        }
    }

    /**
     * Returns whether a hotspot apply, stop, or startup cancellation operation is in flight.
     * 中文：判断当前是否有热点启动、停止或取消操作正在执行。
     */
    fun isBusy(): Boolean = operationInProgress || cancellingStartup || CONTROL.isBusy()

    /**
     * Persists and switches the active privilege backend (Root or Shizuku), prompting permission if needed.
     * 中文：持久化并切换特权通道后端（Root 或 Shizuku），切换至 Shizuku 时按需发起授权请求。
     */
    fun selectPrivilegeBackend(backend: PrivilegeState.Backend) {
        if (isBusy()) return
        RadioDraftStore.savePreferredPrivilegeBackend(activity, backend)
        initialBackendRestored = true
        ShellUtils.selectBackend(backend, ::onPrivilegeChanged)
        if (backend == PrivilegeState.Backend.SHIZUKU) {
            requestShizukuAccess()
        }
    }

    /**
     * Toggles automatic 6 GHz client regulatory unlock on launch and triggers it immediately if Root is ready.
     * 中文：切换启动时自动解锁 6 GHz 客户端监管域偏好；开启且 Root 就绪时立即静默执行一次。
     */
    fun setAutoUnlockRegdom(enabled: Boolean) {
        autoUnlockRegdomOnLaunch = enabled
        RadioDraftStore.saveAutoUnlock6gRegdom(activity, enabled)
        if (enabled && ShellUtils.getPrivilegeState().canUse6Ghz() && regulatoryState?.isSixGhzUnlocked != true) {
            autoRegdomAppliedInSession = true
            unlockClientSixGhzRegdom(silent = true)
        }
    }

    /**
     * Applies or reverts Root-only in-memory Qualcomm STA+AP Force-SCC concurrency bypass and refreshes readback.
     * 中文：通过 Root 在内存中启用或恢复高通 STA+AP 并发 Force-SCC 绕过策略，并刷新信道与运行态回读。
     */
    fun updateBypassStaApConcurrency(enabled: Boolean) {
        val current = ShellUtils.getPrivilegeState()
        applyPrivilegeState(current)
        if (!current.canUse6Ghz()) {
            showSixGhzRootDialog = true
            return
        }
        if (concurrencyBypassBusy || regdomOpInProgress || isBusy()) return
        bypassStaApConcurrency = enabled
        RadioDraftStore.saveBypassStaApConcurrency(activity, enabled)
        concurrencyBypassBusy = true
        appendTerminalLog(
            TerminalLogBuffer.formatCommandLine(
                command = "",
                displayLabel = "[root] sta+ap concurrency bypass=${if (enabled) "on" else "off"}",
            ),
            TerminalLogLevel.COMMAND,
        )
        val output = StringBuilder()
        ShellUtils.runCommand(
            RegulatoryUnlockHelper.buildSetConcurrencyBypassCommand(enabled),
            ShellUtils.HOTSPOT_APPLY_TIMEOUT_MS,
            object : ShellUtils.OutputCallback {
                override fun onLine(line: String) {
                    if (output.length < 8192) output.append(line).append('\n')
                    if (!activity.isDestroyed) appendTerminalLog(line)
                }

                override fun onFinished(exitCode: Int) {
                    concurrencyBypassBusy = false
                    if (activity.isDestroyed) return
                    appendTerminalLog(
                        activity.getString(
                            if (exitCode == 0) R.string.log_cmd_finished else R.string.log_cmd_exit_failed,
                            exitCode,
                        ),
                        if (exitCode == 0) TerminalLogLevel.SUCCESS else TerminalLogLevel.ERROR,
                    )
                    val parsed = RegulatoryUnlockHelper.parseOutput(output.toString())
                    if (exitCode == 0 && parsed != null) {
                        regulatoryState = parsed
                        channelCache.clear()
                        channelProfileKey = null
                        queryChannelOptions(lastDraftBand, lastDraftWidth)
                        queryStatus()
                        postFeedback(
                            activity.getString(
                                if (enabled) R.string.ui_concurrency_bypass_snack_enabled
                                else R.string.ui_concurrency_bypass_snack_restored,
                            ),
                        )
                    } else {
                        postFeedback(activity.getString(R.string.ui_concurrency_bypass_snack_failed))
                    }
                }

                override fun onError(error: Throwable) {
                    concurrencyBypassBusy = false
                    if (activity.isDestroyed) return
                    val msg = LanguageSettings.errorMessage(activity, error)
                    appendTerminalLog(activity.getString(R.string.log_cmd_failed, msg), TerminalLogLevel.ERROR)
                    postFeedback(msg)
                }
            },
        )
    }

    private fun wrapApplyWithConcurrencyBypass(
        command: String,
        draft: RadioDraftState,
        privilege: PrivilegeState,
    ): String {
        if (!bypassStaApConcurrency || !privilege.canUse6Ghz()) return command
        if (draft.multiBandMode.isDualBand) {
            return "touch /dev/.hu6g_bypass_sta_ap 2>/dev/null || true; $command"
        }
        return RegulatoryUnlockHelper.buildConcurrencyBypassApplyPipeline(
            applyCommand = command,
            isSixGhz = draft.usesSixGhz,
        )
    }

    /**
     * Executes Root in-memory 6 GHz Band 4 regulatory unlock and updates [regulatoryState] and channel caches.
     * 中文：执行 Root 内存级 6 GHz Band 4 监管域解锁，并同步更新状态快照与设备可用信道缓存。
     */
    fun unlockClientSixGhzRegdom(silent: Boolean = false) {
        val current = ShellUtils.getPrivilegeState()
        applyPrivilegeState(current)
        if (!current.canUse6Ghz()) {
            if (!silent) showSixGhzRootDialog = true
            return
        }
        if (regdomOpInProgress || isBusy()) return
        regdomOpInProgress = true
        regulatoryState = (regulatoryState ?: RegulatoryDomainState(null, 0, false)).copy(busy = true)
        appendTerminalLog(
            TerminalLogBuffer.formatCommandLine(
                command = "",
                displayLabel = "[root] 6 GHz regdom unlock (US)",
            ),
            TerminalLogLevel.COMMAND,
        )
        val output = StringBuilder()
        ShellUtils.runCommand(
            RegulatoryUnlockHelper.buildUnlockClientCommand(),
            ShellUtils.HOTSPOT_APPLY_TIMEOUT_MS,
            object : ShellUtils.OutputCallback {
                override fun onLine(line: String) {
                    if (output.length < 8192) output.append(line).append('\n')
                    if (!activity.isDestroyed) appendTerminalLog(line)
                }

                override fun onFinished(exitCode: Int) {
                    regdomOpInProgress = false
                    if (activity.isDestroyed) return
                    appendTerminalLog(
                        activity.getString(
                            if (exitCode == 0) R.string.log_cmd_finished else R.string.log_cmd_exit_failed,
                            exitCode,
                        ),
                        if (exitCode == 0) TerminalLogLevel.SUCCESS else TerminalLogLevel.ERROR,
                    )
                    val parsed = RegulatoryUnlockHelper.parseOutput(output.toString())
                    if (exitCode == 0 && parsed != null) {
                        regulatoryState = parsed
                        channelCache.clear()
                        channelProfileKey = null
                        queryChannelOptions(lastDraftBand, lastDraftWidth)
                        if (!silent) {
                            val cc = parsed.countryCode ?: "US"
                            val msg = if (parsed.isSixGhzUnlocked) {
                                activity.getString(R.string.ui_regdom_snack_unlocked, cc, parsed.sixGhzReadyChannels)
                            } else {
                                activity.getString(R.string.ui_regdom_snack_still_locked, cc)
                            }
                            postFeedback(msg)
                        }
                    } else {
                        regulatoryState = regulatoryState?.copy(busy = false)
                        if (!silent) {
                            postFeedback(activity.getString(R.string.ui_regdom_snack_failed))
                        }
                    }
                }

                override fun onError(error: Throwable) {
                    regdomOpInProgress = false
                    if (activity.isDestroyed) return
                    regulatoryState = regulatoryState?.copy(busy = false)
                    val msg = LanguageSettings.errorMessage(activity, error)
                    appendTerminalLog(activity.getString(R.string.log_cmd_failed, msg), TerminalLogLevel.ERROR)
                    if (!silent) {
                        postFeedback(msg)
                    }
                }
            },
        )
    }

    /**
     * Restores Android framework's automatic Wi-Fi regulatory country code via Root and refreshes readback.
     * 中文：通过 Root 恢复 Android 系统自动 Wi-Fi 监管国家码，并刷新监管域与信道缓存。
     */
    fun restoreDefaultRegdom() {
        val current = ShellUtils.getPrivilegeState()
        applyPrivilegeState(current)
        if (!current.canUse6Ghz()) {
            showSixGhzRootDialog = true
            return
        }
        if (regdomOpInProgress || isBusy()) return
        regdomOpInProgress = true
        regulatoryState = (regulatoryState ?: RegulatoryDomainState(null, 0, false)).copy(busy = true)
        appendTerminalLog(
            TerminalLogBuffer.formatCommandLine(
                command = "",
                displayLabel = "[root] restore default Wi-Fi regdom",
            ),
            TerminalLogLevel.COMMAND,
        )
        val output = StringBuilder()
        ShellUtils.runCommand(
            RegulatoryUnlockHelper.buildRestoreDefaultCommand(),
            object : ShellUtils.OutputCallback {
                override fun onLine(line: String) {
                    if (output.length < 4096) output.append(line).append('\n')
                    if (!activity.isDestroyed) appendTerminalLog(line)
                }

                override fun onFinished(exitCode: Int) {
                    regdomOpInProgress = false
                    if (activity.isDestroyed) return
                    appendTerminalLog(
                        activity.getString(
                            if (exitCode == 0) R.string.log_cmd_finished else R.string.log_cmd_exit_failed,
                            exitCode,
                        ),
                        if (exitCode == 0) TerminalLogLevel.SUCCESS else TerminalLogLevel.ERROR,
                    )
                    val parsed = RegulatoryUnlockHelper.parseOutput(output.toString())
                    if (exitCode == 0 && parsed != null) {
                        regulatoryState = parsed
                        channelCache.clear()
                        channelProfileKey = null
                        queryChannelOptions(lastDraftBand, lastDraftWidth)
                        postFeedback(
                            activity.getString(
                                R.string.ui_regdom_snack_restored,
                                parsed.countryCode ?: "--",
                            ),
                        )
                    } else {
                        regulatoryState = regulatoryState?.copy(busy = false)
                        postFeedback(activity.getString(R.string.ui_regdom_snack_failed))
                    }
                }

                override fun onError(error: Throwable) {
                    regdomOpInProgress = false
                    if (activity.isDestroyed) return
                    regulatoryState = regulatoryState?.copy(busy = false)
                    val msg = LanguageSettings.errorMessage(activity, error)
                    appendTerminalLog(activity.getString(R.string.log_cmd_failed, msg), TerminalLogLevel.ERROR)
                    postFeedback(msg)
                }
            },
        )
    }

    /**
     * Tracks the latest edited [RadioDraftState] and refreshes device-filtered channels when band/width changes.
     * 中文：同步最新编辑中的射频草稿，并在频段或频宽变更时按需拉取设备实测可用信道列表。
     */
    fun onDraftChanged(draft: RadioDraftState) {
        currentDraft = draft
        lastDraftBand = draft.band
        lastDraftWidth = draft.bandwidthMhz
        val key = "${draft.band.key}:${draft.bandwidthMhz}"
        if (key != channelProfileKey && isDeployed && !isBusy() && ShellUtils.getPrivilegeState().isReady) {
            queryChannelOptions(draft.band, draft.bandwidthMhz)
        }
    }

    /**
     * Persists the edited radio configuration without starting or restarting the hotspot.
     * 中文：仅将当前射频草稿持久化到本地，不开启或重启运行中的热点。
     */
    fun saveDraftOnly(draft: RadioDraftState) {
        currentDraft = draft
        RadioDraftStore.save(activity, draft)
        postFeedback(activity.getString(R.string.ui_config_saved_only_notice))
    }

    /**
     * Opens the dialog explaining that 6 GHz operation requires verified Root privilege.
     * 中文：触发 6 GHz 需要 Root 权限的提示弹窗。
     */
    fun onBlockedSixGhz() {
        showSixGhzRootDialog = true
    }

    /** Dismisses the 6 GHz Root-requirement dialog. 中文：关闭 6 GHz Root 权限提示弹窗。 */
    fun dismissSixGhzDialog() {
        showSixGhzRootDialog = false
    }

    /** Clears the pending snackbar message once displayed by Compose. 中文：在界面展示完成后消费并清空待显示 Snackbar 消息。 */
    fun consumeSnackbar() {
        snackbarMessage = null
    }

    /**
     * Clears the terminal log buffer and seeds the localized ready notice.
     * 中文：清空实时内核控制台日志并写入一条就绪提示行。
     */
    fun clearTerminalLogs() {
        lastLoggedStatusSignature = null
        lastLoggedStatusError = null
        terminalLogs = terminalLogBuffer.clear(activity.getString(R.string.console_cleared).trim())
    }

    /**
     * Copies the `[S8]`-redacted terminal log transcript to the system clipboard and posts feedback.
     * 中文：将经过 `[S8]` 凭据脱敏的终端日志全文复制到系统剪贴板并弹出反馈提示。
     */
    fun copyTerminalLogs() {
        val text = TerminalLogBuffer.exportPlainText(terminalLogs)
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Hotspot Unlock Console", text))
        postFeedback(activity.getString(R.string.ui_console_copied))
    }

    /**
     * Asynchronously exports `[S8]`-redacted terminal logs as `.log` or `.txt` into
     * `Download/HotspotUnlock/` via Android `MediaStore.Downloads` (no storage permission required),
     * falling back to app-private external Documents if `MediaStore` is unavailable.
     * 中文：异步将 `[S8]` 脱敏后的终端日志导出为 `.log` 或 `.txt` 文件至 `Download/HotspotUnlock/`（免存储权限），
     * 若 `MediaStore` 不可用则自动回退到应用专属 Documents 目录。
     */
    fun exportTerminalLogs(format: TerminalExportFormat) {
        if (activity.isDestroyed) return
        val snapshot = terminalLogs
        if (snapshot.isEmpty()) {
            postFeedback(activity.getString(R.string.ui_console_empty))
            return
        }
        val fileName = TerminalLogBuffer.buildExportFileName(format)
        val payload = TerminalLogBuffer.buildExportDocument(
            entries = snapshot,
            deviceModel = Build.MODEL.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
        ).toByteArray(StandardCharsets.UTF_8)
        val appContext = activity.applicationContext

        Thread({
            try {
                val savedLabel = writeExportToDownloads(appContext, fileName, format.mimeType, payload)
                pollHandler.post {
                    if (activity.isDestroyed) return@post
                    val msg = activity.getString(R.string.ui_console_exported, savedLabel)
                    appendTerminalLog("[OK] $msg", TerminalLogLevel.SUCCESS)
                    postFeedback(msg)
                }
            } catch (e: IOException) {
                reportExportFailure(e.message)
            } catch (e: SecurityException) {
                reportExportFailure(e.message)
            } catch (e: RuntimeException) {
                reportExportFailure(e.message)
            }
        }, "terminal-log-export").apply { isDaemon = true }.start()
    }

    /**
     * Asynchronously writes `[S8]`-redacted terminal logs to a user-selected Storage Access Framework [uri].
     * 中文：异步将 `[S8]` 脱敏后的终端日志写入用户通过系统文件选择器选定的 SAF 文档 [uri]。
     */
    fun exportTerminalLogsToUri(uri: Uri, fallbackName: String) {
        if (activity.isDestroyed) return
        val snapshot = terminalLogs
        if (snapshot.isEmpty()) {
            postFeedback(activity.getString(R.string.ui_console_empty))
            return
        }
        val payload = TerminalLogBuffer.buildExportDocument(
            entries = snapshot,
            deviceModel = Build.MODEL.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
        ).toByteArray(StandardCharsets.UTF_8)
        val appContext = activity.applicationContext

        Thread({
            try {
                val resolver = appContext.contentResolver
                val stream = resolver.openOutputStream(uri, "wt")
                    ?: resolver.openOutputStream(uri, "w")
                    ?: throw IOException("Unable to open output stream")
                stream.use { out ->
                    out.write(payload)
                    out.flush()
                }
                val resolvedName = queryDisplayName(appContext, uri) ?: fallbackName
                pollHandler.post {
                    if (activity.isDestroyed) return@post
                    val msg = activity.getString(R.string.ui_console_exported, resolvedName)
                    appendTerminalLog("[OK] $msg", TerminalLogLevel.SUCCESS)
                    postFeedback(msg)
                }
            } catch (e: IOException) {
                reportExportFailure(e.message)
            } catch (e: SecurityException) {
                reportExportFailure(e.message)
            } catch (e: RuntimeException) {
                reportExportFailure(e.message)
            }
        }, "terminal-log-export-saf").apply { isDaemon = true }.start()
    }

    private fun reportExportFailure(detail: String?) {
        pollHandler.post {
            if (activity.isDestroyed) return@post
            val reason = detail?.takeIf { it.isNotBlank() } ?: "I/O error"
            val msg = activity.getString(R.string.ui_console_export_failed, reason)
            appendTerminalLog("[!] $msg", TerminalLogLevel.ERROR)
            postFeedback(msg)
        }
    }

    private fun writeExportToDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        payload: ByteArray,
    ): String {
        val resolver = context.contentResolver
        val relativeDir = "${Environment.DIRECTORY_DOWNLOADS}/${TerminalLogBuffer.EXPORT_SUBDIR}"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            try {
                val stream = resolver.openOutputStream(uri, "w")
                    ?: throw IOException("Unable to open MediaStore output stream")
                stream.use { out ->
                    out.write(payload)
                    out.flush()
                }
                val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, publish, null, null)
                val actualName = queryDisplayName(context, uri) ?: fileName
                return "$relativeDir/$actualName"
            } catch (e: IOException) {
                resolver.delete(uri, null, null)
                throw e
            } catch (e: RuntimeException) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
        val fallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        fallbackDir.mkdirs()
        val file = File(fallbackDir, fileName)
        file.writeBytes(payload)
        return file.absolutePath
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
            } else {
                null
            }
        }

    /**
     * Triggers an explicit status probe (or privilege refresh) whose command and readback are logged
     * directly to the Real-time Kernel Console.
     * 中文：手动触发一次实时状态探测（或权限刷新），并将执行指令与实测回显输出到终端控制台。
     */
    fun refreshStatusWithLog() {
        if (activity.isDestroyed || isBusy() || terminalCommandRunning) return
        val current = ShellUtils.getPrivilegeState()
        applyPrivilegeState(current)
        if (!current.isReady) {
            appendTerminalLog(activity.getString(R.string.warn_privilege_required), TerminalLogLevel.WARN)
            refreshPrivilege()
            return
        }
        queryStatus(verbose = true)
    }

    /**
     * Executes a user-entered shell or `wifi7core` command via the active Root/Shizuku session,
     * streaming `[S8]`-redacted stdout/stderr and exit codes to the Real-time Kernel Console.
     * 中文：通过当前已授权的 Root 或 Shizuku 会话执行用户在终端输入的 shell 或 `wifi7core` 命令，
     * 并将脱敏后的实时输出与退出码流式写入终端控制台。
     */
    fun runTerminalCommand(rawInput: String) {
        if (activity.isDestroyed || terminalCommandRunning || isBusy()) return
        when (val resolved = TerminalLogBuffer.resolveTerminalCommand(rawInput)) {
            ResolvedTerminalCommand.Empty -> return
            ResolvedTerminalCommand.Clear -> {
                clearTerminalLogs()
                return
            }
            is ResolvedTerminalCommand.Execute -> {
                val current = ShellUtils.getPrivilegeState()
                applyPrivilegeState(current)
                if (!current.isReady) {
                    val warn = activity.getString(R.string.ui_console_need_privilege)
                    appendTerminalLog(warn, TerminalLogLevel.WARN)
                    postFeedback(activity.getString(R.string.warn_privilege_required))
                    return
                }
                if (resolved.requiresRoot && !current.canUse6Ghz()) {
                    val warn = activity.getString(R.string.ui_console_need_root)
                    appendTerminalLog(warn, TerminalLogLevel.WARN)
                    showSixGhzRootDialog = true
                    return
                }
                val command = resolved.shellCommand
                terminalCommandRunning = true
                appendTerminalLog(
                    TerminalLogBuffer.formatCommandLine(command, resolved.displayLabel),
                    TerminalLogLevel.COMMAND,
                )
                ShellUtils.runCommand(command, ShellUtils.COMMAND_TIMEOUT_MS, object : ShellUtils.OutputCallback {
                    override fun onLine(line: String) {
                        if (!activity.isDestroyed) {
                            appendTerminalLog(line)
                        }
                    }

                    override fun onFinished(exitCode: Int) {
                        terminalCommandRunning = false
                        if (activity.isDestroyed) return
                        appendTerminalLog(
                            activity.getString(
                                if (exitCode == 0) R.string.log_cmd_finished else R.string.log_cmd_exit_failed,
                                exitCode,
                            ),
                            if (exitCode == 0) TerminalLogLevel.SUCCESS else TerminalLogLevel.ERROR,
                        )
                    }

                    override fun onError(error: Throwable) {
                        terminalCommandRunning = false
                        if (activity.isDestroyed) return
                        val msg = LanguageSettings.errorMessage(activity, error)
                        appendTerminalLog(activity.getString(R.string.log_cmd_failed, msg), TerminalLogLevel.ERROR)
                    }
                })
            }
        }
    }

    /**
     * Handles the primary Start/Stop hotspot action, gating privilege and Root before invoking `wifi7core`.
     * 中文：处理主启停按钮操作：热点运行中则执行停止，否则校验权限与 Root 门禁后保存草稿并下发 `apply`。
     */
    fun onPrimaryHotspotAction(draft: RadioDraftState) {
        val currentPrivilege = ShellUtils.getPrivilegeState()
        applyPrivilegeState(currentPrivilege)
        if (!currentPrivilege.isReady) {
            val warn = activity.getString(R.string.warn_privilege_required)
            appendTerminalLog(warn, TerminalLogLevel.WARN)
            postFeedback(warn)
            return
        }
        if (isBusy()) return

        val running = runtimeStatus?.isRunning == true
        if (running) {
            inFlightApplyDraft = null
            lastFailedApplyDraft = null
            val baseStop = LanguageSettings.coreCommand(activity, "stop")
            ensureDeployedAndRun(
                command = if (MultiBandHotspotHelper.ENABLED && currentPrivilege.canUse6Ghz()) {
                    MultiBandHotspotHelper.wrapStopCommand(baseStop)
                } else {
                    baseStop
                },
                kind = ControlOperationState.Kind.STOP,
                commandDisplayLabel = baseStop,
            )
            return
        }

        if (draft.requiresRoot && !currentPrivilege.canUse6Ghz()) {
            showSixGhzRootDialog = true
            return
        }
        RadioDraftStore.save(activity, draft)
        currentDraft = draft
        restartingActiveHotspot = false
        inFlightApplyDraft = draft
        lastFailedApplyDraft = null
        val lang = if ("zh" == activity.resources.configuration.locales[0].language) "zh" else "en"
        val rawApply = draft.buildApplyCommand(lang)
        val command = wrapApplyWithConcurrencyBypass(
            command = rawApply,
            draft = draft,
            privilege = currentPrivilege,
        )
        appendTerminalLog(activity.getString(R.string.log_apply_rf, formatDraftSummary(draft)), TerminalLogLevel.INFO)
        val displayCmd = if (command != rawApply) "[bypass-sta-ap] $rawApply" else rawApply
        ensureDeployedAndRun(
            command = command,
            kind = ControlOperationState.Kind.APPLY,
            commandDisplayLabel = displayCmd,
        )
    }

    /**
     * Persists [draft] and immediately starts or restarts the Wi-Fi hotspot radio with the new profile.
     * 中文：持久化草稿 [draft] 并立即启动或重启热点射频，使新配置立刻生效。
     */
    fun saveAndRestartRadio(draft: RadioDraftState) {
        currentDraft = draft
        RadioDraftStore.save(activity, draft)
        val currentPrivilege = ShellUtils.getPrivilegeState()
        applyPrivilegeState(currentPrivilege)
        if (!currentPrivilege.isReady) {
            val warn = activity.getString(R.string.ui_config_saved_need_privilege)
            appendTerminalLog(warn, TerminalLogLevel.WARN)
            postFeedback(warn)
            return
        }
        if (isBusy()) return
        if (draft.requiresRoot && !currentPrivilege.canUse6Ghz()) {
            showSixGhzRootDialog = true
            return
        }
        val wasRunning = runtimeStatus?.isRunning == true
        restartingActiveHotspot = wasRunning
        inFlightApplyDraft = draft
        lastFailedApplyDraft = null
        val lang = if ("zh" == activity.resources.configuration.locales[0].language) "zh" else "en"
        val baseStop = LanguageSettings.coreCommand(activity, "stop")
        val stopCmd = if (MultiBandHotspotHelper.ENABLED && currentPrivilege.canUse6Ghz()) {
            MultiBandHotspotHelper.wrapStopCommand(baseStop)
        } else {
            baseStop
        }
        val rawRestart = draft.buildRestartRadioCommand(
            languageCode = lang,
            currentlyRunning = wasRunning,
            currentBand = runtimeStatus?.band,
            stopCommand = stopCmd,
            currentMultiBandMode = runtimeStatus?.multiBandMode ?: MultiBandMode.SINGLE,
        )
        val command = wrapApplyWithConcurrencyBypass(
            command = rawRestart,
            draft = draft,
            privilege = currentPrivilege,
        )
        appendTerminalLog(activity.getString(R.string.log_apply_rf, formatDraftSummary(draft)), TerminalLogLevel.INFO)
        val rawApply = draft.buildApplyCommand(lang)
        val displayCmd = if (command != rawRestart) "[bypass-sta-ap] $rawApply" else rawRestart
        ensureDeployedAndRun(
            command = command,
            kind = ControlOperationState.Kind.APPLY,
            commandDisplayLabel = displayCmd,
        )
    }

    /**
     * Turns off phone Wi-Fi (STA) upon explicit user confirmation to clear STA+AP concurrency limits,
     * then saves and applies [draft].
     * 中文：在用户显式确认后关闭手机 Wi-Fi（STA）以解除并发限宽/阻断，随后保存并应用草稿 [draft]。
     */
    fun disableWifiAndRetry(draft: RadioDraftState) {
        currentDraft = draft
        RadioDraftStore.save(activity, draft)
        val currentPrivilege = ShellUtils.getPrivilegeState()
        applyPrivilegeState(currentPrivilege)
        if (!currentPrivilege.isReady) {
            val warn = activity.getString(R.string.warn_privilege_required)
            appendTerminalLog(warn, TerminalLogLevel.WARN)
            postFeedback(warn)
            return
        }
        if (isBusy()) return
        if (draft.requiresRoot && !currentPrivilege.canUse6Ghz()) {
            showSixGhzRootDialog = true
            return
        }
        val wasRunning = runtimeStatus?.isRunning == true
        restartingActiveHotspot = wasRunning
        inFlightApplyDraft = draft
        lastFailedApplyDraft = null
        val lang = if ("zh" == activity.resources.configuration.locales[0].language) "zh" else "en"
        val baseStop = LanguageSettings.coreCommand(activity, "stop")
        val stopCmd = if (MultiBandHotspotHelper.ENABLED && currentPrivilege.canUse6Ghz()) {
            MultiBandHotspotHelper.wrapStopCommand(baseStop)
        } else {
            baseStop
        }
        val command = draft.buildDisableWifiAndRetryCommand(
            languageCode = lang,
            currentlyRunning = wasRunning,
            currentBand = runtimeStatus?.band,
            stopCommand = stopCmd,
            currentMultiBandMode = runtimeStatus?.multiBandMode ?: MultiBandMode.SINGLE,
        )
        appendTerminalLog(activity.getString(R.string.log_apply_rf, formatDraftSummary(draft)), TerminalLogLevel.INFO)
        ensureDeployedAndRun(
            command = command,
            kind = ControlOperationState.Kind.APPLY,
            commandDisplayLabel = "[disable-wifi-retry] ${draft.buildApplyCommand(lang)}",
        )
    }

    /**
     * Aborts an in-flight hotspot startup, reconnects the shell session, terminates lingering apply
     * processes, and issues a clean SoftAP stop.
     * 中文：立即中止在途热点启动、重连特权会话、终止残留 `apply` 进程并执行对称停机清理。
     */
    fun cancelStartupAndStop() {
        if (cancellingStartup || !isBusy() || CONTROL.kind() == ControlOperationState.Kind.STOP) return
        val now = SystemClock.elapsedRealtime()
        CONTROL.cancel(now)
        cancellingStartup = true
        operationInProgress = false
        restartingActiveHotspot = false
        liveCommandDetail = null
        lastFailureDetail = null
        inFlightApplyDraft = null
        lastFailedApplyDraft = null
        syncControlSnapshot()
        controlClockMs = now
        invalidateRuntimeSnapshot()
        clearClientTelemetry(HotspotCardState.Status.EXPIRED)
        appendTerminalLog("[*] ${activity.getString(R.string.ui_control_cancelling)}", TerminalLogLevel.WARN)
        ShellUtils.cancelActiveAndReconnect { reconnected ->
            if (activity.isDestroyed) return@cancelActiveAndReconnect
            cancellingStartup = false
            applyPrivilegeState(reconnected)
            if (!reconnected.isReady) {
                val msg = activity.getString(R.string.ui_control_cancelled_disconnected)
                appendTerminalLog("[!] $msg", TerminalLogLevel.ERROR)
                postFeedback(msg)
                return@cancelActiveAndReconnect
            }
            val baseStop = LanguageSettings.coreCommand(activity, "stop")
            val stopCmd = if (MultiBandHotspotHelper.ENABLED && reconnected.canUse6Ghz()) {
                MultiBandHotspotHelper.wrapStopCommand(baseStop)
            } else {
                baseStop
            }
            val cancelAndStop = "pkill -TERM -f '/data/local/tmp/wifi7core apply' 2>/dev/null || true; " +
                "pkill -TERM -f 'binderbridge\\.Main.*apply' 2>/dev/null || true; $stopCmd"
            ensureDeployedAndRun(
                command = cancelAndStop,
                kind = ControlOperationState.Kind.STOP,
                commandDisplayLabel = "[cancel] $baseStop",
            )
        }
    }

    /**
     * Assembles the immutable [HotspotLiveBindings] snapshot consumed by `HotspotApp` during composition.
     * 中文：汇总当前运行态遥测、权限状态、并发诊断与操作回调，构建供 `HotspotApp` 消费的绑定对象。
     */
    fun buildLiveBindings(): HotspotLiveBindings {
        val sampleClockMs = if (isBusy()) controlClockMs else 0L
        val liveSample = buildLiveHomeSample(sampleClockMs)
        val activeStatus = runtimeStatus
        val runningDiffers = !isBusy() && (activeStatus?.differsFromDraft(currentDraft) == true)
        val lastApplyFailedForDraft = lastFailedApplyDraft?.hasSameConfigAs(currentDraft) == true
        val staBlocking = !isBusy() && RadioDraftPolicy.isStaConcurrencyBlock(
            draft = currentDraft,
            isHotspotRunning = activeStatus?.isRunning == true,
            observedBand = activeStatus?.band,
            observedWidthMhz = activeStatus?.bandwidthMhz,
            staConnected = activeStatus?.staConnected == true,
            lastApplyFailedForDraft = lastApplyFailedForDraft,
            observedChannel = activeStatus?.channel,
            observedFrequencyMhz = activeStatus?.frequencyMhz,
            staFrequencyMhz = activeStatus?.staFrequencyMhz,
        )
        val suppressMismatchRestart = lastApplyFailedForDraft && !staBlocking
        val staFlag = activeStatus?.staConnected == true
        val runtimeKey = if (activeStatus?.isRunning == true) {
            "${activeStatus.multiBandMode.key}:${activeStatus.band?.key}:${activeStatus.channel}:${activeStatus.bandwidthMhz}:" +
                "${activeStatus.securityKey}:${activeStatus.isHidden}:" +
                "${activeStatus.wifi6Requested}:${activeStatus.wifi7Requested}:" +
                "${activeStatus.hostapd11beEnabled}:sta=$staFlag"
        } else {
            "stopped:sta=$staFlag:fail=$lastApplyFailedForDraft"
        }
        return HotspotLiveBindings(
            liveSample = liveSample,
            privilegeState = privilegeState,
            availableChannels = deviceChannels,
            channelHint = channelHint,
            privilegedRfChip = privilegedRfChip,
            operationBusy = isBusy(),
            canUse6Ghz = privilegeState.canUse6Ghz(),
            runningConfigDiffers = runningDiffers,
            runningConfigKey = runtimeKey,
            staConcurrencyBlocking = staBlocking,
            staFrequencyMhz = activeStatus?.staFrequencyMhz,
            suppressMismatchRestart = suppressMismatchRestart,
            showSixGhzRootDialog = showSixGhzRootDialog,
            regulatoryState = regulatoryState,
            autoUnlockRegdomOnLaunch = autoUnlockRegdomOnLaunch,
            bypassStaApConcurrency = bypassStaApConcurrency,
            concurrencyBypassBusy = concurrencyBypassBusy,
            snackbarMessage = snackbarMessage,
            snackbarVersion = snackbarVersion,
            terminalLogs = terminalLogs,
            terminalCommandRunning = terminalCommandRunning,
            onToggleHotspot = ::onPrimaryHotspotAction,
            onCancelStartup = ::cancelStartupAndStop,
            onSaveOnly = ::saveDraftOnly,
            onSaveAndRestartRadio = ::saveAndRestartRadio,
            onDisableWifiAndRetry = ::disableWifiAndRetry,
            onSelectPrivilege = ::selectPrivilegeBackend,
            onUnlockClientSixGhz = { unlockClientSixGhzRegdom(silent = false) },
            onRestoreDefaultRegdom = ::restoreDefaultRegdom,
            onAutoUnlockRegdomChange = ::setAutoUnlockRegdom,
            onBypassStaApConcurrencyChange = ::updateBypassStaApConcurrency,
            onBlockedSixGhz = ::onBlockedSixGhz,
            onDismissSixGhzDialog = ::dismissSixGhzDialog,
            onDraftChanged = ::onDraftChanged,
            onConsumeSnackbar = ::consumeSnackbar,
            onClearTerminalLogs = ::clearTerminalLogs,
            onCopyTerminalLogs = ::copyTerminalLogs,
            onExportTerminalLogs = ::exportTerminalLogs,
            onExportTerminalLogsToUri = ::exportTerminalLogsToUri,
            onRefreshTerminalStatus = ::refreshStatusWithLog,
            onRunTerminalCommand = ::runTerminalCommand,
        )
    }

    private fun buildLiveHomeSample(nowMs: Long): HomeSample {
        val privilege = privilegeState
        val snap = controlSnapshot
        val busy = snap.busy
        val outcome = snap.outcome
        val kind = snap.kind
        val elapsedSec = CONTROL.elapsedSeconds(nowMs)

        if (cancellingStartup) {
            return HomeSample(
                state = SignalState.Stopping,
                statusDetail = activity.getString(R.string.ui_control_cancelling),
                isPreviewSample = false,
            )
        }

        if (busy) {
            val state = if (kind == ControlOperationState.Kind.STOP) SignalState.Stopping else SignalState.Starting
            val phaseText = when {
                snap.phase == ControlOperationState.Phase.PREPARING -> activity.getString(R.string.control_preparing)
                kind == ControlOperationState.Kind.APPLY && restartingActiveHotspot ->
                    activity.getString(R.string.ui_config_restarting_detail)
                kind == ControlOperationState.Kind.APPLY -> activity.getString(R.string.control_applying)
                else -> activity.getString(R.string.control_stopping)
            }
            val elapsedText = activity.getString(R.string.control_elapsed, elapsedSec)
            val detail = if (state == SignalState.Starting) {
                val progressNote = liveCommandDetail
                    ?: activity.getString(R.string.ui_home_starting_cancel_hint)
                "$phaseText · $elapsedText\n$progressNote"
            } else {
                "$phaseText · $elapsedText"
            }
            return HomeSample(
                state = state,
                statusDetail = detail,
                isPreviewSample = false,
            )
        }

        if (!privilege.isReady) {
            val channel = activity.getString(
                if (privilege.backend == PrivilegeState.Backend.ROOT) R.string.privilege_root
                else R.string.privilege_shizuku,
            )
            val status = activity.getString(privilegeAvailabilityLabelRes(privilege.availability))
            return HomeSample(
                state = SignalState.Unknown,
                statusDetail = activity.getString(R.string.privilege_status, channel, status),
                isPreviewSample = false,
            )
        }

        val status = runtimeStatus
        if (status != null && status.isRunning) {
            val peer = selectedPeer
            val measuredKbps = peer?.let { max(it.txKbps, it.rxKbps) }?.takeIf { it > 0L }
            val clientProtocol = peer?.protocol?.takeIf { it.isNotEmpty() }
            val protocolLabel = observedProtocolLabel(
                clientProtocol = clientProtocol,
                reportedStandard = status.reportedStandard,
                band = status.band,
                wifi7Requested = status.wifi7Requested,
                hostapd11beEnabled = status.hostapd11beEnabled,
            )
            val wifiGeneration = observedWifiGeneration(
                clientProtocol = clientProtocol,
                reportedStandard = status.reportedStandard,
                band = status.band,
                wifi7Requested = status.wifi7Requested,
                hostapd11beEnabled = status.hostapd11beEnabled,
            )
            val estimatedRateMbps = if (wifiGeneration != null && status.band != null && status.bandwidthMhz != null) {
                RadioDraftPolicy.totalPhyRateMbps(
                    generation = wifiGeneration,
                    multiBandMode = status.multiBandMode,
                    band = status.band,
                    primaryBandwidthMhz = status.bandwidthMhz,
                )
            } else {
                status.phyRateMbps
            }
            val rateMbps = when {
                measuredKbps != null -> (measuredKbps / 1000L).toInt().coerceAtLeast(1)
                estimatedRateMbps != null -> estimatedRateMbps
                else -> null
            }
            val rateLabel = when {
                measuredKbps != null ->
                    activity.getString(R.string.ui_live_rate_client_phy, peer.interfaceName)
                rateMbps != null && status.multiBandMode.isDualBand ->
                    activity.getString(R.string.ui_live_rate_dual_estimate, status.multiBandMode.displayLabel)
                rateMbps != null && status.phyRateIsEstimate ->
                    activity.getString(R.string.ui_live_rate_estimate)
                else -> null
            }
            val companionSummary = if (status.multiBandMode.isDualBand && status.secondaryBand != null) {
                val secCh = status.secondaryChannel ?: status.multiBandMode.companionChannel
                val secW = status.secondaryBandwidthMhz ?: status.multiBandMode.companionBandwidthMhz
                "+ ${status.secondaryBand.displayName} CH $secCh · $secW MHz"
            } else null
            val protocolEvidence = when {
                clientProtocol != null -> activity.getString(
                    if (peer.protocolEvidence == "kernel_rate") R.string.client_protocol_kernel
                    else R.string.client_protocol_eht_frames,
                )
                status.hostapd11beEnabled == true && status.reportedStandard != 8 ->
                    activity.getString(R.string.ui_live_protocol_wifi7_hostapd_verified)
                status.wifi7Requested == true && status.reportedStandard == 6 && status.hostapd11beEnabled != false ->
                    activity.getString(R.string.ui_live_protocol_wifi7_requested_hint)
                else -> null
            }
            val securityLabel = status.securityKey?.let {
                activity.getString(RadioConfig.Security.statusLabelResource(it))
            }
            val securityEvidence = status.securityKey?.let {
                activity.getString(RadioConfig.Security.statusDescriptionResource(it))
            }
            val stopStillRunningDetail = if (
                kind == ControlOperationState.Kind.STOP &&
                outcome == ControlOperationState.Outcome.COMMAND_OK &&
                snap.stopReadback == ControlOperationState.StopReadback.SYSTEM_RUNNING
            ) {
                activity.getString(R.string.control_stop_still_running)
            } else null
            val applyMismatchDetail = if (
                kind == ControlOperationState.Kind.APPLY &&
                outcome == ControlOperationState.Outcome.COMMAND_FAILED &&
                !lastFailureDetail.isNullOrBlank()
            ) {
                activity.getString(R.string.ui_control_apply_mismatch_banner, lastFailureDetail)
            } else null

            return HomeSample(
                state = SignalState.Running,
                channel = status.channel,
                widthMhz = status.bandwidthMhz,
                clientRateMbps = rateMbps,
                band = status.band,
                bandLabel = if (status.multiBandMode.isDualBand) {
                    status.multiBandMode.displayLabel
                } else {
                    status.band?.displayName
                },
                wifiGeneration = wifiGeneration,
                protocolLabel = protocolLabel,
                security = status.security,
                securityLabel = securityLabel,
                ssid = status.ssid,
                isHiddenSsid = status.isHidden,
                statusDetail = stopStillRunningDetail ?: applyMismatchDetail,
                rateLabel = rateLabel,
                frequencyMhz = status.frequencyMhz,
                protocolEvidence = protocolEvidence,
                securityEvidence = securityEvidence,
                multiBandMode = status.multiBandMode,
                companionSummary = companionSummary,
                isPreviewSample = false,
            )
        }

        val controlErrorDetail = when (outcome) {
            ControlOperationState.Outcome.PREPARATION_FAILED -> activity.getString(R.string.control_preparation_failed)
            ControlOperationState.Outcome.COMMAND_FAILED -> {
                val base = activity.getString(R.string.control_exit_failed, snap.exitCode)
                val detail = lastFailureDetail
                if (!detail.isNullOrBlank()) "$base\n$detail" else base
            }
            ControlOperationState.Outcome.UNCONFIRMED -> activity.getString(
                if (snap.failure == ControlOperationState.Failure.TIMEOUT) R.string.control_timeout
                else R.string.control_unconfirmed,
            )
            else -> null
        }
        if (controlErrorDetail != null) {
            return HomeSample(
                state = SignalState.Error,
                statusDetail = controlErrorDetail,
                isPreviewSample = false,
            )
        }

        if (statusQueryFailed) {
            return HomeSample(
                state = SignalState.Error,
                statusDetail = activity.getString(R.string.state_query_failed),
                isPreviewSample = false,
            )
        }

        if (status != null) {
            return HomeSample(
                state = SignalState.Idle,
                isPreviewSample = false,
            )
        }

        return HomeSample(
            state = SignalState.Unknown,
            statusDetail = if (statusQueryInProgress) activity.getString(R.string.ui_home_in_progress) else null,
            isPreviewSample = false,
        )
    }

    private fun restoreOrRefreshPrivilege(isStartup: Boolean) {
        if (activity.isDestroyed) return
        val saved = RadioDraftStore.loadPreferredPrivilegeBackend(activity)
        if (saved != null) {
            val current = ShellUtils.getPrivilegeState()
            val shouldRestoreRoot = saved == PrivilegeState.Backend.ROOT &&
                (isStartup || !initialBackendRestored ||
                    (!current.isReady && current.availability == PrivilegeState.Availability.DISCONNECTED))
            val shouldSwitchToShizuku = saved == PrivilegeState.Backend.SHIZUKU &&
                current.backend != PrivilegeState.Backend.SHIZUKU
            if (shouldRestoreRoot || shouldSwitchToShizuku) {
                initialBackendRestored = true
                ShellUtils.restorePreferredBackend(saved, ::onPrivilegeChanged)
                return
            }
        }
        initialBackendRestored = true
        ShellUtils.refreshPrivilege(::onPrivilegeChanged)
    }

    private fun refreshPrivilege() {
        if (!activity.isDestroyed) {
            ShellUtils.refreshPrivilege(::onPrivilegeChanged)
        }
    }

    private fun onPrivilegeChanged(state: PrivilegeState) {
        if (activity.isDestroyed) return
        if (state.isReady && RadioDraftStore.loadPreferredPrivilegeBackend(activity) == null) {
            RadioDraftStore.savePreferredPrivilegeBackend(activity, state.backend)
        }
        applyPrivilegeState(state)
        if (state.canUse6Ghz()) {
            if (autoUnlockRegdomOnLaunch && !autoRegdomAppliedInSession) {
                autoRegdomAppliedInSession = true
                unlockClientSixGhzRegdom(silent = true)
            } else {
                probeRegulatoryStateIfRoot(state)
            }
        }
        if (state.isReady && isForeground) {
            queryStatus()
        }
    }

    private fun applyPrivilegeState(state: PrivilegeState) {
        CONTROL.observeIdentity(state)
        syncControlSnapshot()
        privilegeState = state
        logPrivilegeChangeIfNeeded(state)
        if (displayedPrivilege !== state) {
            displayedPrivilege = state
            channelQueryGeneration++
            channelProfileKey = null
            pendingChannelProfileKey = null
            channelCache.clear()
            deviceChannels = null
            channelHint = null
            clearClientTelemetry(HotspotCardState.Status.ROOT_REQUIRED)
            // Keep deployed flag when reconnecting the exact same privilege backend after cancel.
            isDeployed = state.isReady && deployedForBackend == state.backend
            assetCheckInProgress = false
            isWatchdogStarted = false
            statusQueryGeneration++
            statusQueryInProgress = false
            if (!cancellingStartup) {
                operationInProgress = false
            }
            invalidateRuntimeSnapshot()
            if (state.uid != PrivilegeState.ROOT_UID || !state.isReady) {
                privilegedRfChip = null
                rfProbeIdentity = null
                rfProbeInProgress = false
                regulatoryState = null
                regdomProbeIdentity = null
                regdomOpInProgress = false
                concurrencyBypassBusy = false
            }
        }
    }

    private fun requestShizukuAccess() {
        runCatching {
            if (!ShellUtils.isShizukuAvailable()) {
                val intent = activity.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                if (intent != null) {
                    activity.startActivity(intent)
                } else {
                    postFeedback(activity.getString(R.string.warn_shizuku_not_found))
                }
            } else if (!ShellUtils.hasShizukuPermission()) {
                ShellUtils.requestShizukuPermission(SHIZUKU_REQ_CODE)
            }
        }.onFailure { error ->
            postFeedback(LanguageSettings.errorMessage(activity, error))
        }
    }

    private fun ensureDeployedAndRun(
        command: String,
        kind: ControlOperationState.Kind,
        commandDisplayLabel: String? = null,
    ) {
        val expected = ShellUtils.getPrivilegeState()
        applyPrivilegeState(expected)
        if (!expected.isReady || isBusy()) return
        operationInProgress = true
        liveCommandDetail = null
        lastFailureDetail = null
        val request = CONTROL.begin(kind, expected, SystemClock.elapsedRealtime(), !isDeployed)
        syncControlSnapshot()
        controlClockMs = SystemClock.elapsedRealtime()
        clearClientTelemetry(HotspotCardState.Status.EXPIRED)
        invalidateRuntimeSnapshot()
        if (isDeployed) {
            runControlCommand(command, kind, request, commandDisplayLabel)
            return
        }
        appendTerminalLog(activity.getString(R.string.log_deploying), TerminalLogLevel.INFO)
        ShellUtils.ensureAssets(activity, object : ShellUtils.OutputCallback {
            override fun onLine(line: String) {
                if (!activity.isDestroyed && CONTROL.owns(request)) {
                    appendTerminalLog(line)
                }
            }
            override fun onFinished(exitCode: Int) {
                if (!CONTROL.owns(request)) return
                val prepared = CONTROL.prepared(
                    request,
                    ShellUtils.getPrivilegeState(),
                    exitCode == 0,
                    ControlOperationState.Failure.OTHER,
                    SystemClock.elapsedRealtime(),
                )
                syncControlSnapshot()
                if (!prepared) {
                    if (!activity.isDestroyed) {
                        appendTerminalLog(
                            activity.getString(R.string.log_deploy_incomplete),
                            TerminalLogLevel.ERROR,
                        )
                    }
                    inFlightApplyDraft = null
                    finishControlUi(refreshAfter = false)
                    return
                }
                if (!activity.isDestroyed) {
                    isDeployed = true
                    deployedForBackend = expected.backend
                }
                ensureWatchdogRunning(expected)
                runControlCommand(command, kind, request, commandDisplayLabel)
            }

            override fun onError(error: Throwable) {
                if (!CONTROL.owns(request)) return
                CONTROL.failed(
                    request,
                    ShellUtils.getPrivilegeState(),
                    controlFailure(error),
                    SystemClock.elapsedRealtime(),
                )
                syncControlSnapshot()
                inFlightApplyDraft = null
                if (!activity.isDestroyed) {
                    isDeployed = false
                    deployedForBackend = null
                    appendTerminalLog(
                        activity.getString(R.string.log_deploy_error, LanguageSettings.errorMessage(activity, error)),
                        TerminalLogLevel.ERROR,
                    )
                }
                finishControlUi(refreshAfter = false)
            }
        })
    }

    private fun runControlCommand(
        command: String,
        kind: ControlOperationState.Kind,
        request: Long,
        commandDisplayLabel: String? = null,
    ) {
        if (!activity.isDestroyed) {
            appendTerminalLog(
                TerminalLogBuffer.formatCommandLine(command, commandDisplayLabel),
                TerminalLogLevel.COMMAND,
            )
        }
        val timeout = if (kind == ControlOperationState.Kind.APPLY) {
            ShellUtils.HOTSPOT_APPLY_TIMEOUT_MS
        } else {
            ShellUtils.COMMAND_TIMEOUT_MS
        }
        ShellUtils.runCommand(command, timeout, object : ShellUtils.OutputCallback {
            override fun onLine(line: String) {
                if (!CONTROL.owns(request) || activity.isDestroyed) return
                appendTerminalLog(line)
                val preferChinese = "zh" == activity.resources.configuration.locales[0].language
                val cleaned = sanitizeControlOutputLine(line, preferChinese = preferChinese) ?: return
                if (line.trimStart().startsWith("[!]")) {
                    lastFailureDetail = cleaned
                }
                liveCommandDetail = cleaned
            }

            override fun onFinished(exitCode: Int) {
                if (!CONTROL.completed(
                        request,
                        ShellUtils.getPrivilegeState(),
                        exitCode,
                        SystemClock.elapsedRealtime(),
                    )
                ) return
                syncControlSnapshot()
                if (!activity.isDestroyed) {
                    appendTerminalLog(
                        activity.getString(
                            if (exitCode == 0) R.string.log_cmd_finished else R.string.log_cmd_exit_failed,
                            exitCode,
                        ),
                        if (exitCode == 0) TerminalLogLevel.SUCCESS else TerminalLogLevel.ERROR,
                    )
                }
                if (kind == ControlOperationState.Kind.APPLY) {
                    lastFailedApplyDraft = if (exitCode != 0) inFlightApplyDraft else null
                } else {
                    lastFailedApplyDraft = null
                }
                inFlightApplyDraft = null
                if (exitCode != 0 && kind == ControlOperationState.Kind.APPLY) {
                    lastFailureDetail?.let(::postFeedback)
                }
                finishControlUi(refreshAfter = true)
            }

            override fun onError(error: Throwable) {
                if (!CONTROL.failed(
                        request,
                        ShellUtils.getPrivilegeState(),
                        controlFailure(error),
                        SystemClock.elapsedRealtime(),
                    )
                ) return
                syncControlSnapshot()
                inFlightApplyDraft = null
                val msg = LanguageSettings.errorMessage(activity, error)
                if (!activity.isDestroyed) {
                    appendTerminalLog(activity.getString(R.string.log_cmd_failed, msg), TerminalLogLevel.ERROR)
                }
                postFeedback(msg)
                finishControlUi(refreshAfter = false)
            }
        })
    }

    private fun controlFailure(error: Throwable): ControlOperationState.Failure = when {
        error is ShellSession.CommandTimeoutException -> ControlOperationState.Failure.TIMEOUT
        !ShellUtils.getPrivilegeState().isReady -> ControlOperationState.Failure.CHANNEL_CHANGED
        else -> ControlOperationState.Failure.OTHER
    }

    private fun finishControlUi(refreshAfter: Boolean) {
        if (activity.isDestroyed) return
        operationInProgress = false
        restartingActiveHotspot = false
        liveCommandDetail = null
        applyPrivilegeState(ShellUtils.getPrivilegeState())
        if (refreshAfter && isForeground) {
            queryStatus()
        }
    }

    private fun ensureWatchdogRunning(expected: PrivilegeState) {
        if (expected.backend != PrivilegeState.Backend.SHIZUKU ||
            expected.uid != PrivilegeState.SHELL_UID ||
            isWatchdogStarted
        ) return
        ShellUtils.runCommand(
            "if ! ps -ef | grep -v grep | grep -q 'shizuku_watchdog.sh'; then " +
                "nohup /data/local/tmp/shizuku_watchdog.sh >/dev/null 2>&1 & echo 'WATCHDOG_SPAWNED'; " +
                "else echo 'WATCHDOG_ALREADY_RUNNING'; fi",
            object : ShellUtils.OutputCallback {
                private var reportedRunning = false
                override fun onLine(line: String) {
                    if (line == "WATCHDOG_SPAWNED" || line == "WATCHDOG_ALREADY_RUNNING") {
                        reportedRunning = true
                    }
                }

                override fun onFinished(exitCode: Int) {
                    if (activity.isDestroyed || ShellUtils.getPrivilegeState() !== expected) return
                    isWatchdogStarted = exitCode == 0 && reportedRunning
                    if (isWatchdogStarted) {
                        appendTerminalLog(activity.getString(R.string.log_watchdog_active), TerminalLogLevel.SUCCESS)
                    }
                }

                override fun onError(error: Throwable) {
                    if (activity.isDestroyed || ShellUtils.getPrivilegeState() !== expected) return
                    isWatchdogStarted = false
                    appendTerminalLog(
                        activity.getString(R.string.log_cmd_failed, LanguageSettings.errorMessage(activity, error)),
                        TerminalLogLevel.WARN,
                    )
                }
            },
        )
    }

    private fun queryStatus(verbose: Boolean = false) {
        if (activity.isDestroyed || !isForeground || isBusy() || statusQueryInProgress || assetCheckInProgress) return
        val expected = ShellUtils.getPrivilegeState()
        applyPrivilegeState(expected)
        if (!expected.isReady) return
        if (!isDeployed && (verbose || autoDeployAttemptedForIdentity !== expected)) {
            verifyOrStageAssets(expected)
            return
        }
        val generation = ++statusQueryGeneration
        val controlRequest = CONTROL.token()
        statusQueryInProgress = true
        val output = StringBuilder()
        val rawStatusCmd = LanguageSettings.coreCommand(activity, "status --json")
        val statusCmd = if (MultiBandHotspotHelper.ENABLED && expected.canUse6Ghz()) {
            MultiBandHotspotHelper.buildStatusCommand(rawStatusCmd)
        } else {
            rawStatusCmd
        }
        if (verbose) {
            appendTerminalLog(
                TerminalLogBuffer.formatCommandLine(rawStatusCmd),
                TerminalLogLevel.COMMAND,
            )
        }
        ShellUtils.runCommand(
            statusCmd,
            object : ShellUtils.OutputCallback {
                override fun onLine(line: String) {
                    output.append(line).append('\n')
                }

                override fun onFinished(exitCode: Int) {
                    if (!acceptStatusResult(generation, expected)) return
                    val rawText = output.toString()
                    val parsed = if (exitCode == 0) parseStatusJson(rawText) else null
                    val running = if (parsed != null) {
                        statusQueryFailed = false
                        runtimeStatus = parsed
                        logStatusObservation(parsed, force = verbose)
                        syncClientPolling()
                        queryChannelOptions(lastDraftBand, lastDraftWidth)
                        probePrivilegedRfChipIfRoot(expected)
                        parsed.isRunning
                    } else {
                        runtimeStatus = null
                        statusQueryFailed = true
                        logStatusQueryError(
                            errorKey = "exit:$exitCode:${rawText.trim().take(120)}",
                            detail = rawText.trim().ifEmpty {
                                activity.getString(R.string.log_cmd_exit_failed, exitCode)
                            },
                            force = verbose,
                        )
                        syncClientPolling()
                        null
                    }
                    CONTROL.observedStop(controlRequest, expected, running)
                    syncControlSnapshot()
                }

                override fun onError(error: Throwable) {
                    if (!acceptStatusResult(generation, expected)) return
                    runtimeStatus = null
                    statusQueryFailed = true
                    val msg = LanguageSettings.errorMessage(activity, error)
                    logStatusQueryError(
                        errorKey = "err:$msg",
                        detail = activity.getString(R.string.log_cmd_failed, msg),
                        force = verbose,
                    )
                    syncClientPolling()
                    CONTROL.observedStop(controlRequest, expected, null)
                    syncControlSnapshot()
                }
            },
        )
    }

    private fun verifyOrStageAssets(expected: PrivilegeState) {
        autoDeployAttemptedForIdentity = expected
        assetCheckInProgress = true
        val expectedStamp = ShellUtils.assetStamp(activity)
        val rawStatusCmd = LanguageSettings.coreCommand(activity, "status --json")
        val statusCmd = if (MultiBandHotspotHelper.ENABLED && expected.canUse6Ghz()) {
            MultiBandHotspotHelper.buildStatusCommand(rawStatusCmd)
        } else {
            rawStatusCmd
        }
        val checkAndStatusCmd = if (expectedStamp.isNotEmpty()) {
            "if [ \"\$(cat ${ShellUtils.ASSET_STAMP_PATH} 2>/dev/null)\" = '$expectedStamp' ] && " +
                "[ -x /data/local/tmp/wifi7core ] && [ -f /data/local/tmp/binderbridge.dex ]; then " +
                "$statusCmd; else exit $STAMP_MISMATCH_EXIT_CODE; fi"
        } else {
            "if [ -x /data/local/tmp/wifi7core ] && [ -f /data/local/tmp/binderbridge.dex ]; then " +
                "$statusCmd; else exit $STAMP_MISMATCH_EXIT_CODE; fi"
        }
        val output = StringBuilder()
        ShellUtils.runCommand(checkAndStatusCmd, object : ShellUtils.OutputCallback {
            override fun onLine(line: String) {
                if (output.length < 16384) output.append(line).append('\n')
            }

            override fun onFinished(exitCode: Int) {
                if (activity.isDestroyed || !isForeground || ShellUtils.getPrivilegeState() !== expected) {
                    assetCheckInProgress = false
                    return
                }
                if (exitCode == STAMP_MISMATCH_EXIT_CODE) {
                    stageRuntimeAssetsAndRetryStatus(expected)
                    return
                }
                assetCheckInProgress = false
                isDeployed = true
                deployedForBackend = expected.backend
                ensureWatchdogRunning(expected)
                val parsed = if (exitCode == 0) parseStatusJson(output.toString()) else null
                if (parsed != null) {
                    statusQueryFailed = false
                    runtimeStatus = parsed
                    logStatusObservation(parsed, force = false)
                    syncClientPolling()
                    queryChannelOptions(lastDraftBand, lastDraftWidth)
                    probePrivilegedRfChipIfRoot(expected)
                } else {
                    queryStatus()
                }
            }

            override fun onError(error: Throwable) {
                assetCheckInProgress = false
                if (!activity.isDestroyed && isForeground) {
                    statusQueryFailed = true
                    appendTerminalLog(
                        activity.getString(R.string.log_cmd_failed, LanguageSettings.errorMessage(activity, error)),
                        TerminalLogLevel.ERROR,
                    )
                }
            }
        })
    }

    private fun stageRuntimeAssetsAndRetryStatus(expected: PrivilegeState) {
        appendTerminalLog(activity.getString(R.string.log_deploying), TerminalLogLevel.INFO)
        ShellUtils.ensureAssets(activity, object : ShellUtils.OutputCallback {
            override fun onLine(line: String) {
                if (!activity.isDestroyed && ShellUtils.getPrivilegeState() === expected) {
                    appendTerminalLog(line)
                }
            }
            override fun onFinished(exitCode: Int) {
                assetCheckInProgress = false
                if (activity.isDestroyed || !isForeground || ShellUtils.getPrivilegeState() !== expected) return
                if (exitCode == 0) {
                    isDeployed = true
                    deployedForBackend = expected.backend
                    ensureWatchdogRunning(expected)
                    queryStatus()
                } else {
                    statusQueryFailed = true
                    appendTerminalLog(activity.getString(R.string.log_deploy_incomplete), TerminalLogLevel.ERROR)
                }
            }

            override fun onError(error: Throwable) {
                assetCheckInProgress = false
                if (activity.isDestroyed || !isForeground) return
                statusQueryFailed = true
                appendTerminalLog(
                    activity.getString(R.string.log_deploy_error, LanguageSettings.errorMessage(activity, error)),
                    TerminalLogLevel.ERROR,
                )
            }
        })
    }

    private fun acceptStatusResult(generation: Long, expected: PrivilegeState): Boolean {
        if (activity.isDestroyed || !isForeground || generation != statusQueryGeneration) return false
        statusQueryInProgress = false
        val current = ShellUtils.getPrivilegeState()
        applyPrivilegeState(current)
        return current === expected && current.isReady
    }

    private fun queryChannelOptions(band: RadioConfig.Band, widthMhz: Int) {
        val key = "${band.key}:$widthMhz"
        if (!isForeground || isBusy() || key == pendingChannelProfileKey || key == channelProfileKey) return
        val expected = ShellUtils.getPrivilegeState()
        if (!expected.isReady) return
        val cacheKey = "${expected.backend.name}:$key:${regulatoryState?.countryCode.orEmpty()}"
        val cached = channelCache[cacheKey]
        if (cached != null) {
            channelProfileKey = key
            deviceChannels = cached
            channelHint = if (cached.isEmpty()) activity.getString(R.string.hint_channel_empty) else null
            return
        }
        pendingChannelProfileKey = key
        channelHint = activity.getString(R.string.hint_channel_loading)
        val generation = ++channelQueryGeneration
        val output = StringBuilder()
        val command = LanguageSettings.coreCommand(
            activity,
            "channels --device --json --band ${band.key} --width $widthMhz",
        )
        ShellUtils.runCommand(command, object : ShellUtils.OutputCallback {
            override fun onLine(line: String) {
                output.append(line)
            }

            override fun onFinished(exitCode: Int) {
                if (!acceptChannels(generation, expected, key)) return
                pendingChannelProfileKey = null
                val parsed = if (exitCode == 0) parseDeviceChannelsJson(output.toString()) else null
                if (parsed == null) {
                    appendTerminalLog(
                        "[WARN] channels (${band.key}/${widthMhz} MHz) readback failed (code=$exitCode)",
                        TerminalLogLevel.WARN,
                    )
                    handleChannelQueryFailure(band, widthMhz, key)
                    return
                }
                val resolved = if (parsed.isEmpty() && band == RadioConfig.Band.BAND_6G) {
                    RadioConfig.getDefaultChannels(RadioConfig.Band.BAND_6G, widthMhz)
                } else {
                    parsed
                }
                channelCache[cacheKey] = resolved
                channelProfileKey = key
                deviceChannels = resolved
                channelHint = if (resolved.isEmpty()) activity.getString(R.string.hint_channel_empty) else null
            }

            override fun onError(error: Throwable) {
                if (acceptChannels(generation, expected, key)) {
                    pendingChannelProfileKey = null
                    handleChannelQueryFailure(band, widthMhz, key)
                }
            }
        })
    }

    private fun acceptChannels(generation: Long, expected: PrivilegeState, key: String): Boolean =
        !activity.isDestroyed &&
            generation == channelQueryGeneration &&
            expected === ShellUtils.getPrivilegeState() &&
            key == "${lastDraftBand.key}:$lastDraftWidth"

    private fun handleChannelQueryFailure(band: RadioConfig.Band, widthMhz: Int, key: String) {
        if (band == RadioConfig.Band.BAND_6G) {
            channelProfileKey = key
            deviceChannels = RadioConfig.getDefaultChannels(RadioConfig.Band.BAND_6G, widthMhz)
            channelHint = null
            return
        }
        channelProfileKey = null
        deviceChannels = null
        channelHint = activity.getString(R.string.hint_channel_unavailable)
    }

    private fun queryClients() {
        if (!isForeground || activity.isDestroyed || isBusy() || clientQueryInProgress) return
        if (runtimeStatus?.isRunning != true) return
        val expected = ShellUtils.getPrivilegeState()
        if (!expected.isReady || expected.uid != PrivilegeState.ROOT_UID || !isDeployed) {
            clearClientTelemetry(HotspotCardState.Status.ROOT_REQUIRED)
            return
        }
        val startedAt = SystemClock.elapsedRealtime()
        if (startedAt - lastClientRequestMs < CLIENT_QUERY_INTERVAL_MS) return
        lastClientRequestMs = startedAt
        clientQueryInProgress = true
        val generation = ++clientQueryGeneration
        val output = StringBuilder()
        ShellUtils.runCommand(
            LanguageSettings.coreCommand(activity, "clients --json"),
            object : ShellUtils.OutputCallback {
                override fun onLine(line: String) {
                    output.append(line).append('\n')
                }

                override fun onFinished(exitCode: Int) {
                    if (!acceptClientResult(generation, expected)) return
                    if (exitCode != 0) {
                        clearClientTelemetry(HotspotCardState.Status.UNAVAILABLE)
                        return
                    }
                    applyClientTelemetry(output.toString(), startedAt)
                }

                override fun onError(error: Throwable) {
                    if (acceptClientResult(generation, expected)) {
                        clearClientTelemetry(HotspotCardState.Status.UNAVAILABLE)
                    }
                }
            },
        )
    }

    private fun acceptClientResult(generation: Long, expected: PrivilegeState): Boolean {
        if (!isForeground || activity.isDestroyed || generation != clientQueryGeneration) return false
        clientQueryInProgress = false
        val current = ShellUtils.getPrivilegeState()
        if (current !== expected || !current.isReady || current.uid != PrivilegeState.ROOT_UID) {
            clearClientTelemetry(HotspotCardState.Status.ROOT_REQUIRED)
            return false
        }
        return true
    }

    private fun applyClientTelemetry(raw: String, startedAt: Long) {
        val parsed = parseClientTelemetryJson(raw)
        if (parsed == null) {
            clearClientTelemetry(HotspotCardState.Status.UNAVAILABLE)
            return
        }
        if (parsed.status != "ready") {
            val reason = when (parsed.status) {
                "root_required" -> HotspotCardState.Status.ROOT_REQUIRED
                "no_ap" -> HotspotCardState.Status.NO_AP
                else -> HotspotCardState.Status.UNAVAILABLE
            }
            clearClientTelemetry(reason)
            return
        }
        val now = SystemClock.elapsedRealtime()
        val wallAge = System.currentTimeMillis() - parsed.sampledAtMs
        val age = if (wallAge < -1000L) {
            HotspotCardState.MAX_AGE_MS
        } else {
            max(now - startedAt, max(0L, wallAge))
        }
        clientCards.update(parsed.peers, now, age)
        syncClientState()
    }

    private fun probeRegulatoryStateIfRoot(expected: PrivilegeState) {
        if (!expected.canUse6Ghz()) return
        if (regdomProbeIdentity === expected || regdomOpInProgress || isBusy()) return
        regdomProbeIdentity = expected
        val output = StringBuilder()
        ShellUtils.runCommand(
            RegulatoryUnlockHelper.buildProbeCommand(),
            object : ShellUtils.OutputCallback {
                override fun onLine(line: String) {
                    if (output.length < 4096) output.append(line).append('\n')
                }

                override fun onFinished(exitCode: Int) {
                    if (activity.isDestroyed || ShellUtils.getPrivilegeState() !== expected) return
                    if (exitCode == 0) {
                        val parsed = RegulatoryUnlockHelper.parseOutput(output.toString())
                        if (parsed != null && !regdomOpInProgress) {
                            val previousCc = regulatoryState?.countryCode
                            regulatoryState = parsed
                            if (previousCc != null && previousCc != parsed.countryCode) {
                                channelCache.clear()
                                channelProfileKey = null
                            }
                        }
                    }
                }

                override fun onError(error: Throwable) = Unit
            },
        )
    }

    private fun probePrivilegedRfChipIfRoot(expected: PrivilegeState) {
        if (!expected.isReady || expected.uid != PrivilegeState.ROOT_UID) return
        if (rfProbeIdentity === expected || rfProbeInProgress || isBusy()) return
        rfProbeInProgress = true
        rfProbeIdentity = expected
        val output = StringBuilder()
        ShellUtils.runCommand(
            "cat /sys/class/net/wlan0/device/uevent /sys/class/net/wlan2/device/uevent 2>/dev/null || true",
            object : ShellUtils.OutputCallback {
                override fun onLine(line: String) {
                    if (output.length < 4096) output.append(line).append('\n')
                }

                override fun onFinished(exitCode: Int) {
                    rfProbeInProgress = false
                    if (activity.isDestroyed || ShellUtils.getPrivilegeState() !== expected) return
                    val parsed = parsePrivilegedWlanChip(output.toString())
                    if (parsed != null) {
                        privilegedRfChip = parsed
                    }
                }

                override fun onError(error: Throwable) {
                    rfProbeInProgress = false
                }
            },
        )
    }

    private fun shouldTickControlClock(): Boolean =
        isForeground && !activity.isDestroyed &&
            (isBusy() || CONTROL.stopReadback() == ControlOperationState.StopReadback.PENDING)

    private fun syncControlTicker() {
        pollHandler.removeCallbacks(controlUiRunnable)
        if (shouldTickControlClock()) {
            pollHandler.postDelayed(controlUiRunnable, CONTROL_TICK_INTERVAL_MS)
        }
    }

    private fun shouldPollClients(): Boolean {
        val priv = ShellUtils.getPrivilegeState()
        return isForeground && !activity.isDestroyed && !isBusy() &&
            runtimeStatus?.isRunning == true &&
            priv.isReady && priv.uid == PrivilegeState.ROOT_UID && isDeployed
    }

    private fun syncClientPolling() {
        pollHandler.removeCallbacks(clientPollRunnable)
        if (shouldPollClients()) {
            pollHandler.post(clientPollRunnable)
        }
    }

    private fun invalidateRuntimeSnapshot() {
        statusQueryGeneration++
        statusQueryInProgress = false
        runtimeStatus = null
        statusQueryFailed = false
        pollHandler.removeCallbacks(clientPollRunnable)
    }

    private fun clearClientTelemetry(reason: HotspotCardState.Status) {
        clientQueryGeneration++
        clientQueryInProgress = false
        clientCards.clear(reason)
        syncClientState()
    }

    private fun syncClientState() {
        selectedPeer = clientCards.selected()
    }

    private fun syncControlSnapshot() {
        controlSnapshot = readControlSnapshot()
        syncControlTicker()
        syncClientPolling()
    }

    private fun postFeedback(message: String) {
        snackbarMessage = message
        snackbarVersion++
    }

    private fun appendTerminalLog(text: String?, level: TerminalLogLevel? = null) {
        if (text.isNullOrBlank()) return
        terminalLogs = terminalLogBuffer.append(text, level)
    }

    private fun formatDraftSummary(draft: RadioDraftState): String {
        val channelLabel = if (draft.primaryChannel == RadioDraftPolicy.AUTO_CHANNEL) "Auto" else "CH ${draft.primaryChannel}"
        return "${draft.band.displayName} · $channelLabel · ${draft.bandwidthMhz} MHz · ${draft.security.key}"
    }

    private fun logPrivilegeChangeIfNeeded(state: PrivilegeState) {
        val signature = "${state.backend}:${state.availability}:${state.uid}:${state.detail}"
        if (signature == lastLoggedPrivilegeSignature) return
        lastLoggedPrivilegeSignature = signature
        val channel = activity.getString(
            if (state.backend == PrivilegeState.Backend.ROOT) R.string.privilege_root
            else R.string.privilege_shizuku,
        )
        val line = if (state.isReady) {
            activity.getString(R.string.privilege_ready, channel, state.uid)
        } else {
            val avail = activity.getString(privilegeAvailabilityLabelRes(state.availability))
            activity.getString(R.string.privilege_status, channel, avail)
        }
        val level = when {
            state.isReady -> TerminalLogLevel.SUCCESS
            state.availability == PrivilegeState.Availability.CHECKING ||
                state.availability == PrivilegeState.Availability.UNCHECKED -> TerminalLogLevel.INFO
            state.availability == PrivilegeState.Availability.NEEDS_PERMISSION -> TerminalLogLevel.WARN
            else -> TerminalLogLevel.ERROR
        }
        appendTerminalLog("[*] $line", level)
        if (!state.detail.isNullOrBlank()) {
            appendTerminalLog(activity.getString(R.string.log_privilege_detail, state.detail), TerminalLogLevel.INFO)
        }
    }

    private fun logStatusObservation(status: RuntimeHotspotStatus, force: Boolean) {
        val signature = "${status.isRunning}:${status.band?.key}:${status.channel}:${status.bandwidthMhz}:" +
            "${status.frequencyMhz}:${status.securityKey}:${status.staConnected}:${status.staFrequencyMhz}"
        if (!force && signature == lastLoggedStatusSignature) return
        lastLoggedStatusSignature = signature
        lastLoggedStatusError = null
        val staNote = if (status.staConnected) {
            val freqPart = status.staFrequencyMhz?.let { " ${it} MHz" }.orEmpty()
            " · STA=on$freqPart"
        } else ""
        if (status.isRunning) {
            val bandPart = status.band?.displayName ?: "--"
            val chPart = status.channel?.let { "CH $it" } ?: "CH --"
            val widthPart = status.bandwidthMhz?.let { "$it MHz" } ?: "-- MHz"
            val freqPart = status.frequencyMhz?.let { "$it MHz" } ?: "--"
            val secPart = status.securityKey ?: "--"
            appendTerminalLog(
                "[OK] status: running=true · $bandPart · $chPart · $widthPart · $freqPart · $secPart$staNote",
                TerminalLogLevel.SUCCESS,
            )
        } else {
            appendTerminalLog(
                "[*] status: running=false (idle)$staNote",
                TerminalLogLevel.INFO,
            )
        }
    }

    private fun logStatusQueryError(errorKey: String, detail: String, force: Boolean) {
        if (!force && errorKey == lastLoggedStatusError) return
        lastLoggedStatusError = errorKey
        appendTerminalLog("[!] status: $detail", TerminalLogLevel.ERROR)
    }

    companion object {
        private const val SHIZUKU_REQ_CODE = 1001
        private const val STAMP_MISMATCH_EXIT_CODE = 42
        private const val CONTROL_TICK_INTERVAL_MS = 1000L
        private const val STATUS_POLL_INTERVAL_MS = 15000L
        private const val CLIENT_EXPIRE_INTERVAL_MS = 250L
        private const val CLIENT_QUERY_INTERVAL_MS = 1000L

        private val CONTROL = ControlOperationState()
        private var observedShizukuBinder: IBinder? = null

        private fun readControlSnapshot(): ControlSnapshot = ControlSnapshot(
            busy = CONTROL.isBusy(),
            kind = CONTROL.kind(),
            phase = CONTROL.phase(),
            outcome = CONTROL.outcome(),
            failure = CONTROL.failure(),
            exitCode = CONTROL.exitCode(),
            stopReadback = CONTROL.stopReadback(),
        )
    }
}
