package com.btmy.wifi7hotspot.binderbridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Minimal zero-business-logic Java Binder transport bridge.
 * Receives typed JSON commands from wifi7core and invokes Android hidden Binder APIs.
 */
public class Main {

    private static final String PACKAGE_SHELL = "com.android.shell";
    private static final int TETHERING_WIFI = 0;
    private static final int CONNECTIVITY_SCOPE_GLOBAL = 1;

    public static void main(String[] args) {
        if (args.length == 0) {
            System.err.println("[ERROR] No JSON payload provided");
            System.exit(1);
            return;
        }

        try {
            JSONObject json = new JSONObject(args[0]);
            String op = json.optString("op", "");

            if ("apply".equalsIgnoreCase(op)) {
                handleApply(json);
                System.out.println("[OK] Hotspot applied and started");
            } else if ("stop".equalsIgnoreCase(op)) {
                handleStop();
                System.out.println("[OK] Hotspot stopped");
            } else {
                System.err.println("[ERROR] Unknown operation: " + op);
                System.exit(1);
            }
        } catch (Throwable t) {
            System.err.println("[ERROR] Binder bridge failure: " + t.getMessage());
            t.printStackTrace(System.err);
            System.exit(1);
        }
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

    private static void handleStop() throws Exception {
        Object iTether = getTetheringService();
        Class<?> listenerClass = Class.forName("android.net.IIntResultListener");
        Method stopMethod = iTether.getClass().getMethod("stopTethering", int.class, String.class, String.class, listenerClass);
        stopMethod.invoke(iTether, TETHERING_WIFI, PACKAGE_SHELL, null, null);
    }

    private static void handleApply(JSONObject json) throws Exception {
        int band = json.getInt("band");
        int bandwidth = json.getInt("bandwidth");
        int channel = json.optInt("channel", 0);
        int security = json.getInt("security");
        boolean wifi7 = json.optBoolean("wifi7", true);
        String explicitPass = json.has("passphrase") && !json.isNull("passphrase") ? json.getString("passphrase") : null;

        JSONArray allowedJson = json.optJSONArray("allowed_acs_channels");
        int[] allowedChannels = null;
        if (allowedJson != null && allowedJson.length() > 0) {
            allowedChannels = new int[allowedJson.length()];
            for (int i = 0; i < allowedJson.length(); i++) {
                allowedChannels[i] = allowedJson.getInt(i);
            }
        }

        Object iWifi = getWifiService();
        Method getSoftApConfigMethod = iWifi.getClass().getMethod("getSoftApConfiguration");
        Object currentConfig = getSoftApConfigMethod.invoke(iWifi);

        Class<?> configClass = Class.forName("android.net.wifi.SoftApConfiguration");
        Class<?> builderClass = Class.forName("android.net.wifi.SoftApConfiguration$Builder");
        Constructor<?> builderCtor = builderClass.getConstructor(configClass);
        Object builder = builderCtor.newInstance(currentConfig);

        // 1. Wi-Fi 6 & 7 protocols
        builderClass.getMethod("setIeee80211axEnabled", boolean.class).invoke(builder, true);
        builderClass.getMethod("setIeee80211beEnabled", boolean.class).invoke(builder, wifi7);

        // 2. Max channel bandwidth
        try {
            builderClass.getMethod("setMaxChannelBandwidth", int.class).invoke(builder, bandwidth);
        } catch (Throwable ignored) {}

        // 3. Channels and Band
        if (allowedChannels != null && allowedChannels.length > 0) {
            builderClass.getMethod("setBand", int.class).invoke(builder, band);
            try {
                builderClass.getMethod("setAllowedAcsChannels", int.class, int[].class).invoke(builder, band, allowedChannels);
            } catch (Throwable ignored) {}
        } else if (channel > 0) {
            builderClass.getMethod("setChannel", int.class, int.class).invoke(builder, channel, band);
        } else {
            builderClass.getMethod("setBand", int.class).invoke(builder, band);
        }

        // 4. Passphrase & Security
        String pass = explicitPass;
        if (pass == null || pass.length() < 8) {
            try {
                pass = (String) configClass.getMethod("getPassphrase").invoke(currentConfig);
            } catch (Throwable ignored) {}
        }
        if (pass == null || pass.length() < 8) {
            pass = "12345678";
        }
        builderClass.getMethod("setPassphrase", String.class, int.class).invoke(builder, pass, security);

        // 5. Commit configuration
        Object newConfig = builderClass.getMethod("build").invoke(builder);
        Method setSoftApConfigMethod = iWifi.getClass().getMethod("setSoftApConfiguration", configClass, String.class);
        setSoftApConfigMethod.invoke(iWifi, newConfig, PACKAGE_SHELL);

        // 6. Stop existing hotspot
        try {
            handleStop();
            Thread.sleep(600);
        } catch (Throwable ignored) {}

        // 7. Start tethering with TetheringRequestParcel
        Object iTether = getTetheringService();
        Class<?> parcelClass = Class.forName("android.net.TetheringRequestParcel");
        Object parcel = parcelClass.getConstructor().newInstance();

        Field tetheringTypeField = parcelClass.getField("tetheringType");
        tetheringTypeField.setInt(parcel, TETHERING_WIFI);

        Field scopeField = parcelClass.getField("connectivityScope");
        scopeField.setInt(parcel, CONNECTIVITY_SCOPE_GLOBAL);

        Field exemptField = parcelClass.getField("exemptFromEntitlementCheck");
        exemptField.setBoolean(parcel, true);

        Field showUiField = parcelClass.getField("showProvisioningUi");
        showUiField.setBoolean(parcel, false);

        Field pkgField = parcelClass.getField("packageName");
        pkgField.set(parcel, PACKAGE_SHELL);

        Field softApConfigField = parcelClass.getField("softApConfig");
        softApConfigField.set(parcel, newConfig);

        Class<?> listenerClass = Class.forName("android.net.IIntResultListener");
        Method startMethod = iTether.getClass().getMethod("startTethering", parcelClass, String.class, String.class, listenerClass);
        startMethod.invoke(iTether, parcel, PACKAGE_SHELL, null, null);
    }
}
