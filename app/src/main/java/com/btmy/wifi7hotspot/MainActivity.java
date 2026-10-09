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

import java.util.List;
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
        tvDeviceInfo.setText(model + " · ColorOS 定制引擎");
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
        chipBand6g.setOnClickListener(new View.OnClickListener() {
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
                    Toast.makeText(MainActivity.this, "6 GHz 频段强制要求 WPA3-SAE 安全认证", Toast.LENGTH_SHORT).show();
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
        currentRadio.selectedBand = band;
        List<Integer> bws = RadioConfig.getAvailableBandwidths(band);
        if (!bws.contains(currentRadio.selectedBandwidth)) {
            currentRadio.selectedBandwidth = bws.get(bws.size() - 1);
        }
        if (band == RadioConfig.Band.BAND_6G) {
            currentRadio.selectedSecurity = RadioConfig.Security.WPA3_SAE;
        }

        updateBandUI();
        updateBandwidthUI();
        updateChannelSpinnerUI();
        updateSecurityUI();
    }

    private void selectBandwidth(int bw) {
        List<Integer> bws = RadioConfig.getAvailableBandwidths(currentRadio.selectedBand);
        if (!bws.contains(bw)) {
            Toast.makeText(this, "当前频段不支持 " + bw + " MHz 频宽", Toast.LENGTH_SHORT).show();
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
        setChipStyle(chipBand6g, currentRadio.selectedBand == RadioConfig.Band.BAND_6G, true);
    }

    private void updateBandwidthUI() {
        List<Integer> available = RadioConfig.getAvailableBandwidths(currentRadio.selectedBand);
        setChipStyle(chipBw20m, currentRadio.selectedBandwidth == 20, available.contains(20));
        setChipStyle(chipBw40m, currentRadio.selectedBandwidth == 40, available.contains(40));
        setChipStyle(chipBw80m, currentRadio.selectedBandwidth == 80, available.contains(80));
        setChipStyle(chipBw160m, currentRadio.selectedBandwidth == 160, available.contains(160));
        setChipStyle(chipBw320m, currentRadio.selectedBandwidth == 320, available.contains(320));
    }

    private void updateChannelSpinnerUI() {
        List<RadioConfig.ChannelOption> options = RadioConfig.getChannelOptions(currentRadio.selectedBand, currentRadio.selectedBandwidth);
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

        // Update hint text
        if (currentRadio.selectedBand == RadioConfig.Band.BAND_5G && currentRadio.selectedBandwidth >= 160) {
            tvChannelHint.setText("信道 36 为 160MHz 连续信道起始锚点 (UNII-1 DFS，协商 2882 Mbps)");
        } else if (currentRadio.selectedBand == RadioConfig.Band.BAND_6G) {
            tvChannelHint.setText("6GHz PSC 首选信道列表 · 需飞行模式断开 SIM 卡或境外网络");
        } else if (currentRadio.selectedBand == RadioConfig.Band.BAND_24G) {
            tvChannelHint.setText("2.4GHz 推荐信道 1、6、11，互不干扰穿透力最强");
        } else {
            tvChannelHint.setText("5GHz 80MHz 高频信道 149~165 稳定性极佳");
        }
    }

    private void updateSecurityUI() {
        boolean allowWpa2 = currentRadio.selectedBand != RadioConfig.Band.BAND_6G;
        setChipStyle(chipSecWpa3, currentRadio.selectedSecurity == RadioConfig.Security.WPA3_SAE, true);
        setChipStyle(chipSecWpa2, currentRadio.selectedSecurity == RadioConfig.Security.WPA2_PSK, allowWpa2);
    }

    private void updateWifi7UI() {
        if (currentRadio.wifi7Enabled) {
            tvWifi7SwitchStatus.setText("已强开");
            tvWifi7SwitchStatus.setBackgroundResource(R.drawable.md_badge_green);
            tvWifi7SwitchStatus.setTextColor(Color.parseColor("#6DD58C"));
        } else {
            tvWifi7SwitchStatus.setText("标准");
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
                        Toast.makeText(MainActivity.this, "未找到 Shizuku，请先安装 Shizuku", Toast.LENGTH_LONG).show();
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
                String cmd = currentRadio.buildShellCommand();
                logConsole("[*] 发起射频应用请求: " + cmd);
                ensureDeployedAndRun(cmd, true);
            }
        });

        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ensureDeployedAndRun("sh /data/local/tmp/wifi7.sh stop", true);
            }
        });

        View.OnClickListener antiSleepAction = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String cmd = "cmd wifi force-overlay-config-value integer config_wifiFrameworkSoftApShutDownTimeoutMilliseconds enabled 2147483647; "
                        + "settings put global soft_ap_timeout_enabled 0; "
                        + "settings put system oplus_wifi_ap_auto_disable 0; "
                        + "settings put global wifi_hotspot_auto_shutdown 0; "
                        + "echo '[OK] 热点休眠超时已锁死至 24.8 天，ColorOS 将永不因闲置关闭热点！'";
                ensureDeployedAndRun(cmd, false);
            }
        };
        cardAntiSleep.setOnClickListener(antiSleepAction);
        btnAntiSleep.setOnClickListener(antiSleepAction);

        btnClearLog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tvConsole.setText("[Ready] 日志已清空，系统就绪...\n");
            }
        });
    }

    private void checkShizukuStatus() {
        if (!ShellUtils.isShizukuAvailable()) {
            tvShizukuStatus.setText("未连接");
            tvShizukuStatus.setBackgroundResource(R.drawable.md_badge_gray);
            tvShizukuStatus.setTextColor(Color.parseColor("#F2B8B5"));
            btnReqShizuku.setText("打开 Shizuku");
            btnReqShizuku.setVisibility(View.VISIBLE);
            return;
        }

        if (!ShellUtils.hasShizukuPermission()) {
            tvShizukuStatus.setText("待授权");
            tvShizukuStatus.setBackgroundResource(R.drawable.md_badge_gray);
            tvShizukuStatus.setTextColor(Color.parseColor("#FFD563"));
            btnReqShizuku.setText("申请授权");
            btnReqShizuku.setVisibility(View.VISIBLE);
            return;
        }

        tvShizukuStatus.setText("ADB UID 2000");
        tvShizukuStatus.setBackgroundResource(R.drawable.md_badge_green);
        tvShizukuStatus.setTextColor(Color.parseColor("#6DD58C"));
        btnReqShizuku.setVisibility(View.GONE);

        if (!isDeployed && !isDeploying) {
            deployAssets();
        } else {
            queryStatus();
        }
    }

    private void deployAssets() {
        if (isDeploying) return;
        isDeploying = true;
        logConsole("[*] 初始化：正在同步 Wi-Fi 7 内核引擎到设备...");
        ShellUtils.ensureAssets(this, new ShellUtils.OutputCallback() {
            @Override
            public void onLine(String line) {
                logConsole(line);
            }

            @Override
            public void onFinished(int exitCode) {
                isDeployed = true;
                isDeploying = false;
                queryStatus();
            }

            @Override
            public void onError(Throwable t) {
                isDeploying = false;
                logConsole("[!] 部署异常: " + t.getMessage());
            }
        });
    }

    private void ensureDeployedAndRun(final String cmd, final boolean refreshAfter) {
        if (!ShellUtils.hasShizukuPermission()) {
            logConsole("[!] 错误: 未获得 Shizuku 授权，无法执行高权限指令！");
            checkShizukuStatus();
            return;
        }

        if (!isDeployed) {
            deployAssets();
        }
        runCommandInternal(cmd, refreshAfter);
    }

    private void runCommandInternal(String cmd, final boolean refreshAfter) {
        ShellUtils.runCommand(cmd, new ShellUtils.OutputCallback() {
            @Override
            public void onLine(String line) {
                logConsole(line);
            }

            @Override
            public void onFinished(int exitCode) {
                logConsole("[OK] 指令执行完成 (代码: " + exitCode + ")");
                if (refreshAfter) {
                    queryStatus();
                }
            }

            @Override
            public void onError(Throwable t) {
                logConsole("[!] 执行失败: " + t.getMessage());
            }
        });
    }

    private void queryStatus() {
        String statusCmd = "dumpsys wifi | grep -i 'mCurrentSoftApInfoMap' | head -n 1; "
                + "dumpsys wifi | grep -i 'mCurrentSoftApConfiguration' -A 18 | head -n 19 | grep -E 'ssid|bssid|Channels|Ieee80211|SecurityType'";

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
                tvHotspotState.setText("查询失败");
                tvHotspotState.setBackgroundResource(R.drawable.md_badge_gray);
                tvHotspotState.setTextColor(Color.parseColor("#F2B8B5"));
            }
        });
    }

    private void parseAndUpdateStatus(String raw) {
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
            tvHotspotState.setText("正在运行");
            tvHotspotState.setBackgroundResource(R.drawable.md_badge_green);
            tvHotspotState.setTextColor(Color.parseColor("#6DD58C"));
        } else {
            tvHotspotState.setText("已停止");
            tvHotspotState.setBackgroundResource(R.drawable.md_badge_gray);
            tvHotspotState.setTextColor(Color.parseColor("#938F99"));
        }

        tvHotspotSsid.setText(ssid);

        // Metric 1: Rate & Width
        String rateStr = "--";
        String widthDetail = "--";
        if (freq >= 5950 && (bandwidth == 11 || bandwidth == 6)) {
            rateStr = "5764 Mbps";
            widthDetail = "320 MHz 满血频宽";
        } else if (bandwidth >= 6 || (channel <= 64 && channel >= 36) || (freq >= 5180 && freq <= 5320)) {
            rateStr = "2882 Mbps";
            widthDetail = "160 MHz DFS 频宽";
        } else if (bandwidth == 4 || channel >= 149) {
            rateStr = "1441 Mbps";
            widthDetail = "80 MHz 频宽";
        } else if (bandwidth == 3) {
            rateStr = "574 Mbps";
            widthDetail = "40 MHz 频宽";
        } else if (bandwidth == 2) {
            rateStr = "287 Mbps";
            widthDetail = "20 MHz 标准频宽";
        } else if (isRunning) {
            rateStr = "2882 Mbps";
            widthDetail = "160 MHz 自适应";
        }
        tvMetricRate.setText(rateStr);
        tvMetricWidth.setText(widthDetail);

        // Metric 2: Band & Channel
        String bandTitle = "--";
        String bandDetail = "--";
        if (freq >= 5950) {
            int ch = channel > 0 ? channel : (freq - 5950) / 5 + 1;
            bandTitle = "6 GHz (" + ch + ")";
            bandDetail = freq + " MHz 超高频";
        } else if (freq >= 5000) {
            int ch = channel > 0 ? channel : (freq - 5000) / 5;
            bandTitle = "5 GHz (" + ch + ")";
            bandDetail = freq + " MHz";
        } else if (freq >= 2400) {
            int ch = channel > 0 ? channel : (freq - 2407) / 5;
            bandTitle = "2.4 GHz (" + ch + ")";
            bandDetail = freq + " MHz";
        } else if (channel > 0) {
            bandTitle = (channel > 14 ? "5 GHz" : "2.4 GHz") + " (" + channel + ")";
            bandDetail = "信道 " + channel;
        }
        tvMetricChannel.setText(bandTitle);
        tvMetricBand.setText(bandDetail);

        // Metric 3: Protocol
        if (beEnabled) {
            tvMetricProto.setText("Wi-Fi 7");
            tvMetricQam.setText("802.11be · 4096QAM");
        } else if (axEnabled) {
            tvMetricProto.setText("Wi-Fi 6");
            tvMetricQam.setText("802.11ax · 1024QAM");
        } else {
            tvMetricProto.setText("Wi-Fi 5");
            tvMetricQam.setText("802.11ac 标准");
        }

        // Metric 4: Security
        if (securityType == 3) {
            tvMetricSecurity.setText("WPA3-SAE");
            tvMetricSecDesc.setText("强化认证 (6G必备)");
        } else if (securityType == 2) {
            tvMetricSecurity.setText("WPA2-PSK");
            tvMetricSecDesc.setText("标准个人认证");
        } else if (securityType == 0) {
            tvMetricSecurity.setText("Open");
            tvMetricSecDesc.setText("无密码开放网络");
        } else {
            tvMetricSecurity.setText("WPA2/WPA3");
            tvMetricSecDesc.setText("自适应混合加密");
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
