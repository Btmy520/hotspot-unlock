package com.btmy.wifi7hotspot;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * Owns privilege discovery, session selection, and serialized privileged execution.
 * 中文：负责权限发现、会话通道选择及串行化特权命令执行。
 */
public final class ShellUtils {
    private static final long AUTH_TIMEOUT_MS = 20000;
    static final long COMMAND_TIMEOUT_MS = 30000;
    // Covers startup, bounded DFS/CSA channel correction, and fast-fail verification.
    static final long HOTSPOT_APPLY_TIMEOUT_MS = 120000;
    static final String ASSET_STAMP_PATH = "/data/local/tmp/.wifi7_asset_stamp";
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static PrivilegeState state = new PrivilegeState(PrivilegeState.Backend.SHIZUKU,
            PrivilegeState.Availability.UNCHECKED, PrivilegeState.UNKNOWN_UID, "");
    private static ShellSession session;
    private static volatile String cachedAssetStamp;

    private ShellUtils() {}

    /**
     * Command output stream and terminal completion callbacks, delivered on the main thread.
     * 中文：命令逐行输出及唯一终态结果的回调接口，所有回调均在主线程派发。
     */
    public interface OutputCallback {
        /** Receives one non-empty stdout/stderr output line. 中文：接收一条非空标准输出/错误输出行。 */
        void onLine(String line);
        /** Receives the process exit code when execution finishes normally. 中文：命令正常结束时接收退出码。 */
        void onFinished(int exitCode);
        /** Receives the failure cause if execution or transport fails. 中文：命令执行或传输异常时接收错误对象。 */
        void onError(Throwable error);
    }

    /**
     * Callback receiving the selected privilege channel's immutable state on the main thread.
     * 中文：在主线程接收所选特权通道不可变状态快照的回调接口。
     */
    public interface PrivilegeCallback {
        /** Invoked with the latest immutable {@link PrivilegeState}. 中文：当权限状态更新或查询完成时回调最新快照。 */
        void onState(PrivilegeState state);
    }

    /**
     * Checks whether the Shizuku binder service responds without requesting authorization.
     * 中文：检测 Shizuku Binder 服务是否在线，不触发权限申请弹窗。
     */
    public static boolean isShizukuAvailable() {
        try {
            return Shizuku.pingBinder();
        } catch (RuntimeException error) {
            return false;
        }
    }

    /**
     * Checks whether the app already holds Shizuku permission without showing a dialog.
     * 中文：检查应用是否已获得 Shizuku 授权，不弹出授权对话框。
     */
    public static boolean hasShizukuPermission() {
        try {
            return isShizukuAvailable()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException error) {
            return false;
        }
    }

    /**
     * Requests Shizuku authorization in response to an explicit user action.
     * 中文：响应用户显式操作发起 Shizuku 权限授权请求。
     */
    public static void requestShizukuPermission(int requestCode) {
        Shizuku.requestPermission(requestCode);
    }

    /**
     * Returns the current privilege state, invalidating dead sessions or revoked Shizuku grants.
     * 中文：返回当前权限状态，并在会话断开或 Shizuku 授权撤销时将其标记为失效。
     */
    public static synchronized PrivilegeState getPrivilegeState() {
        if (state.isReady()) {
            if (state.backend == PrivilegeState.Backend.SHIZUKU && !hasShizukuPermission()) {
                replaceState(state.backend, PrivilegeState.Availability.DISCONNECTED, "");
            } else if (session == null || !session.isOpen()) {
                replaceState(state.backend, PrivilegeState.Availability.DISCONNECTED, "");
            }
        }
        return state;
    }

    private static void replaceState(PrivilegeState.Backend backend,
            PrivilegeState.Availability availability, String detail) {
        if (session != null) session.close();
        session = null;
        state = new PrivilegeState(backend, availability, PrivilegeState.UNKNOWN_UID, detail);
    }

    /**
     * Invalidates any active Shizuku session so a service restart cannot keep an old identity.
     * 中文：使当前 Shizuku 会话失效，确保服务重启后不会沿用旧身份。
     */
    public static synchronized void invalidateShizukuSession() {
        if (state.backend == PrivilegeState.Backend.SHIZUKU) {
            replaceState(state.backend, PrivilegeState.Availability.DISCONNECTED, "");
        }
    }

    /**
     * Records a denied Shizuku dialog without immediately triggering a new request.
     * 中文：记录 Shizuku 授权被拒绝状态，不立即重新发起授权请求。
     */
    public static synchronized void recordShizukuDenial() {
        if (state.backend == PrivilegeState.Backend.SHIZUKU) {
            replaceState(state.backend, PrivilegeState.Availability.DENIED, "");
        }
    }

    /**
     * Refreshes an existing Shizuku grant only; Root authorization is never retried here.
     * 中文：仅刷新已有 Shizuku 授权状态，此处绝不会自动重试 Root 授权。
     */
    public static void refreshPrivilege(PrivilegeCallback callback) {
        PrivilegeState current = getPrivilegeState();
        boolean shizukuGrantedNow = current.backend == PrivilegeState.Backend.SHIZUKU
                && hasShizukuPermission();
        if (current.backend == PrivilegeState.Backend.SHIZUKU
                && !current.isReady()
                && current.availability != PrivilegeState.Availability.CHECKING
                && (shizukuGrantedNow
                    || (current.availability != PrivilegeState.Availability.DENIED
                        && current.availability != PrivilegeState.Availability.TIMED_OUT
                        && current.availability != PrivilegeState.Availability.FAILED))) {
            selectBackend(current.backend, callback);
        } else {
            MAIN_HANDLER.post(() -> callback.onState(getPrivilegeState()));
        }
    }

    /**
     * Restores and verifies the user's persisted backend (Root or Shizuku) on startup
     * without tearing down an already-verified session for the same backend.
     * 中文：在应用启动时恢复并校验用户持久化的通道偏好（Root 或 Shizuku），
     * 若同通道会话已就绪或正在校验则不中断复用。
     */
    public static synchronized void restorePreferredBackend(PrivilegeState.Backend preferred,
            PrivilegeCallback callback) {
        if (preferred == null) {
            refreshPrivilege(callback);
            return;
        }
        PrivilegeState current = getPrivilegeState();
        if (current.backend == preferred
                && (current.isReady() || current.availability == PrivilegeState.Availability.CHECKING)) {
            MAIN_HANDLER.post(() -> callback.onState(getPrivilegeState()));
            return;
        }
        selectBackend(preferred, callback);
    }

    /**
     * Selects a privilege backend and verifies a real child process UID before publishing READY.
     * 中文：切换所选特权通道，并在校验真实子进程 UID 后才发布 READY 状态。
     */
    public static synchronized void selectBackend(PrivilegeState.Backend backend,
            PrivilegeCallback callback) {
        replaceState(backend, PrivilegeState.Availability.CHECKING, "");
        if (backend == PrivilegeState.Backend.SHIZUKU && !hasShizukuPermission()) {
            replaceState(backend, isShizukuAvailable()
                    ? PrivilegeState.Availability.NEEDS_PERMISSION
                    : PrivilegeState.Availability.UNAVAILABLE, "");
            MAIN_HANDLER.post(() -> callback.onState(getPrivilegeState()));
            return;
        }
        final PrivilegeState request = state;
        MAIN_HANDLER.post(() -> callback.onState(getPrivilegeState()));
        EXECUTOR.execute(() -> probePrivilege(request, callback));
    }

    /**
     * Immediately terminates any in-flight command by closing the session, then reconnects the backend.
     * 中文：通过关闭当前会话立即中止正在执行的命令，随后重新连接同一特权通道。
     */
    public static synchronized void cancelActiveAndReconnect(PrivilegeCallback callback) {
        PrivilegeState.Backend backend = state.backend;
        if (backend == PrivilegeState.Backend.SHIZUKU && !hasShizukuPermission()) {
            replaceState(backend, isShizukuAvailable()
                    ? PrivilegeState.Availability.NEEDS_PERMISSION
                    : PrivilegeState.Availability.UNAVAILABLE, "");
            MAIN_HANDLER.post(() -> callback.onState(getPrivilegeState()));
            return;
        }
        replaceState(backend, PrivilegeState.Availability.CHECKING, "");
        final PrivilegeState request = state;
        EXECUTOR.execute(() -> probePrivilege(request, callback));
    }

    /**
     * Computes a deterministic content hash of bundled wifi7core + binderbridge.dex to trigger redeploys.
     * 中文：计算内置 wifi7core 与 binderbridge.dex 的确定性内容摘要，确保 APK 更新后强制重新部署。
     */
    public static String assetStamp(Context context) {
        String existing = cachedAssetStamp;
        if (existing != null) return existing;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            Context app = context.getApplicationContext();
            String[] fingerprinted = {"wifi7core", "binderbridge.dex"};
            byte[] buffer = new byte[8192];
            for (String asset : fingerprinted) {
                try (InputStream source = app.getAssets().open(asset)) {
                    int count;
                    while ((count = source.read(buffer)) != -1) {
                        digest.update(buffer, 0, count);
                    }
                }
            }
            byte[] hash = digest.digest();
            StringBuilder hex = new StringBuilder(32);
            for (int i = 0; i < 16 && i < hash.length; i++) {
                hex.append(String.format(Locale.ROOT, "%02x", hash[i] & 0xff));
            }
            cachedAssetStamp = hex.toString();
            return cachedAssetStamp;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static ShellSession startSession(PrivilegeState.Backend backend) throws Exception {
        if (backend == PrivilegeState.Backend.ROOT) {
            Process process = new ProcessBuilder("su", "-c", "exec 2>&1; exec sh")
                    .redirectErrorStream(true).start();
            return new ShellSession(process.getInputStream(), process.getOutputStream(), process::destroyForcibly);
        }
        if (!hasShizukuPermission()) throw new SecurityException("Shizuku permission unavailable");
        // The bundled SDK has no Shizuku.newProcess facade. Its bundled AIDL
        // still exposes the process service; use that typed interface directly.
        IShizukuService service = IShizukuService.Stub.asInterface(Shizuku.getBinder());
        IRemoteProcess process = service.newProcess(
                new String[]{"sh", "-c", "exec 2>&1; exec sh"}, null, null);
        try {
            return new ShellSession(
                    new ParcelFileDescriptor.AutoCloseInputStream(process.getInputStream()),
                    new ParcelFileDescriptor.AutoCloseOutputStream(process.getOutputStream()),
                    () -> {
                        try {
                            process.destroy();
                        } catch (android.os.RemoteException error) {
                            throw new IllegalStateException("Shizuku process disconnected", error);
                        }
                    });
        } catch (Exception error) {
            try {
                process.destroy();
            } catch (android.os.RemoteException cleanupError) {
                error.addSuppressed(cleanupError);
            }
            throw error;
        }
    }

    private static void probePrivilege(PrivilegeState request, PrivilegeCallback callback) {
        ShellSession candidate = null;
        StringBuilder identity = new StringBuilder();
        PrivilegeState result;
        try {
            synchronized (ShellUtils.class) {
                if (state != request) return;
            }
            candidate = startSession(request.backend);
            int code = candidate.execute("id -u", AUTH_TIMEOUT_MS, line -> {
                if (identity.length() < 2048) identity.append(line).append('\n');
            });
            int uid = Integer.parseInt(identity.toString().trim());
            if (code != 0 || !PrivilegeState.acceptsUid(request.backend, uid)) {
                throw new SecurityException("Unexpected execution UID: " + uid);
            }
            result = new PrivilegeState(request.backend, PrivilegeState.Availability.READY, uid, "");
        } catch (Exception error) {
            PrivilegeState.Availability availability = PrivilegeState.Availability.FAILED;
            String detail = identity.toString().trim() + " " + error.getMessage();
            String lower = detail.toLowerCase(Locale.ROOT);
            if (error instanceof ShellSession.CommandTimeoutException) {
                availability = PrivilegeState.Availability.TIMED_OUT;
            } else if (error instanceof SecurityException || lower.contains("denied")
                    || lower.contains("not allowed")) {
                availability = PrivilegeState.Availability.DENIED;
            } else if (candidate == null && request.backend == PrivilegeState.Backend.ROOT
                    && error instanceof IOException) {
                availability = PrivilegeState.Availability.UNAVAILABLE;
            }
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            result = new PrivilegeState(request.backend, availability, PrivilegeState.UNKNOWN_UID, detail.trim());
        }
        synchronized (ShellUtils.class) {
            if (state != request) {
                if (candidate != null) candidate.close();
                return;
            }
            if (result.isReady()) session = candidate;
            else if (candidate != null) candidate.close();
            state = result;
        }
        MAIN_HANDLER.post(() -> callback.onState(getPrivilegeState()));
    }

    private static synchronized ShellSession requireSession(PrivilegeState expected) throws IOException {
        if (getPrivilegeState() != expected || !expected.isReady()) {
            throw new IOException("Privilege channel changed or is unavailable");
        }
        return session;
    }

    private static synchronized void invalidateFailedSession(PrivilegeState expected, Exception error) {
        if (state == expected && (session == null || !session.isOpen())) {
            replaceState(expected.backend, error instanceof ShellSession.CommandTimeoutException
                    ? PrivilegeState.Availability.TIMED_OUT : PrivilegeState.Availability.DISCONNECTED,
                    error.getMessage());
        }
    }

    /**
     * Executes a shell command on the captured privileged channel with the default timeout; no unprivileged fallback.
     * 中文：在当前已捕获的特权通道上使用默认超时执行命令，不提供非特权回退。
     */
    public static void runCommand(String command, OutputCallback callback) {
        runCommand(command, COMMAND_TIMEOUT_MS, callback);
    }

    /**
     * Executes a shell command on the captured privileged channel with a caller-specified deadline (e.g. DFS/CAC).
     * 中文：在当前已捕获的特权通道上使用调用方指定的超时时间执行命令（如 DFS/CAC 启动）。
     */
    public static void runCommand(String command, long timeoutMs, OutputCallback callback) {
        final PrivilegeState expected = getPrivilegeState();
        EXECUTOR.execute(() -> {
            try {
                // Execute inside ShellSession's existing subshell with stdin closed instead of forking an extra sh -c.
                int code = requireSession(expected).execute("{\n" + command + "\n} </dev/null", timeoutMs,
                        line -> postLine(callback, line));
                MAIN_HANDLER.post(() -> callback.onFinished(code));
            } catch (Exception error) {
                invalidateFailedSession(expected, error);
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
                MAIN_HANDLER.post(() -> callback.onError(error));
            }
        });
    }

    /**
     * Deploys all required runtime assets in one batched shell transaction and AOT-compiles binderbridge.dex.
     * 中文：通过单次批量 Shell 事务部署所需运行资产，并对 binderbridge.dex 进行 AOT 预编译。
     */
    public static void ensureAssets(Context context, OutputCallback callback) {
        final Context application = LanguageSettings.wrap(context.getApplicationContext());
        final PrivilegeState expected = getPrivilegeState();
        EXECUTOR.execute(() -> {
            try {
                String[] assets = (expected.backend == PrivilegeState.Backend.SHIZUKU
                        && expected.uid == PrivilegeState.SHELL_UID)
                        ? new String[]{"wifi7core", "binderbridge.dex", "wifi7.sh", "test_6g_unlock.sh", "shizuku_watchdog.sh"}
                        : new String[]{"wifi7core", "binderbridge.dex", "wifi7.sh", "test_6g_unlock.sh"};
                StringBuilder batch = new StringBuilder(1_400_000);
                batch.append("set -e\n");
                String token = UUID.randomUUID().toString().replace("-", "");
                StringBuilder cleanupTemps = new StringBuilder();
                byte[] buffer = new byte[16384];
                for (int i = 0; i < assets.length; i++) {
                    String asset = assets[i];
                    postLine(callback, application.getString(R.string.log_deploy_asset, asset));
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    try (InputStream source = application.getAssets().open(asset)) {
                        int count;
                        while ((count = source.read(buffer)) != -1) bytes.write(buffer, 0, count);
                    }
                    String destination = "/data/local/tmp/" + asset;
                    String temporary = destination + "." + token + "." + i + ".tmp";
                    String delimiter = "WIFI7_ASSET_" + token + "_" + i;
                    if (cleanupTemps.length() > 0) cleanupTemps.append(' ');
                    cleanupTemps.append(ShellSession.quote(temporary));
                    batch.append("base64 -d > ").append(ShellSession.quote(temporary))
                            .append(" <<'").append(delimiter).append("'\n")
                            .append(Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP))
                            .append('\n').append(delimiter).append('\n')
                            .append("chmod 755 ").append(ShellSession.quote(temporary)).append('\n')
                            .append("mv -f ").append(ShellSession.quote(temporary)).append(' ')
                            .append(ShellSession.quote(destination)).append('\n');
                }
                String stamp = assetStamp(application);
                if (!stamp.isEmpty()) {
                    String stampTemp = ASSET_STAMP_PATH + "." + token + ".stamp.tmp";
                    if (cleanupTemps.length() > 0) cleanupTemps.append(' ');
                    cleanupTemps.append(ShellSession.quote(stampTemp));
                    batch.append("printf '%s\\n' ").append(ShellSession.quote(stamp))
                            .append(" > ").append(ShellSession.quote(stampTemp)).append('\n')
                            .append("chmod 644 ").append(ShellSession.quote(stampTemp)).append('\n')
                            .append("mv -f ").append(ShellSession.quote(stampTemp)).append(' ')
                            .append(ShellSession.quote(ASSET_STAMP_PATH)).append('\n');
                }
                // Pre-compile binderbridge.dex to native ARM64 .odex (~3.7x faster app_process calls).
                batch.append("mkdir -p /data/local/tmp/oat/arm64 2>/dev/null || true\n")
                        .append("(/apex/com.android.art/bin/dex2oat64 --dex-file=/data/local/tmp/binderbridge.dex ")
                        .append("--oat-file=/data/local/tmp/oat/arm64/binderbridge.odex --instruction-set=arm64 ")
                        .append("--compiler-filter=speed >/dev/null 2>&1 || dex2oat ")
                        .append("--dex-file=/data/local/tmp/binderbridge.dex ")
                        .append("--oat-file=/data/local/tmp/oat/arm64/binderbridge.odex --instruction-set=arm64 ")
                        .append("--compiler-filter=speed >/dev/null 2>&1 || true)\n");
                String fullScript = "set -e\ntrap "
                        + ShellSession.quote("rm -f " + cleanupTemps) + " EXIT\n" + batch;
                int code = requireSession(expected).execute(fullScript, COMMAND_TIMEOUT_MS,
                        line -> postLine(callback, line));
                if (code != 0) {
                    throw new IOException(application.getString(R.string.log_deploy_asset_warn, "bundle", code));
                }
                postLine(callback, application.getString(R.string.log_deploy_success));
                MAIN_HANDLER.post(() -> callback.onFinished(0));
            } catch (Exception error) {
                invalidateFailedSession(expected, error);
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
                MAIN_HANDLER.post(() -> callback.onError(error));
            }
        });
    }

    /**
     * Deploys the root-private MLO control assets into /data/adb/hu-mlo; direct Root only.
     * 中文：将 Root 私有 MLO 控制资产部署至 /data/adb/hu-mlo，仅允许直连 Root 通道。
     */
    public static void ensureMloAssets(Context context, OutputCallback callback) {
        final Context application = LanguageSettings.wrap(context.getApplicationContext());
        final PrivilegeState expected = getPrivilegeState();
        if (!expected.canUseMloActivation()) {
            MAIN_HANDLER.post(() -> callback.onError(new SecurityException("Direct Root is required")));
            return;
        }
        EXECUTOR.execute(() -> {
            try {
                createPrivateMloDirectory(expected);
                deployAssetTo(application, expected, "mlo-control.sh", "/data/adb/hu-mlo", 0700, callback);
                deployAssetTo(application, expected, "hu-mlo-kernel-read", "/data/adb/hu-mlo", 0700, callback);
                postLine(callback, application.getString(R.string.log_deploy_success));
                MAIN_HANDLER.post(() -> callback.onFinished(0));
            } catch (Exception error) {
                invalidateFailedSession(expected, error);
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
                MAIN_HANDLER.post(() -> callback.onError(error));
            }
        });
    }

    private static void createPrivateMloDirectory(PrivilegeState expected) throws Exception {
        String script = "set -e\nmkdir -p /data/adb/hu-mlo\nchmod 700 /data/adb/hu-mlo"
                + "\nchown root:root /data/adb/hu-mlo";
        int code = requireSession(expected).execute(script, COMMAND_TIMEOUT_MS, line -> { });
        if (code != 0) throw new IOException("Unable to prepare the private MLO directory");
    }

    private static void deployAssetTo(Context context, PrivilegeState expected, String asset,
            String directory, int mode, OutputCallback callback) throws Exception {
        postLine(callback, context.getString(R.string.log_deploy_asset, asset));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream source = context.getAssets().open(asset)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = source.read(buffer)) != -1) bytes.write(buffer, 0, count);
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        String destination = directory + "/" + asset;
        String temporary = destination + "." + token + ".tmp";
        String delimiter = "WIFI7_ASSET_" + token;
        String encoded = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
        String script = "set -e\ntrap " + ShellSession.quote("rm -f " + ShellSession.quote(temporary))
                + " EXIT\nbase64 -d > " + ShellSession.quote(temporary) + " <<'" + delimiter + "'\n"
                + encoded + "\n" + delimiter + "\nchmod " + Integer.toOctalString(mode) + " "
                + ShellSession.quote(temporary) + "\nmv -f " + ShellSession.quote(temporary) + " "
                + ShellSession.quote(destination);
        int code = requireSession(expected).execute(script, COMMAND_TIMEOUT_MS,
                line -> postLine(callback, line));
        if (code != 0) throw new IOException(context.getString(R.string.log_deploy_asset_warn, asset, code));
    }

    private static void postLine(OutputCallback callback, String line) {
        if (!line.isEmpty()) MAIN_HANDLER.post(() -> callback.onLine(line));
    }
}
