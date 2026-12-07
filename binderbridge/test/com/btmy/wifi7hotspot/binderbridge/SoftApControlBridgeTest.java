package com.btmy.wifi7hotspot.binderbridge;

import java.util.Arrays;

/**
 * Host-JVM reflection regression suite exercising {@link SoftApControlBridge} across
 * Android 12 (SDK 31), Android 14 (SDK 34), and Android 16 (SDK 36) stub frameworks.
 */
public final class SoftApControlBridgeTest {

    private static final String SECRET_EXPLICIT = "PRIVATE_EXPLICIT_PASS_999";
    private static final String SECRET_STORED = "PRIVATE_STORED_PASS_888";
    private static int assertions;

    public static void main(String[] args) {
        testAndroid12Sdk31();
        testAndroid14Sdk34();
        testAndroid16Sdk36Fallbacks();
        testStopAndGuards();
        System.err.println("PASS: " + assertions + " SoftApControlBridge multi-SDK assertions");
    }

    private static void emit(SoftApControlBridge.Response resp) {
        check(!resp.json.contains(SECRET_EXPLICIT), "explicit passphrase leaked in JSON: " + resp.json);
        check(!resp.json.contains(SECRET_STORED), "stored passphrase leaked in JSON: " + resp.json);
        System.out.println(resp.json);
    }

    private static void testAndroid12Sdk31() {
        Sdk31Env env = new Sdk31Env();
        SoftApControlBridge.Response probe = SoftApControlBridge.probeApi(env);
        emit(probe);
        check(probe.ok, "SDK 31 probe_api ok");
        check(probe.json.contains("\"ieee80211ax_setter\":true"), "SDK 31 has 11ax");
        check(probe.json.contains("\"ieee80211be_setter\":false"), "SDK 31 lacks 11be");
        check(probe.json.contains("\"tethering_request_builder\":true"), "SDK 31 has builder");
        check(probe.json.contains("\"tethering_request_inline_softap\":false"), "SDK 31 lacks inline softAp");
        check(probe.json.contains("\"tethering_parcel_uid_field\":false"), "SDK 31 lacks parcel.uid");

        // Wi-Fi 6 (wifi7=false) must succeed cleanly when setIeee80211beEnabled is absent.
        SoftApControlBridge.ApplyRequest wifi6Req = new SoftApControlBridge.ApplyRequest(
                2, 4, 0, 3, true, false, Boolean.FALSE, new int[] { 36, 40, 44, 48 }, null, false);
        SoftApControlBridge.Response wifi6Resp = SoftApControlBridge.executeApply(wifi6Req, env);
        emit(wifi6Resp);
        check(wifi6Resp.ok, "SDK 31 wifi6 apply ok");
        check(wifi6Resp.json.contains("\"fallback_tier\":1"), "SDK 31 tier 1");
        check(env.wifi.setConfigCount == 1, "SDK 31 committed SoftApConfiguration");
        check(env.wifi.lastCommitted.axEnabled, "SDK 31 set 11ax=true");
        check(SECRET_STORED.equals(env.wifi.lastCommitted.passphrase), "SDK 31 preserved stored passphrase");

        // Wi-Fi 7 (wifi7=true) must fail visibly with unsupported without mutating configuration.
        SoftApControlBridge.ApplyRequest wifi7Req = new SoftApControlBridge.ApplyRequest(
                2, 6, 0, 3, true, true, Boolean.FALSE, new int[] { 36, 40, 44, 48 }, SECRET_EXPLICIT, false);
        SoftApControlBridge.Response wifi7Resp = SoftApControlBridge.executeApply(wifi7Req, env);
        emit(wifi7Resp);
        check(!wifi7Resp.ok, "SDK 31 wifi7 must fail");
        check(wifi7Resp.json.contains("\"error_kind\":\"unsupported\""), "SDK 31 error_kind=unsupported");
        check(wifi7Resp.json.contains("802.11be"), "SDK 31 mentions 802.11be");
        check(env.wifi.setConfigCount == 1, "SDK 31 must not commit when 11be setter missing");
    }

    private static void testAndroid14Sdk34() {
        Sdk34Env env = new Sdk34Env();
        env.wifi.apState = 13; // Active hotspot -> must invoke stopTethering and poll to 11.

        SoftApControlBridge.Response probe = SoftApControlBridge.probeApi(env);
        emit(probe);
        check(probe.ok, "SDK 34 probe ok");
        check(probe.json.contains("\"ieee80211be_setter\":true"), "SDK 34 has 11be");
        check(probe.json.contains("\"tethering_request_inline_softap\":false"), "SDK 34 lacks inline softAp");

        SoftApControlBridge.ApplyRequest req = new SoftApControlBridge.ApplyRequest(
                2, 6, 0, 3, true, true, Boolean.TRUE, new int[] { 36, 40, 44, 48 }, SECRET_EXPLICIT, false);
        SoftApControlBridge.Response resp = SoftApControlBridge.executeApply(req, env);
        emit(resp);
        check(resp.ok, "SDK 34 apply ok");
        check(resp.json.contains("\"fallback_tier\":1"), "SDK 34 tier 1");
        check(resp.json.contains("\"ap_state\":13"), "SDK 34 final apState=13");
        check(env.stopCalls == 1, "SDK 34 stopped active AP once before restart");
        check(env.wifi.lastCommitted.beEnabled, "SDK 34 set 11be=true");
        check(env.wifi.lastCommitted.hiddenSsid, "SDK 34 set hiddenSsid=true");
        check(Arrays.equals(env.wifi.lastCommitted.allowed5g, new int[] { 36, 40, 44, 48 }), "SDK 34 ACS channels");
        check(SECRET_EXPLICIT.equals(env.wifi.lastCommitted.passphrase), "SDK 34 applied explicit passphrase");

        // Secret redaction when an exception message accidentally echoes passphrase.
        env.wifi.throwSecretOnSet = true;
        SoftApControlBridge.Response redacted = SoftApControlBridge.executeApply(req, env);
        emit(redacted);
        check(!redacted.ok, "exception fails apply");
        check(redacted.json.contains("<redacted>"), "secret redacted in error detail");
    }

    private static void testAndroid16Sdk36Fallbacks() {
        // Tier 2 fallback (Xiaomi 13 Android 16 scenario: inline softApConfig triggers code=5, nullCfg succeeds).
        Sdk36Env tier2Env = new Sdk36Env(new int[] { 5, 0 });
        SoftApControlBridge.Response probe = SoftApControlBridge.probeApi(tier2Env);
        emit(probe);
        check(probe.ok, "SDK 36 probe ok");
        check(probe.json.contains("\"tethering_request_inline_softap\":true"), "SDK 36 has inline softAp");
        check(probe.json.contains("\"tethering_parcel_uid_field\":true"), "SDK 36 has parcel.uid");

        SoftApControlBridge.ApplyRequest req = new SoftApControlBridge.ApplyRequest(
                2, 6, 0, 3, true, true, Boolean.FALSE, new int[] { 36, 40, 44, 48 }, null, false);
        SoftApControlBridge.Response tier2Resp = SoftApControlBridge.executeApply(req, tier2Env);
        emit(tier2Resp);
        check(tier2Resp.ok, "SDK 36 tier-2 fallback ok");
        check(tier2Resp.json.contains("\"fallback_tier\":2"), "SDK 36 settled on tier 2");
        check(tier2Env.startCalls == 2, "SDK 36 called startTethering twice");
        check(tier2Env.stopCalls == 0, "SDK 36 skipped redundant stop when apState==11");
        check(tier2Env.observedUids.equals(Arrays.asList(-1, -1)), "SDK 36 Builder preserved uid=-1");
        check(tier2Env.observedInlineSoftAp.equals(Arrays.asList(true, false)), "tier 1 inline, tier 2 null");

        // Tier 3 fallback (exempt=true fails on both tiers, exempt=false succeeds).
        Sdk36Env tier3Env = new Sdk36Env(new int[] { 5, 5, 0 });
        SoftApControlBridge.Response tier3Resp = SoftApControlBridge.executeApply(req, tier3Env);
        emit(tier3Resp);
        check(tier3Resp.ok, "SDK 36 tier-3 fallback ok");
        check(tier3Resp.json.contains("\"fallback_tier\":3"), "SDK 36 settled on tier 3");
        check(tier3Env.observedExempt.equals(Arrays.asList(true, true, false)), "tier 3 disabled exempt");

        // All 3 tiers fail -> structured error with TETHER_ERROR_INTERNAL_ERROR.
        Sdk36Env allFailEnv = new Sdk36Env(new int[] { 5, 5, 5 });
        SoftApControlBridge.Response failResp = SoftApControlBridge.executeApply(req, allFailEnv);
        emit(failResp);
        check(!failResp.ok, "all-3-tier rejection must fail");
        check(failResp.json.contains("\"error_kind\":\"tether_rejected\""), "error_kind=tether_rejected");
        check(failResp.json.contains("\"tether_code\":5"), "tether_code=5");
        check(failResp.json.contains("\"tether_error\":\"TETHER_ERROR_INTERNAL_ERROR\""), "tether_error name");
        check(failResp.json.contains("nullCfg=5: TETHER_ERROR_INTERNAL_ERROR"), "detail includes tier 2");
        check(failResp.json.contains("noExempt=5: TETHER_ERROR_INTERNAL_ERROR"), "detail includes tier 3");

        // Fallback when TetheringRequest$Builder is absent: raw parcel must still explicitly set uid=-1.
        Sdk36Env rawParcelEnv = new Sdk36Env(new int[] { 0 });
        rawParcelEnv.hideTetheringBuilder = true;
        SoftApControlBridge.Response rawResp = SoftApControlBridge.executeApply(req, rawParcelEnv);
        emit(rawResp);
        check(rawResp.ok, "raw parcel fallback ok");
        check(rawParcelEnv.observedUids.equals(Arrays.asList(-1)), "raw parcel fallback explicitly sets uid=-1");
    }

    private static void testStopAndGuards() {
        Sdk36Env env = new Sdk36Env(new int[] { 0 });
        env.wifi.apState = 13;
        env.stopResultCode = 0;
        SoftApControlBridge.Response stopOk = SoftApControlBridge.executeStop(env);
        emit(stopOk);
        check(stopOk.ok, "stop ok");
        check(stopOk.json.contains("\"tether_code\":0"), "stop tether_code=0");

        // Non-zero stop error while AP is still active must fail visibly.
        env.wifi.apState = 13;
        env.stopResultCode = 5;
        env.stopChangesState = false;
        SoftApControlBridge.Response stopErr = SoftApControlBridge.executeStop(env);
        emit(stopErr);
        check(!stopErr.ok, "stop error when still enabled must fail");
        check(stopErr.json.contains("\"tether_error\":\"TETHER_ERROR_INTERNAL_ERROR\""), "stop error code name");

        // Non-zero stop error when AP is already disabled (11) remains idempotent ok.
        env.wifi.apState = 11;
        SoftApControlBridge.Response stopIdempotent = SoftApControlBridge.executeStop(env);
        emit(stopIdempotent);
        check(stopIdempotent.ok, "stop when already disabled is idempotent ok");

        // 6 GHz under Shizuku UID 2000 must fail with root_required before touching services.
        Sdk36Env shizukuEnv = new Sdk36Env(new int[] { 0 });
        shizukuEnv.uid = 2000;
        SoftApControlBridge.ApplyRequest req6g = new SoftApControlBridge.ApplyRequest(
                4, 11, 37, 3, true, true, Boolean.FALSE, null, null, false);
        SoftApControlBridge.Response rootErr = SoftApControlBridge.executeApply(req6g, shizukuEnv);
        emit(rootErr);
        check(!rootErr.ok, "6 GHz under UID 2000 rejected");
        check(rootErr.json.contains("\"error_kind\":\"root_required\""), "error_kind=root_required");
        check(shizukuEnv.wifiLookups == 0, "root gate rejects before service lookup");

        // Multi-band rejection.
        SoftApControlBridge.ApplyRequest multiBand = new SoftApControlBridge.ApplyRequest(
                2, 6, 0, 3, true, true, null, null, null, true);
        SoftApControlBridge.Response mbErr = SoftApControlBridge.executeApply(multiBand, env);
        emit(mbErr);
        check(!mbErr.ok && mbErr.json.contains("\"error_kind\":\"invalid_request\""), "multi-band rejected");

        // Null service / null SoftApConfiguration guards.
        Sdk36Env nullWifi = new Sdk36Env(new int[] { 0 });
        nullWifi.returnNullWifi = true;
        SoftApControlBridge.ApplyRequest req5g = new SoftApControlBridge.ApplyRequest(
                2, 6, 0, 3, true, true, null, null, null, false);
        SoftApControlBridge.Response nwResp = SoftApControlBridge.executeApply(req5g, nullWifi);
        emit(nwResp);
        check(!nwResp.ok && nwResp.json.contains("\"error_kind\":\"service_unavailable\""), "null wifi guarded");

        Sdk36Env nullTether = new Sdk36Env(new int[] { 0 });
        nullTether.returnNullTether = true;
        SoftApControlBridge.Response ntResp = SoftApControlBridge.executeStop(nullTether);
        emit(ntResp);
        check(!ntResp.ok && ntResp.json.contains("\"error_kind\":\"service_unavailable\""), "null tether guarded");

        Sdk36Env nullConfig = new Sdk36Env(new int[] { 0 });
        nullConfig.wifi.returnNullConfig = true;
        SoftApControlBridge.Response ncResp = SoftApControlBridge.executeApply(req5g, nullConfig);
        emit(ncResp);
        check(!ncResp.ok && ncResp.json.contains("\"error_kind\":\"service_unavailable\""), "null config guarded");
    }

    private static void check(boolean cond, String msg) {
        assertions++;
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
    }

    // ---- Android 12 (SDK 31) Stubs: no setIeee80211beEnabled, no inline softApConfig, no parcel.uid ----

    public static final class Sdk31SoftApConfig {
        boolean axEnabled;
        boolean hiddenSsid;
        int maxBandwidth;
        int band;
        int channel;
        int security;
        int[] allowed5g;
        String passphrase = SECRET_STORED;

        public String getPassphrase() {
            return passphrase;
        }

        public static final class Builder {
            private final Sdk31SoftApConfig cfg = new Sdk31SoftApConfig();

            public Builder(Sdk31SoftApConfig base) {
                cfg.passphrase = base.passphrase;
            }

            public Builder setIeee80211axEnabled(boolean v) { cfg.axEnabled = v; return this; }
            public Builder setHiddenSsid(boolean v) { cfg.hiddenSsid = v; return this; }
            public Builder setMaxChannelBandwidth(int bw) { cfg.maxBandwidth = bw; return this; }
            public Builder setAllowedAcsChannels(int band, int[] ch) {
                if (band == 2) cfg.allowed5g = ch.clone();
                return this;
            }
            public Builder setBand(int band) { cfg.band = band; return this; }
            public Builder setChannel(int ch, int band) { cfg.channel = ch; cfg.band = band; return this; }
            public Builder setPassphrase(String pass, int sec) { cfg.passphrase = pass; cfg.security = sec; return this; }
            public Sdk31SoftApConfig build() { return cfg; }
        }
    }

    public static final class Sdk31Parcel {
        public int tetheringType;
        public int connectivityScope;
        public boolean exemptFromEntitlementCheck;
        public boolean showProvisioningUi;
    }

    public static final class Sdk31TetheringRequest {
        private final Sdk31Parcel parcel;
        Sdk31TetheringRequest(Sdk31Parcel parcel) { this.parcel = parcel; }
        public Sdk31Parcel getParcel() { return parcel; }

        public static final class Builder {
            private final Sdk31Parcel p = new Sdk31Parcel();
            public Builder(int type) { p.tetheringType = type; }
            public Builder setConnectivityScope(int scope) { p.connectivityScope = scope; return this; }
            public Builder setExemptFromEntitlementCheck(boolean exempt) { p.exemptFromEntitlementCheck = exempt; return this; }
            public Builder setShouldShowEntitlementUi(boolean show) { p.showProvisioningUi = show; return this; }
            public Sdk31TetheringRequest build() { return new Sdk31TetheringRequest(p); }
        }
    }

    public static final class Sdk31WifiService {
        int apState = 11;
        int setConfigCount;
        Sdk31SoftApConfig lastCommitted;
        public Sdk31SoftApConfig getSoftApConfiguration() { return new Sdk31SoftApConfig(); }
        public boolean setSoftApConfiguration(Sdk31SoftApConfig cfg, String pkg) {
            setConfigCount++;
            lastCommitted = cfg;
            return true;
        }
        public int getWifiApEnabledState() { return apState; }
    }

    private static final class Sdk31Env implements SoftApControlBridge.Environment {
        final Sdk31WifiService wifi = new Sdk31WifiService();
        @Override public int myUid() { return 2000; }
        @Override public Object getWifiService() { return wifi; }
        @Override public Object getTetheringService() { return new Object(); }
        @Override public Class<?> softApConfigClass() { return Sdk31SoftApConfig.class; }
        @Override public Class<?> softApConfigBuilderClass() { return Sdk31SoftApConfig.Builder.class; }
        @Override public Class<?> tetheringRequestParcelClass() { return Sdk31Parcel.class; }
        @Override public Class<?> tetheringRequestBuilderClass() { return Sdk31TetheringRequest.Builder.class; }
        @Override public int invokeStartTethering(Object iTether, Class<?> parcelClass, Object parcel) {
            wifi.apState = 13;
            return 0;
        }
        @Override public int invokeStopTethering(Object iTether) { wifi.apState = 11; return 0; }
        @Override public void sleepMs(long ms) {}
    }

    // ---- Android 14 (SDK 34) Stubs: has 11be, no inline softApConfig on TetheringRequest ----

    public static final class Sdk34SoftApConfig {
        boolean axEnabled;
        boolean beEnabled;
        boolean hiddenSsid;
        int maxBandwidth;
        int band;
        int channel;
        int security;
        int[] allowed5g;
        String passphrase = SECRET_STORED;

        public String getPassphrase() { return passphrase; }

        public static final class Builder {
            private final Sdk34SoftApConfig cfg = new Sdk34SoftApConfig();
            public Builder(Sdk34SoftApConfig base) { cfg.passphrase = base.passphrase; }
            public Builder setIeee80211axEnabled(boolean v) { cfg.axEnabled = v; return this; }
            public Builder setIeee80211beEnabled(boolean v) { cfg.beEnabled = v; return this; }
            public Builder setHiddenSsid(boolean v) { cfg.hiddenSsid = v; return this; }
            public Builder setMaxChannelBandwidth(int bw) { cfg.maxBandwidth = bw; return this; }
            public Builder setAllowedAcsChannels(int band, int[] ch) {
                if (band == 2) cfg.allowed5g = ch.clone();
                return this;
            }
            public Builder setBand(int band) { cfg.band = band; return this; }
            public Builder setChannel(int ch, int band) { cfg.channel = ch; cfg.band = band; return this; }
            public Builder setPassphrase(String pass, int sec) { cfg.passphrase = pass; cfg.security = sec; return this; }
            public Sdk34SoftApConfig build() { return cfg; }
        }
    }

    public static final class Sdk34WifiService {
        int apState = 11;
        boolean throwSecretOnSet;
        Sdk34SoftApConfig lastCommitted;
        public Sdk34SoftApConfig getSoftApConfiguration() { return new Sdk34SoftApConfig(); }
        public boolean setSoftApConfiguration(Sdk34SoftApConfig cfg, String pkg) {
            if (throwSecretOnSet) {
                throw new IllegalArgumentException("Rejected config with passphrase=" + cfg.passphrase);
            }
            lastCommitted = cfg;
            return true;
        }
        public int getWifiApEnabledState() { return apState; }
    }

    private static final class Sdk34Env implements SoftApControlBridge.Environment {
        final Sdk34WifiService wifi = new Sdk34WifiService();
        int stopCalls;
        @Override public int myUid() { return 0; }
        @Override public Object getWifiService() { return wifi; }
        @Override public Object getTetheringService() { return new Object(); }
        @Override public Class<?> softApConfigClass() { return Sdk34SoftApConfig.class; }
        @Override public Class<?> softApConfigBuilderClass() { return Sdk34SoftApConfig.Builder.class; }
        @Override public Class<?> tetheringRequestParcelClass() { return Sdk31Parcel.class; }
        @Override public Class<?> tetheringRequestBuilderClass() { return Sdk31TetheringRequest.Builder.class; }
        @Override public int invokeStartTethering(Object iTether, Class<?> parcelClass, Object parcel) {
            wifi.apState = 13;
            return 0;
        }
        @Override public int invokeStopTethering(Object iTether) {
            stopCalls++;
            wifi.apState = 11;
            return 0;
        }
        @Override public void sleepMs(long ms) {}
    }

    // ---- Android 16 (SDK 36) Stubs: parcel.uid (raw default=0, Builder default=-1) + inline softApConfig ----

    public static final class Sdk36Parcel {
        public int tetheringType;
        public int connectivityScope;
        public boolean exemptFromEntitlementCheck;
        public boolean showProvisioningUi;
        public int uid = 0; // Raw constructor mimics Android 16 default 0; Builder sets -1!
        public Sdk34SoftApConfig softApConfig;
    }

    public static final class Sdk36TetheringRequest {
        private final Sdk36Parcel parcel;
        Sdk36TetheringRequest(Sdk36Parcel parcel) { this.parcel = parcel; }
        public Sdk36Parcel getParcel() { return parcel; }

        public static final class Builder {
            private final Sdk36Parcel p = new Sdk36Parcel();
            public Builder(int type) {
                p.tetheringType = type;
                p.uid = -1;
            }
            public Builder setConnectivityScope(int scope) { p.connectivityScope = scope; return this; }
            public Builder setExemptFromEntitlementCheck(boolean exempt) { p.exemptFromEntitlementCheck = exempt; return this; }
            public Builder setShouldShowEntitlementUi(boolean show) { p.showProvisioningUi = show; return this; }
            public Builder setSoftApConfiguration(Sdk34SoftApConfig cfg) { p.softApConfig = cfg; return this; }
            public Sdk36TetheringRequest build() { return new Sdk36TetheringRequest(p); }
        }
    }

    public static final class Sdk36WifiService {
        int apState = 11;
        boolean returnNullConfig;
        public Sdk34SoftApConfig getSoftApConfiguration() {
            return returnNullConfig ? null : new Sdk34SoftApConfig();
        }
        public boolean setSoftApConfiguration(Sdk34SoftApConfig cfg, String pkg) { return true; }
        public int getWifiApEnabledState() { return apState; }
    }

    private static final class Sdk36Env implements SoftApControlBridge.Environment {
        final Sdk36WifiService wifi = new Sdk36WifiService();
        final int[] startResults;
        int uid = 0;
        int wifiLookups;
        int startCalls;
        int stopCalls;
        int stopResultCode;
        boolean stopChangesState = true;
        boolean hideTetheringBuilder;
        boolean returnNullWifi;
        boolean returnNullTether;
        final java.util.List<Integer> observedUids = new java.util.ArrayList<>();
        final java.util.List<Boolean> observedInlineSoftAp = new java.util.ArrayList<>();
        final java.util.List<Boolean> observedExempt = new java.util.ArrayList<>();

        Sdk36Env(int[] startResults) {
            this.startResults = startResults;
        }

        @Override public int myUid() { return uid; }
        @Override public Object getWifiService() {
            wifiLookups++;
            return returnNullWifi ? null : wifi;
        }
        @Override public Object getTetheringService() { return returnNullTether ? null : new Object(); }
        @Override public Class<?> softApConfigClass() { return Sdk34SoftApConfig.class; }
        @Override public Class<?> softApConfigBuilderClass() { return Sdk34SoftApConfig.Builder.class; }
        @Override public Class<?> tetheringRequestParcelClass() { return Sdk36Parcel.class; }
        @Override public Class<?> tetheringRequestBuilderClass() {
            return hideTetheringBuilder ? null : Sdk36TetheringRequest.Builder.class;
        }
        @Override public int invokeStartTethering(Object iTether, Class<?> parcelClass, Object parcel) {
            Sdk36Parcel p = (Sdk36Parcel) parcel;
            observedUids.add(p.uid);
            observedInlineSoftAp.add(p.softApConfig != null);
            observedExempt.add(p.exemptFromEntitlementCheck);
            int idx = Math.min(startCalls, startResults.length - 1);
            startCalls++;
            int code = startResults[idx];
            if (code == 0) {
                wifi.apState = 13;
            }
            return code;
        }
        @Override public int invokeStopTethering(Object iTether) {
            stopCalls++;
            if (stopChangesState) {
                wifi.apState = 11;
            }
            return stopResultCode;
        }
        @Override public void sleepMs(long ms) {}
    }
}
