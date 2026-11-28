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
 * Root-owned saved configuration snapshots panel; no restore or AP lifecycle operations.
 * 中文：由 Root 管理的配置检查点面板，仅支持快照创建/查看/比对/丢弃，不执行恢复或热点启停操作。
 */
public final class CheckpointPanel {
    /**
     * Activity host callbacks coordinating foreground state and operation mutual exclusion.
     * 中文：宿主页面回调接口，用于协调前台可见性状态与其他操作的互斥锁。
     */
    public interface Host {
        /** Returns whether the host Activity is currently in the foreground. 中文：返回宿主页面当前是否处于前台。 */
        boolean isForeground();
        /** Returns whether another exclusive operation is running. 中文：返回当前是否有其他互斥操作正在进行。 */
        boolean hasOtherOperation();
        /** Notifies the host that a checkpoint operation has started. 中文：通知宿主检查点操作已开始。 */
        void onCheckpointStarted();
        /** Notifies the host that the checkpoint operation has finished. 中文：通知宿主检查点操作已结束。 */
        void onCheckpointFinished();
    }
    private static final CheckpointState STATE = new CheckpointState();
    private static final long COMMAND_TIMEOUT_MS = 45000;
    private final Activity activity;
    private final Host host;
    private final Button create, inspect, check, discard, copy;
    private final TextView status, result;
    private final ProgressBar progress;
    /**
     * Binds checkpoint UI views and button listeners to the given Activity and host callbacks.
     * 中文：将检查点界面控件及按钮点击事件绑定到指定 Activity 与宿主回调。
     */
    public CheckpointPanel(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        create = activity.findViewById(R.id.btn_checkpoint_create);
        inspect = activity.findViewById(R.id.btn_checkpoint_status);
        check = activity.findViewById(R.id.btn_checkpoint_check);
        discard = activity.findViewById(R.id.btn_checkpoint_discard);
        copy = activity.findViewById(R.id.btn_checkpoint_copy);
        status = activity.findViewById(R.id.tv_checkpoint_status);
        result = activity.findViewById(R.id.tv_checkpoint_result);
        progress = activity.findViewById(R.id.progress_checkpoint);
        create.setOnClickListener(view -> start("create"));
        inspect.setOnClickListener(view -> start("status"));
        check.setOnClickListener(view -> start("check"));
        discard.setOnClickListener(view -> start("discard"));
        copy.setOnClickListener(view -> copy());
    }
    /** Returns whether a process-wide checkpoint operation is currently running. 中文：返回当前是否有全局检查点操作正在运行。 */
    public static boolean isBusy() { return STATE.isBusy(); }
    /**
     * Updates the observed privilege identity and expires stale snapshots on change.
     * 中文：同步当前权限身份，若身份发生变化则使已有检查点快照立即失效。
     */
    public void observeIdentity(PrivilegeState state) { STATE.observeIdentity(state); }
    /** Invalidates the currently displayed checkpoint snapshot. 中文：使当前展示的检查点快照立即过期。 */
    public void expireSnapshot() { STATE.expire(); }
    private boolean foreground() { return !activity.isDestroyed() && host.isForeground(); }
    private boolean available() { return foreground() && !STATE.isBusy() && !host.hasOtherOperation() && CheckpointState.authorized(ShellUtils.getPrivilegeState()); }
    private void start(String operation) {
        if (!available()) return;
        long request = STATE.begin(ShellUtils.getPrivilegeState(), host.hasOtherOperation(), foreground(), operation);
        host.onCheckpointStarted();
        render();
        ShellUtils.ensureAssets(activity, new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) { /* Deployment messages are not checkpoint evidence. */ }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(request)) return;
                if (!STATE.prepared(request, ShellUtils.getPrivilegeState(), foreground(), exitCode == 0)) { finished(); return; }
                render();
                execute(request, CheckpointReport.command(operation));
            }
            @Override public void onError(Throwable error) {
                if (STATE.failed(request, ShellUtils.getPrivilegeState(), foreground())) finished();
            }
        });
    }
    private void execute(long request, String command) {
        StringBuilder output = new StringBuilder();
        ShellUtils.runCommand(LanguageSettings.coreCommand(activity, command), COMMAND_TIMEOUT_MS, new ShellUtils.OutputCallback() {
            private boolean tooLarge;
            @Override public void onLine(String line) {
                if (output.length() + line.length() + 1 > 4096) tooLarge = true;
                else if (!tooLarge) output.append(line).append('\n');
            }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(request)) return;
                CheckpointReport report = null;
                if (!tooLarge) {
                    try { report = CheckpointReport.parse(output.toString()); }
                    catch (Exception ignored) { /* Invalid output never becomes successful evidence. */ }
                }
                if (STATE.complete(request, ShellUtils.getPrivilegeState(), foreground(), report, exitCode, System.currentTimeMillis())) finished();
            }
            @Override public void onError(Throwable error) {
                if (STATE.failed(request, ShellUtils.getPrivilegeState(), foreground())) finished();
            }
        });
    }
    private void finished() {
        // Complete/failed released process-wide ownership before touching the old Activity.
        if (activity.isDestroyed()) return;
        host.onCheckpointFinished();
        render();
    }
    /**
     * Refreshes button enabled states, progress indicator, and checkpoint summary text.
     * 中文：根据最新权限与状态机结果刷新按钮可用状态、进度条及检查点摘要文本。
     */
    public void render() {
        if (activity.isDestroyed()) return;
        PrivilegeState privilege = ShellUtils.getPrivilegeState();
        STATE.observeIdentity(privilege);
        boolean enabled = available();
        create.setEnabled(enabled); inspect.setEnabled(enabled); check.setEnabled(enabled); discard.setEnabled(enabled);
        copy.setEnabled(enabled && STATE.report() != null);
        progress.setVisibility(STATE.isBusy() ? View.VISIBLE : View.GONE);
        CheckpointReport report = STATE.report();
        if (report == null) {
            int message;
            switch (STATE.status()) {
                case PREPARING: message = R.string.mlo_preparing; break;
                case READING: message = R.string.checkpoint_working; break;
                case FAILED: message = R.string.checkpoint_failed; break;
                case EXPIRED: message = R.string.checkpoint_expired; break;
                default: message = CheckpointState.authorized(privilege) ? R.string.checkpoint_idle : R.string.mlo_root_required;
            }
            status.setText(message); result.setText(""); return;
        }
        String time = DateFormat.getTimeInstance(DateFormat.SHORT, activity.getResources().getConfiguration().getLocales().get(0))
                .format(new Date(STATE.capturedAtMs()));
        status.setText(activity.getString(R.string.experiment_snapshot, time));
        result.setText(describe(report));
    }
    private String describe(CheckpointReport report) {
        int label;
        switch (report.status) {
            case "created": label = R.string.checkpoint_created; break;
            case "present": label = R.string.checkpoint_present; break;
            case "absent": label = R.string.checkpoint_absent; break;
            case "checked": label = Boolean.TRUE.equals(report.configurationMatch) ? R.string.checkpoint_matches : R.string.checkpoint_differs; break;
            case "discarded": label = R.string.checkpoint_discarded; break;
            case "already_exists": label = R.string.checkpoint_exists; break;
            case "root_required": label = R.string.mlo_root_required; break;
            case "incompatible_checkpoint": label = R.string.checkpoint_incompatible; break;
            case "invalid_checkpoint": label = R.string.checkpoint_invalid; break;
            case "unsafe_storage": label = R.string.checkpoint_unsafe; break;
            case "busy": label = R.string.checkpoint_busy; break;
            default: label = R.string.checkpoint_unavailable;
        }
        StringBuilder summary = new StringBuilder(text(label));
        if (!"not_checked".equals(report.controlStatus)) {
            summary.append("\n\n").append(text("responsive".equals(report.controlStatus)
                    ? R.string.checkpoint_control_responsive : R.string.checkpoint_control_unavailable));
        }
        return summary.append("\n\n").append(text(R.string.checkpoint_limits)).toString();
    }
    private String text(int resource) { return activity.getString(resource); }
    private void copy() {
        STATE.observeIdentity(ShellUtils.getPrivilegeState());
        if (!available() || STATE.report() == null) { render(); return; }
        try {
            String data = STATE.report().toJson();
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) throw new IllegalStateException("Clipboard unavailable");
            clipboard.setPrimaryClip(ClipData.newPlainText(text(R.string.checkpoint_title), data));
            Toast.makeText(activity, R.string.experiment_copied, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) { Toast.makeText(activity, R.string.capabilities_copy_failed, Toast.LENGTH_SHORT).show(); }
    }
}
