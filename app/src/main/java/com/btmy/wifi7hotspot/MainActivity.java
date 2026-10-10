package com.btmy.wifi7hotspot;

import android.app.Activity;
import android.content.Intent;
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
import android.widget.Toast;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int SHIZUKU_REQ_CODE = 1001;

    // Header & Shizuku
    private TextView tvDeviceInfo;
    private TextView tvShizukuStatus;
    private Button btnReqShizuku;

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

    // Radio Tuning Console Views
    private TextView chipBand24g;
    private TextView chipBand5g;
    private TextView chipBand6g;

    private TextView chipBw20m;
    private TextView chipBw40m;
    private TextView chipBw80m;
    private TextView chipBw160m;
    private TextView chipBw320m;

    private Spinner spinnerChannel;
    private TextView tvChannelHint;

    private TextView chipSecWpa3;
    private TextView chipSecWpa2;

    private View layoutWifi7Toggle;
    private TextView tvWifi7SwitchStatus;

    private Button btnApplyStart;
    private Button btnStop;

    private View cardAntiSleep;
    private View btnAntiSleep;

    private TextView btnClearLog;
    private TextView tvConsole;
    private ScrollView scrollConsole;

    // Radio Config State
    private final RadioConfig currentRadio = new RadioConfig();

    private boolean isDeployed = false;
    private boolean isDeploying = false;
    private boolean isWatchdogStarted = false;

    private final Handler pollHandler = new Handler(Looper.getMainLooper());
    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (ShellUtils.hasShizukuPermission()) {
                queryStatus();
            }
            pollHandler.postDelayed(this, 15000);
        }
    };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = new Shizuku.OnBinderReceivedListener() {
        @Override
        public void onBinderReceived() {
            checkShizukuStatus();
        }
    };

    private final Shizuku.OnBinderDeadListener binderDeadListener = new Shizuku.OnBinderDeadListener() {
        @Override
        public void onBinderDead() {
            checkShizukuStatus();
        }
    };

    private final Shizuku.OnRequestPermissionResultListener permissionResultListener = new Shizuku.OnRequestPermissionResultListener() {
        @Override
        public void onRequestPermissionResult(int requestCode, int grantResult) {
            checkShizukuStatus();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        initViews();
        setupRadioTuningUI();
        setupListeners();

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addRequestPermissionResultListener(permissionResultListener);

        checkShizukuStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkShizukuStatus();
        pollHandler.post(pollRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        pollHandler.removeCallbacks(pollRunnable);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pollHandler.removeCallbacks(pollRunnable);
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener);
            Shizuku.removeBinderDeadListener(binderDeadListener);
            Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        } catch (Throwable ignored) {
        }
    }

    private void initViews() {
        tvDeviceInfo = findViewById(R.id.tv_device_info);
        tvShizukuStatus = findViewById(R.id.tv_shizuku_status);
        btnReqShizuku = findViewById(R.id.btn_req_shizuku);

        tvHotspotState = findViewById(R.id.tv_hotspot_state);
        btnRefresh = findViewById(R.id.btn_refresh);
        tvHotspotSsid = findViewById(R.id.tv_hotspot_ssid);

        tvMetricRate = findViewById(R.id.tv_metric_rate);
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

        chipBw20m = findViewById(R.id.chip_bw_20m);
        chipBw40m = findViewById(R.id.chip_bw_40m);
        chipBw80m = findViewById(R.id.chip_bw_80m);
        chipBw160m = findViewById(R.id.chip_bw_160m);
        chipBw320m = findViewById(R.id.chip_bw_320m);

        spinnerChannel = findViewById(R.id.spinner_channel);
        tvChannelHint = findViewById(R.id.tv_channel_hint);

        chipSecWpa3 = findViewById(R.id.chip_sec_wpa3);
        chipSecWpa2 = findViewById(R.id.chip_sec_wpa2);

        layoutWifi7Toggle = findViewById(R.id.layout_wifi7_toggle);
        tvWifi7SwitchStatus = findViewById(R.id.tv_wifi7_switch_status);

        btnApplyStart = findViewById(R.id.btn_apply_start);
        btnStop = findViewById(R.id.btn_stop);

        cardAntiSleep = findViewById(R.id.card_anti_sleep);
        btnAntiSleep = findViewById(R.id.btn_anti_sleep);

        btnClearLog = findViewById(R.id.btn_clear_log);
        tvConsole = findViewById(R.id.tv_console);
        scrollConsole = findViewById(R.id.scroll_console);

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
        // 6 GHz chip: locked and non-selectable per user request
        chipBand6g.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(MainActivity.this, R.string.warn_6g_locked, Toast.LENGTH_LONG).show();
                logConsole("[!] " + getString(R.string.warn_6g_locked));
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
                Toast.makeText(MainActivity.this, R.string.warn_320m_locked, Toast.LENGTH_SHORT).show();
                logConsole("[!] " + getString(R.string.warn_320m_locked));
            }
        });

        // Security chips
        chipSecWpa3.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectSecurity(RadioConfig.Security.WPA3_SAE);
            }
        });
        chipSecWpa2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (currentRadio.selectedBand == RadioConfig.Band.BAND_6G) {
                    Toast.makeText(MainActivity.this, R.string.warn_6g_requires_wpa3, Toast.LENGTH_SHORT).show();
                    return;
                }
                selectSecurity(RadioConfig.Security.WPA2_PSK);
            }
        });

        // Wi-Fi 7 Switch
        layoutWifi7Toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                currentRadio.wifi7Enabled = !currentRadio.wifi7Enabled;
                updateWifi7UI();
            }
        });

        // Spinner selection
        spinnerChannel.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                RadioConfig.ChannelOption opt = (RadioConfig.ChannelOption) parent.getItemAtPosition(position);
                if (opt != null) {
                    currentRadio.selectedChannel = opt.channel;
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
    }

    private void selectBand(RadioConfig.Band band) {
        if (band == RadioConfig.Band.BAND_6G) {
            Toast.makeText(this, R.string.warn_6g_locked, Toast.LENGTH_LONG).show();
            return;
        }

        currentRadio.selectedBand = band;
        List<Integer> bws = RadioConfig.getAvailableBandwidths(band);
        if (!bws.contains(currentRadio.selectedBandwidth)) {
            currentRadio.selectedBandwidth = bws.get(bws.size() - 1);
        }

        updateBandUI();
        updateBandwidthUI();
        updateChannelSpinnerUI();
        updateSecurityUI();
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
        currentRadio.selectedSecurity = sec;
        updateSecurityUI();
    }

    private void updateBandUI() {
        setChipStyle(chipBand24g, currentRadio.selectedBand == RadioConfig.Band.BAND_24G, true);
        setChipStyle(chipBand5g, currentRadio.selectedBand == RadioConfig.Band.BAND_5G, true);
        // 6 GHz is permanently disabled in this release
        setChipStyle(chipBand6g, false, false);
    }

    private void updateBandwidthUI() {
        List<Integer> available = RadioConfig.getAvailableBandwidths(currentRadio.selectedBand);
        setChipStyle(chipBw20m, currentRadio.selectedBandwidth == 20, available.contains(20));
        setChipStyle(chipBw40m, currentRadio.selectedBandwidth == 40, available.contains(40));
        setChipStyle(chipBw80m, currentRadio.selectedBandwidth == 80, available.contains(80));
        setChipStyle(chipBw160m, currentRadio.selectedBandwidth == 160, available.contains(160));
        // 320 MHz is disabled while 6G is locked
        setChipStyle(chipBw320m, false, false);
    }

    private void updateChannelSpinnerUI() {
        List<RadioConfig.ChannelOption> options = RadioConfig.getChannelOptions(this, currentRadio.selectedBand, currentRadio.selectedBandwidth);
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
        spinnerChannel.setSelection(selectIdx);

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

    private void updateSecurityUI() {
        boolean allowWpa2 = currentRadio.selectedBand != RadioConfig.Band.BAND_6G;
        setChipStyle(chipSecWpa3, currentRadio.selectedSecurity == RadioConfig.Security.WPA3_SAE, true);
        setChipStyle(chipSecWpa2, currentRadio.selectedSecurity == RadioConfig.Security.WPA2_PSK, allowWpa2);
    }

    private void updateWifi7UI() {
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
        btnReqShizuku.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ShellUtils.isShizukuAvailable()) {
                    Intent launchIntent = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                    if (launchIntent != null) {
                        startActivity(launchIntent);
                    } else {
                        Toast.makeText(MainActivity.this, R.string.warn_shizuku_not_found, Toast.LENGTH_LONG).show();
                    }
                } else {
                    ShellUtils.requestShizukuPermission(SHIZUKU_REQ_CODE);
                }
            }
        });

        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                queryStatus();
            }
        });

        btnApplyStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String cmd = currentRadio.buildShellCommand(MainActivity.this);
                logConsole(getString(R.string.log_apply_rf, cmd));
                ensureDeployedAndRun(cmd, true);
            }
        });

        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ensureDeployedAndRun("/data/local/tmp/wifi7core stop", true);
            }
        });

        View.OnClickListener antiSleepAction = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ensureDeployedAndRun("/data/local/tmp/wifi7core antisleep", false);
                logConsole(getString(R.string.log_anti_sleep_locked));
            }
        };
        cardAntiSleep.setOnClickListener(antiSleepAction);
        btnAntiSleep.setOnClickListener(antiSleepAction);

        btnClearLog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tvConsole.setText(R.string.console_cleared);
            }
        });
    }

    private void checkShizukuStatus() {
        if (!ShellUtils.isShizukuAvailable()) {
            tvShizukuStatus.setText(R.string.shizuku_disconnected);
            tvShizukuStatus.setBackgroundResource(R.drawable.md_badge_gray);
            tvShizukuStatus.setTextColor(Color.parseColor("#F2B8B5"));
            btnReqShizuku.setText(R.string.btn_shizuku_open);
            btnReqShizuku.setVisibility(View.VISIBLE);
            return;
        }

        if (!ShellUtils.hasShizukuPermission()) {
            tvShizukuStatus.setText(R.string.shizuku_unauthorized);
            tvShizukuStatus.setBackgroundResource(R.drawable.md_badge_gray);
            tvShizukuStatus.setTextColor(Color.parseColor("#FFD563"));
            btnReqShizuku.setText(R.string.btn_shizuku_request);
            btnReqShizuku.setVisibility(View.VISIBLE);
            return;
        }

        tvShizukuStatus.setText(R.string.shizuku_uid_2000);
        tvShizukuStatus.setBackgroundResource(R.drawable.md_badge_green);
        tvShizukuStatus.setTextColor(Color.parseColor("#6DD58C"));
        btnReqShizuku.setVisibility(View.GONE);

        if (!isDeployed && !isDeploying) {
            deployAssets();
        } else {
            ensureWatchdogRunning();
            queryStatus();
        }
    }

    private void deployAssets() {
        if (isDeploying) return;
        isDeploying = true;
        logConsole(getString(R.string.log_deploying));
        ShellUtils.ensureAssets(this, new ShellUtils.OutputCallback() {
            @Override
            public void onLine(String line) {
                logConsole(line);
            }

            @Override
            public void onFinished(int exitCode) {
                isDeployed = true;
                isDeploying = false;
                ensureWatchdogRunning();
                queryStatus();
            }

            @Override
            public void onError(Throwable t) {
                isDeploying = false;
                logConsole(getString(R.string.log_deploy_error, t.getMessage()));
            }
        });
    }

    private void ensureWatchdogRunning() {
        if (!ShellUtils.hasShizukuPermission() || isWatchdogStarted) return;
        isWatchdogStarted = true;
        ShellUtils.runCommand(
                "if ! ps -ef | grep -v grep | grep -q 'shizuku_watchdog.sh'; then " +
                "nohup /data/local/tmp/shizuku_watchdog.sh >/dev/null 2>&1 & echo 'WATCHDOG_SPAWNED'; " +
                "else echo 'WATCHDOG_ALREADY_RUNNING'; fi",
                new ShellUtils.OutputCallback() {
                    @Override
                    public void onLine(String line) {
                        if ("WATCHDOG_SPAWNED".equals(line) || "WATCHDOG_ALREADY_RUNNING".equals(line)) {
                            logConsole(getString(R.string.log_watchdog_active));
                        }
                    }

                    @Override
                    public void onFinished(int exitCode) {}

                    @Override
                    public void onError(Throwable t) {
                        isWatchdogStarted = false;
                    }
                });
    }

    private void ensureDeployedAndRun(final String cmd, final boolean refreshAfter) {
        if (!ShellUtils.hasShizukuPermission()) {
            logConsole("[!] " + getString(R.string.warn_shizuku_permission));
            checkShizukuStatus();
            return;
        }

        if (!isDeployed) {
            deployAssets();
        }
        runCommandInternal(cmd, refreshAfter);
    }

    private void runCommandInternal(String cmd, final boolean refreshAfter) {
        logConsole("$ " + cmd);
        ShellUtils.runCommand(cmd, new ShellUtils.OutputCallback() {
            @Override
            public void onLine(String line) {
                logConsole(line);
            }

            @Override
            public void onFinished(int exitCode) {
                logConsole(getString(R.string.log_cmd_finished, exitCode));
                if (refreshAfter) {
                    queryStatus();
                }
            }

            @Override
            public void onError(Throwable t) {
                logConsole(getString(R.string.log_cmd_failed, t.getMessage()));
            }
        });
    }

    private void queryStatus() {
        String statusCmd = "/data/local/tmp/wifi7core status --json";

        final StringBuilder sb = new StringBuilder();
        ShellUtils.runCommand(statusCmd, new ShellUtils.OutputCallback() {
            @Override
            public void onLine(String line) {
                sb.append(line).append("\n");
            }

            @Override
            public void onFinished(int exitCode) {
                parseAndUpdateStatus(sb.toString());
            }

            @Override
            public void onError(Throwable t) {
                tvHotspotState.setText(R.string.state_query_failed);
                tvHotspotState.setBackgroundResource(R.drawable.md_badge_gray);
                tvHotspotState.setTextColor(Color.parseColor("#F2B8B5"));
            }
        });
    }

    private void parseAndUpdateStatus(String raw) {
        if (raw == null) return;
        try {
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}');
            if (start != -1 && end != -1 && end > start) {
                String jsonStr = raw.substring(start, end + 1);
                JSONObject json = new JSONObject(jsonStr);
                boolean isRunning = json.optBoolean("is_running", false);
                String ssid = json.optString("ssid", "--");
                int phyRate = json.optInt("phy_rate_mbps", 0);
                int widthMhz = json.optInt("bandwidth_mhz", 0);
                int channel = json.optInt("channel", 0);
                int freq = json.optInt("frequency", 0);
                boolean wifi7 = json.optBoolean("wifi7", false);
                boolean wifi6 = json.optBoolean("wifi6", false);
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

                tvHotspotSsid.setText(ssid);

                // Metric 1: Rate & Bandwidth
                if (isRunning && phyRate > 0) {
                    tvMetricRate.setText(getString(R.string.rate_mbps_pattern, phyRate));
                    tvMetricWidth.setText(widthMhz > 0 ? (widthMhz + " MHz") : getString(R.string.bw_desc_adaptive));
                } else {
                    tvMetricRate.setText(R.string.placeholder_dash);
                    tvMetricWidth.setText(R.string.placeholder_dash);
                }

                // Metric 2: Band & Channel
                if (isRunning && (freq > 0 || channel > 0)) {
                    String bandTitle = getString(freq >= 5950 ? R.string.band_6g_channel_pattern : (freq >= 5000 ? R.string.band_5g_channel_pattern : R.string.band_24g_channel_pattern), channel);
                    tvMetricChannel.setText(bandTitle);
                    tvMetricBand.setText(freq > 0 ? getString(R.string.freq_mhz_pattern, freq) : getString(R.string.channel_prefix_pattern, channel));
                } else {
                    tvMetricChannel.setText(R.string.placeholder_dash);
                    tvMetricBand.setText(R.string.placeholder_dash);
                }

                // Metric 3: Protocol
                if (isRunning) {
                    if (wifi7) {
                        tvMetricProto.setText(R.string.proto_wifi_7);
                        tvMetricQam.setText(R.string.proto_desc_wifi7);
                    } else if (wifi6) {
                        tvMetricProto.setText(R.string.proto_wifi_6);
                        tvMetricQam.setText(R.string.proto_desc_wifi6);
                    } else {
                        tvMetricProto.setText(R.string.proto_wifi_5);
                        tvMetricQam.setText(R.string.proto_desc_wifi5);
                    }
                } else {
                    tvMetricProto.setText(R.string.placeholder_dash);
                    tvMetricQam.setText(R.string.placeholder_dash);
                }

                // Metric 4: Security
                if (isRunning) {
                    if ("wpa3".equalsIgnoreCase(sec)) {
                        tvMetricSecurity.setText(R.string.sec_wpa3_sae);
                        tvMetricSecDesc.setText(R.string.metric_sec_desc_wpa3);
                    } else if ("wpa2".equalsIgnoreCase(sec)) {
                        tvMetricSecurity.setText(R.string.sec_wpa2_psk);
                        tvMetricSecDesc.setText(R.string.metric_sec_desc_wpa2);
                    } else if ("open".equalsIgnoreCase(sec)) {
                        tvMetricSecurity.setText(R.string.sec_open);
                        tvMetricSecDesc.setText(R.string.metric_sec_desc_open);
                    } else {
                        tvMetricSecurity.setText(R.string.sec_mixed);
                        tvMetricSecDesc.setText(R.string.metric_sec_desc_mixed);
                    }
                } else {
                    tvMetricSecurity.setText(R.string.placeholder_dash);
                    tvMetricSecDesc.setText(R.string.placeholder_dash);
                }
                return;
            }
        } catch (Throwable ignored) {}

        parseAndUpdateStatusLegacy(raw);
    }

    private void parseAndUpdateStatusLegacy(String raw) {
        boolean isRunning = false;
        int freq = 0;
        int bandwidth = 0;
        String ssid = "--";
        int channel = 0;
        int securityType = -1;
        boolean beEnabled = false;
        boolean axEnabled = false;

        if (raw.contains("SoftApInfo{") && (raw.contains("frequency=") || raw.contains("wlan"))) {
            isRunning = true;
            Matcher mFreq = Pattern.compile("frequency=\\s*(\\d+)").matcher(raw);
            if (mFreq.find()) {
                freq = Integer.parseInt(mFreq.group(1));
            }
            Matcher mBw = Pattern.compile("bandwidth=\\s*(\\d+)").matcher(raw);
            if (mBw.find()) {
                bandwidth = Integer.parseInt(mBw.group(1));
            }
        }

        Matcher mSsid = Pattern.compile("ssid\\s*=\\s*\"([^\"]+)\"").matcher(raw);
        if (mSsid.find()) {
            ssid = mSsid.group(1);
        }

        Matcher mChan = Pattern.compile("Channels\\s*=\\s*\\{[^=]*=(\\d+)\\}").matcher(raw);
        if (mChan.find()) {
            channel = Integer.parseInt(mChan.group(1));
        }

        Matcher mSec = Pattern.compile("SecurityType\\s*=\\s*(\\d+)").matcher(raw);
        if (mSec.find()) {
            securityType = Integer.parseInt(mSec.group(1));
        }

        if (raw.contains("Ieee80211beEnabled = true")) {
            beEnabled = true;
        }
        if (raw.contains("Ieee80211axEnabled = true")) {
            axEnabled = true;
        }

        // Update State Header
        if (isRunning) {
            tvHotspotState.setText(R.string.state_running);
            tvHotspotState.setBackgroundResource(R.drawable.md_badge_green);
            tvHotspotState.setTextColor(Color.parseColor("#6DD58C"));
        } else {
            tvHotspotState.setText(R.string.state_stopped);
            tvHotspotState.setBackgroundResource(R.drawable.md_badge_gray);
            tvHotspotState.setTextColor(Color.parseColor("#938F99"));
        }

        tvHotspotSsid.setText(ssid);

        String rateStr = getString(R.string.placeholder_dash);
        String widthDetail = getString(R.string.placeholder_dash);
        if (bandwidth == 11) {
            rateStr = getString(R.string.rate_mbps_pattern, 5764);
            widthDetail = getString(R.string.bw_desc_320m);
        } else if (bandwidth == 6) {
            rateStr = getString(R.string.rate_mbps_pattern, beEnabled ? 2882 : 2402);
            widthDetail = getString(R.string.bw_desc_160m);
        } else if (bandwidth == 4) {
            rateStr = getString(R.string.rate_mbps_pattern, beEnabled ? 1441 : 1201);
            widthDetail = getString(R.string.bw_desc_80m);
        } else if (bandwidth == 3) {
            rateStr = getString(R.string.rate_mbps_pattern, beEnabled ? 688 : 574);
            widthDetail = getString(R.string.bw_desc_40m);
        } else if (bandwidth == 2) {
            rateStr = getString(R.string.rate_mbps_pattern, beEnabled ? 344 : 287);
            widthDetail = getString(R.string.bw_desc_20m);
        } else if (isRunning) {
            rateStr = getString(R.string.rate_mbps_pattern, 1201);
            widthDetail = getString(R.string.bw_desc_adaptive);
        }
        tvMetricRate.setText(rateStr);
        tvMetricWidth.setText(widthDetail);

        // Metric 2: Band & Channel
        String bandTitle = getString(R.string.placeholder_dash);
        String bandDetail = getString(R.string.placeholder_dash);
        if (freq >= 5950) {
            int ch = channel > 0 ? channel : (freq - 5950) / 5 + 1;
            bandTitle = getString(R.string.band_6g_channel_pattern, ch);
            bandDetail = getString(R.string.band_desc_6g_pattern, freq);
        } else if (freq >= 5000) {
            int ch = channel > 0 ? channel : (freq - 5000) / 5;
            bandTitle = getString(R.string.band_5g_channel_pattern, ch);
            bandDetail = getString(R.string.freq_mhz_pattern, freq);
        } else if (freq >= 2400) {
            int ch = channel > 0 ? channel : (freq - 2407) / 5;
            bandTitle = getString(R.string.band_24g_channel_pattern, ch);
            bandDetail = getString(R.string.freq_mhz_pattern, freq);
        } else if (channel > 0) {
            bandTitle = getString(channel > 14 ? R.string.band_5g_channel_pattern : R.string.band_24g_channel_pattern, channel);
            bandDetail = getString(R.string.channel_prefix_pattern, channel);
        }
        tvMetricChannel.setText(bandTitle);
        tvMetricBand.setText(bandDetail);

        // Metric 3: Protocol
        if (beEnabled) {
            tvMetricProto.setText(R.string.proto_wifi_7);
            tvMetricQam.setText(R.string.proto_desc_wifi7);
        } else if (axEnabled) {
            tvMetricProto.setText(R.string.proto_wifi_6);
            tvMetricQam.setText(R.string.proto_desc_wifi6);
        } else {
            tvMetricProto.setText(R.string.proto_wifi_5);
            tvMetricQam.setText(R.string.proto_desc_wifi5);
        }

        // Metric 4: Security
        if (securityType == 3) {
            tvMetricSecurity.setText(R.string.sec_wpa3_sae);
            tvMetricSecDesc.setText(R.string.metric_sec_desc_wpa3);
        } else if (securityType == 2) {
            tvMetricSecurity.setText(R.string.sec_wpa2_psk);
            tvMetricSecDesc.setText(R.string.metric_sec_desc_wpa2);
        } else if (securityType == 0) {
            tvMetricSecurity.setText(R.string.sec_open);
            tvMetricSecDesc.setText(R.string.metric_sec_desc_open);
        } else {
            tvMetricSecurity.setText(R.string.sec_mixed);
            tvMetricSecDesc.setText(R.string.metric_sec_desc_mixed);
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
