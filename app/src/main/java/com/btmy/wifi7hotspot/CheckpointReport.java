package com.btmy.wifi7hotspot;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Flat, strict wire contract. No configuration content or raw error can be exported. */
public final class CheckpointReport {
    private static final Pattern FIELD = Pattern.compile(
            "\\s*\"([a-z_]+)\"\\s*:\\s*(null|true|false|0|[1-9][0-9]*|\"[a-z_]+\")\\s*([,}])");
    public final String operation, status, controlStatus;
    public final int executorUid;
    public final Integer parcelBytes;
    public final Boolean configurationMatch;

    private CheckpointReport(Map<String, Object> values) {
        if (values.size() != 9 || integer(values.get("schema_version"), 1, 1) != 1
                || !Boolean.FALSE.equals(values.get("restore_supported"))
                || !Boolean.FALSE.equals(values.get("activation_supported"))) throw invalid();
        operation = operation(values.get("operation"));
        executorUid = integer(values.get("executor_uid"), 0, Integer.MAX_VALUE);
        status = choice(values.get("status"), "created", "present", "absent", "checked", "discarded", "already_exists",
                "root_required", "local_execution_required", "invalid_request", "incompatible_checkpoint",
                "invalid_checkpoint", "unsafe_storage", "busy", "unavailable", "io_error", "invalid_response");
        controlStatus = choice(values.get("control_status"), "not_checked", "responsive", "unavailable", "timed_out", "invalid_response", "io_error");
        if (!values.containsKey("configuration_match") || !values.containsKey("parcel_bytes")) throw invalid();
        Object match = values.get("configuration_match"), size = values.get("parcel_bytes");
        if (match != null && !(match instanceof Boolean)) throw invalid();
        configurationMatch = (Boolean) match;
        parcelBytes = size == null ? null : integer(size, 1, 65536);
        boolean hasParcel = "created".equals(status) || "present".equals(status) || "checked".equals(status);
        if (hasParcel != (parcelBytes != null)) throw invalid();
        if ("created".equals(status)) {
            if (!"create".equals(operation) || !Boolean.TRUE.equals(configurationMatch)) throw invalid();
        } else if ("checked".equals(status)) {
            if (!"check".equals(operation) || configurationMatch == null) throw invalid();
        } else if (configurationMatch != null) throw invalid();
        if ("present".equals(status) && !"status".equals(operation)
                || "discarded".equals(status) && !"discard".equals(operation)
                || "already_exists".equals(status) && !"create".equals(operation)
                || "absent".equals(status) && "create".equals(operation)) throw invalid();
        if ("root_required".equals(status)) {
            if (executorUid == 0) throw invalid();
        } else if (!"local_execution_required".equals(status) && executorUid != 0) throw invalid();
        if ((!"status".equals(operation) || executorUid != 0 || "local_execution_required".equals(status))
                && !"not_checked".equals(controlStatus)) throw invalid();
    }

    /** Reject Android JSON extensions, duplicate fields and nesting before parsing values. */
    public static CheckpointReport parse(String raw) {
        if (raw == null || raw.length() > 4096) throw invalid();
        for (int i = 0; i < raw.length(); i++) {
            char character = raw.charAt(i);
            if (character < 32 && character != '\t' && character != '\r' && character != '\n') throw invalid();
        }
        String input = raw.trim();
        if (!input.startsWith("{")) throw invalid();
        Map<String, Object> values = new LinkedHashMap<>();
        Matcher matcher = FIELD.matcher(input);
        int offset = 1;
        while (offset < input.length()) {
            matcher.region(offset, input.length());
            if (!matcher.lookingAt() || values.containsKey(matcher.group(1))) throw invalid();
            String token = matcher.group(2);
            Object value;
            if (token.startsWith("\"")) value = token.substring(1, token.length() - 1);
            else if ("null".equals(token)) value = null;
            else if ("true".equals(token) || "false".equals(token)) value = Boolean.valueOf(token);
            else {
                try { value = Long.valueOf(token); }
                catch (NumberFormatException invalidNumber) { throw invalid(); }
            }
            values.put(matcher.group(1), value);
            offset = matcher.end();
            if ("}".equals(matcher.group(3))) {
                if (offset != input.length()) throw invalid();
                return new CheckpointReport(values);
            }
        }
        throw invalid();
    }
    public static String operation(Object value) { return choice(value, "create", "status", "check", "discard"); }
    public static String command(String operation) { return "mlo-checkpoint " + operation(operation) + " --json"; }
    public boolean successful() {
        return "created".equals(status) || "present".equals(status) || "absent".equals(status)
                || "checked".equals(status) || "discarded".equals(status);
    }
    public String toJson() {
        return "{\"schema_version\":1,\"operation\":\"" + operation + "\",\"executor_uid\":" + executorUid
                + ",\"status\":\"" + status + "\",\"configuration_match\":" + configurationMatch
                + ",\"parcel_bytes\":" + parcelBytes + ",\"control_status\":\"" + controlStatus
                + "\",\"restore_supported\":false,\"activation_supported\":false}";
    }
    private static int integer(Object value, int min, int max) {
        if (!(value instanceof Long)) throw invalid();
        long number = (Long) value;
        if (number < min || number > max) throw invalid();
        return (int) number;
    }
    private static String choice(Object value, String... choices) {
        for (String choice : choices) if (choice.equals(value)) return choice;
        throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid checkpoint response"); }
}
