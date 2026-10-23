package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Host-only validation of nullable observation fields and stale callback rejection. */
public final class LinkReportTest {
    private static int checks;
    public static void main(String[] args) {
        observationsRemainEvidence();
        invalidDecodedValues();
        lifecycleOwnership();
        System.out.println("PASS: " + checks + " link model/lifecycle assertions");
    }
    private static Map<String, Object> item(String name) {
        Map<String, Object> result = new HashMap<>();
        result.put("name", name);
        result.put("frequency_mhz", 5745);
        result.put("band", "5g");
        result.put("channel", 149);
        result.put("width", "80");
        result.put("center1_mhz", 5775);
        result.put("center2_mhz", null);
        return result;
    }
    private static Map<String, Object> sample() {
        Map<String, Object> result = new HashMap<>();
        result.put("schema_version", 1);
        result.put("executor_uid", 0);
        result.put("state", "observed");
        result.put("ap_interface_count", 1);
        result.put("interfaces", Collections.singletonList(item("wlan2")));
        result.put("ap_mlo_runtime", "unknown");
        result.put("hbs_runtime", "unknown");
        result.put("checks", Arrays.asList(checkValues("identity", "ok"), checkValues("iw_dev", "ok")));
        return result;
    }
    private static Map<String, Object> checkValues(String source, String status) {
        Map<String, Object> result = new HashMap<>();
        result.put("source", source);
        result.put("status", status);
        return result;
    }
    private static Map<String, Object> nonObservation(String state, Integer uid, Integer count) {
        Map<String, Object> result = sample();
        result.put("state", state);
        result.put("executor_uid", uid);
        result.put("ap_interface_count", count);
        result.put("interfaces", Collections.emptyList());
        result.put("checks", Arrays.asList(checkValues("identity", uid == null ? "command_failed" : "ok"),
                checkValues("iw_dev", "unknown".equals(state) ? uid == null ? "not_queried" : "command_failed"
                        : "root_required".equals(state) ? "root_required" : "ok")));
        return result;
    }
    private static void observationsRemainEvidence() {
        LinkReport report = LinkReport.fromValues(sample());
        check(report.state == LinkReport.State.OBSERVED && report.apInterfaceCount == 1, "single AP observed");
        check(report.interfaces.get(0).frequencyMhz == 5745, "frequency comes from observation");
        check(report.interfaces.get(0).center2Mhz == null, "missing second center is not synthesized");
        check(!report.interfaces.get(0).isPartial(), "single contiguous width needs one center");
        check(report.matchesRootExecutor(0) && !report.matchesRootExecutor(2000), "root execution only");
        Map<String, Object> withoutChannel = item("wlan2");
        for (String field : new String[]{"frequency_mhz", "band", "channel", "width", "center1_mhz", "center2_mhz"}) {
            withoutChannel.put(field, null);
        }
        Map<String, Object> absent = sample();
        absent.put("interfaces", Collections.singletonList(withoutChannel));
        report = LinkReport.fromValues(absent);
        check(report.state == LinkReport.State.OBSERVED && report.interfaces.get(0).isPartial(),
                "AP without channel is observed with unknown radio values");
        check(report.interfaces.get(0).channel == null && report.interfaces.get(0).width == null,
                "unknown primary and width are not inferred from form defaults");
        Map<String, Object> dual = sample();
        List<Map<String, Object>> source = new ArrayList<>(Arrays.asList(item("wlan1"), item("wlan2")));
        dual.put("interfaces", source);
        dual.put("ap_interface_count", 2);
        report = LinkReport.fromValues(dual);
        source.clear();
        check(report.interfaces.size() == 2, "AP list is copied");
        try { report.interfaces.clear(); throw new AssertionError("mutable report"); }
        catch (UnsupportedOperationException expected) { checks++; }
        Map<String, Object> discontiguous = item("wlan2");
        discontiguous.put("width", "80+80");
        discontiguous.put("center2_mhz", 5210);
        Map<String, Object> wide = sample();
        wide.put("interfaces", Collections.singletonList(discontiguous));
        report = LinkReport.fromValues(wide);
        check("80+80".equals(report.interfaces.get(0).width), "80+80 is not normalized to 160");
        check(report.interfaces.get(0).center2Mhz == 5210 && !report.interfaces.get(0).isPartial(), "second center retained");
        for (Object[] special : new Object[][]{{"2.4g", 14, 2484}, {"6g", 2, 5935}}) {
            Map<String, Object> primary = item("wlan2");
            primary.put("band", special[0]); primary.put("channel", special[1]);
            primary.put("frequency_mhz", special[2]); primary.put("center1_mhz", special[2]);
            primary.put("width", "20");
            Map<String, Object> specialReport = sample();
            specialReport.put("interfaces", Collections.singletonList(primary));
            check(LinkReport.fromValues(specialReport).interfaces.get(0).channel.equals(special[1]),
                    "special primary frequency preserved");
        }
        check(LinkReport.fromValues(nonObservation("no_ap", 0, 0)).state == LinkReport.State.NO_AP,
                "empty reliable sample is distinct from failed query");
        report = LinkReport.fromValues(nonObservation("unknown", null, null));
        check(report.apInterfaceCount == null && report.interfaces.isEmpty(), "failed identity cannot count zero APs");
        check(LinkReport.fromValues(nonObservation("root_required", 2000, null)).state == LinkReport.State.ROOT_REQUIRED,
                "non-root CLI report cannot become no_ap");
    }
    private static void invalidDecodedValues() {
        reject("schema_version", 2);
        reject("schema_version", "1");
        reject("schema_version", 1.0);
        reject("executor_uid", "0");
        reject("executor_uid", -1);
        reject("executor_uid", 2000);
        reject("executor_uid", null);
        reject("state", "running");
        reject("state", "unknown");
        reject("state", "no_ap");
        reject("ap_interface_count", 0);
        reject("ap_interface_count", 2);
        reject("ap_interface_count", "1");
        reject("ap_interface_count", 33);
        reject("ap_mlo_runtime", "running");
        reject("hbs_runtime", "supported");
        reject("interfaces", Collections.emptyList());
        reject("interfaces", Arrays.asList(item("wlan2"), item("wlan2")));
        rejectItem("name", "aa:bb:cc:dd:ee");
        rejectItem("name", "wlan2\nSSID=secret");
        rejectItem("name", "interface_name_too_long");
        rejectItem("channel", "149");
        rejectItem("channel", 0);
        rejectItem("channel", 234);
        rejectItem("frequency_mhz", 0);
        rejectItem("frequency_mhz", 5745.0);
        rejectItem("frequency_mhz", 5180);
        rejectItem("channel", 36);
        rejectItem("band", "6g");
        rejectItem("band", "6GHz");
        rejectItem("width", 80);
        rejectItem("width", "80MHz");
        rejectItem("center1_mhz", -1);
        rejectItem("center2_mhz", 4294967296L);
        reject("checks", Collections.emptyList());
        reject("checks", Arrays.asList(checkValues("identity", "command_failed"), checkValues("iw_dev", "ok")));
        reject("checks", Arrays.asList(checkValues("identity", "ok"), checkValues("iw_dev", "command_failed")));
        reject("checks", Collections.singletonList(checkValues("SSID_SECRET", "ok")));
        reject("checks", Collections.singletonList(checkValues("iw_dev", "MAC_SECRET")));
        reject("checks", Arrays.asList(checkValues("iw_dev", "ok"), checkValues("iw_dev", "ok")));
        Map<String, Object> missing = item("wlan2");
        missing.remove("center2_mhz");
        reject("interfaces", Collections.singletonList(missing));
        Map<String, Object> missingUid = sample();
        missingUid.remove("executor_uid");
        expectInvalid(missingUid);
        expectInvalid(nonObservation("unknown", 0, 0));
        expectInvalid(nonObservation("no_ap", null, 0));
        expectInvalid(nonObservation("root_required", 0, null));
        Map<String, Object> badNoAp = nonObservation("no_ap", 0, 0);
        badNoAp.put("checks", Arrays.asList(checkValues("identity", "ok"), checkValues("iw_dev", "invalid_response")));
        expectInvalid(badNoAp);
    }
    private static void reject(String key, Object value) {
        Map<String, Object> input = sample();
        input.put(key, value);
        expectInvalid(input);
    }
    private static void rejectItem(String key, Object value) {
        Map<String, Object> input = item("wlan2");
        input.put(key, value);
        reject("interfaces", Collections.singletonList(input));
    }
    private static void expectInvalid(Map<String, Object> values) {
        try { LinkReport.fromValues(values); throw new AssertionError("Invalid observation accepted: " + values); }
        catch (IllegalArgumentException expected) { checks++; }
    }
    private static void lifecycleOwnership() {
        LinkQueryState query = new LinkQueryState();
        Object root = new Object();
        Object otherRoot = new Object();
        LinkReport report = LinkReport.fromValues(sample());
        long first = query.begin(root);
        check(query.mayContinue(first, root, true), "current query can continue");
        check(!query.mayContinue(first, otherRoot, true), "new root session is a different identity");
        check(!query.mayContinue(first, root, false), "background prevents continued deployment-to-query");
        try { query.begin(root); throw new AssertionError("parallel read allowed"); }
        catch (IllegalStateException expected) { checks++; }
        query.expire();
        check(query.finish(first, root, true, report, 100), "expired read releases operation lock");
        check(query.report() == null && query.status() == LinkQueryState.Status.EXPIRED,
                "backgrounded result does not revive on resume");
        long second = query.begin(root);
        check(!query.finish(first, root, true, report, 100), "old terminal callback cannot release new operation");
        check(query.finish(second, root, true, report, 200), "new observation accepted");
        check(query.report() == report && query.capturedAtMs() == 200, "timestamp belongs to observation");
        query.expire(); // Same transition used when an apply/stop/antisleep operation starts.
        check(query.report() == null && query.capturedAtMs() == 0, "radio operation invalidates sample and clipboard");
        long third = query.begin(root);
        query.reset();
        long fourth = query.begin(otherRoot);
        check(!query.finish(third, root, true, report, 300), "old privilege callback rejected");
        check(query.mayContinue(fourth, otherRoot, true), "new privilege owns request");
        query.finish(fourth, otherRoot, true, null, 400);
        check(query.status() == LinkQueryState.Status.FAILED && query.report() == null, "parse failure remains failed");
        long fifth = query.begin(otherRoot);
        query.reset();
        check(!query.finish(fifth, otherRoot, true, report, 500), "destroy invalidates every completion");
    }
    private static void check(boolean value, String description) {
        checks++;
        if (!value) throw new AssertionError(description);
    }
}
