package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;

/** Strict Root-only transport for saved framework configuration checkpoints. */
public final class CheckpointBridge {
    private CheckpointBridge() {}

    public enum Operation {
        CREATE("create"), STATUS("status"), CHECK("check"), DISCARD("discard");
        final String key;
        Operation(String key) { this.key = key; }
        static Operation from(Object value) {
            for (Operation operation : values()) if (operation.key.equals(value)) return operation;
            return null;
        }
    }

    /** Fixed literals only: exception messages and configuration never enter this envelope. */
    public enum Status {
        CREATED("created"), PRESENT("present"), ABSENT("absent"), CHECKED("checked"),
        DISCARDED("discarded"), ALREADY_EXISTS("already_exists"), ROOT_REQUIRED("root_required"),
        INVALID_REQUEST("invalid_request"), INCOMPATIBLE_CHECKPOINT("incompatible_checkpoint"),
        INVALID_CHECKPOINT("invalid_checkpoint"), UNSAFE_STORAGE("unsafe_storage"), BUSY("busy"),
        UNAVAILABLE("unavailable"), IO_ERROR("io_error");
        final String key;
        Status(String key) { this.key = key; }
    }

    public static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;
        final Status status;
        public Failure(Status status) { this.status = status; }
    }

    public interface Factory { Backend create() throws Exception; }
    public interface Backend { Result execute(Operation operation) throws Exception; }

    public static final class Result {
        final Status status;
        final Boolean configurationMatch;
        final Integer parcelBytes;
        public Result(Status status) { this(status, null, null); }
        public Result(Status status, Boolean configurationMatch, Integer parcelBytes) {
            this.status = status;
            this.configurationMatch = configurationMatch;
            this.parcelBytes = parcelBytes;
        }
    }

    public static final class Response {
        private final int executorUid;
        private final Operation operation;
        private Result result = new Result(Status.INVALID_REQUEST);
        private Response(int executorUid, Operation operation) {
            this.executorUid = executorUid;
            this.operation = operation;
        }
        public String toJson() {
            return "{\"schema_version\":1,\"operation\":"
                    + (operation == null ? "null" : "\"" + operation.key + "\"")
                    + ",\"executor_uid\":" + executorUid + ",\"status\":\"" + result.status.key
                    + "\",\"configuration_match\":" + result.configurationMatch
                    + ",\"parcel_bytes\":" + result.parcelBytes + "}";
        }
    }

    public static Response execute(Map<String, ?> request, int executorUid, Factory factory) {
        if (executorUid < 0) throw new IllegalArgumentException("Invalid executor identity");
        Operation operation = request == null ? null : Operation.from(request.get("operation"));
        boolean valid = request != null && request.size() == 2
                && "mlo_checkpoint".equals(request.get("op")) && operation != null;
        Response response = new Response(executorUid, valid ? operation : null);
        if (!valid) return response;
        // No service, storage, build or boot lookup occurs before the Root gate.
        if (executorUid != 0) {
            response.result = new Result(Status.ROOT_REQUIRED);
            return response;
        }
        try {
            Backend backend = factory.create();
            if (backend == null) throw new Failure(Status.UNAVAILABLE);
            Result result = backend.execute(operation);
            if (!validResult(operation, result)) throw new Failure(Status.UNAVAILABLE);
            response.result = result;
        } catch (Throwable failure) {
            response.result = new Result(classify(failure));
        }
        return response;
    }

    private static boolean validResult(Operation operation, Result result) {
        if (result == null || result.status == null) return false;
        boolean bytes = result.parcelBytes != null && result.parcelBytes > 0
                && result.parcelBytes <= CheckpointRecord.MAX_PARCEL_BYTES;
        switch (result.status) {
            case CREATED: return operation == Operation.CREATE && bytes && Boolean.TRUE.equals(result.configurationMatch);
            case PRESENT: return operation == Operation.STATUS && bytes && result.configurationMatch == null;
            case CHECKED: return operation == Operation.CHECK && bytes && result.configurationMatch != null;
            case ABSENT: return operation != Operation.CREATE && result.parcelBytes == null && result.configurationMatch == null;
            case DISCARDED: return operation == Operation.DISCARD && result.parcelBytes == null && result.configurationMatch == null;
            case ALREADY_EXISTS: return operation == Operation.CREATE && result.parcelBytes == null && result.configurationMatch == null;
            default: return result.parcelBytes == null && result.configurationMatch == null
                    && result.status != Status.ROOT_REQUIRED && result.status != Status.INVALID_REQUEST;
        }
    }

    private static Status classify(Throwable failure) {
        while (failure instanceof InvocationTargetException && failure.getCause() != null
                && failure.getCause() != failure) failure = failure.getCause();
        if (failure instanceof Failure) return ((Failure) failure).status;
        if (failure instanceof IOException) return Status.IO_ERROR;
        return Status.UNAVAILABLE;
    }
}
