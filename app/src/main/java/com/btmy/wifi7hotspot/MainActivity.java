package com.btmy.wifi7hotspot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.ProgressBar;
import android.widget.Toast;

import org.json.JSONObject;
import org.json.JSONArray;

import java.util.List;
import java.util.ArrayList;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int SHIZUKU_REQ_CODE = 1001;
    private static android.os.IBinder observedShizukuBinder;

    // Selected privilege channel
    private TextView tvDeviceInfo;
    private TextView tvPrivilegeStatus;
    private Button btnPrivilege;
    private Button btnLanguage;

    // Hero Status Card
    private TextView tvHotspotState;
    private View btnRefresh;
    private TextView tvHotspotSsid;
    private TextView tvMetricRate;
    private TextView tvMetricWidth;
    private TextView tvMetricChannel;
    private TextView tvMetricBand;
    private TextView tvMetricProto;
    private TextView tvMetricQam;
    private TextView tvMetricSecurity;
    private TextView tvMetricSecDesc;
    private TextView tvRateEvidence;

    // Radio Tuning Console Views
    private TextView chipBand24g;
    private TextView chipBand5g;
    private TextView chipBand6g;
    private View actionBand6g;

    private TextView chipBw20m;
    private TextView chipBw40m;
    private TextView chipBw80m;
    private TextView chipBw160m;
    private TextView chipBw320m;

    private Spinner spinnerChannel;
    private TextView tvChannelHint;

    private TextView chipSecWpa3;
    private TextView chipSecWpa2;
    private TextView chipSecMixed;

    private View layoutWifi7Toggle;
    private TextView tvWifi7SwitchStatus;
    private View layoutHiddenToggle;
    private TextView tvHiddenSwitchStatus;

    private Button btnApplyStart;
    private Button btnStop;

    private IdleTimeoutPanel idleTimeoutPanel;

    private TextView btnClearLog;
    private TextView tvConsole;
    private ScrollView scrollConsole;

    // Manual capability evidence is separate from live hotspot state.
    private TextView tvCapabilities;
    private Button btnCapabilities;
    private Button btnCopyCapabilities;
    private static final CapabilityQueryState capabilityQuery = new CapabilityQueryState();

    // Root-only AP observations are manual snapshots, distinct from both form intent and client PHY.
    private TextView tvLinkDraft;
    private MloDiagnosticsPanel mloDiagnosticsPanel;
    private MloExperimentPanel mloExperimentPanel;
    private MloActivationPanel mloActivationPanel;
    private DiagnosticsCenter diagnosticsCenter;
    private CheckpointPanel checkpointPanel;
    private TransactionPanel transactionPanel;

    // Process-local facts survive Activity recreation without retaining any Activity reference.
    private static final ControlOperationState CONTROL = new ControlOperationState();
    private TextView tvControlStatus;
    private TextView tvControlDetail;
    private TextView tvControlElapsed;
    private ProgressBar progressControl;
    private final Runnable controlUiRunnable = new Runnable() {
        @Override public void run() {
            if (!isForeground || isDestroyed()) return;
            renderControlOperation();
            updateActionAvailability();
            if (!operationBusy() && CONTROL.stopReadback() == ControlOperationState.StopReadback.PENDING) queryStatus();
            pollHandler.postDelayed(this, 1000);
        }
    };

    // Radio Config State
    private final RadioConfig currentRadio = new RadioConfig();

    private boolean isDeployed = false;
    private boolean isWatchdogStarted = false;
    private long channelQueryGeneration;
    private String channelProfileKey;
    private String pendingChannelProfileKey;
    private List<Integer> availableChannels = new ArrayList<>();
    private long statusQueryGeneration = 0;
    private long operationGeneration = 0;
    private boolean isForeground = false;
    private boolean operationInProgress = false;
    private boolean statusQueryInProgress = false;
    private PrivilegeState displayedPrivilege;

    private final HotspotCardState clientCards = new HotspotCardState();
    private boolean clientQueryInProgress;
    private long clientQueryGeneration;
    private long lastClientRequestMs;
    private final Runnable clientPollRunnable = new Runnable() {
        @Override public void run() {
            if (!isForeground || isDestroyed()) return;
            if (clientCards.expire(android.os.SystemClock.elapsedRealtime())) renderClientCards();
            queryClients();
            pollHandler.postDelayed(this, 250);
        }
    };

    private final Handler pollHandler = new Handler(Looper.getMainLooper());
    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            queryStatus();
            pollHandler.postDelayed(this, 15000);
        }
    };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = new Shizuku.OnBinderReceivedListener() {
        @Override
        public void onBinderReceived() {
            android.os.IBinder currentBinder = Shizuku.getBinder();
            // Sticky delivery on Activity recreation is not a transport restart.
            if (currentBinder != observedShizukuBinder) {
                observedShizukuBinder = currentBinder;
                ShellUtils.invalidateShizukuSession();
            }
            refreshPrivilege();
        }
    };

    private final Shizuku.OnBinderDeadListener binderDeadListener = new Shizuku.OnBinderDeadListener() {
        @Override
        public void onBinderDead() {
            observedShizukuBinder = null;
            ShellUtils.invalidateShizukuSession();
            refreshPrivilege();
        }
    };

    private final Shizuku.OnRequestPermissionResultListener permissionResultListener = new Shizuku.OnRequestPermissionResultListener() {
        @Override
        public void onRequestPermissionResult(int requestCode, int grantResult) {
            if (requestCode != SHIZUKU_REQ_CODE || isDestroyed()) return;
            if (ShellUtils.getPrivilegeState().backend != PrivilegeState.Backend.SHIZUKU) return;
            if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                ShellUtils.selectBackend(PrivilegeState.Backend.SHIZUKU, MainActivity.this::onPrivilegeChanged);
            } else {
                ShellUtils.recordShizukuDenial();
                renderPrivilege(ShellUtils.getPrivilegeState());
            }
        }
    };

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(LanguageSettings.wrap(base));
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        Bundle draft = new Bundle();
        draft.putString("band", currentRadio.selectedBand.key);
        draft.putInt("width", currentRadio.selectedBandwidth);
        draft.putInt("channel", currentRadio.selectedChannel);
        draft.putString("security", currentRadio.selectedSecurity.key);
        draft.putBoolean("wifi7", currentRadio.wifi7Enabled);
        outState.putBundle("radio_draft", draft);
        diagnosticsCenter.save(outState);
        mloExperimentPanel.saveDraft(outState);
        transactionPanel.saveDraft(outState);
        super.onSaveInstanceState(outState);
    }

    private void restoreRadioDraft(Bundle saved) {
        Bundle draft = saved == null ? null : saved.getBundle("radio_draft");
        if (draft == null) return;
        for (String key : new String[]{"band", "width", "channel", "security", "wifi7"}) {
            if (!draft.containsKey(key)) return;
        }
        currentRadio.restoreDraft(draft.getString("band"), draft.getInt("width"), draft.getInt("channel"),
                draft.getString("security"), draft.getBoolean("wifi7"));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        restoreRadioDraft(savedInstanceState);

        initViews();
        idleTimeoutPanel = new IdleTimeoutPanel(this, new IdleTimeoutPanel.Host() {
            @Override public boolean isForeground() { return isForeground; }
            @Override public boolean hasOtherOperation() {
                return operationInProgress || capabilityQuery.isBusy() || CONTROL.isBusy() || MloDiagnosticsPanel.isBusy() || MloExperimentPanel.isBusy() || MloActivationPanel.isBusy() || CheckpointPanel.isBusy() || TransactionPanel.isBusy();
            }
            @Override public void onIdleRequestStarted(boolean saving) {
                statusQueryGeneration++;
                statusQueryInProgress = false;
                channelQueryGeneration++;
                pendingChannelProfileKey = null;
                clearClientTelemetry(HotspotCardState.Status.EXPIRED);
                if (saving) {
                    invalidateRuntimeSnapshot();
                    mloDiagnosticsPanel.expireSnapshot();
                    mloExperimentPanel.expireSnapshot();
                    checkpointPanel.expireSnapshot();
                    transactionPanel.expireSnapshot();
                    mloDiagnosticsPanel.render();
                }
                updateActionAvailability();
            }
            @Override public void onIdleRequestFinished() {
                renderPrivilege(ShellUtils.getPrivilegeState());
            }
        });
        mloDiagnosticsPanel = new MloDiagnosticsPanel(this, new MloDiagnosticsPanel.Host() {
            @Override public boolean isForeground() { return isForeground; }
            @Override public boolean hasOtherOperation() {
                return operationInProgress || capabilityQuery.isBusy() || CONTROL.isBusy() || IdleTimeoutPanel.isBusy() || MloExperimentPanel.isBusy() || MloActivationPanel.isBusy() || CheckpointPanel.isBusy() || TransactionPanel.isBusy();
            }
            @Override public void onDiagnosticsStarted() {
                statusQueryGeneration++;
                statusQueryInProgress = false;
                channelQueryGeneration++;
                pendingChannelProfileKey = null;
                clearClientTelemetry(HotspotCardState.Status.EXPIRED);
                updateActionAvailability();
            }
            @Override public void onDiagnosticsFinished() {
                renderPrivilege(ShellUtils.getPrivilegeState());
            }
        });
        mloExperimentPanel = new MloExperimentPanel(this, new MloExperimentPanel.Host() {
            @Override public boolean isForeground() { return isForeground; }
            @Override public boolean hasOtherOperation() {
                return operationInProgress || capabilityQuery.isBusy() || CONTROL.isBusy() || IdleTimeoutPanel.isBusy() || MloDiagnosticsPanel.isBusy() || CheckpointPanel.isBusy() || TransactionPanel.isBusy();
            }
            @Override public void onExperimentStarted() {
                statusQueryGeneration++;
                statusQueryInProgress = false;
                channelQueryGeneration++;
                pendingChannelProfileKey = null;
                clearClientTelemetry(HotspotCardState.Status.EXPIRED);
                updateActionAvailability();
            }
            @Override public void onExperimentFinished() {
                renderPrivilege(ShellUtils.getPrivilegeState());
            }
        }, savedInstanceState);
        mloActivationPanel = new MloActivationPanel(this, new MloActivationPanel.Host() {
            @Override public boolean isForeground() { return isForeground; }
            @Override public boolean hasOtherOperation() {
                return operationInProgress || capabilityQuery.isBusy() || CONTROL.isBusy()
                        || IdleTimeoutPanel.isBusy() || MloDiagnosticsPanel.isBusy() || MloExperimentPanel.isBusy()
                        || CheckpointPanel.isBusy() || TransactionPanel.isBusy();
            }
            @Override public void onActivationStarted() {
                statusQueryGeneration++;
                statusQueryInProgress = false;
                channelQueryGeneration++;
                pendingChannelProfileKey = null;
                clearClientTelemetry(HotspotCardState.Status.EXPIRED);
                updateActionAvailability();
            }
            @Override public void onActivationFinished() {
                renderPrivilege(ShellUtils.getPrivilegeState());
            }
        });
        checkpointPanel = new CheckpointPanel(this, new CheckpointPanel.Host() {
            @Override public boolean isForeground() { return isForeground; }
            @Override public boolean hasOtherOperation() {
                return operationInProgress || capabilityQuery.isBusy() || CONTROL.isBusy()
                        || IdleTimeoutPanel.isBusy() || MloDiagnosticsPanel.isBusy() || MloExperimentPanel.isBusy() || MloActivationPanel.isBusy() || TransactionPanel.isBusy();
            }
            @Override public void onCheckpointStarted() {
                statusQueryGeneration++;
                statusQueryInProgress = false;
                channelQueryGeneration++;
                pendingChannelProfileKey = null;
                clearClientTelemetry(HotspotCardState.Status.EXPIRED);
                updateActionAvailability();
            }
            @Override public void onCheckpointFinished() {
                renderPrivilege(ShellUtils.getPrivilegeState());
            }
        });
        transactionPanel = new TransactionPanel(this, new TransactionPanel.Host() {
            @Override public boolean isForeground() { return isForeground; }
            @Override public boolean hasOtherOperation() {
                return operationInProgress || capabilityQuery.isBusy() || CONTROL.isBusy() || IdleTimeoutPanel.isBusy()
                        || MloDiagnosticsPanel.isBusy() || MloExperimentPanel.isBusy() || MloActivationPanel.isBusy() || CheckpointPanel.isBusy();
            }
            @Override public void onTransactionStarted() {
                statusQueryGeneration++;
                statusQueryInProgress = false;
                invalidateRuntimeSnapshot();
                mloDiagnosticsPanel.expireSnapshot();
                channelQueryGeneration++;
                pendingChannelProfileKey = null;
                clearClientTelemetry(HotspotCardState.Status.EXPIRED);
                idleTimeoutPanel.expireSnapshot();
                checkpointPanel.expireSnapshot();
                mloExperimentPanel.expireSnapshot();
                updateActionAvailability();
            }
            @Override public void onTransactionFinished() { renderPrivilege(ShellUtils.getPrivilegeState()); }
        }, savedInstanceState);
        diagnosticsCenter = new DiagnosticsCenter(this, savedInstanceState);
        setupRadioTuningUI();
        setupListeners();

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addRequestPermissionResultListener(permissionResultListener);

        refreshPrivilege();
    }

    @Override
    protected void onResume() {
        super.onResume();
        isForeground = true;
        pollHandler.removeCallbacks(controlUiRunnable);
        pollHandler.post(controlUiRunnable);
        refreshPrivilege();
        pollHandler.post(pollRunnable);
        pollHandler.removeCallbacks(clientPollRunnable);
        pollHandler.post(clientPollRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        isForeground = false;
        CONTROL.backgrounded();
        idleTimeoutPanel.expireSnapshot();
        pollHandler.removeCallbacks(controlUiRunnable);
        invalidateRuntimeSnapshot();
        capabilityQuery.expire();
        mloDiagnosticsPanel.expireSnapshot();
        mloExperimentPanel.expireSnapshot();
        mloActivationPanel.expireSnapshot();
        checkpointPanel.expireSnapshot();
        transactionPanel.expireSnapshot();
        statusQueryGeneration++;
        statusQueryInProgress = false;
        pollHandler.removeCallbacks(pollRunnable);
        pollHandler.removeCallbacks(clientPollRunnable);
        clearClientTelemetry(HotspotCardState.Status.EXPIRED);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pollHandler.removeCallbacks(controlUiRunnable);
        capabilityQuery.expire();
        mloDiagnosticsPanel.expireSnapshot();
        mloExperimentPanel.expireSnapshot();
        mloActivationPanel.expireSnapshot();
        checkpointPanel.expireSnapshot();
        transactionPanel.expireSnapshot();
        operationGeneration++;
        statusQueryGeneration++;
        pollHandler.removeCallbacks(pollRunnable);
        pollHandler.removeCallbacks(clientPollRunnable);
        clearClientTelemetry(HotspotCardState.Status.EXPIRED);
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener);
            Shizuku.removeBinderDeadListener(binderDeadListener);
            Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        } catch (Throwable ignored) {
        }
    }

    private void initViews() {
        tvDeviceInfo = findViewById(R.id.tv_device_info);
        tvPrivilegeStatus = findViewById(R.id.tv_privilege_status);
        btnPrivilege = findViewById(R.id.btn_privilege);
        btnLanguage = findViewById(R.id.btn_language);
        btnLanguage.setText(getString(R.string.language_button,
                getString(LanguageSettings.choiceLabel(LanguageSettings.choice(this)))));
        btnLanguage.setOnClickListener(view -> showLanguagePicker());

        tvHotspotState = findViewById(R.id.tv_hotspot_state);
        btnRefresh = findViewById(R.id.btn_refresh);
        tvHotspotSsid = findViewById(R.id.tv_hotspot_ssid);

        tvMetricRate = findViewById(R.id.tv_metric_rate);
        tvRateEvidence = findViewById(R.id.tv_rate_evidence);
        tvRateEvidence.setOnClickListener(view -> showClientPicker());
        tvMetricWidth = findViewById(R.id.tv_metric_width);
        tvMetricChannel = findViewById(R.id.tv_metric_channel);
        tvMetricBand = findViewById(R.id.tv_metric_band);
        tvMetricProto = findViewById(R.id.tv_metric_proto);
        tvMetricQam = findViewById(R.id.tv_metric_qam);
        tvMetricSecurity = findViewById(R.id.tv_metric_security);
        tvMetricSecDesc = findViewById(R.id.tv_metric_sec_desc);

        chipBand24g = findViewById(R.id.chip_band_24g);
        chipBand5g = findViewById(R.id.chip_band_5g);
        chipBand6g = findViewById(R.id.chip_band_6g);
        actionBand6g = findViewById(R.id.action_band_6g);

        chipBw20m = findViewById(R.id.chip_bw_20m);
        chipBw40m = findViewById(R.id.chip_bw_40m);
        chipBw80m = findViewById(R.id.chip_bw_80m);
        chipBw160m = findViewById(R.id.chip_bw_160m);
        chipBw320m = findViewById(R.id.chip_bw_320m);

        spinnerChannel = findViewById(R.id.spinner_channel);
        tvChannelHint = findViewById(R.id.tv_channel_hint);

        chipSecWpa3 = findViewById(R.id.chip_sec_wpa3);
        chipSecWpa2 = findViewById(R.id.chip_sec_wpa2);
        chipSecMixed = findViewById(R.id.chip_sec_mixed);

        layoutWifi7Toggle = findViewById(R.id.layout_wifi7_toggle);
        tvWifi7SwitchStatus = findViewById(R.id.tv_wifi7_switch_status);
        layoutHiddenToggle = findViewById(R.id.layout_hidden_toggle);
        tvHiddenSwitchStatus = findViewById(R.id.tv_hidden_switch_status);

        btnApplyStart = findViewById(R.id.btn_apply_start);
        btnStop = findViewById(R.id.btn_stop);

        btnClearLog = findViewById(R.id.btn_clear_log);
        tvConsole = findViewById(R.id.tv_console);
        scrollConsole = findViewById(R.id.scroll_console);

        tvCapabilities = findViewById(R.id.tv_capabilities);
        btnCapabilities = findViewById(R.id.btn_capabilities);
        btnCopyCapabilities = findViewById(R.id.btn_copy_capabilities);
        tvLinkDraft = findViewById(R.id.tv_link_draft);
        tvControlStatus = findViewById(R.id.tv_control_status);
        tvControlDetail = findViewById(R.id.tv_control_detail);
        tvControlElapsed = findViewById(R.id.tv_control_elapsed);
        progressControl = findViewById(R.id.progress_control);

        String model = Build.MODEL;
        tvDeviceInfo.setText(getString(R.string.device_info_pattern, model));
    }

    private void setupRadioTuningUI() {
        // Band chips
        chipBand24g.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBand(RadioConfig.Band.BAND_24G);
            }
        });
        chipBand5g.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBand(RadioConfig.Band.BAND_5G);
            }
        });
        actionBand6g.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBand(RadioConfig.Band.BAND_6G);
            }
        });
        // Bandwidth chips
        chipBw20m.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBandwidth(20);
            }
        });
        chipBw40m.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBandwidth(40);
            }
        });
        chipBw80m.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBandwidth(80);
            }
        });
        chipBw160m.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBandwidth(160);
            }
        });
        chipBw320m.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectBandwidth(320);
            }
        });

        // Security chips
        chipSecWpa2.setOnClickListener(v -> selectSecurity(RadioConfig.Security.WPA2_PSK));
        chipSecMixed.setOnClickListener(v -> selectSecurity(RadioConfig.Security.WPA2_WPA3_MIXED));
        chipSecWpa3.setOnClickListener(v -> selectSecurity(RadioConfig.Security.WPA3_SAE));

        // Wi-Fi 7 Switch
        layoutWifi7Toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentRadio.wifi7Enabled = !currentRadio.wifi7Enabled;
                updateWifi7UI();
            }
        });

        // Hidden SSID Switch
        layoutHiddenToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentRadio.hiddenSsid = !currentRadio.hiddenSsid;
                updateHiddenUI();
            }
        });

        // Spinner selection
        spinnerChannel.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                RadioConfig.ChannelOption opt = (RadioConfig.ChannelOption) parent.getItemAtPosition(position);
                if (opt != null && spinnerChannel.isEnabled()) {
                    currentRadio.selectedChannel = opt.channel;
                    renderLinkDraft();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        // Initial UI sync
        updateBandUI();
        updateBandwidthUI();
        updateChannelSpinnerUI();
        updateSecurityUI();
        updateWifi7UI();
        updateHiddenUI();
    }

    private void selectBand(RadioConfig.Band band) {
        if (band == RadioConfig.Band.BAND_6G && !ShellUtils.getPrivilegeState().canUse6Ghz()) {
            show6GhzRootRequired();
            return;
        }
        currentRadio.selectedBand = band;
        if (band == RadioConfig.Band.BAND_6G) {
            // 6 GHz strictly requires WPA3-SAE authentication per 802.11ax/be standards
            currentRadio.selectedSecurity = RadioConfig.Security.WPA3_SAE;
        }

        List<Integer> bws = RadioConfig.getAvailableBandwidths(band);
        if (!bws.contains(currentRadio.selectedBandwidth)) {
            currentRadio.selectedBandwidth = bws.get(bws.size() - 1);
        }

        updateBandUI();
        updateBandwidthUI();
        updateChannelSpinnerUI();
        updateSecurityUI();
    }

    private void show6GhzRootRequired() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.title_6g_unavailable)
                .setMessage(R.string.warn_6g_requires_root)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void selectBandwidth(int bw) {
        List<Integer> bws = RadioConfig.getAvailableBandwidths(currentRadio.selectedBand);
        if (!bws.contains(bw)) {
            Toast.makeText(this, getString(R.string.warn_bw_unsupported, bw), Toast.LENGTH_SHORT).show();
            return;
        }
        currentRadio.selectedBandwidth = bw;
        updateBandwidthUI();
        updateChannelSpinnerUI();
    }

    private void selectSecurity(RadioConfig.Security sec) {
        if (!currentRadio.selectSecurity(sec)) {
            Toast.makeText(this, R.string.warn_6g_requires_wpa3, Toast.LENGTH_SHORT).show();
            return;
        }
        updateSecurityUI();
    }

    private void updateBandUI() {
        setChipStyle(chipBand24g, currentRadio.selectedBand == RadioConfig.Band.BAND_24G, true);
        setChipStyle(chipBand5g, currentRadio.selectedBand == RadioConfig.Band.BAND_5G, true);
        boolean allow6Ghz = ShellUtils.getPrivilegeState().canUse6Ghz();
        setChipStyle(chipBand6g, currentRadio.selectedBand == RadioConfig.Band.BAND_6G, allow6Ghz);
        // The disabled child cannot select 6 GHz; its parent remains a help action.
        actionBand6g.setContentDescription(getString(allow6Ghz
                ? R.string.chip_band_6g : R.string.warn_6g_requires_root));
        renderLinkDraft();
    }

    private void updateBandwidthUI() {
        List<Integer> available = RadioConfig.getAvailableBandwidths(currentRadio.selectedBand);
        setChipStyle(chipBw20m, currentRadio.selectedBandwidth == 20, available.contains(20));
        setChipStyle(chipBw40m, currentRadio.selectedBandwidth == 40, available.contains(40));
        setChipStyle(chipBw80m, currentRadio.selectedBandwidth == 80, available.contains(80));
        setChipStyle(chipBw160m, currentRadio.selectedBandwidth == 160, available.contains(160));
        setChipStyle(chipBw320m, currentRadio.selectedBandwidth == 320, available.contains(320));
        renderLinkDraft();
    }

    private void updateChannelSpinnerUI() {
        String key = currentRadio.selectedBand.key + ":" + currentRadio.selectedBandwidth;
        boolean hasChannels = key.equals(channelProfileKey);
        if (!hasChannels && isDeployed && !operationBusy() && ShellUtils.getPrivilegeState().isReady()) {
            queryChannelOptions(key);
            return;
        }
        List<RadioConfig.ChannelOption> options = RadioConfig.getChannelOptions(this,
                currentRadio.selectedBand, hasChannels ? availableChannels : new ArrayList<>());
        ArrayAdapter<RadioConfig.ChannelOption> adapter = new ArrayAdapter<>(this, R.layout.item_channel_spinner, options);
        adapter.setDropDownViewResource(R.layout.item_channel_dropdown);
        spinnerChannel.setAdapter(adapter);

        int selectIdx = 0;
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).channel == currentRadio.selectedChannel) {
                selectIdx = i;
                break;
            }
        }
        // Keep a restored draft while the device's channel list is not yet known.
        if (hasChannels) currentRadio.selectedChannel = options.get(selectIdx).channel;
        renderLinkDraft();
        spinnerChannel.setSelection(selectIdx);
        spinnerChannel.setEnabled(hasChannels && !availableChannels.isEmpty() && !operationBusy());

        // An empty current capability is different from a failed query.
        if (hasChannels && availableChannels.isEmpty()) {
            tvChannelHint.setText(R.string.hint_channel_empty);
            return;
        }
        // Update hint text via string resources
        if (currentRadio.selectedBand == RadioConfig.Band.BAND_5G && currentRadio.selectedBandwidth >= 160) {
            tvChannelHint.setText(R.string.hint_channel_5g_160);
        } else if (currentRadio.selectedBand == RadioConfig.Band.BAND_6G) {
            tvChannelHint.setText(R.string.hint_channel_6g);
        } else if (currentRadio.selectedBand == RadioConfig.Band.BAND_24G) {
            tvChannelHint.setText(R.string.hint_channel_24g);
        } else {
            tvChannelHint.setText(R.string.hint_channel_5g_80);
        }
    }

    private void queryChannelOptions(String key) {
        if (!isForeground || operationBusy() || key.equals(pendingChannelProfileKey)) return;
        pendingChannelProfileKey = key;
        spinnerChannel.setEnabled(false);
        if (!key.equals(channelProfileKey)) tvChannelHint.setText(R.string.hint_channel_loading);
        final long generation = ++channelQueryGeneration;
        final PrivilegeState expected = ShellUtils.getPrivilegeState();
        final String band = currentRadio.selectedBand.key;
        final StringBuilder output = new StringBuilder();
        String command = LanguageSettings.coreCommand(this, "channels --device --json --band "
                + band + " --width " + currentRadio.selectedBandwidth);
        ShellUtils.runCommand(command, new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) { output.append(line); }
            @Override public void onFinished(int exitCode) {
                if (!acceptChannels()) return;
                pendingChannelProfileKey = null;
                if (exitCode != 0) { failChannels(); return; }
                try {
                    JSONArray array = new JSONArray(output.toString().trim());
                    List<Integer> channels = new ArrayList<>();
                    for (int i = 0; i < array.length(); i++) channels.add(array.getInt(i));
                    if (channels.isEmpty() && currentRadio.selectedBand == RadioConfig.Band.BAND_6G) {
                        channels = RadioConfig.getDefaultChannels(RadioConfig.Band.BAND_6G, currentRadio.selectedBandwidth);
                    }
                    boolean unchanged = key.equals(channelProfileKey) && availableChannels.equals(channels);
                    availableChannels = channels;
                    channelProfileKey = key;
                    // Periodic capability refresh must not rebuild the focused spinner.
                    if (!unchanged) updateChannelSpinnerUI();
                    else spinnerChannel.setEnabled(!operationBusy() && !channels.isEmpty());
                    if (channels.isEmpty()) tvChannelHint.setText(R.string.hint_channel_empty);
                } catch (Exception error) { failChannels(); }
            }
            @Override public void onError(Throwable error) {
                if (acceptChannels()) { pendingChannelProfileKey = null; failChannels(); }
            }
            private boolean acceptChannels() {
                return !isDestroyed() && generation == channelQueryGeneration
                        && expected == ShellUtils.getPrivilegeState()
                        && key.equals(currentRadio.selectedBand.key + ":" + currentRadio.selectedBandwidth);
            }
            private void failChannels() {
                if (currentRadio.selectedBand == RadioConfig.Band.BAND_6G) {
                    List<Integer> defaults = RadioConfig.getDefaultChannels(RadioConfig.Band.BAND_6G, currentRadio.selectedBandwidth);
                    availableChannels = defaults;
                    channelProfileKey = key;
                    updateChannelSpinnerUI();
                    return;
                }
                // Invalidate cached choices too, so later UI refresh cannot re-enable stale data.
                channelProfileKey = null;
                availableChannels.clear();
                currentRadio.selectedChannel = 0;
                renderLinkDraft();
                spinnerChannel.setSelection(0);
                spinnerChannel.setEnabled(false);
                tvChannelHint.setText(R.string.hint_channel_unavailable);
            }
        });
    }

    private void updateSecurityUI() {
        setChipStyle(chipSecWpa3, currentRadio.selectedSecurity == RadioConfig.Security.WPA3_SAE, true);
        setChipStyle(chipSecWpa2, currentRadio.selectedSecurity == RadioConfig.Security.WPA2_PSK,
                RadioConfig.Security.WPA2_PSK.allowedOn(currentRadio.selectedBand));
        setChipStyle(chipSecMixed, currentRadio.selectedSecurity == RadioConfig.Security.WPA2_WPA3_MIXED,
                RadioConfig.Security.WPA2_WPA3_MIXED.allowedOn(currentRadio.selectedBand));
        renderLinkDraft();
    }

    private void updateWifi7UI() {
        renderLinkDraft();
        if (currentRadio.wifi7Enabled) {
            tvWifi7SwitchStatus.setText(R.string.wifi7_status_enabled);
            tvWifi7SwitchStatus.setBackgroundResource(R.drawable.md_badge_green);
            tvWifi7SwitchStatus.setTextColor(Color.parseColor("#6DD58C"));
        } else {
            tvWifi7SwitchStatus.setText(R.string.wifi7_status_disabled);
            tvWifi7SwitchStatus.setBackgroundResource(R.drawable.md_badge_gray);
            tvWifi7SwitchStatus.setTextColor(Color.parseColor("#938F99"));
        }
    }

    private void updateHiddenUI() {
        if (currentRadio.hiddenSsid) {
            tvHiddenSwitchStatus.setText(R.string.hidden_status_hidden);
            tvHiddenSwitchStatus.setBackgroundResource(R.drawable.md_badge_gray);
            tvHiddenSwitchStatus.setTextColor(Color.parseColor("#938F99"));
        } else {
            tvHiddenSwitchStatus.setText(R.string.hidden_status_broadcast);
            tvHiddenSwitchStatus.setBackgroundResource(R.drawable.md_badge_blue);
            tvHiddenSwitchStatus.setTextColor(Color.parseColor("#A8C7FA"));
        }
    }

    private void setChipStyle(TextView chip, boolean isSelected, boolean isEnabled) {
        chip.setEnabled(isEnabled);
        if (!isEnabled) {
            chip.setBackgroundResource(R.drawable.chip_state_disabled);
            chip.setTextColor(Color.parseColor("#49454F"));
        } else if (isSelected) {
            chip.setBackgroundResource(R.drawable.chip_state_active);
            chip.setTextColor(Color.parseColor("#D3E3FD"));
        } else {
            chip.setBackgroundResource(R.drawable.chip_state_normal);
            chip.setTextColor(Color.parseColor("#E6E1E5"));
        }
    }

    private void setupListeners() {
        btnPrivilege.setOnClickListener(v -> showPrivilegePicker());
        btnCapabilities.setOnClickListener(v -> queryCapabilities());
        btnCopyCapabilities.setOnClickListener(v -> copyCapabilities());

        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                queryStatus();
            }
        });

        btnApplyStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (currentRadio.selectedBand == RadioConfig.Band.BAND_6G
                        && !ShellUtils.getPrivilegeState().canUse6Ghz()) {
                    show6GhzRootRequired();
                    return;
                }
                String cmd = currentRadio.buildShellCommand(MainActivity.this);
                logConsole(getString(R.string.log_apply_rf, cmd));
                ensureDeployedAndRun(cmd, ControlOperationState.Kind.APPLY);
            }
        });

        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ensureDeployedAndRun(LanguageSettings.coreCommand(MainActivity.this, "stop"), ControlOperationState.Kind.STOP);
            }
        });

        btnClearLog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tvConsole.setText(R.string.console_cleared);
            }
        });
    }

    private boolean canChangeLanguage() {
        return isForeground && !operationBusy()
                && ShellUtils.getPrivilegeState().availability != PrivilegeState.Availability.CHECKING;
    }

    private void showLanguagePicker() {
        if (!canChangeLanguage()) return;
        String[] choices = {getString(R.string.language_system), getString(R.string.language_chinese),
                getString(R.string.language_english)};
        new AlertDialog.Builder(this).setTitle(R.string.language_title)
                .setSingleChoiceItems(choices, LanguageSettings.choice(this).ordinal(), (dialog, position) -> {
                    dialog.dismiss();
                    if (!canChangeLanguage()) return;
                    AppLanguage.Choice selected = AppLanguage.at(position);
                    if (selected == LanguageSettings.choice(this)) return;
                    LanguageSettings.save(this, selected);
                    recreate();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void showPrivilegePicker() {
        String[] choices = {getString(R.string.privilege_choice_root),
                getString(R.string.privilege_choice_shizuku)};
        new AlertDialog.Builder(this)
                .setTitle(R.string.privilege_picker_title)
                .setItems(choices, (dialog, position) -> {
                    PrivilegeState.Backend backend = position == 0
                            ? PrivilegeState.Backend.ROOT : PrivilegeState.Backend.SHIZUKU;
                    ShellUtils.selectBackend(backend, this::onPrivilegeChanged);
                    if (backend == PrivilegeState.Backend.SHIZUKU) requestShizukuAccess();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void requestShizukuAccess() {
        try {
            if (!ShellUtils.isShizukuAvailable()) {
                Intent intent = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (intent != null) startActivity(intent);
                else Toast.makeText(this, R.string.warn_shizuku_not_found, Toast.LENGTH_LONG).show();
            } else if (!ShellUtils.hasShizukuPermission()) {
                ShellUtils.requestShizukuPermission(SHIZUKU_REQ_CODE);
            }
        } catch (RuntimeException error) {
            logConsole(getString(R.string.log_cmd_failed, LanguageSettings.errorMessage(MainActivity.this, error)));
        }
    }

    private void refreshPrivilege() {
        if (!isDestroyed()) ShellUtils.refreshPrivilege(this::onPrivilegeChanged);
    }

    private void onPrivilegeChanged(PrivilegeState state) {
        if (isDestroyed()) return;
        renderPrivilege(state);
        if (state.isReady() && isForeground) queryStatus();
    }

    private void renderPrivilege(PrivilegeState state) {
        CONTROL.observeIdentity(state);
        idleTimeoutPanel.observeIdentity(state);
        mloDiagnosticsPanel.observeIdentity(state);
        mloExperimentPanel.observeIdentity(state);
        mloActivationPanel.observeIdentity(state);
        checkpointPanel.observeIdentity(state);
        transactionPanel.observeIdentity(state);
        boolean resetSixGhzDraft = !state.canUse6Ghz()
                && currentRadio.selectedBand == RadioConfig.Band.BAND_6G;
        if (resetSixGhzDraft) {
            // This changes only the draft; it does not reconfigure a running hotspot.
            currentRadio.selectedBand = RadioConfig.Band.BAND_5G;
            currentRadio.selectedBandwidth = Math.min(currentRadio.selectedBandwidth, 160);
            currentRadio.selectedChannel = 0;
            updateBandwidthUI();
            updateSecurityUI();
        }
        updateBandUI();
        if (displayedPrivilege != state) {
            capabilityQuery.expire();
            mloDiagnosticsPanel.expireSnapshot();
            mloExperimentPanel.expireSnapshot();
            mloActivationPanel.expireSnapshot();
            checkpointPanel.expireSnapshot();
            transactionPanel.expireSnapshot();
            displayedPrivilege = state;
            channelQueryGeneration++;
            channelProfileKey = null;
            pendingChannelProfileKey = null;
            availableChannels.clear();
            spinnerChannel.setEnabled(false);
            clearClientTelemetry(HotspotCardState.Status.ROOT_REQUIRED);
            isDeployed = false;
            isWatchdogStarted = false;
            statusQueryGeneration++;
            statusQueryInProgress = false;
            operationGeneration++;
            operationInProgress = false;
            invalidateRuntimeSnapshot();
            if (!state.detail.isEmpty()) {
                logConsole(getString(R.string.log_privilege_detail, getString(privilegeAvailabilityLabel(state.availability))));
            }
        }
        if (resetSixGhzDraft) updateChannelSpinnerUI();
        String channel = getString(state.backend == PrivilegeState.Backend.ROOT
                ? R.string.privilege_root : R.string.privilege_shizuku);
        if (state.isReady()) {
            tvPrivilegeStatus.setText(getString(R.string.privilege_ready, channel, state.uid));
        } else {
            tvPrivilegeStatus.setText(getString(R.string.privilege_status, channel,
                    getString(privilegeAvailabilityLabel(state.availability))));
        }
        renderCapabilities();
        mloDiagnosticsPanel.render();
        mloExperimentPanel.render();
        mloActivationPanel.render();
        checkpointPanel.render();
        transactionPanel.render();
        renderControlOperation();
        tvPrivilegeStatus.setBackgroundResource(state.isReady()
                ? R.drawable.md_badge_green : R.drawable.md_badge_gray);
        tvPrivilegeStatus.setTextColor(getColor(state.isReady()
                ? R.color.md_theme_tertiary : R.color.md_theme_on_surface_variant));
        updateActionAvailability();
    }

    private int privilegeAvailabilityLabel(PrivilegeState.Availability availability) {
        switch (availability) {
            case UNCHECKED: return R.string.privilege_unchecked;
            case CHECKING: return R.string.privilege_checking;
            case NEEDS_PERMISSION: return R.string.privilege_needs_permission;
            case UNAVAILABLE: return R.string.privilege_unavailable;
            case DENIED: return R.string.privilege_denied;
            case TIMED_OUT: return R.string.privilege_timed_out;
            case DISCONNECTED: return R.string.privilege_disconnected;
            case FAILED: return R.string.privilege_failed;
            case READY: return R.string.privilege_verified;
            default: throw new IllegalArgumentException("Unhandled privilege state");
        }
    }

    private void updateActionAvailability() {
        boolean ready = displayedPrivilege != null && displayedPrivilege.isReady();
        boolean canExecute = ready && !operationBusy();
        btnCapabilities.setEnabled(isForeground && canExecute);
        btnCopyCapabilities.setEnabled(isForeground && !operationBusy()
                && capabilityQuery.status() == CapabilityQueryState.Status.READY);
        btnApplyStart.setEnabled(canExecute);
        spinnerChannel.setEnabled(canExecute && pendingChannelProfileKey == null
                && !availableChannels.isEmpty()
                && (currentRadio.selectedBand.key + ":" + currentRadio.selectedBandwidth).equals(channelProfileKey));
        btnStop.setEnabled(canExecute);
        btnRefresh.setEnabled(canExecute && !statusQueryInProgress);
        btnLanguage.setEnabled(isForeground && !operationBusy()
                && displayedPrivilege != null && displayedPrivilege.availability != PrivilegeState.Availability.CHECKING);
        btnPrivilege.setEnabled(!operationBusy() && displayedPrivilege != null
                && displayedPrivilege.availability != PrivilegeState.Availability.CHECKING);
        if (idleTimeoutPanel != null) idleTimeoutPanel.render();
        if (mloDiagnosticsPanel != null) mloDiagnosticsPanel.render();
        if (mloExperimentPanel != null) mloExperimentPanel.render();
        if (mloActivationPanel != null) mloActivationPanel.render();
        if (checkpointPanel != null) checkpointPanel.render();
        if (transactionPanel != null) transactionPanel.render();
    }

    private void renderLinkDraft() {
        String channel = currentRadio.selectedChannel == 0 ? getString(R.string.links_draft_auto)
                : getString(R.string.links_draft_channel, currentRadio.selectedChannel);
        tvLinkDraft.setText(getString(R.string.links_draft_pattern, currentRadio.selectedBand.displayName,
                currentRadio.selectedBandwidth, channel, getString(currentRadio.wifi7Enabled
                        ? R.string.links_draft_wifi7_on : R.string.links_draft_wifi7_off)));
    }

    private void queryCapabilities() {
        if (!isForeground || isDestroyed() || operationBusy()) return;
        final PrivilegeState expected = ShellUtils.getPrivilegeState();
        renderPrivilege(expected);
        if (!expected.isReady()) return;
        operationInProgress = true;
        final long operation = ++operationGeneration;
        final long request = capabilityQuery.begin(expected);
        statusQueryGeneration++;
        statusQueryInProgress = false;
        channelQueryGeneration++;
        pendingChannelProfileKey = null;
        clearClientTelemetry(HotspotCardState.Status.EXPIRED);
        renderCapabilities();
        updateActionAvailability();
        // A successful status query can come from an older core. Always stage this APK's
        // assets before the new capability command; this does not start the watchdog.
        isDeployed = false;
        ShellUtils.ensureAssets(this, new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) { /* No raw output in capability reports. */ }
            @Override public void onFinished(int exitCode) {
                if (exitCode != 0 || !capabilityQuery.mayContinue(request,
                        ShellUtils.getPrivilegeState(), isForeground && !isDestroyed())) {
                    finishCapabilities(operation, request, null);
                    return;
                }
                isDeployed = true;
                runCapabilities(operation, request, expected);
            }
            @Override public void onError(Throwable error) {
                finishCapabilities(operation, request, null);
            }
        });
    }

    private void runCapabilities(long operation, long request, PrivilegeState expected) {
        final StringBuilder output = new StringBuilder();
        ShellUtils.runCommand(LanguageSettings.coreCommand(this, "capabilities --json"), new ShellUtils.OutputCallback() {
            private boolean tooLarge;
            @Override public void onLine(String line) {
                if (output.length() + line.length() + 1 > 32768) tooLarge = true;
                else if (!tooLarge) output.append(line).append('\n');
            }
            @Override public void onFinished(int exitCode) {
                CapabilityReport report = null;
                if (exitCode == 0 && !tooLarge && capabilityQuery.mayContinue(request,
                        ShellUtils.getPrivilegeState(), isForeground && !isDestroyed())) {
                    try {
                        CapabilityReport parsed = CapabilityJson.parse(output.toString());
                        if (parsed.matchesExecutor(expected.uid)) report = parsed;
                    } catch (Exception ignored) { /* Invalid data stays unknown, never unsupported. */ }
                }
                finishCapabilities(operation, request, report);
            }
            @Override public void onError(Throwable error) {
                finishCapabilities(operation, request, null);
            }
        });
    }

    private void finishCapabilities(long operation, long request, CapabilityReport report) {
        // Release shared ownership before inspecting the Activity that started this query.
        if (!capabilityQuery.finish(request, ShellUtils.getPrivilegeState(), isForeground && !isDestroyed(),
                report, System.currentTimeMillis())) return;
        if (!acceptOperation(operation)) return;
        operationInProgress = false;
        if (isForeground) {
            renderPrivilege(ShellUtils.getPrivilegeState());
            updateActionAvailability();
        }
    }

    private void renderCapabilities() {
        CapabilityReport report = capabilityQuery.report();
        if (report == null) {
            int message;
            switch (capabilityQuery.status()) {
                case RUNNING: message = R.string.capabilities_loading; break;
                case FAILED: message = R.string.capabilities_failed; break;
                case EXPIRED: message = R.string.capabilities_expired; break;
                default: message = R.string.capabilities_idle;
            }
            tvCapabilities.setText(message);
            return;
        }
        String identity = report.executorUid == null ? getString(R.string.capability_unknown)
                : report.hasRootIdentity() ? getString(R.string.capability_root_verified)
                : getString(R.string.capability_not_root, report.executorUid);
        String sixGhz;
        switch (report.sixGhzState) {
            case CHANNELS_REPORTED:
                sixGhz = getString(R.string.capability_channels_reported, report.sixGhzChannels.toString());
                break;
            case NO_CHANNELS: sixGhz = getString(R.string.capability_no_channels); break;
            case ROOT_REQUIRED: sixGhz = getString(R.string.capability_root_required); break;
            default: sixGhz = getString(R.string.capability_unknown);
        }
        String observedAt = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
                .format(new java.util.Date(capabilityQuery.capturedAtMs()));
        tvCapabilities.setText(getString(R.string.capabilities_result,
                observedAt, identity, sixGhz, featureLabel(report.softapMlo), featureLabel(report.bridgedAp),
                featureLabel(report.dbs), featureLabel(report.driverDualAp))
                + (report.hasUnknownEvidence() ? "\n" + getString(R.string.capabilities_partial) : ""));
    }

    private String featureLabel(CapabilityReport.Feature feature) {
        switch (feature) {
            case REPORTED: return getString(R.string.capability_reported);
            case NOT_REPORTED: return getString(R.string.capability_not_reported);
            case ROOT_REQUIRED: return getString(R.string.capability_root_required);
            default: return getString(R.string.capability_unknown);
        }
    }

    private void copyCapabilities() {
        if (!isForeground || operationBusy()) return;
        // Recheck identity at click time; a disconnected channel cannot export a current report.
        renderPrivilege(ShellUtils.getPrivilegeState());
        CapabilityReport report = capabilityQuery.report();
        if (report == null) return;
        try {
            String diagnostic = CapabilityJson.export(report, capabilityQuery.capturedAtMs());
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard == null) throw new IllegalStateException("Clipboard unavailable");
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.capabilities_title), diagnostic));
            Toast.makeText(this, R.string.capabilities_copied, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
            Toast.makeText(this, R.string.capabilities_copy_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void ensureWatchdogRunning(PrivilegeState expected) {
        if (expected.backend != PrivilegeState.Backend.SHIZUKU
                || expected.uid != PrivilegeState.SHELL_UID || isWatchdogStarted) return;
        ShellUtils.runCommand(
                "if ! ps -ef | grep -v grep | grep -q 'shizuku_watchdog.sh'; then " +
                "nohup /data/local/tmp/shizuku_watchdog.sh >/dev/null 2>&1 & echo 'WATCHDOG_SPAWNED'; " +
                "else echo 'WATCHDOG_ALREADY_RUNNING'; fi",
                new ShellUtils.OutputCallback() {
                    private boolean reportedRunning;

                    @Override
                    public void onLine(String line) {
                        reportedRunning |= "WATCHDOG_SPAWNED".equals(line)
                                || "WATCHDOG_ALREADY_RUNNING".equals(line);
                    }

                    @Override
                    public void onFinished(int exitCode) {
                        if (isDestroyed() || ShellUtils.getPrivilegeState() != expected) return;
                        isWatchdogStarted = exitCode == 0 && reportedRunning;
                        if (isWatchdogStarted) logConsole(getString(R.string.log_watchdog_active));
                    }

                    @Override
                    public void onError(Throwable error) {
                        if (isDestroyed() || ShellUtils.getPrivilegeState() != expected) return;
                        isWatchdogStarted = false;
                        logConsole(getString(R.string.log_cmd_failed, LanguageSettings.errorMessage(MainActivity.this, error)));
                    }
                });
    }

    private boolean acceptOperation(long generation) {
        return !isDestroyed() && generation == operationGeneration;
    }

    private boolean operationBusy() {
        return operationInProgress || capabilityQuery.isBusy() || CONTROL.isBusy() || IdleTimeoutPanel.isBusy() || MloDiagnosticsPanel.isBusy() || MloExperimentPanel.isBusy() || MloActivationPanel.isBusy() || CheckpointPanel.isBusy() || TransactionPanel.isBusy();
    }

    private void ensureDeployedAndRun(String command, ControlOperationState.Kind kind) {
        final PrivilegeState expected = ShellUtils.getPrivilegeState();
        renderPrivilege(expected);
        if (!expected.isReady()) {
            logConsole(getString(R.string.warn_privilege_required));
            return;
        }
        if (operationBusy()) return;
        operationInProgress = true;
        operationGeneration++;
        final long request = CONTROL.begin(kind, expected, android.os.SystemClock.elapsedRealtime(), !isDeployed);
        idleTimeoutPanel.expireSnapshot();
        mloDiagnosticsPanel.expireSnapshot();
        mloExperimentPanel.expireSnapshot();
        mloActivationPanel.expireSnapshot();
        checkpointPanel.expireSnapshot();
        transactionPanel.expireSnapshot();
        mloDiagnosticsPanel.render();
        clearClientTelemetry(HotspotCardState.Status.EXPIRED);
        invalidateRuntimeSnapshot();
        renderControlOperation();
        updateActionAvailability();
        if (isDeployed) {
            runControlCommand(command, kind, request, expected);
            return;
        }
        logConsole(getString(R.string.log_deploying));
        ShellUtils.ensureAssets(this, new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) {
                if (!isDestroyed() && CONTROL.owns(request)) logConsole(line);
            }
            @Override public void onFinished(int exitCode) {
                if (!CONTROL.owns(request)) return;
                boolean prepared = CONTROL.prepared(request, ShellUtils.getPrivilegeState(), exitCode == 0,
                        ControlOperationState.Failure.OTHER, android.os.SystemClock.elapsedRealtime());
                if (!prepared) {
                    finishControlUi(false);
                    return;
                }
                if (!isDestroyed()) {
                    isDeployed = true;
                    renderControlOperation();
                }
                ensureWatchdogRunning(expected);
                runControlCommand(command, kind, request, expected);
            }
            @Override public void onError(Throwable error) {
                if (!CONTROL.owns(request)) return;
                CONTROL.failed(request, ShellUtils.getPrivilegeState(), controlFailure(error),
                        android.os.SystemClock.elapsedRealtime());
                if (!isDestroyed()) isDeployed = false;
                finishControlUi(false);
            }
        });
    }

    private void runControlCommand(String command, ControlOperationState.Kind kind, long request, PrivilegeState expected) {
        if (!isDestroyed()) logConsole("$ " + command);
        ShellUtils.runCommand(command, kind == ControlOperationState.Kind.APPLY
                ? ShellUtils.HOTSPOT_APPLY_TIMEOUT_MS : ShellUtils.COMMAND_TIMEOUT_MS,
                new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) {
                if (!isDestroyed() && CONTROL.owns(request)) logConsole(line);
            }
            @Override public void onFinished(int exitCode) {
                if (!CONTROL.completed(request, ShellUtils.getPrivilegeState(), exitCode,
                        android.os.SystemClock.elapsedRealtime())) return;
                if (!isDestroyed()) logConsole(getString(exitCode == 0 ? R.string.log_cmd_finished
                        : R.string.log_cmd_exit_failed, exitCode));
                finishControlUi(true);
            }
            @Override public void onError(Throwable error) {
                if (!CONTROL.failed(request, ShellUtils.getPrivilegeState(), controlFailure(error),
                        android.os.SystemClock.elapsedRealtime())) return;
                if (!isDestroyed()) logConsole(getString(R.string.log_cmd_failed, LanguageSettings.errorMessage(MainActivity.this, error)));
                finishControlUi(false);
            }
        });
    }

    private ControlOperationState.Failure controlFailure(Throwable error) {
        if (error instanceof ShellSession.CommandTimeoutException) return ControlOperationState.Failure.TIMEOUT;
        if (!ShellUtils.getPrivilegeState().isReady()) return ControlOperationState.Failure.CHANNEL_CHANGED;
        return ControlOperationState.Failure.OTHER;
    }

    private void finishControlUi(boolean refreshAfter) {
        // Shared facts are already recorded. A destroyed owner must not render or clear another Activity's lock.
        if (isDestroyed()) return;
        operationInProgress = false;
        renderPrivilege(ShellUtils.getPrivilegeState());
        updateActionAvailability();
        if (refreshAfter && isForeground) queryStatus();
    }

    private void renderControlOperation() {
        progressControl.setVisibility(CONTROL.isBusy() ? View.VISIBLE : View.GONE);
        tvControlElapsed.setVisibility(CONTROL.kind() == null ? View.GONE : View.VISIBLE);
        tvControlElapsed.setText(getString(CONTROL.isBusy() ? R.string.control_elapsed : R.string.control_duration,
                CONTROL.elapsedSeconds(android.os.SystemClock.elapsedRealtime())));
        int title = R.string.control_idle;
        int detail = R.string.control_fact_hint;
        switch (CONTROL.outcome()) {
            case PREPARATION_FAILED:
                title = R.string.control_preparation_failed;
                detail = CONTROL.failure() == ControlOperationState.Failure.TIMEOUT
                        || CONTROL.failure() == ControlOperationState.Failure.CHANNEL_CHANGED
                        ? R.string.control_preparation_permission : R.string.control_not_submitted;
                break;
            case UNCONFIRMED:
                title = CONTROL.failure() == ControlOperationState.Failure.TIMEOUT
                        ? R.string.control_timeout : R.string.control_unconfirmed;
                detail = R.string.control_verify_again;
                break;
            case COMMAND_FAILED:
                tvControlStatus.setText(getString(R.string.control_exit_failed, CONTROL.exitCode()));
                tvControlDetail.setText(R.string.control_failure_effects);
                return;
            case COMMAND_OK:
                if (CONTROL.kind() == ControlOperationState.Kind.APPLY) {
                    title = R.string.control_apply_verified;
                    detail = R.string.control_discovery_unverified;
                } else {
                    title = R.string.control_stop_command_done;
                    switch (CONTROL.stopReadback()) {
                        case SYSTEM_RUNNING: detail = R.string.control_stop_still_running; break;
                        case SNAPSHOT_NO_ACTIVE: detail = R.string.control_stop_no_active; break;
                        case PENDING: detail = R.string.control_stop_readback_pending; break;
                        default: detail = R.string.control_stop_readback_unknown;
                    }
                }
                break;
            case NONE:
                if (CONTROL.isBusy()) {
                    if (CONTROL.phase() == ControlOperationState.Phase.PREPARING) title = R.string.control_preparing;
                    else if (CONTROL.kind() == ControlOperationState.Kind.APPLY) title = R.string.control_applying;
                    else title = R.string.control_stopping;
                    detail = R.string.control_waiting;
                }
                break;
        }
        tvControlStatus.setText(title);
        tvControlDetail.setText(detail);
    }

    private void queryStatus() {
        if (isDestroyed() || !isForeground || operationBusy() || statusQueryInProgress) return;
        PrivilegeState expected = ShellUtils.getPrivilegeState();
        renderPrivilege(expected);
        if (!expected.isReady()) return;
        final long generation = ++statusQueryGeneration;
        final long controlRequest = CONTROL.token();
        statusQueryInProgress = true;
        updateActionAvailability();
        final StringBuilder output = new StringBuilder();
        ShellUtils.runCommand(LanguageSettings.coreCommand(this, "status --json"), new ShellUtils.OutputCallback() {
            @Override
            public void onLine(String line) {
                output.append(line).append("\n");
            }

            @Override
            public void onFinished(int exitCode) {
                if (!acceptStatusResult(generation, expected)) return;
                Boolean running = null;
                if (exitCode == 0) running = parseAndUpdateStatus(output.toString());
                else showStatusQueryFailure();
                CONTROL.observedStop(controlRequest, expected, running);
                renderControlOperation();
            }

            @Override
            public void onError(Throwable error) {
                if (!acceptStatusResult(generation, expected)) return;
                showStatusQueryFailure();
                CONTROL.observedStop(controlRequest, expected, null);
                renderControlOperation();
            }
        });
    }

    private boolean acceptStatusResult(long generation, PrivilegeState expected) {
        if (isDestroyed() || !isForeground || generation != statusQueryGeneration) return false;
        statusQueryInProgress = false;
        PrivilegeState current = ShellUtils.getPrivilegeState();
        renderPrivilege(current);
        updateActionAvailability();
        return current == expected && current.isReady();
    }

    private Boolean parseAndUpdateStatus(String raw) {
        if (raw == null) { showStatusQueryFailure(); return null; }
        try {
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}');
            if (start != -1 && end != -1 && end > start) {
                String jsonStr = raw.substring(start, end + 1);
                JSONObject json = new JSONObject(jsonStr);
                if (!json.has("is_running") || !(json.get("is_running") instanceof Boolean)) {
                    showStatusQueryFailure();
                    return null;
                }
                // A working status runtime should be reused, not redeployed on page open.
                isDeployed = true;
                queryChannelOptions(currentRadio.selectedBand.key + ":" + currentRadio.selectedBandwidth);
                boolean isRunning = json.getBoolean("is_running");
                String ssid = json.optString("ssid", "--");
                int channel = json.optInt("channel", 0);
                int freq = json.optInt("frequency", 0);
                String sec = json.optString("security", "");

                if (isRunning) {
                    tvHotspotState.setText(R.string.state_running);
                    tvHotspotState.setBackgroundResource(R.drawable.md_badge_green);
                    tvHotspotState.setTextColor(Color.parseColor("#6DD58C"));
                } else {
                    tvHotspotState.setText(R.string.state_stopped);
                    tvHotspotState.setBackgroundResource(R.drawable.md_badge_gray);
                    tvHotspotState.setTextColor(Color.parseColor("#938F99"));
                }

                boolean isHidden = json.optBoolean("is_hidden", false);
                if (isHidden && !ssid.startsWith("[隐藏]") && !ssid.startsWith("[Hidden]") && !"--".equals(ssid)) {
                    tvHotspotSsid.setText(ssid + " (隐藏/Hidden)");
                } else {
                    tvHotspotSsid.setText(ssid);
                }

                // Metric 2: Band & Channel
                if (isRunning && (freq > 0 || channel > 0)) {
                    int bandLabel;
                    switch (FrameworkChannelState.bandFromFrequency(freq)) {
                        case GHZ_24: bandLabel = R.string.band_24g_channel_pattern; break;
                        case GHZ_5: bandLabel = R.string.band_5g_channel_pattern; break;
                        case GHZ_6: bandLabel = R.string.band_6g_channel_pattern; break;
                        default: bandLabel = R.string.channel_prefix_pattern;
                    }
                    tvMetricChannel.setText(channel > 0 ? getString(bandLabel, channel) : getString(R.string.placeholder_dash));
                    tvMetricBand.setText(freq > 0 ? getString(R.string.freq_mhz_pattern, freq)
                            : getString(R.string.runtime_band_unknown));
                } else {
                    tvMetricChannel.setText(R.string.placeholder_dash);
                    tvMetricBand.setText(R.string.placeholder_dash);
                }

                // Metric 4: Security
                if (isRunning) {
                    tvMetricSecurity.setText(RadioConfig.Security.statusLabelResource(sec));
                    tvMetricSecDesc.setText(RadioConfig.Security.statusDescriptionResource(sec));
                } else {
                    tvMetricSecurity.setText(R.string.placeholder_dash);
                    tvMetricSecDesc.setText(R.string.placeholder_dash);
                }
                return isRunning;
            }
        } catch (Throwable ignored) {}

        showStatusQueryFailure();
        return null;
    }

    private void clearClientTelemetry(HotspotCardState.Status reason) {
        clientQueryGeneration++;
        clientQueryInProgress = false;
        clientCards.clear(reason);
        renderClientCards();
    }

    private void queryClients() {
        if (!isForeground || isDestroyed() || operationBusy() || clientQueryInProgress) return;
        PrivilegeState expected = ShellUtils.getPrivilegeState();
        if (!expected.isReady() || expected.uid != PrivilegeState.ROOT_UID) {
            clearClientTelemetry(HotspotCardState.Status.ROOT_REQUIRED);
            return;
        }
        final long startedAt = android.os.SystemClock.elapsedRealtime();
        if (startedAt - lastClientRequestMs < 1000) return;
        lastClientRequestMs = startedAt;
        clientQueryInProgress = true;
        final long generation = ++clientQueryGeneration;
        final StringBuilder output = new StringBuilder();
        ShellUtils.runCommand(LanguageSettings.coreCommand(this, "clients --json"), new ShellUtils.OutputCallback() {
            @Override public void onLine(String line) { output.append(line).append('\n'); }
            @Override public void onFinished(int code) {
                if (!acceptClientResult(generation, expected)) return;
                if (code != 0) {
                    clearClientTelemetry(HotspotCardState.Status.UNAVAILABLE);
                    return;
                }
                parseClientTelemetry(output.toString(), startedAt);
            }
            @Override public void onError(Throwable error) {
                if (acceptClientResult(generation, expected)) {
                    clearClientTelemetry(HotspotCardState.Status.UNAVAILABLE);
                }
            }
        });
    }

    private boolean acceptClientResult(long generation, PrivilegeState expected) {
        if (!isForeground || isDestroyed() || generation != clientQueryGeneration) return false;
        clientQueryInProgress = false;
        PrivilegeState current = ShellUtils.getPrivilegeState();
        if (current != expected || !current.isReady() || current.uid != PrivilegeState.ROOT_UID) {
            clearClientTelemetry(HotspotCardState.Status.ROOT_REQUIRED);
            return false;
        }
        return true;
    }

    private void parseClientTelemetry(String raw, long startedAt) {
        try {
            JSONObject json = new JSONObject(raw.trim());
            if (json.getInt("schema_version") != 1) throw new IllegalArgumentException("client schema");
            String state = json.getString("status");
            if (!"ready".equals(state)) {
                HotspotCardState.Status reason = "root_required".equals(state)
                        ? HotspotCardState.Status.ROOT_REQUIRED : ("no_ap".equals(state)
                        ? HotspotCardState.Status.NO_AP : HotspotCardState.Status.UNAVAILABLE);
                clearClientTelemetry(reason);
                return;
            }
            org.json.JSONArray array = json.getJSONArray("clients");
            java.util.ArrayList<HotspotCardState.Peer> peers = new java.util.ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject peer = array.getJSONObject(i);
                peers.add(new HotspotCardState.Peer(peer.getString("interface"), peer.getString("mac"),
                        peer.getLong("connected_seconds"), peer.optLong("tx_kbps", 0),
                        peer.optLong("rx_kbps", 0), peer.optLong("tx_packets", -1),
                        peer.optLong("rx_packets", -1), peer.optString("protocol", ""),
                        peer.optString("protocol_evidence", "")));
            }
            long now = android.os.SystemClock.elapsedRealtime();
            long wallAge = System.currentTimeMillis() - json.getLong("sampled_at_ms");
            // Both clocks must be plausible. Monotonic round-trip also includes shell queue delay.
            long age = wallAge < -1000 ? HotspotCardState.MAX_AGE_MS
                    : Math.max(now - startedAt, Math.max(0, wallAge));
            clientCards.update(peers, now, age);
            renderClientCards();
        } catch (org.json.JSONException | IllegalArgumentException error) {
            clearClientTelemetry(HotspotCardState.Status.UNAVAILABLE);
        }
    }

    private void showClientPicker() {
        List<HotspotCardState.Peer> peers = clientCards.peers();
        if (peers.size() < 2) return;
        String[] labels = new String[peers.size()];
        String[] keys = new String[peers.size()];
        for (int i = 0; i < peers.size(); i++) {
            labels[i] = peers.get(i).mac + " · " + peers.get(i).interfaceName;
            keys[i] = peers.get(i).key;
        }
        new AlertDialog.Builder(this).setTitle(R.string.client_choose)
                .setItems(labels, (dialog, which) -> {
                    clientCards.select(keys[which]);
                    renderClientCards();
                }).show();
    }

    /** Only this renderer owns the client protocol and PHY cards. AP reports cannot overwrite them. */
    private void renderClientCards() {
        HotspotCardState.Peer peer = clientCards.selected();
        if (peer == null) {
            for (TextView value : new TextView[]{tvMetricRate, tvMetricWidth, tvMetricProto, tvMetricQam}) {
                setCardText(value, R.string.placeholder_dash);
            }
            int reason;
            switch (clientCards.status()) {
                case ROOT_REQUIRED: reason = R.string.client_root_required; break;
                case NO_AP: reason = R.string.rate_evidence_stopped; break;
                case NO_CLIENT: reason = R.string.client_none; break;
                case EXPIRED: reason = R.string.client_expired; break;
                default: reason = R.string.rate_evidence_unavailable; break;
            }
            setCardText(tvRateEvidence, reason);
            tvRateEvidence.setClickable(false);
            return;
        }
        setCardText(tvMetricRate, getString(R.string.client_rates, formatPhyRate(peer.txKbps), formatPhyRate(peer.rxKbps)));
        setCardText(tvMetricWidth, getString(R.string.client_directions,
                rateActivity(peer.txKbps, peer.txUpdated), rateActivity(peer.rxKbps, peer.rxUpdated)));
        int protocol = R.string.report_protocol_unknown;
        if ("wifi7".equals(peer.protocol)) protocol = R.string.proto_wifi_7;
        else if ("wifi6".equals(peer.protocol)) protocol = R.string.proto_wifi_6;
        else if ("wifi5".equals(peer.protocol)) protocol = R.string.proto_wifi_5;
        setCardText(tvMetricProto, protocol);
        setCardText(tvMetricQam, protocol == R.string.report_protocol_unknown
                ? R.string.client_protocol_unverified
                : ("kernel_rate".equals(peer.protocolEvidence)
                ? R.string.client_protocol_kernel : R.string.client_protocol_eht_frames));
        setCardText(tvRateEvidence, getString(R.string.client_selected, peer.mac, peer.interfaceName)
                + "\n" + getString(R.string.client_phy_explanation)
                + (clientCards.peers().size() > 1 ? "\n" + getString(R.string.client_choose_count, clientCards.peers().size()) : ""));
        tvRateEvidence.setClickable(clientCards.peers().size() > 1);
    }

    private void setCardText(TextView view, int resourceId) {
        setCardText(view, getString(resourceId));
    }

    private void setCardText(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private String formatPhyRate(long kbps) {
        return kbps > 0 ? String.format(getResources().getConfiguration().getLocales().get(0), "%.1f", kbps / 1000.0)
                : getString(R.string.placeholder_dash);
    }

    private String rateActivity(long kbps, boolean updated) {
        return getString(kbps <= 0 ? R.string.client_no_sample
                : (updated ? R.string.client_updated : R.string.client_last_frame));
    }

    private void showStatusQueryFailure() {
        invalidateRuntimeSnapshot();
        tvHotspotState.setText(R.string.state_query_failed);
        tvHotspotState.setTextColor(Color.parseColor("#F2B8B5"));
    }

    private void invalidateRuntimeSnapshot() {
        statusQueryGeneration++;
        statusQueryInProgress = false;
        tvHotspotSsid.setText(R.string.placeholder_dash);
        tvHotspotState.setText(R.string.state_pending);
        tvHotspotState.setBackgroundResource(R.drawable.md_badge_gray);
        tvHotspotState.setTextColor(getColor(R.color.md_theme_on_surface_variant));
        for (TextView value : new TextView[]{tvMetricChannel,
                tvMetricBand, tvMetricSecurity, tvMetricSecDesc}) {
            value.setText(R.string.placeholder_dash);
        }

    }

    private void logConsole(String text) {
        tvConsole.append(text + "\n");
        scrollConsole.post(new Runnable() {
            @Override
            public void run() {
                scrollConsole.fullScroll(ScrollView.FOCUS_DOWN);
            }
        });
    }
}
