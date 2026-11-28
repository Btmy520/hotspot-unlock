package com.btmy.wifi7hotspot;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.text.DateFormat;
import java.util.Date;

/**
 * Root-only MLO experiment plan and manual preflight panel. No action in this panel starts an AP.
 * 中文：仅限 Root 的 MLO 实验规划与手动预检面板，本面板中的任何操作都不会启动热点。
 */
public final class MloExperimentPanel {
    /**
     * Activity lifecycle and concurrency callbacks required by {@link MloExperimentPanel}.
     * 中文：{@link MloExperimentPanel} 所需的 Activity 生命周期与并发互斥回调接口。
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
         * Notifies the host that an MLO experiment plan or preflight has started.
         * 中文：通知宿主 MLO 实验规划或预检操作已开始。
         */
        void onExperimentStarted();
        /**
         * Notifies the host that the active MLO experiment action has finished.
         * 中文：通知宿主当前 MLO 实验操作已结束。
         */
        void onExperimentFinished();
    }
    private static final MloExperimentState STATE = new MloExperimentState();
    private static final long COMMAND_TIMEOUT_MS = 45000;
    private final Activity activity;
    private final Host host;
    private final EditText channelA, widthA, channelB, widthB;
    private final Button plan, preflight, copy;
    private final TextView status, result;
    private final ProgressBar progress;
    /**
     * Binds MLO experiment input fields, restores any saved draft, and wires button listeners.
     * 中文：绑定 MLO 实验输入控件、恢复已保存草稿并注册按钮监听器。
     */
    public MloExperimentPanel(Activity activity, Host host, Bundle saved) {
        this.activity = activity;
        this.host = host;
        channelA = activity.findViewById(R.id.et_experiment_channel_a);
        widthA = activity.findViewById(R.id.et_experiment_width_a);
        channelB = activity.findViewById(R.id.et_experiment_channel_b);
        widthB = activity.findViewById(R.id.et_experiment_width_b);
        plan = activity.findViewById(R.id.btn_experiment_plan);
        preflight = activity.findViewById(R.id.btn_experiment_preflight);
        copy = activity.findViewById(R.id.btn_experiment_copy);
        status = activity.findViewById(R.id.tv_experiment_status);
        result = activity.findViewById(R.id.tv_experiment_result);
        progress = activity.findViewById(R.id.progress_experiment);
        Bundle draft = saved == null ? null : saved.getBundle("mlo_experiment_draft");
        if (draft != null) {
            channelA.setText(draft.getString("channel_a", "36")); widthA.setText(draft.getString("width_a", "160"));
            channelB.setText(draft.getString("channel_b", "149")); widthB.setText(draft.getString("width_b", "80"));
        }
        TextWatcher edits = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { STATE.expire(); render(); }
            @Override public void afterTextChanged(Editable text) {}
        };
        for (EditText field : fields()) field.addTextChangedListener(edits);
        plan.setOnClickListener(view -> start("plan"));
        preflight.setOnClickListener(view -> start("preflight"));
        copy.setOnClickListener(view -> copy());
    }
    /**
     * Persists the current channel/width draft inputs into the instance state bundle.
     * 中文：将当前信道与带宽草稿输入保存到实例状态 Bundle 中。
     */
    public void saveDraft(Bundle out) {
        Bundle draft = new Bundle();
        draft.putString("channel_a", channelA.getText().toString()); draft.putString("width_a", widthA.getText().toString());
        draft.putString("channel_b", channelB.getText().toString()); draft.putString("width_b", widthB.getText().toString());
        out.putBundle("mlo_experiment_draft", draft);
    }
    private EditText[] fields() { return new EditText[]{channelA, widthA, channelB, widthB}; }
    /**
     * Returns whether an MLO experiment operation is currently in progress.
     * 中文：返回当前是否有 MLO 实验操作正在执行。
     */
    public static boolean isBusy() { return STATE.isBusy(); }
    /**
     * Updates the observed privilege identity and expires stale evidence on change.
     * 中文：更新观察到的权限身份，身份变更时使旧快照失效。
     */
    public void observeIdentity(PrivilegeState state) { STATE.observeIdentity(state); }
    /**
     * Invalidates the cached experiment snapshot and clears displayed evidence.
     * 中文：使缓存的实验快照失效并清除已展示的证据。
     */
    public void expireSnapshot() { STATE.expire(); }
    private boolean foreground() { return !activity.isDestroyed() && host.isForeground(); }
    private boolean available() { return foreground() && !STATE.isBusy() && !host.hasOtherOperation() && MloExperimentState.authorized(ShellUtils.getPrivilegeState()); }
    private void start(String operation) {
        if (!available()) return;
        final MloExperimentRequest draft;
        try {
            draft = new MloExperimentRequest(channelA.getText().toString(), widthA.getText().toString(), channelB.getText().toString(), widthB.getText().toString());
        } catch (IllegalArgumentException invalid) {
            Toast.makeText(activity, R.string.experiment_invalid_input, Toast.LENGTH_LONG).show();
            return;
        }
        long request = STATE.begin(ShellUtils.getPrivilegeState(), host.hasOtherOperation(), foreground(), operation, draft);
        host.onExperimentStarted();
        render();
        ShellUtils.ensureAssets(activity, new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) { /* Deployment messages are not preflight evidence. */ }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(request)) return;
                if (!STATE.prepared(request, ShellUtils.getPrivilegeState(), foreground(), exitCode == 0)) { finished(); return; }
                render();
                execute(request, draft.command(operation));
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
                if (output.length() + line.length() + 1 > 32768) tooLarge = true;
                else if (!tooLarge) output.append(line).append('\n');
            }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(request)) return;
                MloExperimentReport report = null;
                if (!tooLarge) {
                    try { report = MloExperimentJson.parse(output.toString()); }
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
        host.onExperimentFinished();
        render();
    }
    /**
     * Refreshes experiment controls, input enablement, progress bar, and report output text.
     * 中文：刷新实验控制按钮、输入框可用状态、进度条及规划/预检结果文本。
     */
    public void render() {
        if (activity.isDestroyed()) return;
        PrivilegeState privilege = ShellUtils.getPrivilegeState();
        STATE.observeIdentity(privilege);
        boolean enabled = available();
        plan.setEnabled(enabled); preflight.setEnabled(enabled);
        for (EditText field : fields()) field.setEnabled(enabled);
        copy.setEnabled(enabled && STATE.report() != null);
        progress.setVisibility(STATE.isBusy() ? View.VISIBLE : View.GONE);
        MloExperimentReport report = STATE.report();
        if (report == null) {
            int message;
            switch (STATE.status()) {
                case PREPARING: message = R.string.mlo_preparing; break;
                case READING: message = R.string.experiment_reading; break;
                case FAILED: message = R.string.experiment_failed; break;
                case EXPIRED: message = R.string.experiment_expired; break;
                default: message = MloExperimentState.authorized(privilege) ? R.string.experiment_idle : R.string.mlo_root_required;
            }
            status.setText(message); result.setText(""); return;
        }
        String time = DateFormat.getTimeInstance(DateFormat.SHORT, activity.getResources().getConfiguration().getLocales().get(0))
                .format(new Date(STATE.capturedAtMs()));
        status.setText(activity.getString(R.string.experiment_snapshot, time));
        result.setText(describe(report));
    }
    private String describe(MloExperimentReport report) {
        if (!report.successful()) {
            int message = "root_required".equals(report.error) ? R.string.mlo_root_required
                    : "local_execution_required".equals(report.error) ? R.string.experiment_local_only
                    : "overlapping_links".equals(report.error) ? R.string.experiment_overlap : R.string.experiment_invalid_geometry;
            return text(message);
        }
        StringBuilder summary = new StringBuilder(text("plan".equals(report.operation) ? R.string.experiment_planned : R.string.experiment_preflight_complete));
        for (int i = 0; i < report.links.size(); i++) {
            MloExperimentReport.Link link = report.links.get(i);
            summary.append("\n\n").append(activity.getString(R.string.experiment_link_result, i == 0 ? "A" : "B", link.channel,
                    link.width, link.centerFrequency, join(link.subchannels)));
        }
        summary.append("\n\n").append(text(R.string.experiment_shared_mld)).append("\n\n").append(text(R.string.experiment_steps))
                .append("\n\n").append(text(R.string.experiment_recovery));
        MloExperimentReport.Preflight check = report.preflight;
        if (check != null) {
            summary.append("\n\n").append(activity.getString(R.string.experiment_wiphy, source(check.wiphyStatus)));
            for (MloExperimentReport.Phy phy : check.phys) summary.append('\n').append(activity.getString(R.string.experiment_phy,
                    phy.index, value(phy.mloSupport), value(phy.addLinkCommand), value(phy.removeLinkCommand)));
            summary.append("\n\n").append(activity.getString(R.string.experiment_sap, source(check.sapStatus), join(check.sapChannels), membership(check.requestedChannels)))
                    .append('\n').append(text(R.string.experiment_preflight_limits));
        }
        return summary.append("\n\n").append(text(R.string.experiment_backend)).toString();
    }
    private String membership(String value) {
        switch (value) {
            case "all_listed": return text(R.string.experiment_channels_all);
            case "partly_listed": return text(R.string.experiment_channels_some);
            case "none_listed": return text(R.string.experiment_channels_none);
            default: return text(R.string.capability_unknown);
        }
    }
    private String source(String value) {
        switch (value) {
            case "observed": return text(R.string.mlo_source_ok);
            case "timed_out": return text(R.string.mlo_source_timed_out);
            case "invalid_response": return text(R.string.mlo_source_invalid_response);
            default: return text(R.string.mlo_source_service_unavailable);
        }
    }
    private String value(boolean value) { return text(value ? R.string.mlo_value_true : R.string.mlo_value_false); }
    private String join(java.util.List<Integer> values) {
        if (values.isEmpty()) return text(R.string.experiment_no_items);
        StringBuilder result = new StringBuilder();
        for (int value : values) { if (result.length() > 0) result.append(", "); result.append(value); }
        return result.toString();
    }
    private String text(int resource) { return activity.getString(resource); }
    private void copy() {
        STATE.observeIdentity(ShellUtils.getPrivilegeState());
        if (!available() || STATE.report() == null) { render(); return; }
        try {
            String data = MloExperimentJson.export(STATE.report(), STATE.capturedAtMs());
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) throw new IllegalStateException("Clipboard unavailable");
            clipboard.setPrimaryClip(ClipData.newPlainText(text(R.string.experiment_title), data));
            Toast.makeText(activity, R.string.experiment_copied, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) { Toast.makeText(activity, R.string.capabilities_copy_failed, Toast.LENGTH_SHORT).show(); }
    }
}
