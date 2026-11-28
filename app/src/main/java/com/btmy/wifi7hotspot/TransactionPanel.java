package com.btmy.wifi7hotspot;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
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
 * Explicit saved-idle configuration transaction panel. Restoration never starts or stops an AP.
 * 中文：显式保存的空闲超时配置事务控制面板，恢复操作绝不会启动或停止热点。
 */
public final class TransactionPanel {
    /**
     * Activity lifecycle and concurrency callbacks required by {@link TransactionPanel}.
     * 中文：{@link TransactionPanel} 所需的 Activity 生命周期与并发互斥回调接口。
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
         * Notifies the host that a configuration transaction operation has started.
         * 中文：通知宿主一次配置事务操作已开始。
         */
        void onTransactionStarted();
        /**
         * Notifies the host that the active configuration transaction operation has finished.
         * 中文：通知宿主当前配置事务操作已结束。
         */
        void onTransactionFinished();
    }
    private static final TransactionState STATE = new TransactionState();
    private static final long COMMAND_TIMEOUT_MS = 45000;
    private final Activity activity;
    private final Host host;
    private final Button prepare, inspect, apply, restore, discard, copy;
    private final Spinner policy;
    private static final String[] POLICIES = {"keep", "enabled", "disabled"};
    private final TextView status, result;
    private final ProgressBar progress;
    /**
     * Binds transaction UI controls, restores any saved policy selection, and registers listeners.
     * 中文：绑定事务控制界面组件、恢复已保存的策略选项并注册按钮监听器。
     */
    public TransactionPanel(Activity activity, Host host, Bundle saved) {
        this.activity = activity;
        this.host = host;
        policy = activity.findViewById(R.id.spinner_transaction_policy);
        policy.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item,
                new String[]{text(R.string.transaction_keep), text(R.string.transaction_enabled), text(R.string.transaction_disabled)}));
        int selection = saved == null ? 0 : saved.getInt("transaction_policy_draft", 0);
        policy.setSelection(selection >= 0 && selection < POLICIES.length ? selection : 0);
        prepare = activity.findViewById(R.id.btn_transaction_prepare);
        inspect = activity.findViewById(R.id.btn_transaction_status);
        apply = activity.findViewById(R.id.btn_transaction_apply);
        restore = activity.findViewById(R.id.btn_transaction_restore);
        discard = activity.findViewById(R.id.btn_transaction_discard);
        copy = activity.findViewById(R.id.btn_transaction_copy);
        status = activity.findViewById(R.id.tv_transaction_status);
        result = activity.findViewById(R.id.tv_transaction_result);
        progress = activity.findViewById(R.id.progress_transaction);
        prepare.setOnClickListener(view -> start("prepare"));
        inspect.setOnClickListener(view -> start("status"));
        apply.setOnClickListener(view -> start("apply"));
        restore.setOnClickListener(view -> start("restore"));
        discard.setOnClickListener(view -> start("discard"));
        copy.setOnClickListener(view -> copy());
    }
    /**
     * Persists the selected transaction policy spinner index into the instance state bundle.
     * 中文：将当前选中的事务策略下拉项索引保存到实例状态 Bundle 中。
     */
    public void saveDraft(Bundle saved) { saved.putInt("transaction_policy_draft", policy.getSelectedItemPosition()); }
    /**
     * Returns whether a configuration transaction command is currently in progress.
     * 中文：返回当前是否有配置事务命令正在执行。
     */
    public static boolean isBusy() { return STATE.isBusy(); }
    /**
     * Updates the observed privilege identity and expires stale evidence on change.
     * 中文：更新观察到的权限身份，身份变更时使旧快照失效。
     */
    public void observeIdentity(PrivilegeState state) { STATE.observeIdentity(state); }
    /**
     * Invalidates the cached transaction snapshot and clears displayed evidence.
     * 中文：使缓存的事务快照失效并清除已展示的证据。
     */
    public void expireSnapshot() { STATE.expire(); }
    private boolean foreground() { return !activity.isDestroyed() && host.isForeground(); }
    private boolean available() { return foreground() && !STATE.isBusy() && !host.hasOtherOperation() && TransactionState.authorized(ShellUtils.getPrivilegeState()); }
    private void start(String operation) {
        if (!available()) return;
        TransactionReport current = STATE.report();
        if ("apply".equals(operation) && (current == null || !current.canApply())
                || "restore".equals(operation) && (current == null || !current.canRestore())
                || "discard".equals(operation) && (current == null || !current.canDiscard())) return;
        TransactionRequest input = new TransactionRequest(operation,
                "prepare".equals(operation) ? POLICIES[policy.getSelectedItemPosition()] : null,
                "prepare".equals(operation) || "status".equals(operation) ? null : current.id);
        long request = STATE.begin(ShellUtils.getPrivilegeState(), host.hasOtherOperation(), foreground(), input);
        host.onTransactionStarted();
        render();
        ShellUtils.ensureAssets(activity, new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) { /* Deployment messages are not transaction evidence. */ }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(request)) return;
                if (!STATE.prepared(request, ShellUtils.getPrivilegeState(), foreground(), exitCode == 0)) { finished(); return; }
                render();
                execute(request, input.command());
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
                TransactionReport report = null;
                if (!tooLarge) {
                    try { report = TransactionReport.parse(output.toString()); }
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
        host.onTransactionFinished();
        render();
    }
    /**
     * Refreshes transaction action buttons, policy spinner, progress indicator, and report text.
     * 中文：刷新事务操作按钮、策略下拉框、进度条及事务报告展示内容。
     */
    public void render() {
        if (activity.isDestroyed()) return;
        PrivilegeState privilege = ShellUtils.getPrivilegeState();
        STATE.observeIdentity(privilege);
        boolean enabled = available();
        TransactionReport current = STATE.report();
        boolean mayPrepare = enabled && (current == null || !current.hasRecord());
        prepare.setEnabled(mayPrepare); policy.setEnabled(mayPrepare); inspect.setEnabled(enabled);
        apply.setEnabled(enabled && current != null && current.canApply());
        restore.setEnabled(enabled && current != null && current.canRestore());
        discard.setEnabled(enabled && current != null && current.canDiscard());
        copy.setEnabled(enabled && STATE.report() != null);
        progress.setVisibility(STATE.isBusy() ? View.VISIBLE : View.GONE);
        TransactionReport report = STATE.report();
        if (report == null) {
            int message;
            switch (STATE.status()) {
                case PREPARING: message = R.string.mlo_preparing; break;
                case READING: message = R.string.transaction_working; break;
                case FAILED: message = R.string.transaction_failed; break;
                case EXPIRED: message = R.string.transaction_expired; break;
                default: message = TransactionState.authorized(privilege) ? R.string.transaction_idle : R.string.mlo_root_required;
            }
            status.setText(message); result.setText(""); return;
        }
        String time = DateFormat.getTimeInstance(DateFormat.SHORT, activity.getResources().getConfiguration().getLocales().get(0))
                .format(new Date(STATE.capturedAtMs()));
        status.setText(activity.getString(R.string.experiment_snapshot, time));
        result.setText(describe(report));
    }
    private String describe(TransactionReport report) {
        int label;
        switch (report.status) {
            case "prepared": label = R.string.transaction_prepared; break;
            case "observed": label = R.string.transaction_observed; break;
            case "applied": label = R.string.transaction_applied; break;
            case "restored": label = R.string.transaction_restored; break;
            case "already_original": label = R.string.transaction_already_original; break;
            case "no_change": label = R.string.transaction_no_change; break;
            case "discarded": label = R.string.transaction_discarded; break;
            case "absent": label = R.string.transaction_absent; break;
            case "already_exists": label = R.string.transaction_exists; break;
            case "conflict": label = R.string.transaction_conflict; break;
            case "unconfirmed": label = R.string.transaction_unconfirmed; break;
            case "id_mismatch": label = R.string.transaction_id_mismatch; break;
            case "invalid_phase": label = R.string.transaction_invalid_phase; break;
            case "write_rejected": label = R.string.transaction_write_rejected; break;
            case "root_required": label = R.string.mlo_root_required; break;
            case "incompatible_transaction": label = R.string.transaction_incompatible; break;
            case "invalid_journal": label = R.string.transaction_invalid; break;
            case "unsafe_storage": label = R.string.transaction_unsafe; break;
            case "busy": label = R.string.transaction_busy; break;
            default: label = R.string.transaction_failed;
        }
        StringBuilder summary = new StringBuilder(text(label));
        if (report.id != null) {
            summary.append("\n\n").append(activity.getString(R.string.transaction_record, report.id))
                    .append('\n').append(activity.getString(R.string.transaction_candidate, flag(report.idleBefore), flag(report.idleCandidate)))
                    .append('\n').append(activity.getString(R.string.transaction_stage, phase(report.phase)))
                    .append('\n').append(activity.getString(R.string.transaction_current, relation(report.relation)));
        }
        if (report.writeAttempted == null) summary.append("\n\n").append(text(R.string.transaction_write_unknown));
        else if (report.writeAttempted) summary.append("\n\n").append(text(R.string.transaction_write_attempted));
        return summary.append("\n\n").append(text(R.string.transaction_limits)).toString();
    }
    private String flag(boolean enabled) { return text(enabled ? R.string.transaction_flag_enabled : R.string.transaction_flag_disabled); }
    private String phase(String phase) {
        switch (phase) {
            case "prepared": return text(R.string.transaction_phase_prepared);
            case "applied": return text(R.string.transaction_phase_applied);
            case "restored": return text(R.string.transaction_phase_restored);
            case "unchanged": return text(R.string.transaction_phase_unchanged);
            default: return text(R.string.transaction_phase_unconfirmed);
        }
    }
    private String relation(String relation) {
        switch (relation) {
            case "original": return text(R.string.transaction_relation_original);
            case "candidate": return text(R.string.transaction_relation_candidate);
            case "both": return text(R.string.transaction_relation_both);
            case "other": return text(R.string.transaction_relation_other);
            default: return text(R.string.transaction_relation_unknown);
        }
    }
    private String text(int resource) { return activity.getString(resource); }
    private void copy() {
        STATE.observeIdentity(ShellUtils.getPrivilegeState());
        if (!available() || STATE.report() == null) { render(); return; }
        try {
            String data = STATE.report().toJson();
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) throw new IllegalStateException("Clipboard unavailable");
            clipboard.setPrimaryClip(ClipData.newPlainText(text(R.string.transaction_title), data));
            Toast.makeText(activity, R.string.experiment_copied, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) { Toast.makeText(activity, R.string.capabilities_copy_failed, Toast.LENGTH_SHORT).show(); }
    }
}
