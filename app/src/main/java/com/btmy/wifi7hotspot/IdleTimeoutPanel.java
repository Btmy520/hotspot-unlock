package com.btmy.wifi7hotspot;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Manual UI and transport boundary for saved idle-shutdown policy; no polling or implicit writes.
 * 中文：空闲自动关闭策略的手动界面与命令调用边界，不进行轮询且不执行隐式写入。
 */
public final class IdleTimeoutPanel {
    /**
     * Activity host callbacks coordinating foreground visibility and cross-panel mutual exclusion.
     * 中文：宿主页面回调接口，用于协调前台可见性状态及跨面板操作互斥。
     */
    public interface Host {
        /** Returns whether another exclusive operation is running. 中文：返回当前是否有其他互斥操作正在进行。 */
        boolean hasOtherOperation();
        /** Returns whether the host Activity is currently in the foreground. 中文：返回宿主页面当前是否处于前台。 */
        boolean isForeground();
        /** Notifies the host that an idle-timeout read or save started. 中文：通知宿主空闲超时读取或保存请求已开始。 */
        void onIdleRequestStarted(boolean saving);
        /** Notifies the host that the idle-timeout request finished. 中文：通知宿主空闲超时请求已结束。 */
        void onIdleRequestFinished();
    }
    private static final IdleTimeoutState STATE = new IdleTimeoutState();
    private final Activity activity;
    private final Host host;
    private final TextView saved;
    private final TextView runtime;
    private final TextView result;
    private final TextView draftHint;
    private final Switch draftSwitch;
    private final Button chooseDraft;
    private final Button chooseDuration;
    private final Button read;
    private final Button save;
    private final ProgressBar progress;
    private boolean rendering;

    /**
     * Binds idle-timeout controls, draft selectors, and action listeners to the Activity and host.
     * 中文：将空闲超时界面控件、草稿选择器及按钮监听器绑定到指定 Activity 与宿主回调。
     */
    public IdleTimeoutPanel(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        saved = activity.findViewById(R.id.tv_idle_saved);
        runtime = activity.findViewById(R.id.tv_idle_runtime);
        result = activity.findViewById(R.id.tv_idle_result);
        draftHint = activity.findViewById(R.id.tv_idle_draft_hint);
        draftSwitch = activity.findViewById(R.id.switch_idle_draft);
        chooseDraft = activity.findViewById(R.id.btn_idle_choose);
        chooseDuration = activity.findViewById(R.id.btn_idle_duration);
        chooseDuration.setOnClickListener(view -> showDurationPicker());
        read = activity.findViewById(R.id.btn_idle_read);
        save = activity.findViewById(R.id.btn_idle_save);
        progress = activity.findViewById(R.id.progress_idle);
        read.setOnClickListener(view -> start(false));
        save.setOnClickListener(view -> start(true));
        draftSwitch.setOnCheckedChangeListener((button, enabled) -> {
            if (!rendering && canEdit()) {
                STATE.selectDraft(enabled);
                render();
            }
        });
        chooseDraft.setOnClickListener(view -> {
            if (!canEdit()) return;
            new AlertDialog.Builder(activity).setTitle(R.string.idle_choose_title)
                    .setItems(new String[]{text(R.string.idle_enabled), text(R.string.idle_disabled)}, (dialog, position) -> {
                        if (!canEdit()) return;
                        STATE.selectDraft(position == 0);
                        render();
                    }).setNegativeButton(android.R.string.cancel, null).show();
        });
    }

    /** Returns whether an idle-timeout request is currently running. 中文：返回当前是否有全局空闲超时请求正在执行。 */
    public static boolean isBusy() { return STATE.isBusy(); }
    /**
     * Updates the observed privilege identity, expiring snapshots and resetting drafts on change.
     * 中文：同步最新权限身份，身份变化时使已有快照失效并重置未保存草稿。
     */
    public void observeIdentity(PrivilegeState privilege) { STATE.observeIdentity(privilege); }
    /** Invalidates the currently displayed saved and runtime snapshots. 中文：使当前展示的已保存与运行时快照失效。 */
    public void expireSnapshot() { STATE.expireSnapshots(); }

    private boolean canEdit() {
        return host.isForeground() && !activity.isDestroyed() && !STATE.isBusy() && !host.hasOtherOperation()
                && IdleTimeoutState.authorized(ShellUtils.getPrivilegeState());
    }

    private void start(boolean saving) {
        if (activity.isDestroyed() || !canEdit()) return;
        final PrivilegeState expected = ShellUtils.getPrivilegeState();
        STATE.observeIdentity(expected);
        final Boolean requested = saving ? STATE.draft() : null;
        if (saving && requested == null) { render(); return; }
        final Long requestedTimeout = saving ? STATE.durationDraft().timeoutMs : null;
        final long request = STATE.begin(expected, host.hasOtherOperation(), requested, requestedTimeout, SystemClock.elapsedRealtime());
        host.onIdleRequestStarted(saving);
        render();
        // Always stage this APK's core/bridge. A previous status call may have used older assets.
        ShellUtils.ensureAssets(activity, new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) { /* Raw component output is not a settings observation. */ }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(request)) return;
                if (!STATE.prepared(request, ShellUtils.getPrivilegeState(), exitCode == 0, SystemClock.elapsedRealtime())) {
                    finished();
                    return;
                }
                render();
                execute(request, requested, requestedTimeout);
            }
            @Override public void onError(Throwable error) {
                if (!STATE.owns(request)) return;
                STATE.failed(request, ShellUtils.getPrivilegeState(), SystemClock.elapsedRealtime());
                finished();
            }
        });
    }

    private void execute(long request, Boolean requested, Long requestedTimeout) {
        String command = LanguageSettings.coreCommand(activity, IdleTimeoutDuration.arguments(requested, requestedTimeout));
        StringBuilder output = new StringBuilder();
        ShellUtils.runCommand(command, new ShellUtils.OutputCallback() {
            private boolean tooLarge;
            @Override public void onLine(String line) {
                if (output.length() + line.length() + 1 > 16384) tooLarge = true;
                else if (!tooLarge) output.append(line).append('\n');
            }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(request)) return;
                IdleTimeoutReport report = null;
                if (!tooLarge) {
                    try { report = IdleTimeoutJson.parse(output.toString()); }
                    catch (Exception ignored) { /* Invalid data never means disabled or saved. */ }
                }
                STATE.complete(request, ShellUtils.getPrivilegeState(), report, exitCode, SystemClock.elapsedRealtime());
                finished();
            }
            @Override public void onError(Throwable error) {
                if (!STATE.owns(request)) return;
                STATE.failed(request, ShellUtils.getPrivilegeState(), SystemClock.elapsedRealtime());
                finished();
            }
        });
    }

    private void finished() {
        // The shared request is already released, including when the original Activity was destroyed.
        if (activity.isDestroyed()) return;
        host.onIdleRequestFinished();
        render();
    }

    /**
     * Refreshes draft controls, saved/runtime observations, progress indicator, and result status text.
     * 中文：刷新草稿控件、已保存/运行时观测值、进度条及操作结果状态文本。
     */
    public void render() {
        if (activity.isDestroyed()) return;
        PrivilegeState privilege = ShellUtils.getPrivilegeState();
        STATE.observeIdentity(privilege);
        boolean editable = host.isForeground() && IdleTimeoutState.authorized(privilege) && !STATE.isBusy() && !host.hasOtherOperation();
        rendering = true;
        Boolean draft = STATE.draft();
        draftSwitch.setVisibility(draft == null ? View.GONE : View.VISIBLE);
        chooseDraft.setVisibility(draft == null ? View.VISIBLE : View.GONE);
        if (draft != null) draftSwitch.setChecked(draft);
        draftSwitch.setEnabled(editable);
        chooseDraft.setEnabled(editable);
        chooseDuration.setEnabled(editable);
        chooseDuration.setText(activity.getString(R.string.idle_duration_draft_pattern,
                text(durationLabel(STATE.durationDraft()))));
        read.setEnabled(editable);
        save.setEnabled(editable && draft != null);
        draftHint.setText(!IdleTimeoutState.authorized(privilege) ? R.string.idle_permission_required
                : draft == null ? R.string.idle_draft_unknown : R.string.idle_draft_only);
        progress.setVisibility(STATE.isBusy() ? View.VISIBLE : View.GONE);
        rendering = false;
        IdleTimeoutReport observation = STATE.snapshot();
        saved.setText(activity.getString(R.string.idle_saved_pattern,
                enabled(observation == null ? null : observation.savedEnabled),
                timeout(observation == null ? null : observation.savedTimeoutMs)));
        if (observation == null || "unknown".equals(observation.runtimeState)) runtime.setText(R.string.idle_runtime_unknown);
        else if ("no_active".equals(observation.runtimeState)) runtime.setText(R.string.idle_runtime_no_active);
        else runtime.setText(activity.getString(R.string.idle_runtime_pattern,
                    enabled(observation.runtimeEnabled), timeout(observation.runtimeTimeoutMs)));
        result.setText(resultText());
    }

    private String resultText() {
        switch (STATE.result()) {
            case PREPARING: return text(R.string.idle_preparing);
            case RUNNING: return text(STATE.requested() == null ? R.string.idle_reading : R.string.idle_saving);
            case PREPARATION_FAILED: return text(R.string.idle_preparation_failed);
            case UNCONFIRMED: return text(R.string.idle_transport_unconfirmed);
            case QUERY_FAILED: return text(R.string.idle_query_failed);
            case EXPIRED: return text(R.string.idle_expired);
            case IDLE: return text(R.string.idle_not_read);
            case REPORT: break;
        }
        IdleTimeoutReport report = STATE.lastReport();
        int label;
        if ("status".equals(report.operation)) label = "observed".equals(report.readbackState)
                ? R.string.idle_read_done : R.string.idle_query_failed;
        else if ("accepted".equals(report.writeState)) label = "matched".equals(report.readbackState)
                ? R.string.idle_save_matched : "mismatch".equals(report.readbackState)
                ? R.string.idle_save_mismatch : R.string.idle_save_readback_unavailable;
        else if ("rejected".equals(report.writeState)) label = R.string.idle_save_rejected;
        else if ("unconfirmed".equals(report.writeState)) label = R.string.idle_save_unconfirmed;
        else label = R.string.idle_save_not_attempted;
        String message = text(label);
        if ("set".equals(report.operation)) {
            message += "\n" + (report.requestedTimeoutMs == null ? text(R.string.idle_duration_request_kept)
                    : activity.getString(R.string.idle_duration_requested, timeout(report.requestedTimeoutMs)));
        }
        if (!"none".equals(report.error)) message += "\n" + text(errorLabel(report.error));
        if (STATE.snapshot() == null) message += "\n" + text(R.string.idle_snapshot_expired);
        return message;
    }

    private void showDurationPicker() {
        if (!canEdit()) return;
        IdleTimeoutDuration.Draft[] choices = IdleTimeoutDuration.Draft.values();
        String[] labels = new String[choices.length];
        for (int i = 0; i < choices.length; i++) labels[i] = text(durationLabel(choices[i]));
        new AlertDialog.Builder(activity).setTitle(R.string.idle_duration_choose)
                .setSingleChoiceItems(labels, STATE.durationDraft().ordinal(), (dialog, position) -> {
                    dialog.dismiss();
                    if (!canEdit()) return;
                    STATE.selectDuration(choices[position]);
                    render();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
    private int durationLabel(IdleTimeoutDuration.Draft draft) {
        switch (draft) {
            case SYSTEM_DEFAULT: return R.string.idle_duration_default;
            case ONE_MINUTE: return R.string.idle_duration_one;
            case TEN_MINUTES: return R.string.idle_duration_ten;
            case THIRTY_MINUTES: return R.string.idle_duration_thirty;
            case SIXTY_MINUTES: return R.string.idle_duration_sixty;
            default: return R.string.idle_duration_keep;
        }
    }

    private String enabled(Boolean value) {
        return text(value == null ? R.string.idle_unknown : value ? R.string.idle_enabled : R.string.idle_disabled);
    }
    private String timeout(Long value) {
        if (value == null) return text(R.string.idle_unknown);
        if (value == -1) return text(R.string.idle_system_default);
        if (value >= 86400000L) return activity.getString(R.string.idle_duration_days, value,
                value / 86400000L, value / 3600000L % 24);
        if (value >= 60000L) return activity.getString(R.string.idle_duration_minutes, value, value / 60000L);
        return activity.getString(R.string.idle_duration_ms, value);
    }
    private int errorLabel(String error) {
        switch (error) {
            case "unsupported": return R.string.idle_error_unsupported;
            case "permission_denied": return R.string.idle_error_permission;
            case "service_unavailable": return R.string.idle_error_service;
            case "invalid_request": return R.string.idle_error_request;
            case "invalid_response": return R.string.idle_error_response;
            default: return R.string.idle_error_remote;
        }
    }
    private String text(int resource) { return activity.getString(resource); }
}
