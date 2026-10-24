package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;

/** Strict Root-only protocol for the saved idle-switch transaction, never radio control. */
public final class TransactionBridge {
    private TransactionBridge() {}

    public enum Operation {
        PREPARE("prepare"), STATUS("status"), APPLY("apply"), RESTORE("restore"), DISCARD("discard");
        final String key;
        Operation(String key) { this.key = key; }
        static Operation from(Object value) {
            for (Operation op : values()) if (op.key.equals(value)) return op;
            return null;
        }
    }
    public enum AutoShutdown {
        KEEP("keep"), ENABLED("enabled"), DISABLED("disabled");
        final String key;
        AutoShutdown(String key) { this.key = key; }
        static AutoShutdown from(Object value) {
            for (AutoShutdown mode : values()) if (mode.key.equals(value)) return mode;
            return null;
        }
    }
    public enum Phase {
        PREPARED("prepared", 1), APPLY_INTENT("apply_intent", 2), APPLIED("applied", 3),
        RESTORE_INTENT("restore_intent", 4), RESTORED("restored", 5), UNCHANGED("unchanged", 6);
        final String key;
        final int code;
        Phase(String key, int code) { this.key = key; this.code = code; }
        static Phase fromCode(int code) {
            for (Phase phase : values()) if (phase.code == code) return phase;
            return null;
        }
    }
    public enum Relation {
        ORIGINAL("original"), CANDIDATE("candidate"), BOTH("both"), OTHER("other"), UNKNOWN("unknown");
        final String key;
        Relation(String key) { this.key = key; }
    }
    public enum Status {
        PREPARED("prepared"), OBSERVED("observed"), APPLIED("applied"), RESTORED("restored"),
        ALREADY_ORIGINAL("already_original"), NO_CHANGE("no_change"), DISCARDED("discarded"),
        ABSENT("absent"), ALREADY_EXISTS("already_exists"), CONFLICT("conflict"), UNCONFIRMED("unconfirmed"),
        INVALID_PHASE("invalid_phase"), ROOT_REQUIRED("root_required"), INVALID_REQUEST("invalid_request"),
        INCOMPATIBLE_TRANSACTION("incompatible_transaction"), INVALID_JOURNAL("invalid_journal"),
        UNSAFE_STORAGE("unsafe_storage"), BUSY("busy"), UNAVAILABLE("unavailable"), IO_ERROR("io_error"),
        ID_MISMATCH("id_mismatch"), WRITE_REJECTED("write_rejected");
        final String key;
        Status(String key) { this.key = key; }
    }
    public static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;
        final Status status;
        public Failure(Status status) { this.status = status; }
    }
    public interface Factory { Backend create() throws Exception; }
    public interface Backend {
        Result execute(Operation operation, AutoShutdown requested, String expectedId) throws Exception;
    }

    /** Only this allowlisted projection of the private record can leave the bridge. */
    public static final class Result {
        final Status status;
        final TransactionRecord record;
        final Relation relation;
        final boolean writeAttempted;
        public Result(Status status) { this(status, null, Relation.UNKNOWN, false); }
        public Result(Status status, TransactionRecord record, Relation relation, boolean writeAttempted) {
            this.status = status;
            this.record = record;
            this.relation = record == null ? Relation.UNKNOWN : relation;
            this.writeAttempted = writeAttempted;
        }
    }
    public static final class Response {
        private final Operation operation;
        private final int uid;
        private Result result = new Result(Status.INVALID_REQUEST);
        Response(Operation operation, int uid) { this.operation = operation; this.uid = uid; }
        public String toJson() {
            TransactionRecord record = result.record;
            return "{\"schema_version\":1,\"operation\":" + (operation == null ? "null" : "\"" + operation.key + "\"")
                    + ",\"executor_uid\":" + uid + ",\"status\":\"" + result.status.key
                    + "\",\"transaction_id\":" + (record == null ? "null" : "\"" + record.id() + "\"")
                    + ",\"phase\":" + (record == null ? "null" : "\"" + record.phase().key + "\"")
                    + ",\"configuration_relation\":\"" + result.relation.key
                    + "\",\"write_attempted\":" + result.writeAttempted
                    + ",\"idle_before\":" + (record == null ? "null" : record.idleBefore())
                    + ",\"idle_candidate\":" + (record == null ? "null" : record.idleCandidate())
                    + ",\"restore_supported\":true,\"activation_supported\":false}";
        }
    }

    public static Response execute(Map<String, ?> request, int uid, Factory factory) {
        if (uid < 0) throw new IllegalArgumentException("Invalid executor identity");
        Operation operation = request == null ? null : Operation.from(request.get("operation"));
        AutoShutdown requested = request == null ? null : AutoShutdown.from(request.get("auto_shutdown"));
        String expectedId = request != null && request.get("transaction_id") instanceof String
                ? (String) request.get("transaction_id") : null;
        boolean valid = request != null && "config_transaction".equals(request.get("op")) && operation != null;
        if (valid) {
            switch (operation) {
                case PREPARE: valid = request.size() == 3 && requested != null; break;
                case STATUS: valid = request.size() == 2; break;
                default: valid = request.size() == 3 && TransactionRecord.validId(expectedId); break;
            }
        }
        Response response = new Response(valid ? operation : null, uid);
        if (!valid) return response;
        if (uid != 0) { response.result = new Result(Status.ROOT_REQUIRED); return response; }
        try {
            Backend backend = factory.create();
            if (backend == null) throw new Failure(Status.UNAVAILABLE);
            Result result = backend.execute(operation, requested, expectedId);
            if (result == null || result.status == null || result.relation == null
                    || (expectedId != null && result.record != null && !expectedId.equals(result.record.id())))
                throw new Failure(Status.UNAVAILABLE);
            response.result = result;
        } catch (Throwable failure) {
            response.result = new Result(classify(failure));
        }
        return response;
    }

    static Status classify(Throwable failure) {
        while (failure instanceof InvocationTargetException && failure.getCause() != null
                && failure.getCause() != failure) failure = failure.getCause();
        if (failure instanceof Failure) return ((Failure) failure).status;
        if (failure instanceof IOException) return Status.IO_ERROR;
        return Status.UNAVAILABLE;
    }
}
