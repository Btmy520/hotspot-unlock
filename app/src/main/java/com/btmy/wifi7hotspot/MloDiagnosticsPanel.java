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

/** Manual Root diagnostics; metadata and AP interfaces remain separate from activation evidence. */
public final class MloDiagnosticsPanel {
    public interface Host {
        boolean isForeground();
        boolean hasOtherOperation();
        void onDiagnosticsStarted();
        void onDiagnosticsFinished();
    }
    public static final long COMMAND_TIMEOUT_MS = 45000;
    private static final MloDiagnosticsState STATE = new MloDiagnosticsState();
    private final Activity activity;
    private final Host host;
    private final TextView status, framework, standard, ap;
    private final Button read, copy;
    private final ProgressBar progress;
    public MloDiagnosticsPanel(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        status = activity.findViewById(R.id.tv_link_status);
        framework = activity.findViewById(R.id.tv_mlo_framework);
        standard = activity.findViewById(R.id.tv_mlo_standard);
        ap = activity.findViewById(R.id.tv_link_observed);
        read = activity.findViewById(R.id.btn_links);
        copy = activity.findViewById(R.id.btn_copy_links);
        progress = activity.findViewById(R.id.progress_mlo);
        read.setOnClickListener(view -> start());
        copy.setOnClickListener(view -> copy());
    }
    public static boolean isBusy() { return STATE.isBusy(); }
    public void observeIdentity(PrivilegeState value) { STATE.observeIdentity(value); }
    public void expireSnapshot() { STATE.expire(); }
    private boolean canRead() {
        return !activity.isDestroyed() && host.isForeground() && !STATE.isBusy() && !host.hasOtherOperation()
                && MloDiagnosticsState.authorized(ShellUtils.getPrivilegeState());
    }
    private void start() {
        if (!canRead()) return;
        final PrivilegeState expected = ShellUtils.getPrivilegeState();
        final long request = STATE.begin(expected, host.hasOtherOperation(), host.isForeground());
        host.onDiagnosticsStarted();
        render();
        ShellUtils.ensureAssets(activity, new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) { /* Asset logs are not diagnostic evidence. */ }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(request)) return;
                if (!STATE.prepared(request, ShellUtils.getPrivilegeState(), foreground(), exitCode == 0)) {
                    finished();
                    return;
                }
                render();
                execute(request);
            }
            @Override public void onError(Throwable error) {
                if (STATE.failed(request, ShellUtils.getPrivilegeState(), foreground())) finished();
            }
        });
    }
    private boolean foreground() { return !activity.isDestroyed() && host.isForeground(); }
    private void execute(long request) {
        StringBuilder output = new StringBuilder();
        ShellUtils.runCommand(LanguageSettings.coreCommand(activity, "mlo-diagnostics --json"), COMMAND_TIMEOUT_MS,
                new ShellUtils.OutputCallback() {
            private boolean tooLarge;
            @Override public void onLine(String line) {
                if (output.length() + line.length() + 1 > 32768) tooLarge = true;
                else if (!tooLarge) output.append(line).append('\n');
            }
            @Override public void onFinished(int exitCode) {
                if (!STATE.owns(request)) return;
                MloDiagnosticsReport report = null;
                if (!tooLarge) {
                    try { report = MloDiagnosticsJson.parse(output.toString()); }
                    catch (Exception ignored) { /* Invalid response never means unsupported. */ }
                }
                if (STATE.complete(request, ShellUtils.getPrivilegeState(), foreground(), report,
                        exitCode, System.currentTimeMillis())) finished();
            }
            @Override public void onError(Throwable error) {
                if (STATE.failed(request, ShellUtils.getPrivilegeState(), foreground())) finished();
            }
        });
    }
    private void finished() {
        // Shared ownership has already ended, including callbacks belonging to a destroyed Activity.
        if (activity.isDestroyed()) return;
        host.onDiagnosticsFinished();
        render();
    }
    public void render() {
        if (activity.isDestroyed()) return;
        PrivilegeState privilege = ShellUtils.getPrivilegeState();
        STATE.observeIdentity(privilege);
        boolean available = canRead();
        read.setEnabled(available);
        copy.setEnabled(available && STATE.report() != null);
        progress.setVisibility(STATE.isBusy() ? View.VISIBLE : View.GONE);
        MloDiagnosticsReport report = STATE.report();
        if (report == null) {
            int label;
            switch (STATE.status()) {
                case PREPARING: label = R.string.mlo_preparing; break;
                case READING: label = R.string.mlo_reading; break;
                case FAILED: label = R.string.mlo_failed; break;
                case EXPIRED: label = R.string.mlo_expired; break;
                default: label = MloDiagnosticsState.authorized(privilege) ? R.string.mlo_idle : R.string.mlo_root_required;
            }
            status.setText(label);
            framework.setText(""); standard.setText(""); ap.setText("");
            return;
        }
        String time = DateFormat.getTimeInstance(DateFormat.SHORT, activity.getResources().getConfiguration().getLocales().get(0))
                .format(new Date(STATE.capturedAtMs()));
        status.setText(activity.getString(R.string.mlo_snapshot, time));
        String identity = report.executorUid == null ? statusLabel(report.identityStatus)
                : activity.getString(R.string.mlo_uid, report.executorUid);
        framework.setText(activity.getString(R.string.mlo_framework_pattern, identity, gateLabel(report.gateState),
                statusLabel(report.gateStatus), number(report.maxMlds), booleanValue(report.bridgedSupported),
                statusLabel(report.resourcesStatus)));
        standard.setText(activity.getString(R.string.mlo_standard_pattern, halLabel(report.wifiHal), halLabel(report.hostapdHal),
                apiLabel(report.standardWifiMloApi)));
        StringBuilder observation = new StringBuilder(text(R.string.mlo_ap_heading)).append('\n');
        switch (report.apState) {
            case "observed":
                observation.append(activity.getString(R.string.links_count, report.apInterfaceCount));
                for (LinkReport.InterfaceObservation item : report.interfaces) {
                    String band = item.band == null ? text(R.string.capability_unknown)
                            : "2.4g".equals(item.band) ? "2.4 GHz" : "5g".equals(item.band) ? "5 GHz" : "6 GHz";
                    observation.append("\n\n").append(activity.getString(R.string.links_interface_pattern,
                            item.name, band, number(item.channel), frequency(item.frequencyMhz),
                            item.width == null ? text(R.string.capability_unknown) : activity.getString(R.string.links_mhz, item.width),
                            frequency(item.center1Mhz), frequency(item.center2Mhz)));
                    if (item.isPartial()) observation.append('\n').append(text(R.string.links_partial));
                }
                break;
            case "no_ap": observation.append(text(R.string.links_no_ap)); break;
            case "root_required": observation.append(text(R.string.mlo_root_required)); break;
            default: observation.append(text(R.string.links_unknown));
        }
        observation.append('\n').append(activity.getString(R.string.mlo_source_result, statusLabel(report.apStatus)));
        ap.setText(observation.toString());
    }
    private String halLabel(MloDiagnosticsReport.Hal hal) {
        return hal.interfaceVersion == null ? statusLabel(hal.status)
                : activity.getString(R.string.mlo_hal_version, hal.interfaceVersion);
    }
    private String gateLabel(String state) {
        return text("reported".equals(state) ? R.string.capability_reported : "not_reported".equals(state)
                ? R.string.capability_not_reported : "root_required".equals(state) ? R.string.capability_root_required : R.string.capability_unknown);
    }
    private String apiLabel(String state) {
        switch (state) {
            case "version_requirement_met": return text(R.string.mlo_api_met);
            case "version_requirement_unmet": return text(R.string.mlo_api_unmet);
            case "root_required": return text(R.string.mlo_root_required);
            default: return text(R.string.mlo_api_unknown);
        }
    }
    private String statusLabel(String value) {
        switch (value) {
            case "ok": case "observed": return text(R.string.mlo_source_ok);
            case "incomplete": return text(R.string.mlo_source_incomplete);
            case "timed_out": return text(R.string.mlo_source_timed_out);
            case "command_failed": return text(R.string.mlo_source_command_failed);
            case "invalid_response": return text(R.string.mlo_source_invalid_response);
            case "root_required": return text(R.string.mlo_root_required);
            case "not_queried": return text(R.string.mlo_source_not_queried);
            case "service_unavailable": return text(R.string.mlo_source_service_unavailable);
            case "unsupported": return text(R.string.mlo_source_unsupported);
            case "permission_denied": return text(R.string.mlo_source_permission_denied);
            default: return text(R.string.mlo_source_remote_error);
        }
    }
    private String booleanValue(Boolean value) {
        return text(value == null ? R.string.capability_unknown : value ? R.string.mlo_value_true : R.string.mlo_value_false);
    }
    private String number(Integer value) { return value == null ? text(R.string.capability_unknown) : value.toString(); }
    private String frequency(Integer value) {
        return value == null ? text(R.string.capability_unknown) : activity.getString(R.string.links_mhz, value.toString());
    }
    private String text(int resource) { return activity.getString(resource); }
    private void copy() {
        STATE.observeIdentity(ShellUtils.getPrivilegeState());
        if (!canRead() || STATE.report() == null) { render(); return; }
        try {
            String data = MloDiagnosticsJson.export(STATE.report(), STATE.capturedAtMs());
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) throw new IllegalStateException("Clipboard unavailable");
            clipboard.setPrimaryClip(ClipData.newPlainText(text(R.string.mlo_title), data));
            Toast.makeText(activity, R.string.mlo_copied, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) { Toast.makeText(activity, R.string.capabilities_copy_failed, Toast.LENGTH_SHORT).show(); }
    }
}
