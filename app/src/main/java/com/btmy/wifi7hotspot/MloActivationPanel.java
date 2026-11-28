package com.btmy.wifi7hotspot;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.text.DateFormat;
import java.util.Date;

/**
 * Root-only single-link AP MLD control panel. Native ENABLED is never shown as multi-link success.
 * 中文：仅限 Root 的单链路 AP MLD 控制面板，底层 ENABLED 状态绝不会显示为多链路成功。
 */
public final class MloActivationPanel {
    /**
     * Activity lifecycle and concurrency callbacks required by {@link MloActivationPanel}.
     * 中文：{@link MloActivationPanel} 所需的 Activity 生命周期与并发互斥回调接口。
     */
    public interface Host {
        /**
         * Returns whether the hosting Activity is currently in the foreground.
         * 中文：返回宿主 Activity 当前是否处于前台。
         */
        boolean isForeground();
        /**
         * Returns whether another privileged operation is currently running.
         * 中文：返回当前是否存在其他正在执行的特权操作。
         */
        boolean hasOtherOperation();
        /**
         * Notifies the host that an MLO activation action has started.
         * 中文：通知宿主一次 MLO 激活操作已启动。
         */
        void onActivationStarted();
        /**
         * Notifies the host that the active MLO activation action has finished.
         * 中文：通知宿主当前 MLO 激活操作已结束。
         */
        void onActivationFinished();
    }

    private static final MloActivationState STATE = new MloActivationState();
    private final Activity activity;
    private final Host host;
    private final Button start, stop, status, copy;
    private final TextView statusText, resultText;
    private final ProgressBar progress;

    /**
     * Binds MLO activation controls and click listeners within the host Activity.
     * 中文：在宿主 Activity 中绑定 MLO 激活控件与点击监听器。
     */
    public MloActivationPanel(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        start = activity.findViewById(R.id.btn_mlo_activation_start);
        stop = activity.findViewById(R.id.btn_mlo_activation_stop);
        status = activity.findViewById(R.id.btn_mlo_activation_status);
        copy = activity.findViewById(R.id.btn_mlo_activation_copy);
        statusText = activity.findViewById(R.id.tv_mlo_activation_status);
        resultText = activity.findViewById(R.id.tv_mlo_activation_result);
        progress = activity.findViewById(R.id.progress_mlo_activation);
        start.setOnClickListener(view -> run(MloActivationRequest.Action.START));
        stop.setOnClickListener(view -> run(MloActivationRequest.Action.STOP));
        status.setOnClickListener(view -> run(MloActivationRequest.Action.STATUS));
        copy.setOnClickListener(view -> copy());
    }

    /**
     * Returns whether an MLO activation action is currently in progress.
     * 中文：返回当前是否有 MLO 激活操作正在执行。
     */
    public static boolean isBusy() { return STATE.isBusy(); }

    /**
     * Updates the observed privilege identity and expires stale evidence on change.
     * 中文：更新观察到的权限身份，身份变更时使旧快照失效。
     */
    public void observeIdentity(PrivilegeState state) { STATE.observeIdentity(state); }

    /**
     * Invalidates the cached activation snapshot and clears displayed evidence.
     * 中文：使缓存的激活快照失效并清除已展示的证据。
     */
    public void expireSnapshot() { STATE.expire(); }

    private boolean foreground() { return !activity.isDestroyed() && host.isForeground(); }

    private boolean available() {
        return foreground() && !STATE.isBusy() && !host.hasOtherOperation()
                && MloActivationState.authorized(ShellUtils.getPrivilegeState());
    }

    private void run(MloActivationRequest.Action action) {
        if (!available()) return;
        final MloActivationRequest request = new MloActivationRequest(action);
        final long token = STATE.begin(ShellUtils.getPrivilegeState(), host.hasOtherOperation(), foreground(), action);
        host.onActivationStarted();
        render();
        ShellUtils.ensureMloAssets(activity, new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) { /* Deployment output is not link evidence. */ }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(token)) return;
                if (!STATE.prepared(token, ShellUtils.getPrivilegeState(), foreground(), exitCode == 0)) {
                    finished();
                    return;
                }
                render();
                execute(token, request);
            }
            @Override public void onError(Throwable error) {
                if (STATE.failed(token, ShellUtils.getPrivilegeState(), foreground())) finished();
            }
        });
    }

    private void execute(long token, MloActivationRequest request) {
        final String[] lastJson = {null};
        ShellUtils.runCommand(request.command(), request.timeoutMs(), new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) {
                String trimmed = line.trim();
                if (trimmed.startsWith("{") && trimmed.endsWith("}")) lastJson[0] = trimmed;
            }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(token)) return;
                MloActivationReport report = null;
                if (lastJson[0] != null) {
                    try { report = MloActivationJson.parse(lastJson[0]); }
                    catch (Exception ignored) { /* Invalid output never becomes evidence. */ }
                }
                if (STATE.complete(token, ShellUtils.getPrivilegeState(), foreground(), report, exitCode,
                        System.currentTimeMillis())) finished();
            }
            @Override public void onError(Throwable error) {
                if (STATE.failed(token, ShellUtils.getPrivilegeState(), foreground())) finished();
            }
        });
    }

    private void finished() {
        if (activity.isDestroyed()) return;
        host.onActivationFinished();
        render();
    }

    /**
     * Refreshes button availability, progress visibility, and activation status/result text.
     * 中文：刷新按钮可用状态、进度条可见性以及激活状态与结果展示文本。
     */
    public void render() {
        if (activity.isDestroyed()) return;
        PrivilegeState privilege = ShellUtils.getPrivilegeState();
        STATE.observeIdentity(privilege);
        boolean enabled = available();
        start.setEnabled(enabled);
        stop.setEnabled(enabled);
        status.setEnabled(enabled);
        copy.setEnabled(enabled && STATE.report() != null);
        progress.setVisibility(STATE.isBusy() ? View.VISIBLE : View.GONE);
        MloActivationReport report = STATE.report();
        if (report == null) {
            int message;
            switch (STATE.status()) {
                case PREPARING: message = R.string.mlo_activation_preparing; break;
                case RUNNING: message = R.string.mlo_activation_busy; break;
                case FAILED: message = R.string.mlo_activation_failed; break;
                case EXPIRED: message = R.string.mlo_activation_idle; break;
                default: message = MloActivationState.authorized(privilege)
                        ? R.string.mlo_activation_idle : R.string.mlo_activation_root_required;
            }
            statusText.setText(message);
            resultText.setText("");
            return;
        }
        String time = DateFormat.getTimeInstance(DateFormat.SHORT,
                activity.getResources().getConfiguration().getLocales().get(0))
                .format(new Date(STATE.capturedAtMs()));
        statusText.setText(activity.getString(R.string.mlo_activation_snapshot, time));
        resultText.setText(describe(report));
    }

    private String describe(MloActivationReport report) {
        if (!report.successful()) {
            if ("ownership_unknown".equals(report.status)) return text(R.string.mlo_activation_ownership);
            return text(R.string.mlo_activation_failed) + "\n"
                    + activity.getString(R.string.mlo_activation_error,
                            report.error == null ? "unknown" : report.error,
                            report.detail == null ? "unknown" : report.detail);
        }
        if ("stopped".equals(report.status)) return text(R.string.mlo_activation_stopped);
        if ("no_ap".equals(report.status)) return text(R.string.mlo_activation_no_ap);
        StringBuilder summary = new StringBuilder(text(R.string.mlo_activation_started));
        summary.append('\n').append(activity.getString(R.string.mlo_activation_ssid, report.ssid));
        summary.append('\n').append(activity.getString(R.string.mlo_activation_password, report.password));
        summary.append('\n').append(activity.getString(R.string.mlo_activation_interface,
                report.iface, report.ifindex, report.wiphy));
        summary.append('\n').append(activity.getString(R.string.mlo_activation_native, report.nativeState));
        if (report.kernelLinkPresent) {
            summary.append('\n').append(activity.getString(R.string.mlo_activation_kernel,
                    text(R.string.mlo_value_true), value(report.kernelFrequencyMhz),
                    value(report.kernelWidthEnum), value(report.kernelCenter1Mhz)));
        } else {
            summary.append('\n').append(text(R.string.mlo_activation_kernel_missing));
        }
        return summary.append("\n\n").append(text(R.string.mlo_activation_dual_limit)).toString();
    }

    private String value(Integer value) { return value == null ? "null" : String.valueOf(value); }

    private String text(int resource) { return activity.getString(resource); }

    private void copy() {
        STATE.observeIdentity(ShellUtils.getPrivilegeState());
        if (!available() || STATE.report() == null) { render(); return; }
        try {
            String data = MloActivationJson.export(STATE.report());
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) throw new IllegalStateException("Clipboard unavailable");
            clipboard.setPrimaryClip(ClipData.newPlainText(text(R.string.mlo_activation_title), data));
            Toast.makeText(activity, R.string.mlo_activation_copied, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
            Toast.makeText(activity, R.string.capabilities_copy_failed, Toast.LENGTH_SHORT).show();
        }
    }
}
