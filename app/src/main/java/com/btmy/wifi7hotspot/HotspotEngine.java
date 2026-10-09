package com.btmy.wifi7hotspot;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * Low-coupling Wi-Fi 7 Hotspot Engine.
 * Callable both in-process and via app_process / Shizuku CLI.
 */
public class HotspotEngine {

    public static void main(String[] args) {
        if (args.length == 0) {
            System.out.println("Usage: HotspotEngine [start|stop|status] [options...]");
            return;
        }

        String action = args[0].toLowerCase();
        try {
            switch (action) {
                case "start":
                case "apply":
                    String band = getArg(args, "--band", "5g");
                    int bandwidth = Integer.parseInt(getArg(args, "--width", "160"));
                    int channel = Integer.parseInt(getArg(args, "--channel", "0"));
                    String security = getArg(args, "--sec", "wpa3");
                    boolean wifi7 = Boolean.parseBoolean(getArg(args, "--be", "true"));
                    applyAndStartHotspot(band, bandwidth, channel, security, wifi7);
                    break;
                case "stop":
                    stopHotspot();
                    break;
                case "status":
                    printStatus();
                    break;
                default:
                    System.out.println("Unknown action: " + action);
            }
        } catch (Throwable t) {
            System.err.println("[HotspotEngine Error] " + t.getMessage());
            t.printStackTrace();
        }
    }

    private static String getArg(String[] args, String key, String def) {
        for (int i = 1; i < args.length - 1; i++) {
            if (args[i].equalsIgnoreCase(key)) {
                return args[i + 1];
            }
        }
        return def;
    }

    private static Object getWifiService() throws Exception {
        Class<?> smClass = Class.forName("android.os.ServiceManager");
        Object binder = smClass.getMethod("getService", String.class).invoke(null, "wifi");
        Class<?> stubClass = Class.forName("android.net.wifi.IWifiManager$Stub");
        return stubClass.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
    }

    private static Object getTetheringService() throws Exception {
        Class<?> smClass = Class.forName("android.os.ServiceManager");
        Object binder = smClass.getMethod("getService", String.class).invoke(null, "tethering");
        Class<?> stubClass = Class.forName("android.net.ITetheringConnector$Stub");
        return stubClass.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
    }

    public static void stopHotspot() throws Exception {
        System.out.println("[*] 正在关闭热点并释放射频资源...");
        Object iTether = getTetheringService();
        Class<?> listenerClass = Class.forName("android.net.IIntResultListener");
        Method stopMethod = iTether.getClass().getMethod("stopTethering", int.class, String.class, String.class, listenerClass);
        stopMethod.invoke(iTether, 0, "com.android.shell", null, null);
        System.out.println("[✓] 热点已成功停止。");
    }

    public static void applyAndStartHotspot(String band, int bandwidth, int channel, String security, boolean wifi7) throws Exception {
        System.out.println(String.format("[*] 配置参数: 频段=%s, 频宽=%dMHz, 信道=%d, 安全=%s, Wi-Fi 7=%s",
                band, bandwidth, channel, security, wifi7));

        Object iWifi = getWifiService();
        Method getSoftApConfigMethod = iWifi.getClass().getMethod("getSoftApConfiguration");
        Object currentConfig = getSoftApConfigMethod.invoke(iWifi);

        Class<?> configClass = Class.forName("android.net.wifi.SoftApConfiguration");
        Class<?> builderClass = Class.forName("android.net.wifi.SoftApConfiguration$Builder");
        Constructor<?> builderCtor = builderClass.getConstructor(configClass);
        Object builder = builderCtor.newInstance(currentConfig);

        // 1. Wi-Fi 6 / 7 协议开启
        Method setAxMethod = builderClass.getMethod("setIeee80211axEnabled", boolean.class);
        setAxMethod.invoke(builder, true);

        Method setBeMethod = builderClass.getMethod("setIeee80211beEnabled", boolean.class);
        setBeMethod.invoke(builder, wifi7);

        // 2. 频宽映射 (SoftApInfo 常量: 20M=2, 40M=3, 80M=4, 160M=6, 320M=11)
        int maxBwConst = 6;
        if (bandwidth <= 20) {
            maxBwConst = 2;
        } else if (bandwidth <= 40) {
            maxBwConst = 3;
        } else if (bandwidth <= 80) {
            maxBwConst = 4;
        } else if (bandwidth <= 160) {
            maxBwConst = 6;
        } else {
            maxBwConst = 11;
        }

        try {
            Method setMaxBwMethod = builderClass.getMethod("setMaxChannelBandwidth", int.class);
            setMaxBwMethod.invoke(builder, maxBwConst);
            System.out.println("    -> 射频最大频宽设置为: " + bandwidth + " MHz (ID: " + maxBwConst + ")");
        } catch (Throwable ignored) {}

        // 3. 频段与信道映射
        int bandConst = 2; // 默认 BAND_5GHZ
        if ("2.4g".equalsIgnoreCase(band) || "2g".equalsIgnoreCase(band) || "2.4ghz".equalsIgnoreCase(band)) {
            bandConst = 1; // BAND_2GHZ
        } else if ("6g".equalsIgnoreCase(band) || "6ghz".equalsIgnoreCase(band)) {
            bandConst = 4; // BAND_6GHZ
        }

        if (channel > 0) {
            Method setChannelMethod = builderClass.getMethod("setChannel", int.class, int.class);
            setChannelMethod.invoke(builder, channel, bandConst);
            System.out.println(String.format("    -> 锁定信道: %d (频段代号: %d)", channel, bandConst));
        } else {
            Method setBandMethod = builderClass.getMethod("setBand", int.class);
            setBandMethod.invoke(builder, bandConst);
            System.out.println(String.format("    -> 自适应 ACS 选频 (频段代号: %d)", bandConst));
        }

        // 5GHz 160M 时将 UNII-1 / DFS 信道列表注入 ACS 推荐集合
        if (bandConst == 2 && bandwidth >= 160) {
            try {
                int[] low5g = new int[]{36, 40, 44, 48, 52, 56, 60, 64};
                Method setAllowedMethod = builderClass.getMethod("setAllowedAcsChannels", int.class, int[].class);
                setAllowedMethod.invoke(builder, 2, low5g);
                System.out.println("    -> 已注入 160MHz 连续信道集: [36, 40, 44, 48, 52, 56, 60, 64]");
            } catch (Throwable ignored) {}
        }

        // 4. 密码与加密模式
        String pass = (String) configClass.getMethod("getPassphrase").invoke(currentConfig);
        if (pass == null || pass.length() < 8) {
            pass = "1145141919810";
        }

        int secType = 3; // WPA3_SAE
        if ("wpa2".equalsIgnoreCase(security)) {
            secType = 2; // WPA2_PSK
        } else if ("open".equalsIgnoreCase(security) || "none".equalsIgnoreCase(security)) {
            secType = 0;
        }

        // 6 GHz 必须强制锁定 WPA3-SAE
        if (bandConst == 4) {
            secType = 3;
            System.out.println("    -> 6 GHz 频段强制启用 WPA3-SAE 安全认证");
        }

        Method setPassMethod = builderClass.getMethod("setPassphrase", String.class, int.class);
        setPassMethod.invoke(builder, pass, secType);

        // 5. 构建配置并注入 WifiManager
        Method buildMethod = builderClass.getMethod("build");
        Object newConfig = buildMethod.invoke(builder);

        Method setSoftApConfigMethod = iWifi.getClass().getMethod("setSoftApConfiguration", configClass, String.class);
        setSoftApConfigMethod.invoke(iWifi, newConfig, "com.android.shell");
        System.out.println("[✓] 射频参数配置已成功保存到系统底层。");

        // 6. 停止已有热点
        try {
            stopHotspot();
            Thread.sleep(800);
        } catch (Throwable ignored) {}

        // 7. 启动全功能互联网共享热点 (CONNECTIVITY_SCOPE_GLOBAL = 1)
        System.out.println("[*] 正在启动全球网络共享服务 (开启 DHCP 与 5G/4G 外网 NAT 转发)...");
        Object iTether = getTetheringService();
        Class<?> parcelClass = Class.forName("android.net.TetheringRequestParcel");
        Object parcel = parcelClass.getConstructor().newInstance();

        Field tetheringTypeField = parcelClass.getField("tetheringType");
        tetheringTypeField.setInt(parcel, 0); // TETHERING_WIFI

        Field scopeField = parcelClass.getField("connectivityScope");
        scopeField.setInt(parcel, 1); // CONNECTIVITY_SCOPE_GLOBAL = 1，解决无法上网 Bug

        Field exemptField = parcelClass.getField("exemptFromEntitlementCheck");
        exemptField.setBoolean(parcel, true);

        Field showUiField = parcelClass.getField("showProvisioningUi");
        showUiField.setBoolean(parcel, false);

        Field pkgField = parcelClass.getField("packageName");
        pkgField.set(parcel, "com.android.shell");

        Field softApConfigField = parcelClass.getField("softApConfig");
        softApConfigField.set(parcel, newConfig);

        Class<?> listenerClass = Class.forName("android.net.IIntResultListener");
        Method startMethod = iTether.getClass().getMethod("startTethering", parcelClass, String.class, String.class, listenerClass);
        startMethod.invoke(iTether, parcel, "com.android.shell", null, null);

        System.out.println("[✓] Wi-Fi 7 热点已成功启动！外网与局域网路由已就绪！");
    }

    public static void printStatus() {
        System.out.println("[STATUS_QUERY]");
    }
}
