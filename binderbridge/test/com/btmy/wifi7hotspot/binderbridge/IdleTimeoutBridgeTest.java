package com.btmy.wifi7hotspot.binderbridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Host fixtures exercise the production handler and its reflection backend, without Android or Binder. */
public final class IdleTimeoutBridgeTest {
    private static int checks;
    private static final List<String> responses = new ArrayList<>();
    private static final String PRIVATE = "PRIVATE_CONFIG_MUST_NOT_ESCAPE";

    public static void main(String[] args) throws Exception {
        strictRequestsDoNotTouchBackend();
        strictDurationRequestsDoNotTouchBackend();
        statusPreservesFalseAndTimeouts();
        copyChangesOnlyRequestedFlag();
        copyChangesOnlyExplicitPolicy();
        durationApiCompatibility();
        beforeDispatchFailures();
        rejectedAndUncertainWrites();
        acceptedWritesRequireIndependentReadback();
        for (String response : responses) {
            check(!response.contains(PRIVATE) && !response.contains("passphrase")
                    && !response.contains("Exception") && !response.contains("ssid"), "response privacy allowlist");
            System.out.println(response);
        }
        System.err.println("PASS: " + checks + " idle timeout bridge assertions");
    }

    private static void strictRequestsDoNotTouchBackend() {
        final int[] creates = {0};
        IdleTimeoutBridge.BackendFactory untouched = () -> { creates[0]++; throw new AssertionError(); };
        for (Object bad : new Object[]{null, "true", "false", 0, 1, new Object()}) {
            Map<String, Object> request = request("set", bad);
            String json = execute("set", request, 2000, untouched);
            expect(json, "not_attempted", "not_read", "invalid_request");
            has(json, "\"requested_enabled\":null");
        }
        Map<String, Object> missing = request("set", false);
        missing.remove("enabled");
        expect(execute("set", missing, 0, untouched), "not_attempted", "not_read", "invalid_request");
        Map<String, Object> extra = request("set", true);
        extra.put("passphrase", PRIVATE);
        String extraResult = execute("set", extra, 0, untouched);
        expect(extraResult, "not_attempted", "not_read", "invalid_request");
        has(extraResult, "\"requested_enabled\":true");
        Map<String, Object> statusExtra = request("status", null);
        statusExtra.put("enabled", false);
        expect(execute("status", statusExtra, 0, untouched), "not_requested", "not_read", "invalid_request");
        Map<String, Object> wrongOp = request("set", true);
        wrongOp.put("op", "idle_timeout_status");
        expect(execute("set", wrongOp, 0, untouched), "not_attempted", "not_read", "invalid_request");
        wrongOp.put("op", true);
        expect(execute("set", wrongOp, 0, untouched), "not_attempted", "not_read", "invalid_request");
        expect(execute("status", null, null, untouched), "not_requested", "not_read", "invalid_request");
        check(creates[0] == 0, "invalid requests never resolve service or invoke configuration API");
    }

    private static void statusPreservesFalseAndTimeouts() {
        for (boolean enabled : new boolean[]{false, true}) {
            for (long timeout : new long[]{-1, 0, 600000, 2147483647L, Long.MAX_VALUE}) {
                FakeService service = new FakeService(new FakeConfiguration(enabled, timeout));
                String result = execute("status", request("status", null), 2000, backend(service));
                expect(result, "not_requested", "observed", "none");
                has(result, "\"saved_enabled\":" + enabled);
                has(result, "\"saved_timeout_ms\":" + timeout);
                has(result, "\"executor_uid\":2000");
                check(service.reads == 1 && service.writes == 0, "status is exactly one get and no setter");
            }
        }
        ReadOnlyService readOnly = new ReadOnlyService();
        expect(execute("status", request("status", null), 0, backend(readOnly)),
                "not_requested", "observed", "none");
        check(readOnly.reads == 1, "status works even when write API is unavailable");
        FakeService invalid = new FakeService(new FakeConfiguration(true, -2));
        expect(execute("status", request("status", null), 0, backend(invalid)),
                "not_requested", "unavailable", "invalid_response");
        FakeService noConfig = new FakeService(null);
        expect(execute("status", request("status", null), 0, backend(noConfig)),
                "not_requested", "unavailable", "invalid_response");
    }

    private static void strictDurationRequestsDoNotTouchBackend() {
        final int[] creates = {0};
        IdleTimeoutBridge.BackendFactory untouched = () -> { creates[0]++; throw new AssertionError(); };
        for (Object bad : new Object[]{null, true, false, "60000", "-1", 60000.0d, 60000.0f,
                (short) -1, new java.math.BigInteger("60000"), new java.math.BigInteger("9223372036854775808"),
                new Object(), Long.MIN_VALUE, -2L, 0, 1, 59999, 86400001L, Long.MAX_VALUE}) {
            String result = execute("set", durationRequest(true, bad), 0, untouched);
            expect(result, "not_attempted", "not_read", "invalid_request");
            has(result, "\"requested_timeout_ms\":null");
        }
        Map<String, Object> extra = durationRequest(true, 60000);
        extra.put("private", PRIVATE);
        expect(execute("set", extra, 0, untouched), "not_attempted", "not_read", "invalid_request");
        Map<String, Object> status = request("status", null);
        status.put("timeout_ms", 60000);
        String invalidStatus = execute("status", status, 0, untouched);
        expect(invalidStatus, "not_requested", "not_read", "invalid_request");
        has(invalidStatus, "\"requested_timeout_ms\":null");
        check(creates[0] == 0, "invalid durations never create backend");
    }

    private static void copyChangesOnlyRequestedFlag() {
        for (boolean requested : new boolean[]{true, false}) {
            for (long timeout : new long[]{-1, 0, 2147483647L, Long.MAX_VALUE}) {
                FakeConfiguration before = new FakeConfiguration(!requested, timeout);
                FakeService service = new FakeService(before);
                String result = execute("set", request("set", requested), 0, backend(service));
                expect(result, "accepted", "matched", "none");
                has(result, "\"requested_enabled\":" + requested);
                has(result, "\"requested_timeout_ms\":null");
                has(result, "\"saved_enabled\":" + requested);
                has(result, "\"saved_timeout_ms\":" + timeout);
                check(service.reads == 2 && service.writes == 1, "one write followed by independent getter");
                check(service.current != before && before.enabled == !requested, "copy builder does not mutate original");
                check(service.submitted.enabled == requested && service.submitted.timeout == before.timeout,
                        "only explicit flag changes; huge/default/zero timeout preserved");
                check(before.durationSetterCalls == 0, "omitted duration never invokes duration API");
                check(service.submitted.ssid.equals(before.ssid) && service.submitted.passphrase.equals(before.passphrase)
                        && service.submitted.channel == before.channel && service.submitted.bandwidth == before.bandwidth
                        && service.submitted.band == before.band && service.submitted.security == before.security
                        && service.submitted.wifi7 == before.wifi7 && service.submitted.hidden == before.hidden,
                        "SSID password radio protocol security and hidden flag preserved by copy");
                check("com.android.shell".equals(service.packageName), "existing bridge attribution preserved");
            }
        }
    }

    private static void copyChangesOnlyExplicitPolicy() {
        for (boolean requested : new boolean[]{false, true}) {
            for (Object timeout : new Object[]{-1, -1L, 60000, 60000L, 600000, 1800000L, 3600000, 86400000L}) {
                long expected = ((Number) timeout).longValue();
                FakeConfiguration before = new FakeConfiguration(!requested, 2147483647L);
                FakeService service = new FakeService(before);
                String result = execute("set", durationRequest(requested, timeout), 0, backend(service));
                expect(result, "accepted", "matched", "none");
                has(result, "\"requested_timeout_ms\":" + expected);
                has(result, "\"saved_timeout_ms\":" + expected);
                check(service.reads == 2 && service.writes == 1 && before.durationSetterCalls == 1,
                        "one explicit duration builder call, one write, independent getter");
                check(before.enabled == !requested && before.timeout == 2147483647L,
                        "policy edit never mutates original snapshot");
                FakeConfiguration after = service.submitted;
                check(after.enabled == requested && after.timeout == expected, "both requested fields changed");
                check(after.ssid.equals(before.ssid) && after.passphrase.equals(before.passphrase)
                        && after.band == before.band && after.channel == before.channel && after.bandwidth == before.bandwidth
                        && after.security == before.security && after.wifi7 == before.wifi7 && after.hidden == before.hidden,
                        "duration copy preserves all non-target configuration fields");
            }
        }
    }

    private static void durationApiCompatibility() {
        NoDurationService oldApi = new NoDurationService();
        IdleTimeoutBridge.BackendFactory oldBackend = () -> new IdleTimeoutReflectionBackend(oldApi, NoDurationConfiguration.class);
        expect(execute("set", request("set", true), 0, oldBackend), "accepted", "matched", "none");
        check(oldApi.writes == 1 && oldApi.current.timeout == -1, "flag-only works without duration API");
        expect(execute("set", durationRequest(false, 60000), 0, oldBackend), "not_attempted", "not_read", "unsupported");
        check(oldApi.writes == 1 && oldApi.current.enabled, "missing duration API cannot dispatch or change flag");
        for (boolean rejectDuringBuild : new boolean[]{false, true}) {
            FakeConfiguration before = new FakeConfiguration(false, 600000);
            before.rejectDefaultSetter = !rejectDuringBuild;
            before.rejectDefaultBuild = rejectDuringBuild;
            FakeService service = new FakeService(before);
            String result = execute("set", durationRequest(true, -1), 0, backend(service));
            expect(result, "not_attempted", "not_read", "unsupported");
            has(result, "\"requested_timeout_ms\":-1");
            check(service.writes == 0 && before.durationSetterCalls == 1 && service.current == before,
                    "default rejection never retries with zero or dispatches a write");
        }
        FakeConfiguration before = new FakeConfiguration(false, 600000);
        before.normalizeDefault = true;
        FakeService normalized = new FakeService(before);
        String result = execute("set", durationRequest(true, -1L), 0, backend(normalized));
        expect(result, "accepted", "mismatch", "none");
        has(result, "\"saved_enabled\":true");
        has(result, "\"saved_timeout_ms\":0");
        check(normalized.writes == 1, "API normalization is reported as mismatch without compensating write");
    }

    private static void beforeDispatchFailures() {
        for (String operation : new String[]{"status", "set"}) {
            String write = operation.equals("set") ? "not_attempted" : "not_requested";
            expect(execute(operation, request(operation, true), 0,
                    () -> { throw new ClassNotFoundException(PRIVATE); }), write, "unavailable", "unsupported");
            expect(execute(operation, request(operation, true), 0,
                    () -> new IdleTimeoutReflectionBackend(null, FakeConfiguration.class)),
                    write, "unavailable", "service_unavailable");
            FakeService denied = new FakeService(new FakeConfiguration(false, -1));
            denied.readFailureAt = 1;
            denied.readFailure = new SecurityException(PRIVATE);
            expect(execute(operation, request(operation, true), 0, backend(denied)),
                    write, "unavailable", "permission_denied");
            check(denied.writes == 0, "failed initial getter prevents write");
        }
        ReadOnlyService readOnly = new ReadOnlyService();
        expect(execute("set", request("set", true), 0, backend(readOnly)),
                "not_attempted", "not_read", "unsupported");
        WrongReturnService wrongReturn = new WrongReturnService();
        expect(execute("set", request("set", true), 0, backend(wrongReturn)),
                "not_attempted", "not_read", "unsupported");
        check(wrongReturn.writes == 0, "non-boolean setter signature rejected before invocation");
        FakeConfiguration badBuild = new FakeConfiguration(false, -1);
        badBuild.buildFailure = true;
        FakeService buildFailure = new FakeService(badBuild);
        expect(execute("set", request("set", true), 0, backend(buildFailure)),
                "not_attempted", "not_read", "invalid_response");
        check(buildFailure.writes == 0, "builder failure is not a dispatched write");
        FakeConfiguration nullBuild = new FakeConfiguration(false, -1);
        nullBuild.nullBuild = true;
        FakeService noBuiltConfig = new FakeService(nullBuild);
        expect(execute("set", request("set", true), 0, backend(noBuiltConfig)),
                "not_attempted", "not_read", "invalid_response");
        check(noBuiltConfig.writes == 0, "null builder result prevents setter");
    }

    private static void rejectedAndUncertainWrites() {
        FakeService rejected = new FakeService(new FakeConfiguration(false, -1));
        rejected.accepted = false;
        String denied = execute("set", request("set", true), 2000, backend(rejected));
        expect(denied, "rejected", "not_read", "none");
        nullSaved(denied);
        check(rejected.writes == 1 && rejected.reads == 1 && !rejected.current.enabled,
                "explicit rejection remains rejection and does not invent readback");
        FakeService invalidReturn = new FakeService(new FakeConfiguration(false, -1));
        invalidReturn.accepted = null;
        String invalid = execute("set", request("set", true), 0, backend(invalidReturn));
        expect(invalid, "unconfirmed", "not_read", "invalid_response");
        nullSaved(invalid);
        check(invalidReturn.current.enabled, "bad acknowledgement may follow a completed write");
        for (boolean changeBeforeError : new boolean[]{false, true}) {
            for (Exception failure : new Exception[]{new SecurityException(PRIVATE), new Exception(PRIVATE),
                    new UnsupportedOperationException(PRIVATE)}) {
                FakeService broken = new FakeService(new FakeConfiguration(false, -1));
                broken.changeBeforeError = changeBeforeError;
                broken.writeFailure = failure;
                String result = execute("set", request("set", true), 0, backend(broken));
                String error = failure instanceof SecurityException ? "permission_denied"
                        : failure instanceof UnsupportedOperationException ? "unsupported" : "remote_error";
                expect(result, "unconfirmed", "not_read", error);
                nullSaved(result);
                check(broken.reads == 1 && broken.writes == 1, "write exception never retries or rolls back");
                check(broken.current.enabled == changeBeforeError, "uncertainty covers errors before and after service effects");
            }
        }
    }

    private static void acceptedWritesRequireIndependentReadback() {
        FakeService mismatch = new FakeService(new FakeConfiguration(false, -1));
        mismatch.ignoreRequestedFlag = true;
        String changed = execute("set", request("set", true), 0, backend(mismatch));
        expect(changed, "accepted", "mismatch", "none");
        has(changed, "\"saved_enabled\":false");
        check(mismatch.reads == 2 && mismatch.writes == 1, "accepted does not imply matched");
        for (Exception error : new Exception[]{new SecurityException(PRIVATE), new Exception(PRIVATE)}) {
            FakeService noReadback = new FakeService(new FakeConfiguration(false, -1));
            noReadback.readFailureAt = 2;
            noReadback.readFailure = error;
            String result = execute("set", request("set", true), 0, backend(noReadback));
            expect(result, "accepted", "unavailable", error instanceof SecurityException ? "permission_denied" : "remote_error");
            nullSaved(result);
            check(noReadback.current.enabled && noReadback.writes == 1 && noReadback.reads == 2,
                    "accepted write survives readback failure without a guessed restore");
        }
        FakeService nullAfter = new FakeService(new FakeConfiguration(false, -1));
        nullAfter.nullReadback = true;
        expect(execute("set", request("set", true), 0, backend(nullAfter)),
                "accepted", "unavailable", "invalid_response");

        for (boolean ignoreFlag : new boolean[]{false, true}) {
            FakeService policyMismatch = new FakeService(new FakeConfiguration(false, 600000));
            policyMismatch.ignoreRequestedFlag = ignoreFlag;
            policyMismatch.ignoreRequestedTimeout = !ignoreFlag;
            String result = execute("set", durationRequest(true, 60000), 0, backend(policyMismatch));
            expect(result, "accepted", "mismatch", "none");
            has(result, "\"saved_enabled\":" + !ignoreFlag);
            has(result, "\"saved_timeout_ms\":" + (ignoreFlag ? 60000 : 600000));
            check(policyMismatch.reads == 2 && policyMismatch.writes == 1, "either requested field mismatch prevents matched");
        }
        FakeService unread = new FakeService(new FakeConfiguration(false, -1));
        unread.readFailureAt = 2;
        unread.readFailure = new Exception(PRIVATE);
        String unavailable = execute("set", durationRequest(true, 60000), 0, backend(unread));
        expect(unavailable, "accepted", "unavailable", "remote_error");
        check(unread.current.timeout == 60000 && unread.writes == 1, "duration accepted evidence survives readback failure");
        FakeService uncertain = new FakeService(new FakeConfiguration(false, -1));
        uncertain.writeFailure = new Exception(PRIVATE);
        uncertain.changeBeforeError = true;
        expect(execute("set", durationRequest(true, 60000), 0, backend(uncertain)),
                "unconfirmed", "not_read", "remote_error");
        check(uncertain.current.timeout == 60000 && uncertain.writes == 1,
                "duration transport exception never triggers retry or rollback");
    }

    private static IdleTimeoutBridge.BackendFactory backend(Object service) {
        return () -> new IdleTimeoutReflectionBackend(service, FakeConfiguration.class);
    }

    private static Map<String, Object> request(String operation, Object enabled) {
        Map<String, Object> result = new HashMap<>();
        result.put("op", "idle_timeout_" + operation);
        if ("set".equals(operation)) result.put("enabled", enabled);
        return result;
    }

    private static Map<String, Object> durationRequest(Object enabled, Object timeout) {
        Map<String, Object> result = request("set", enabled);
        result.put("timeout_ms", timeout);
        return result;
    }

    private static String execute(String operation, Map<String, ?> request, Integer uid,
            IdleTimeoutBridge.BackendFactory backend) {
        String result = IdleTimeoutBridge.execute(operation, request, uid, backend).toJson();
        has(result, "\"schema_version\":2");
        has(result, "\"requested_timeout_ms\":");
        responses.add(result);
        return result;
    }

    private static void expect(String json, String write, String readback, String error) {
        has(json, "\"write_state\":\"" + write + "\"");
        has(json, "\"readback_state\":\"" + readback + "\"");
        has(json, "\"error\":\"" + error + "\"");
        if (!"observed".equals(readback) && !"matched".equals(readback) && !"mismatch".equals(readback)) nullSaved(json);
    }

    private static void nullSaved(String json) {
        has(json, "\"saved_enabled\":null");
        has(json, "\"saved_timeout_ms\":null");
    }

    private static void has(String json, String fragment) { check(json.contains(fragment), "expected response field " + fragment); }
    private static void check(boolean condition, String reason) {
        checks++;
        if (!condition) throw new AssertionError(reason);
    }

    public static final class FakeConfiguration {
        final boolean enabled;
        final long timeout;
        final String ssid;
        final String passphrase;
        final int band, channel, bandwidth, security;
        final boolean wifi7, hidden;
        boolean buildFailure, nullBuild, rejectDefaultSetter, rejectDefaultBuild, normalizeDefault;
        int durationSetterCalls;

        FakeConfiguration(boolean enabled, long timeout) {
            this.enabled = enabled;
            this.timeout = timeout;
            ssid = PRIVATE;
            passphrase = PRIVATE + "_PASSWORD";
            band = 2;
            channel = 149;
            bandwidth = 4;
            security = 3;
            wifi7 = true;
            hidden = false;
        }

        private FakeConfiguration(FakeConfiguration source, boolean enabled, long timeout) {
            this.enabled = enabled;
            this.timeout = timeout;
            ssid = source.ssid;
            passphrase = source.passphrase;
            band = source.band;
            channel = source.channel;
            bandwidth = source.bandwidth;
            security = source.security;
            wifi7 = source.wifi7;
            hidden = source.hidden;
        }

        public boolean isAutoShutdownEnabled() { return enabled; }
        public long getShutdownTimeoutMillis() { return timeout; }
        @Override public String toString() { throw new AssertionError("Configuration must never be rendered"); }

        public static final class Builder {
            private final FakeConfiguration source;
            private boolean enabled;
            private long timeout;
            public Builder(FakeConfiguration current) { source = current; enabled = current.enabled; timeout = current.timeout; }
            public Builder setAutoShutdownEnabled(boolean value) { enabled = value; return this; }
            public Builder setShutdownTimeoutMillis(long value) {
                source.durationSetterCalls++;
                if (value == -1 && source.rejectDefaultSetter) throw new IllegalArgumentException(PRIVATE);
                timeout = value;
                return this;
            }
            public FakeConfiguration build() {
                if (source.buildFailure) throw new IllegalArgumentException(PRIVATE);
                if (timeout == -1 && source.rejectDefaultBuild) throw new IllegalArgumentException(PRIVATE);
                if (source.nullBuild) return null;
                return new FakeConfiguration(source, enabled, timeout == -1 && source.normalizeDefault ? 0 : timeout);
            }
        }
    }

    public static final class FakeService {
        FakeConfiguration current, submitted;
        int reads, writes, readFailureAt;
        String packageName;
        Boolean accepted = true;
        boolean changeBeforeError, ignoreRequestedFlag, ignoreRequestedTimeout, nullReadback;
        Exception readFailure, writeFailure;

        FakeService(FakeConfiguration config) { current = config; }
        public FakeConfiguration getSoftApConfiguration() throws Exception {
            reads++;
            if (reads == readFailureAt) throw readFailure;
            if (reads > 1 && nullReadback) return null;
            return current;
        }
        public Boolean setSoftApConfiguration(FakeConfiguration config, String attribution) throws Exception {
            writes++;
            submitted = config;
            packageName = attribution;
            if (writeFailure != null) {
                if (changeBeforeError) current = config;
                throw writeFailure;
            }
            if (!Boolean.FALSE.equals(accepted)) {
                current = new FakeConfiguration(config, ignoreRequestedFlag ? current.enabled : config.enabled,
                        ignoreRequestedTimeout ? current.timeout : config.timeout);
            }
            return accepted;
        }
    }

    public static final class ReadOnlyService {
        int reads;
        public FakeConfiguration getSoftApConfiguration() { reads++; return new FakeConfiguration(false, -1); }
    }

    public static final class WrongReturnService {
        int writes;
        public FakeConfiguration getSoftApConfiguration() { return new FakeConfiguration(false, -1); }
        public String setSoftApConfiguration(FakeConfiguration config, String attribution) { writes++; return "true"; }
    }

    public static final class NoDurationConfiguration {
        final boolean enabled;
        final long timeout;
        NoDurationConfiguration(boolean enabled, long timeout) { this.enabled = enabled; this.timeout = timeout; }
        public boolean isAutoShutdownEnabled() { return enabled; }
        public long getShutdownTimeoutMillis() { return timeout; }
        public static final class Builder {
            private final NoDurationConfiguration current;
            private boolean enabled;
            public Builder(NoDurationConfiguration current) { this.current = current; enabled = current.enabled; }
            public Builder setAutoShutdownEnabled(boolean value) { enabled = value; return this; }
            public NoDurationConfiguration build() { return new NoDurationConfiguration(enabled, current.timeout); }
        }
    }

    public static final class NoDurationService {
        NoDurationConfiguration current = new NoDurationConfiguration(false, -1);
        int writes;
        public NoDurationConfiguration getSoftApConfiguration() { return current; }
        public boolean setSoftApConfiguration(NoDurationConfiguration config, String attribution) {
            writes++; current = config; return true;
        }
    }
}
