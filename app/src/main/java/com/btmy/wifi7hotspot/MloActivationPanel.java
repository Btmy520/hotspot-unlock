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

/** Root-only single-link AP MLD control. A native ENABLED is never shown as multi-link success. */
public final class MloActivationPanel {
    public interface Host {
        boolean isForeground();
        boolean hasOtherOperation();
        void onActivationStarted();
        void onActivationFinished();
    }

    private static final MloActivationState STATE = new MloActivationState();
    private final Activity activity;
    private final Host host;
    private final Button start, stop, status, copy;
    private final TextView statusText, resultText;
    private final ProgressBar progress;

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

    public static boolean isBusy() { return STATE.isBusy(); }

    public void observeIdentity(PrivilegeState state) { STATE.observeIdentity(state); }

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
