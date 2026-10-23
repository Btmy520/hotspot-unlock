package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Host-only regression cases for decoded capability types and callback ownership. */
public final class CapabilityReportTest {
    private static int checks;
    public static void main(String[] args) {
        rootAndUnknownEvidence();
        invalidDecodedValues();
        guardedLifecycle();
        System.out.println("PASS: " + checks + " capability model/lifecycle assertions");
    }

    private static Map<String, Object> sample() {
        Map<String, Object> values = new HashMap<>();
        values.put("schema_version", 1);
        values.put("executor_uid", 0);
        values.put("softap_mlo", "not_reported");
        values.put("bridged_ap", "not_reported");
        values.put("dbs", "reported");
        values.put("driver_dual_ap", "reported");
        values.put("ap_mlo_control", "not_implemented");
        values.put("hbs_control", "not_implemented");
        values.put("six_ghz", six("no_channels", Collections.emptyList()));
        values.put("checks", Collections.singletonList(checkValues("identity", "ok")));
        return values;
    }
    private static Map<String, Object> six(String state, List<?> channels) {
        Map<String, Object> values = new HashMap<>();
        values.put("state", state);
        values.put("channels", channels);
        return values;
    }
    private static Map<String, Object> checkValues(String source, String status) {
        Map<String, Object> values = new HashMap<>();
        values.put("source", source);
        values.put("status", status);
        return values;
    }
    private static void rootAndUnknownEvidence() {
        CapabilityReport report = CapabilityReport.fromValues(sample());
        check(report.hasRootIdentity(), "root requires UID 0 in response");
        check(report.dbs == CapabilityReport.Feature.REPORTED, "DBS is independent");
        check(report.softapMlo == CapabilityReport.Feature.NOT_REPORTED, "DBS/dual AP does not promote MLO");
        check(report.matchesExecutor(0) && !report.matchesExecutor(2000), "known execution identities must match");
        check(!report.hasUnknownEvidence(), "valid absent evidence remains not_reported");
        Map<String, Object> unknown = sample();
        unknown.put("executor_uid", null);
        unknown.put("driver_dual_ap", "unknown");
        unknown.put("softap_mlo", "unknown");
        unknown.put("six_ghz", six("unknown", Collections.emptyList()));
        report = CapabilityReport.fromValues(unknown);
        check(!report.hasRootIdentity() && report.hasUnknownEvidence(), "identity failure cannot verify root");
        Map<String, Object> shell = sample();
        shell.put("executor_uid", 2000);
        shell.put("driver_dual_ap", "root_required");
        shell.put("six_ghz", six("root_required", Collections.emptyList()));
        report = CapabilityReport.fromValues(shell);
        check(!report.hasRootIdentity(), "shell diagnostics are distinct from root controls");
        check(report.sixGhzState == CapabilityReport.SixGhzState.ROOT_REQUIRED, "shell cannot decide six GHz unsupported");
        Map<String, Object> channels = sample();
        List<Integer> source = new ArrayList<>(Arrays.asList(5, 21));
        channels.put("six_ghz", six("channels_reported", source));
        report = CapabilityReport.fromValues(channels);
        source.clear();
        check(report.sixGhzChannels.size() == 2, "immutable report copies input channels");
        try {
            report.sixGhzChannels.clear();
            throw new AssertionError("mutable channel snapshot");
        } catch (UnsupportedOperationException expected) { checks++; }
    }
    private static void invalidDecodedValues() {
        reject("schema_version", 2);
        reject("schema_version", "1");
        reject("schema_version", 1.0);
        reject("executor_uid", "0");
        reject("executor_uid", false);
        reject("executor_uid", -1);
        reject("executor_uid", 4294967296L);
        reject("softap_mlo", "supported");
        reject("softap_mlo", "root_required");
        reject("bridged_ap", true);
        reject("dbs", null);
        reject("driver_dual_ap", "enabled");
        reject("hbs_control", "implemented");
        reject("ap_mlo_control", "reported");
        reject("six_ghz", six("no_channels", Arrays.asList(5)));
        reject("six_ghz", six("channels_reported", Collections.emptyList()));
        reject("six_ghz", six("channels_reported", Arrays.asList(5, 5)));
        reject("six_ghz", six("channels_reported", Arrays.asList("5")));
        reject("six_ghz", six("channels_reported", Arrays.asList(0)));
        reject("six_ghz", six("channels_reported", Arrays.asList(255)));
        reject("six_ghz", six("channels_reported", Arrays.asList(5.0)));
        reject("six_ghz", six("enabled", Collections.emptyList()));
        reject("checks", Collections.singletonList(checkValues("SSID=private", "ok")));
        reject("checks", Collections.singletonList(checkValues("identity", "MAC=private")));
        reject("checks", Arrays.asList(checkValues("identity", "ok"), checkValues("identity", "ok")));
        reject("checks", "ok");
        reject("executor_uid", 2000); // A shell report cannot claim root-only probes succeeded.
        Map<String, Object> missing = sample();
        missing.remove("executor_uid");
        expectInvalid(missing);
    }
    private static void reject(String key, Object value) {
        Map<String, Object> input = sample();
        input.put(key, value);
        expectInvalid(input);
    }
    private static void expectInvalid(Map<String, Object> input) {
        try {
            CapabilityReport.fromValues(input);
            throw new AssertionError("Invalid capability report accepted: " + input);
        } catch (IllegalArgumentException expected) { checks++; }
    }
    private static void guardedLifecycle() {
        CapabilityQueryState state = new CapabilityQueryState();
        Object root = new Object();
        Object shell = new Object();
        CapabilityReport result = CapabilityReport.fromValues(sample());
        long first = state.begin(root);
        check(state.mayContinue(first, root, true), "current foreground query may continue");
        check(!state.mayContinue(first, shell, true), "privilege change blocks query continuation");
        check(!state.mayContinue(first, root, false), "background blocks query continuation");
        try {
            state.begin(root);
            throw new AssertionError("overlapping capability request accepted");
        } catch (IllegalStateException expected) { checks++; }
        state.expire();
        check(!state.mayContinue(first, root, true), "resume cannot revive a backgrounded query");
        check(state.finish(first, root, true, result, 123), "expired request can release its operation lock");
        check(state.status() == CapabilityQueryState.Status.EXPIRED && state.report() == null,
                "expired result cannot populate controls or clipboard");
        long second = state.begin(root);
        check(!state.finish(first, root, true, result, 123), "old completion cannot release newer request");
        check(state.finish(second, root, true, result, 456), "current result accepted");
        check(state.report() == result && state.capturedAtMs() == 456, "timestamp belongs to accepted evidence");
        state.expire();
        check(state.report() == null && state.capturedAtMs() == 0, "background removes clipboard evidence");
        long third = state.begin(root);
        check(state.finish(third, root, true, null, 789), "invalid response terminates query");
        check(state.status() == CapabilityQueryState.Status.FAILED && state.report() == null,
                "parse failure is not a successful unsupported verdict");
        long fourth = state.begin(root);
        state.reset();
        long fifth = state.begin(shell);
        check(!state.finish(fourth, root, true, result, 123), "previous privilege callback ignored");
        check(state.mayContinue(fifth, shell, true), "new privilege owns current request");
        state.reset();
        check(!state.finish(fifth, shell, true, result, 123), "destroy/reset invalidates completion");
    }
    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
}
